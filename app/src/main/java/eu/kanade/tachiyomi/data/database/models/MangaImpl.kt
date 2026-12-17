package eu.kanade.tachiyomi.data.database.models

import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.library.CustomMangaManager
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import kotlinx.serialization.json.JsonObject
import uy.kohesive.injekt.injectLazy

open class MangaImpl : Manga {

    override var id: Long? = null

    override var source: Long = -1

    override lateinit var url: String

    private val customMangaManager: CustomMangaManager by injectLazy()

    override var title: String
        get() = if (favorite) {
            val customTitle = customMangaManager.getManga(this)?.title
            if (customTitle.isNullOrBlank()) ogTitle else customTitle
        } else {
            ogTitle
        }
        set(value) {
            ogTitle = value
        }

    override var author: String?
        get() = if (favorite) customMangaManager.getManga(this)?.author ?: ogAuthor else ogAuthor
        set(value) { ogAuthor = value }

    override var artist: String?
        get() = if (favorite) customMangaManager.getManga(this)?.artist ?: ogArtist else ogArtist
        set(value) { ogArtist = value }

    override var description: String?
        get() = if (favorite) customMangaManager.getManga(this)?.description ?: ogDesc else ogDesc
        set(value) { ogDesc = value }

    override var altTitles: List<String> = emptyList()

    override var genres: List<String>
        get() = genre?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct().orEmpty()
        set(value) {
            genre = value.joinToString().ifEmpty { null }
        }

    override var genre: String?
        get() = if (favorite) customMangaManager.getManga(this)?.genre ?: ogGenre else ogGenre
        set(value) { ogGenre = value }

    override var status: Int
        get() = if (favorite) {
            customMangaManager.getManga(this)?.status.takeIf { it != -1 }
                ?: ogStatus
        } else {
            ogStatus
        }
        set(value) { ogStatus = value }

    override var thumbnail_url: String? = null

    override var banner: String? = null

    override var language: String? = null

    override var originalLanguage: String? = null

    override var contentRating: SManga.ContentRating? = null

    @Transient
    override var rating: SManga.Rating? = null

    @Transient
    override var externalLinks: List<SManga.ExternalLink> = emptyList()

    @Transient
    override var extraInfo: List<SManga.ExtraInfo> = emptyList()

    override var trackers: Map<SManga.Tracker, String> = emptyMap()

    @Transient
    override var stats: SManga.Stats = SManga.Stats()

    override var readingMode: SManga.ReadingMode? = null

    override var favorite: Boolean = false

    override var last_update: Long = 0

    override var initialized: Boolean = false

    @Transient
    override var memo: JsonObject = JsonObject(emptyMap())

    override var viewer_flags: Int = -1

    override var chapter_flags: Int = 0

    override var hide_title: Boolean = false

    override var date_added: Long = 0

    override var update_strategy: UpdateStrategy = UpdateStrategy.ALWAYS_UPDATE

    override var filtered_scanlators: String? = null

    override var notes: String? = null

    // Empty rather than unset, since a source may leave the title out
    var ogTitle: String = ""
        private set
    var ogAuthor: String? = null
        private set
    var ogArtist: String? = null
        private set
    var ogDesc: String? = null
        private set
    var ogGenre: String? = null
        private set
    var ogStatus: Int = 0
        private set

    override fun copyFrom(other: SManga) {
        if (other is MangaImpl && other.ogTitle.isNotBlank() && other.ogTitle != ogTitle) {
            val oldTitle = ogTitle
            title = other.ogTitle
            if (oldTitle.isNotBlank()) {
                val db: DownloadManager by injectLazy()
                val provider = DownloadProvider(db.context)
                provider.renameMangaFolder(oldTitle, ogTitle, source)
            }
        }
        super.copyFrom(other)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || javaClass != other.javaClass) return false

        val manga = other as Manga

        return url == manga.url && source == manga.source
    }

    override fun hashCode(): Int {
        return if (::url.isInitialized) {
            url.hashCode()
        } else {
            (id ?: 0L).hashCode()
        }
    }
}
