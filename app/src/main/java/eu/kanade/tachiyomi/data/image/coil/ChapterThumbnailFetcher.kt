package eu.kanade.tachiyomi.data.image.coil

import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.disk.DiskCache
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.SourceManager
import eu.kanade.tachiyomi.source.online.HttpSource
import okhttp3.Call
import okhttp3.Response
import uy.kohesive.injekt.injectLazy

data class ChapterThumbnailImage(val sourceId: Long, val url: String)

class ChapterThumbnailKeyer : Keyer<ChapterThumbnailImage> {
    override fun key(data: ChapterThumbnailImage, options: Options): String = "${data.sourceId};${data.url}"
}

/** Loads a chapter's thumbnail the way its source does, which may need its own headers or cookies. */
class ChapterThumbnailFetcher(
    private val data: ChapterThumbnailImage,
    private val options: Options,
    private val sourceLazy: Lazy<HttpSource?>,
    private val callFactoryLazy: Lazy<Call.Factory>,
    private val diskCacheLazy: Lazy<DiskCache>,
) : Fetcher {

    private val diskCacheKey = ChapterThumbnailKeyer().key(data, options)

    override suspend fun fetch(): FetchResult {
        if (options.diskCachePolicy.readEnabled) {
            diskCacheLazy.value[diskCacheKey]?.let { return it.toResult(DataSource.DISK) }
        }
        check(options.networkCachePolicy.readEnabled) { "Thumbnail isn't cached" }

        val source = sourceLazy.value
        val client = source?.client ?: callFactoryLazy.value
        val response = client.newCall(GET(data.url, source?.headers ?: options.headers)).awaitSuccess()
        return writeToDiskCache(response)?.toResult(DataSource.NETWORK)
            ?: SourceResult(
                source = ImageSource(source = response.body.source(), context = options.context),
                mimeType = null,
                dataSource = DataSource.NETWORK,
            )
    }

    /** Returns null without reading the response when it can't be cached. */
    private fun writeToDiskCache(response: Response): DiskCache.Snapshot? {
        if (!options.diskCachePolicy.writeEnabled) return null
        val diskCache = diskCacheLazy.value
        val editor = diskCache.edit(diskCacheKey) ?: return null
        try {
            response.body.use { body ->
                diskCache.fileSystem.write(editor.data) { writeAll(body.source()) }
            }
        } catch (e: Exception) {
            editor.abort()
            throw e
        }
        return checkNotNull(editor.commitAndGet()) { "Failed to cache thumbnail" }
    }

    private fun DiskCache.Snapshot.toResult(dataSource: DataSource) = SourceResult(
        source = ImageSource(file = data, diskCacheKey = diskCacheKey, closeable = this),
        mimeType = null,
        dataSource = dataSource,
    )

    class Factory(
        private val callFactoryLazy: Lazy<Call.Factory>,
        private val diskCacheLazy: Lazy<DiskCache>,
    ) : Fetcher.Factory<ChapterThumbnailImage> {

        private val sourceManager: SourceManager by injectLazy()

        override fun create(data: ChapterThumbnailImage, options: Options, imageLoader: ImageLoader): Fetcher {
            val source = lazy { sourceManager.get(data.sourceId) as? HttpSource }
            return ChapterThumbnailFetcher(data, options, source, callFactoryLazy, diskCacheLazy)
        }
    }
}
