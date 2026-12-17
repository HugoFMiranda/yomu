package eu.kanade.tachiyomi.data.backup.models

import eu.kanade.tachiyomi.data.database.models.ACCESS_OPEN
import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.data.database.models.ChapterImpl
import eu.kanade.tachiyomi.data.database.models.ChapterMetadata
import eu.kanade.tachiyomi.data.database.models.applyMetadata
import eu.kanade.tachiyomi.data.database.models.toMetadata
import eu.kanade.tachiyomi.source.model.UNKNOWN_CHAPTER_NUMBER
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
data class BackupChapter(
    // in 1.x some of these values have different names
    // url is called key in 1.x
    @ProtoNumber(1) var url: String,
    @ProtoNumber(2) var name: String,
    @ProtoNumber(3) var scanlator: String? = null,
    @ProtoNumber(4) var read: Boolean = false,
    @ProtoNumber(5) var bookmark: Boolean = false,
    // lastPageRead is called progress in 1.x
    @ProtoNumber(6) var lastPageRead: Int = 0,
    @ProtoNumber(7) var dateFetch: Long = 0,
    @ProtoNumber(8) var dateUpload: Long = 0,
    // chapterNumber is called number is 1.x
    @ProtoNumber(9) var chapterNumber: Float = 0F,
    @ProtoNumber(10) var sourceOrder: Int = 0,
    // What sources can tell since tachiyomix 1.7, in the fields Mihon's backups use
    @ProtoNumber(13) var memo: ByteArray = EMPTY_JSON_BYTES,
    @ProtoNumber(14) var volume: String? = null,
    @ProtoNumber(15) var number: String? = null,
    @ProtoNumber(16) var scanlators: List<String> = emptyList(),
    @ProtoNumber(17) var language: String? = null,
    @ProtoNumber(18) var contentAccess: Int = ACCESS_OPEN,
    @ProtoNumber(19) var note: String? = null,
    @ProtoNumber(20) var unlockAt: Long? = null,
    @ProtoNumber(21) var thumbnailUrl: String? = null,
    @ProtoNumber(22) var thumbnailAspectRatio: Double = 1.0,
    @ProtoNumber(23) var views: Long? = null,
    @ProtoNumber(24) var likes: Long? = null,
    @ProtoNumber(25) var hasMusic: Boolean = false,

    // J2K specific values
    @ProtoNumber(800) var pagesLeft: Int = 0,
) {
    fun toChapterImpl(): ChapterImpl {
        return ChapterImpl().apply {
            url = this@BackupChapter.url
            name = this@BackupChapter.name
            chapter_number = this@BackupChapter.chapterNumber
            scanlator = this@BackupChapter.scanlator
            read = this@BackupChapter.read
            bookmark = this@BackupChapter.bookmark
            last_page_read = this@BackupChapter.lastPageRead
            date_fetch = this@BackupChapter.dateFetch
            date_upload = this@BackupChapter.dateUpload
            source_order = this@BackupChapter.sourceOrder
            pages_left = this@BackupChapter.pagesLeft
            memo = this@BackupChapter.memo.toJsonObject()
            applyMetadata(getMetadata())
        }
    }

    private fun getMetadata() = ChapterMetadata(
        volume = volume ?: UNKNOWN_CHAPTER_NUMBER,
        number = number,
        // A lone one is in scanlator already
        scanlators = scanlators.takeIf { it.size > 1 }.orEmpty(),
        language = language,
        contentAccess = contentAccess,
        unlockAt = unlockAt,
        note = note,
        thumbnailUrl = thumbnailUrl,
        thumbnailAspectRatio = thumbnailAspectRatio,
        views = views,
        likes = likes,
        hasMusic = hasMusic,
    )

    companion object {
        fun copyFrom(chapter: Chapter): BackupChapter {
            val metadata = chapter.toMetadata()
            return BackupChapter(
                url = chapter.url,
                name = chapter.name,
                chapterNumber = chapter.chapter_number,
                scanlator = chapter.scanlator,
                read = chapter.read,
                bookmark = chapter.bookmark,
                lastPageRead = chapter.last_page_read,
                dateFetch = chapter.date_fetch,
                dateUpload = chapter.date_upload,
                sourceOrder = chapter.source_order,
                pagesLeft = chapter.pages_left,
                memo = chapter.memo.toByteArray(),
                volume = metadata.volume.takeIf { it != UNKNOWN_CHAPTER_NUMBER },
                number = chapter.number.takeIf { it != UNKNOWN_CHAPTER_NUMBER },
                scanlators = metadata.scanlators,
                language = metadata.language,
                contentAccess = metadata.contentAccess,
                unlockAt = metadata.unlockAt,
                note = metadata.note,
                thumbnailUrl = metadata.thumbnailUrl,
                thumbnailAspectRatio = metadata.thumbnailAspectRatio,
                views = metadata.views,
                likes = metadata.likes,
                hasMusic = metadata.hasMusic,
            )
        }
    }
}
