package eu.kanade.tachiyomi.extension.api

import android.content.Context
import eu.kanade.tachiyomi.data.preference.PreferencesHelper
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.LoadResult
import eu.kanade.tachiyomi.extension.model.findUpdateCandidate
import eu.kanade.tachiyomi.extension.util.ExtensionLoader
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.parseAs
import eu.kanade.tachiyomi.util.system.withIOContext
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
    private val protoBuf = ProtoBuf

    /** Icon each v2 store advertises, by repo base url, as of the last fetch. */
    private val repoIconUrls = ConcurrentHashMap<String, String>()

    suspend fun findExtensions(): List<Extension.Available> {
        return withIOContext {
            val repos = preferences.extensionRepos().get()
            if (repos.isEmpty()) {
                return@withIOContext emptyList()
            }
            val extensions = repos.flatMap { getExtensions(it) }

            if (extensions.isEmpty()) {
                throw Exception()
            }

            extensions
        }
    }

    private suspend fun getExtensions(repoBaseUrl: String): List<Extension.Available> {
        return try {
            val descriptor = getRepoDescriptor(repoBaseUrl)
            val repoSigningKey = descriptor?.meta?.signingKeyFingerprint?.takeIf { it.isNotBlank() }
            val indexV2Url = descriptor?.indexV2
            val extensions = if (indexV2Url != null) {
                getStoreExtensions(indexV2Url, repoBaseUrl, repoSigningKey)
            } else {
                getLegacyExtensions(repoBaseUrl, repoSigningKey)
            }
            extensions.filterSupportedLibVersion()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Timber.e(e, "Failed to get extensions from $repoBaseUrl")
            emptyList()
        }
    }

    /**
     * Reads the store descriptor at `<repo>/repo.json`, which points at the v2 index and carries
     * the repo's signing key. Returns null for repos that only publish the legacy `index.min.json`.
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
            ?: throw Exception("Store index $indexUrl has no extension list")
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
            .newCall(GET("$repoBaseUrl/index.min.json"))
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

    suspend fun checkForUpdates(context: Context, prefetchedExtensions: List<Extension.Available>? = null): List<Extension.Available> {
        return withIOContext {
            val extensions = prefetchedExtensions ?: findExtensions()

            val extensionManager: ExtensionManager = Injekt.get()
            val installedExtensions = extensionManager.installedExtensionsFlow.value.ifEmpty {
                ExtensionLoader.loadExtensionAsync(context)
                    .filterIsInstance<LoadResult.Success>()
                    .map { it.extension }
            }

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

    companion object {
        private const val JSON_OBJECT_PREFIX: Byte = 0x7B
        private const val GZIP_MAGIC = 0x1F8B
    }
}
