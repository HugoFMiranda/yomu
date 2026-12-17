package eu.kanade.tachiyomi.extension.api

import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.findUpdateCandidate
import eu.kanade.tachiyomi.extension.util.ExtensionLoader
import eu.kanade.tachiyomi.extension.util.TrustExtension
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.parseAs
import eu.kanade.tachiyomi.util.system.withIOContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import kotlinx.serialization.protobuf.ProtoBuf
import okio.BufferedSource
import okio.buffer
import okio.gzip
import timber.log.Timber
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

internal class ExtensionApi {

    private val json: Json by injectLazy()
    private val networkService: NetworkHelper by injectLazy()
    private val preferences: PreferencesHelper by injectLazy()
    private val trustExtension: TrustExtension by injectLazy()
    private val protoBuf = ProtoBuf

    /** Icon each v2 store advertises, by repo base url, as of the last fetch. */
    private val repoIconUrls = ConcurrentHashMap<String, String>()

    /** Repos whose url the user should change, by the url they're saved under, as of the last fetch. */
    @Volatile
    var repoIssues: Map<String, ExtensionRepoIssue> = emptyMap()
        private set

    suspend fun findExtensions(): List<Extension.Available> {
        return withIOContext {
            val repos = preferences.extensionRepos().get()
            if (repos.isEmpty()) {
                repoIssues = emptyMap()
                return@withIOContext emptyList()
            }
            val results = repos.distinctBy { it.toRepoBaseUrl().lowercase() }.associateWith { getExtensions(it) }
            repoIssues = results.mapNotNull { (repoUrl, result) -> result.issue?.let { repoUrl to it } }.toMap()
            val extensions = results.values.flatMap { it.extensions }

            if (extensions.isEmpty()) {
                throw Exception()
            }

            extensions
        }
    }

    private suspend fun getExtensions(repoUrl: String): RepoResult {
        val repoBaseUrl = repoUrl.toRepoBaseUrl()
        return try {
            val result = if (repoUrl.endsWith(STORE_INDEX_SUFFIX)) {
                RepoResult(getStoreExtensions(repoUrl, repoBaseUrl, repoSigningKey = null))
            } else {
                getExtensionsFromBaseUrl(repoBaseUrl)
            }
            // The key may have been filled in from the repo's descriptor, so this can't be done any earlier
            result.extensions.firstNotNullOfOrNull { it.signingKey }
                ?.let { trustExtension.rememberRepoKey(repoBaseUrl, it) }
            result.copy(extensions = result.extensions.filterSupportedLibVersion())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Timber.e(e, "Failed to get extensions from $repoUrl")
            RepoResult(emptyList(), ExtensionRepoIssue.UNAVAILABLE.takeIf { e.isUnusableIndex() })
        }
    }

    /**
     * Finds the index of a repo added through its legacy url. Such a repo may since have moved to
     * the v2 index, and may even have dropped the `repo.json` that announced the move.
     */
    private suspend fun getExtensionsFromBaseUrl(repoBaseUrl: String): RepoResult {
        val descriptor = getRepoDescriptor(repoBaseUrl) ?: return getUndescribedExtensions(repoBaseUrl)
        val repoSigningKey = descriptor.meta?.signingKeyFingerprint?.takeIf { it.isNotBlank() }
        val storeUrl = descriptor.indexV2
            ?: return RepoResult(getLegacyExtensions(repoBaseUrl, repoSigningKey))

        val extensions = getStoreExtensions(storeUrl, repoBaseUrl, repoSigningKey = null)
        // Saved by its v2 index the descriptor is no longer read, so that index needs the key itself
        val keepsSigningKey = repoSigningKey == null || extensions.all { it.signingKey != null }
        return RepoResult(
            extensions = extensions.map { it.copy(signingKey = it.signingKey ?: repoSigningKey) },
            issue = outdatedIssue(extensions)
                .takeIf { storeUrl == repoBaseUrl.toStoreIndexUrl() && keepsSigningKey },
        )
    }

    /** The v2 index is only worth switching to if it has something in it. */
    private fun outdatedIssue(storeExtensions: List<Extension.Available>): ExtensionRepoIssue? {
        return ExtensionRepoIssue.OUTDATED.takeIf { storeExtensions.isNotEmpty() }
    }

    /**
     * Reads a repo without a descriptor from its v2 index at the conventional location, or else its
     * legacy one. The v2 index comes first since it's the only one with the repo's signing key.
     */
    private suspend fun getUndescribedExtensions(repoBaseUrl: String): RepoResult {
        val storeError = try {
            val extensions = getStoreExtensions(repoBaseUrl.toStoreIndexUrl(), repoBaseUrl, repoSigningKey = null)
            return RepoResult(extensions, outdatedIssue(extensions))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Timber.w(e, "No usable v2 index for $repoBaseUrl, trying the legacy one")
            e
        }
        return try {
            RepoResult(getLegacyExtensions(repoBaseUrl, repoSigningKey = null))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // The repo is only unavailable if neither failure was a temporary one
            throw if (e.isUnusableIndex()) storeError else e
        }
    }

    /**
     * Reads the store descriptor at `<repo>/repo.json`, which points at the v2 index and carries
     * the repo's signing key. Returns null for repos that don't publish one.
     */
    private suspend fun getRepoDescriptor(repoBaseUrl: String): NetworkLegacyExtensionRepo? {
        return try {
            networkService.client
                .newCall(GET("$repoBaseUrl/repo.json"))
                .awaitSuccess()
                .body.source()
                .use { json.decodeFromBufferedSource<NetworkLegacyExtensionRepo>(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Timber.d("No repo.json for $repoBaseUrl (${e.message})")
            null
        }
    }

    private suspend fun getStoreExtensions(
        indexUrl: String,
        repoBaseUrl: String,
        repoSigningKey: String?,
    ): List<Extension.Available> {
        val store = fetchStore(indexUrl)
        val extensionList = store.extensionList
            ?: store.extensionListUrl?.let { fetchExtensionList(it) }
            ?: throw SerializationException("Store index $indexUrl has no extension list")
        val signingKey = store.signingKey.takeIf { it.isNotBlank() } ?: repoSigningKey
        val iconUrl = store.iconUrl?.takeIf { it.isNotBlank() }
        if (iconUrl != null) repoIconUrls[repoBaseUrl] = iconUrl else repoIconUrls.remove(repoBaseUrl)

        return extensionList.toAvailableExtensions(repoBaseUrl, signingKey)
    }

    private suspend fun getLegacyExtensions(
        repoBaseUrl: String,
        repoSigningKey: String?,
    ): List<Extension.Available> {
        val response = networkService.client
            .newCall(GET("$repoBaseUrl$LEGACY_INDEX_SUFFIX"))
            .awaitSuccess()

        return with(json) {
            response
                .parseAs<List<NetworkLegacyExtension>>()
                .map { it.toAvailableExtension(repoBaseUrl, repoSigningKey) }
        }
    }

    private suspend fun fetchStore(url: String): NetworkExtensionStore {
        val response = networkService.client.newCall(GET(url)).awaitSuccess()
        return response.body.source().decompressIfGzipped().use { source ->
            if (source.isJsonObject()) {
                json.decodeFromBufferedSource<NetworkExtensionStore>(source)
            } else {
                protoBuf.decodeFromByteArray<NetworkExtensionStore>(source.readByteArray())
            }
        }
    }

    private suspend fun fetchExtensionList(url: String): NetworkExtensionStore.ExtensionList {
        val response = networkService.client.newCall(GET(url)).awaitSuccess()
        return response.body.source().decompressIfGzipped().use { source ->
            if (source.isJsonObject()) {
                json.decodeFromBufferedSource<NetworkExtensionStore.ExtensionList>(source)
            } else {
                protoBuf.decodeFromByteArray<NetworkExtensionStore.ExtensionList>(source.readByteArray())
            }
        }
    }

    suspend fun checkForUpdates(prefetchedExtensions: List<Extension.Available>? = null): List<Extension.Available> {
        return withIOContext {
            val extensions = prefetchedExtensions ?: findExtensions()

            val extensionManager: ExtensionManager = Injekt.get()
            extensionManager.awaitLoaded()
            val installedExtensions = extensionManager.installedExtensionsFlow.value

            val extensionsWithUpdate = mutableListOf<Extension.Available>()
            for (installedExt in installedExtensions) {
                val availableExt = installedExt.findUpdateCandidate(extensions) ?: continue
                val hasUpdatedVer = availableExt.versionCode > installedExt.versionCode
                val hasUpdatedLib = availableExt.libVersion > installedExt.libVersion
                val hasUpdate = hasUpdatedVer || hasUpdatedLib
                if (hasUpdate) {
                    extensionsWithUpdate.add(availableExt)
                }
            }

            extensionsWithUpdate
        }
    }

    fun getRepoIconUrl(repoBaseUrl: String): String? = repoIconUrls[repoBaseUrl]

    fun getApkUrl(extension: ExtensionManager.ExtensionInfo): String {
        return extension.apkUrl
    }

    private fun List<Extension.Available>.filterSupportedLibVersion(): List<Extension.Available> {
        return filter { it.libVersion >= ExtensionLoader.LIB_VERSION_MIN && it.libVersion <= ExtensionLoader.LIB_VERSION_MAX }
    }

    private fun BufferedSource.isJsonObject(): Boolean {
        return peek().readByte() == JSON_OBJECT_PREFIX
    }

    private fun BufferedSource.decompressIfGzipped(): BufferedSource {
        val isGzip = peek().use { peeked ->
            try {
                (peeked.readShort().toInt() and 0xFFFF) == GZIP_MAGIC
            } catch (_: Exception) {
                false
            }
        }

        return if (isGzip) gzip().buffer() else this
    }

    private data class RepoResult(
        val extensions: List<Extension.Available>,
        val issue: ExtensionRepoIssue? = null,
    )

    companion object {
        private const val JSON_OBJECT_PREFIX: Byte = 0x7B
        private const val GZIP_MAGIC = 0x1F8B
    }
}
