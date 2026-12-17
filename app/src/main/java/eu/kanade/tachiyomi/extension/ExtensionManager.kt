package eu.kanade.tachiyomi.extension

import android.content.Context
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Parcelable
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import eu.kanade.tachiyomi.extension.api.ExtensionApi
import eu.kanade.tachiyomi.extension.api.ExtensionRepoIssue
import eu.kanade.tachiyomi.extension.api.toStoreIndexUrl
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.extension.model.LoadResult
import eu.kanade.tachiyomi.extension.model.findUpdateCandidate
import eu.kanade.tachiyomi.extension.util.ExtensionInstallReceiver
import eu.kanade.tachiyomi.extension.util.ExtensionInstaller
import eu.kanade.tachiyomi.extension.util.ExtensionLoader
import eu.kanade.tachiyomi.extension.util.TrustExtension
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.extension.ExtensionIntallInfo
import eu.kanade.tachiyomi.util.storage.getUriCompat
import eu.kanade.tachiyomi.util.system.awaitBlocking
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.tachiyomi.util.system.withUIContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.parcelize.Parcelize
import timber.log.Timber
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * The manager of extensions installed as another apk which extend the available sources. It handles
 * the retrieval of remotely available extensions as well as installing, updating and removing them.
 * To avoid malicious distribution, every extension must be signed and it will only be loaded if its
 * signature is trusted, otherwise the user will be prompted with a warning to trust it before being
 * loaded.
 *
 * @param context The application context.
 * @param preferences The application preferences.
 */
class ExtensionManager(
    private val context: Context,
    private val preferences: PreferencesHelper = Injekt.get(),
    private val trustExtension: TrustExtension = Injekt.get(),
) {

    /**
     * API where all the available extensions can be found.
     */
    private val api = ExtensionApi()

    /**
     * The installer which installs, updates and uninstalls the extensions.
     */
    private val installer by lazy { ExtensionInstaller(context) }

    private val iconMap = mutableMapOf<String, Drawable>()

    val downloadSharedFlow = installer.downloadSharedFlow

    private fun getExtension(downloadId: Long): String? {
        return installer.activeDownloads.entries.find { downloadId == it.value }?.key
    }

    /**
     * Relay used to notify the installed extensions.
     */
    private val _installedExtensionsFlow = MutableStateFlow(emptyList<Extension.Installed>())
    val installedExtensionsFlow = _installedExtensionsFlow.asStateFlow()

    private var subLanguagesEnabledOnFirstRun = preferences.enabledLanguages().isSet()

    fun getAppIconForSource(source: Source): Drawable? {
        return getAppIconForSource(source.id)
    }

    private fun getAppIconForSource(sourceId: Long): Drawable? {
        val pkgName = _installedExtensionsFlow.value
            .find { ext -> ext.sources.any { it.id == sourceId } }?.pkgName
        return if (pkgName != null) {
            try {
                return iconMap.getOrPut(pkgName) {
                    ExtensionLoader.getExtensionPackageInfoFromPkgName(context, pkgName)!!.applicationInfo!!
                        .loadIcon(context.packageManager)
                }
            } catch (e: Exception) {
                null
            }
        } else {
            null
        }
    }

    /**
     * Relay used to notify the available extensions.
     */
    private val _availableExtensionsFlow = MutableStateFlow(emptyList<Extension.Available>())
    val availableExtensionsFlow = _availableExtensionsFlow.asStateFlow()

    private var availableSources = hashMapOf<Long, Extension.AvailableSource>()

    private val _untrustedExtensionsFlow = MutableStateFlow(emptyList<Extension.Untrusted>())
    val untrustedExtensionsFlow = _untrustedExtensionsFlow.asStateFlow()

    private val _notLoadedExtensionsFlow = MutableStateFlow(emptyList<Extension.NotLoaded>())
    val notLoadedExtensionsFlow = _notLoadedExtensionsFlow.asStateFlow()

    private val loaded = CompletableDeferred<Unit>()

    // A full load replaces every list, so whatever else changes them waits for it instead of being overwritten
    private val loadMutex = Mutex()

    /** Counts the fetches of the available extensions, so that only the last one is used. */
    private val lastFetch = AtomicInteger()

    // A view of its own, so that threads blocked on the extensions can't keep them from loading
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(LOAD_PARALLELISM))

    init {
        ExtensionInstallReceiver(InstallationListener()).register(context)

        // Everything the load decision rests on can change while running, so decide again when it does
        scope.launch {
            combine(
                preferences.trustedExtensions().asFlow(),
                preferences.extensionRepoKeys().asFlow(),
                preferences.extensionRepos().asFlow(),
                preferences.showNsfwSources().asFlow(),
            ) { trusted, repoKeys, repos, showNsfw -> listOf(trusted, repoKeys, repos, showNsfw) }
                .distinctUntilChanged()
                .conflate()
                .collect { loadExtensions() }
        }

        // Looks at a new repo right away, so that what's already installed from it gets trusted
        scope.launch {
            preferences.extensionRepos().asFlow()
                .distinctUntilChanged()
                .drop(1)
                .collectLatest {
                    trustExtension.forgetRemovedRepos()
                    findAvailableExtensions()
                }
        }
    }

    /**
     * Loads and registers the installed extensions. Safe to call again: every extension is judged
     * again, while those that still pass keep the sources they already had.
     */
    private suspend fun loadExtensions() {
        loadMutex.withLock {
            try {
                val results = ExtensionLoader.loadExtensions(
                    context,
                    alreadyLoaded = _installedExtensionsFlow.value.associateBy { it.pkgName },
                )
                _untrustedExtensionsFlow.value = results.filterIsInstance<LoadResult.Untrusted>().map { it.extension }
                _notLoadedExtensionsFlow.value = results.filterIsInstance<LoadResult.Failed>().map { it.extension }
                _installedExtensionsFlow.value = results.filterIsInstance<LoadResult.Success>().map { it.extension }
                trustExtension.rememberSignatures(_installedExtensionsFlow.value)
                refreshStatuses()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Timber.e(e, "Failed to load extensions")
            } finally {
                // Release anything waiting for the extensions, whether or not they loaded
                loaded.complete(Unit)
            }
        }
        emitToInstaller("Finished/Loaded", (InstallStep.Done to null))
    }

    /** Suspends until the installed extensions were loaded for the first time. */
    suspend fun awaitLoaded() = loaded.await()

    /** The installed extensions, blocking until they were loaded for the first time. */
    fun getInstalledExtensions(): List<Extension.Installed> {
        loaded.awaitBlocking()
        return installedExtensionsFlow.value
    }

    fun isInstalledByApp(extension: Extension.Available): Boolean {
        return ExtensionLoader.isExtensionInstalledByApp(context, extension.pkgName)
    }

    /**
     * Finds the available extensions in the [api] and updates [availableExtensionsFlow].
     */
    suspend fun findAvailableExtensions() {
        val fetch = lastFetch.incrementAndGet()
        val extensions: List<Extension.Available> = try {
            api.findExtensions()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, context.getString(R.string.extension_api_error))
            withUIContext { context.toast(R.string.extension_api_error) }
            emptyList()
        }
        enableAdditionalSubLanguages(extensions)

        awaitLoaded()
        loadMutex.withLock {
            // The repos may have changed since, and that newer fetch may have been the faster one
            if (fetch != lastFetch.get()) return
            _availableExtensionsFlow.value = extensions
            updatedInstalledExtensionsStatuses(extensions)
        }
        setupAvailableSourcesMap()
        emitToInstaller("Finished/Available/${extensions.size}", (InstallStep.Done to null))
    }

    /**
     * Enables the additional sub-languages in the app first run. This addresses
     * the issue where users still need to enable some specific languages even when
     * the device language is inside that major group. As an example, if a user
     * has a zh device language, the app will also enable zh-Hans and zh-Hant.
     *
     * If the user have already changed the enabledLanguages preference value once,
     * the new languages will not be added to respect the user enabled choices.
     */
    private fun enableAdditionalSubLanguages(extensions: List<Extension.Available>) {
        if (subLanguagesEnabledOnFirstRun || extensions.isEmpty()) {
            return
        }

        // Use the source lang as some aren't present on the extension level.
        val availableLanguages = extensions
            .flatMap(Extension.Available::sources)
            .distinctBy(Extension.AvailableSource::lang)
            .map(Extension.AvailableSource::lang)

        val deviceLanguage = Locale.getDefault().language
        val defaultLanguages = preferences.enabledLanguages().defaultValue
        val languagesToEnable = availableLanguages.filter {
            it != deviceLanguage && it.startsWith(deviceLanguage) && !it.startsWith("en")
        }

        preferences.enabledLanguages().set(defaultLanguages + languagesToEnable)
        subLanguagesEnabledOnFirstRun = true
    }

    private fun setupAvailableSourcesMap() {
        availableSources = hashMapOf()
        _availableExtensionsFlow.value.map { it.sources }.flatten().forEach {
            availableSources[it.id] = it
        }
    }

    fun getStubSource(id: Long) = availableSources[id]

    /**
     * The icon a repo's v2 index advertises, known once extensions have been fetched from it.
     */
    fun getRepoIconUrl(repoBaseUrl: String): String? = api.getRepoIconUrl(repoBaseUrl)

    private var reportedRepoIssues = emptyMap<String, ExtensionRepoIssue>()

    /**
     * The repos the user should be told to change the url of, by their saved url. Each is only
     * returned once until the app is restarted.
     */
    fun takeNewRepoIssues(): Map<String, ExtensionRepoIssue> {
        val repos = preferences.extensionRepos().get()
        val newIssues = api.repoIssues
            .filter { (repoUrl, issue) -> repoUrl in repos && reportedRepoIssues[repoUrl] != issue }
        reportedRepoIssues = reportedRepoIssues + newIssues
        return newIssues
    }

    /** Saves the given repos by their v2 index instead, skipping any the user has since removed. */
    fun moveReposToStoreIndex(repoUrls: Set<String>) {
        val preference = preferences.extensionRepos()
        preference.set(preference.get().map { if (it in repoUrls) it.toStoreIndexUrl() else it }.toSet())
    }

    /** Checks for updates again in what was last fetched, if anything was. */
    private fun refreshStatuses() {
        val available = availableExtensionsFlow.value
        if (available.isNotEmpty()) updatedInstalledExtensionsStatuses(available)
    }

    /**
     * Sets the update field of the installed extensions with the given [availableExtensions].
     *
     * @param availableExtensions The list of extensions given by the [api].
     */
    private fun updatedInstalledExtensionsStatuses(availableExtensions: List<Extension.Available>) {
        if (availableExtensions.isEmpty()) {
            preferences.extensionUpdatesCount().set(0)
            return
        }
        val mutInstalledExtensions = installedExtensionsFlow.value.toMutableList()
        var changed = false
        var hasUpdateCount = 0
        for ((index, installedExt) in mutInstalledExtensions.withIndex()) {
            val pkgName = installedExt.pkgName
            val isListed = availableExtensions.any { it.pkgName == pkgName }
            val availableExt = installedExt.findUpdateCandidate(availableExtensions)

            if (!isListed != installedExt.isObsolete) {
                mutInstalledExtensions[index] = installedExt.copy(isObsolete = !isListed)
                changed = true
            }
            // A listing from a repo signed with another key isn't an update for this install
            val hasUpdate = availableExt != null && installedExt.updateExists(availableExt)
            if (installedExt.hasUpdate != hasUpdate) {
                mutInstalledExtensions[index] = mutInstalledExtensions[index].copy(
                    hasUpdate = hasUpdate,
                    repoUrl = availableExt?.repoUrl ?: installedExt.repoUrl,
                )
                hasUpdateCount++
                changed = true
            }
        }
        if (changed) {
            _installedExtensionsFlow.value = mutInstalledExtensions
        }
        preferences.extensionUpdatesCount().set(installedExtensionsFlow.value.count { it.hasUpdate })
    }

    /**
     * Returns a flow of the installation process for the given extension. It will complete
     * once the extension is installed or throws an error. The process will be canceled the scope
     * is canceled before its completion.
     *
     * @param extension The extension to be installed.
     */
    suspend fun installExtension(extension: ExtensionInfo, scope: CoroutineScope): Flow<ExtensionIntallInfo> {
        return installer.downloadAndInstall(api.getApkUrl(extension), extension, scope)
    }

    /**
     * Installs an extension APK picked from local storage, without it being listed in any
     * extension repo. Returns whether the install could be kicked off (not whether it ultimately
     * succeeded — that's reported through [downloadSharedFlow] like any other install).
     */
    @Suppress("DEPRECATION")
    fun installExtensionFromUri(uri: Uri): Boolean {
        val tempFile = File(context.cacheDir, "sideload_${System.currentTimeMillis()}.apk")
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return false

            val pkgName = context.packageManager.getPackageArchiveInfo(tempFile.absolutePath, 0)
                ?.packageName ?: return false

            // Synthetic id distinct from real DownloadManager ids, which are always positive.
            val downloadId = -System.currentTimeMillis()
            installer.activeDownloads[pkgName] = downloadId
            installer.installApk(downloadId, tempFile.getUriCompat(context))
            true
        } catch (e: Exception) {
            Timber.e(e, "Failed to install extension from local storage")
            tempFile.delete()
            false
        }
    }

    /**
     * Sets the result of the installation of an extension.
     *
     * @param downloadId The id of the download.
     * @param result Whether the extension was installed or not.
     */
    fun setInstallationResult(downloadId: Long, result: Boolean) {
        val pkgName = getExtension(downloadId) ?: return
        setInstallationResult(pkgName, result)
    }

    fun cleanUpInstallation(pkgName: String) {
        installer.cleanUpInstallation(pkgName)
    }

    fun setInstallationResult(pkgName: String, result: Boolean) {
        installer.setInstallationResult(pkgName, result)
    }

    /** Sets the result of the installation of an extension.
     *
     * @param sessionId The id of the download.
     */
    fun cancelInstallation(sessionId: Int) {
        installer.cancelInstallation(sessionId)
    }

    /**
     * Sets the result of the installation of an extension.
     *
     * @param downloadId The id of the download.
     */
    fun setInstalling(downloadId: Long, sessionId: Int) {
        val pkgName = getExtension(downloadId) ?: return
        installer.setInstalling(pkgName, sessionId)
    }

    suspend fun setPending(pkgName: String) {
        installer.setPending(pkgName)
    }

    fun getInstallInfo(pkgName: String): ExtensionIntallInfo? {
        val installStep = when {
            installer.downloadInstallerMap[pkgName] != null &&
                context.packageManager.packageInstaller
                .getSessionInfo(installer.downloadInstallerMap[pkgName] ?: 0) != null -> {
                InstallStep.Installing
            }
            installer.activeDownloads[pkgName] != null -> InstallStep.Downloading
            ExtensionInstallerJob.activeInstalls()
                ?.contains(pkgName) == true -> InstallStep.Pending
            else -> return null
        }
        val sessionInfo = run {
            val sessionId = installer.downloadInstallerMap[pkgName]
            if (sessionId != null) {
                context.packageManager.packageInstaller.getSessionInfo(sessionId)
            } else {
                null
            }
        }
        return ExtensionIntallInfo(installStep, sessionInfo)
    }

    /**
     * Uninstalls the extension that matches the given package name.
     *
     * @param pkgName The package name of the application to uninstall.
     */
    fun uninstallExtension(pkgName: String) {
        ExtensionLoader.uninstallPrivateExtension(context, pkgName)
        installer.uninstallApk(pkgName)
    }

    /**
     * Adds the given extension to the list of trusted extensions, which loads it in background.
     *
     * @param pkgName the package name of the extension to trust
     * @param versionCode the version code of the extension to trust
     * @param signatureHash the signature hash of the extension to trust
     */
    fun trust(pkgName: String, versionCode: Long, signatureHash: String) {
        if (untrustedExtensionsFlow.value.none { it.pkgName == pkgName }) return

        // Loading it is left to the reload the change triggers
        trustExtension.trust(pkgName, versionCode, signatureHash)
    }

    /**
     * Loads the extension with the given package name, replacing whatever was registered for it.
     * Does nothing for any other app.
     */
    private suspend fun registerExtension(pkgName: String) {
        loadMutex.withLock {
            val result = ExtensionLoader.loadExtensionFromPkgName(context, pkgName)
            if (result is LoadResult.Ignored && !isRegistered(pkgName)) return

            setExtension(pkgName, result)
            trustExtension.rememberSignatures(_installedExtensionsFlow.value)
            updatePendingUpdatesCount()
        }
        emitToInstaller("Finished/$pkgName", ExtensionIntallInfo(InstallStep.Installed, null))
    }

    private fun isRegistered(pkgName: String): Boolean {
        return (installedExtensionsFlow.value + untrustedExtensionsFlow.value + notLoadedExtensionsFlow.value)
            .any { it.pkgName == pkgName }
    }

    /** Files the extension under the list [result] belongs in, and only there. */
    private fun setExtension(pkgName: String, result: LoadResult) {
        _untrustedExtensionsFlow.value = _untrustedExtensionsFlow.value.filterNot { it.pkgName == pkgName } +
            listOfNotNull((result as? LoadResult.Untrusted)?.extension)
        _notLoadedExtensionsFlow.value = _notLoadedExtensionsFlow.value.filterNot { it.pkgName == pkgName } +
            listOfNotNull((result as? LoadResult.Failed)?.extension)
        _installedExtensionsFlow.value = _installedExtensionsFlow.value.filterNot { it.pkgName == pkgName } +
            listOfNotNull((result as? LoadResult.Success)?.extension?.withUpdateCheck())
    }

    private fun updatePendingUpdatesCount() {
        preferences.extensionUpdatesCount().set(installedExtensionsFlow.value.count { it.hasUpdate })
    }

    fun emitToInstaller(name: String, extensionInfo: ExtensionIntallInfo) =
        installer.emitToFlow(name, extensionInfo)

    /**
     * Unregisters the extension in this and the source managers given its package name. Note this
     * method is called for every uninstalled application in the system.
     *
     * @param pkgName The package name of the uninstalled application.
     */
    private suspend fun unregisterExtension(pkgName: String) {
        loadMutex.withLock {
            setExtension(pkgName, LoadResult.Ignored)
            updatePendingUpdatesCount()
        }
        installer.emitToFlow("Uninstalled/$pkgName", ExtensionIntallInfo(InstallStep.Done, null))
    }

    /**
     * Listener which receives events of the extensions being installed, updated or removed.
     */
    private inner class InstallationListener : ExtensionInstallReceiver.Listener {

        override fun onPackageInstalled(pkgName: String) {
            scope.launch { registerExtension(pkgName) }
        }

        override fun onPackageUninstalled(pkgName: String) {
            scope.launch { unregisterExtension(pkgName) }
        }
    }

    /**
     * Extension method to set the update field of an installed extension.
     */
    private fun Extension.Installed.withUpdateCheck(): Extension.Installed {
        return if (updateExists()) copy(hasUpdate = true) else this
    }

    private fun Extension.Installed.updateExists(availableExtension: Extension.Available? = null): Boolean {
        val availableExt = availableExtension ?: findUpdateCandidate(availableExtensionsFlow.value)
            ?: return false

        return (availableExt.versionCode > versionCode || availableExt.libVersion > libVersion)
    }

    @kotlinx.serialization.Serializable
    @Parcelize
    data class ExtensionInfo(
        val apkUrl: String,
        val pkgName: String,
        val name: String,
        val versionCode: Long,
        val libVersion: Double,
        val repoUrl: String,
        val signingKey: String? = null,
    ) : Parcelable {
        constructor(extension: Extension.Available) : this(
            apkUrl = extension.apkUrl,
            pkgName = extension.pkgName,
            name = extension.name,
            versionCode = extension.versionCode,
            libVersion = extension.libVersion,
            repoUrl = extension.repoUrl,
            signingKey = extension.signingKey,
        )
    }

    companion object {
        private const val LOAD_PARALLELISM = 4

        fun canAutoInstallUpdates(checkIfShizukuIsRunning: Boolean = false): Boolean {
            val prefs = Injekt.get<PreferencesHelper>().extensionInstaller().get()
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ||
                (
                    prefs == ExtensionInstaller.SHIZUKU &&
                        (!checkIfShizukuIsRunning || ShizukuInstaller.isShizukuRunning())
                    ) ||
                prefs == ExtensionInstaller.PRIVATE
        }
    }
}
