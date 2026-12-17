package eu.kanade.tachiyomi.data.database.models

import eu.kanade.tachiyomi.source.model.ChapterNumber
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.UNKNOWN_CHAPTER_NUMBER
import kotlinx.serialization.Serializable
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * What a source can tell about a chapter since tachiyomix 1.7. Nothing queries it, so it's stored as
 * JSON in a single column.
 */
@Serializable
data class ChapterMetadata(
    val volume: String? = UNKNOWN_CHAPTER_NUMBER,
    /** Set when the number can't be expressed by the chapter_number column, like "12a" */
    val number: String? = null,
    /** Whether the source said the chapter has no number, so none should be recognized from its name */
    val isUnnumbered: Boolean = false,
    /** Set when there are several, which the scanlator column joins */
    val scanlators: List<String> = emptyList(),
    val language: String? = null,
    val contentAccess: Int = ACCESS_OPEN,
    val unlockAt: Long? = null,
    val note: String? = null,
    val thumbnailUrl: String? = null,
    val thumbnailAspectRatio: Double = 1.0,
    val views: Long? = null,
    val likes: Long? = null,
    val hasMusic: Boolean = false,
) {
    fun encode(): String? = MetadataJson.encode(serializer(), this, DEFAULT)

    companion object {
        private val DEFAULT = ChapterMetadata()

        fun decode(value: String?): ChapterMetadata = MetadataJson.decode(serializer(), value, DEFAULT)
    }
}

const val ACCESS_OPEN = 0
const val ACCESS_UNLOCKED = 1
const val ACCESS_LOCKED = 2
const val ACCESS_SCHEDULED = 3

private const val MIN_THUMBNAIL_RATIO = 0.5
private const val MAX_THUMBNAIL_RATIO = 2.0

@OptIn(ExperimentalTime::class)
fun SChapter.toMetadata(): ChapterMetadata {
    val number = number
    val access = contentAccess
    return ChapterMetadata(
        volume = volume,
        number = number?.takeIf { it != ChapterNumber.fromFloat(chapter_number) },
        isUnnumbered = number == null,
        scanlators = scanlators.takeIf { it.size > 1 }.orEmpty(),
        language = language?.ifEmpty { null }?.lowercase(),
        contentAccess = when (access) {
            SChapter.ContentAccess.Open -> ACCESS_OPEN
            SChapter.ContentAccess.Unlocked -> ACCESS_UNLOCKED
            SChapter.ContentAccess.Locked -> ACCESS_LOCKED
            is SChapter.ContentAccess.Scheduled -> ACCESS_SCHEDULED
        },
        unlockAt = (access as? SChapter.ContentAccess.Scheduled)?.unlockAt?.toEpochMilliseconds(),
        note = note?.ifBlank { null },
        thumbnailUrl = thumbnail?.url?.ifBlank { null },
        thumbnailAspectRatio = thumbnail?.aspectRatio
            ?.takeIf { it.isFinite() }
            ?.coerceIn(MIN_THUMBNAIL_RATIO, MAX_THUMBNAIL_RATIO)
            ?: 1.0,
        views = stats.views?.takeIf { it >= 0 },
        likes = stats.likes?.takeIf { it >= 0 },
        hasMusic = hasMusic,
    )
}

/** Applies [metadata] on top of the chapter's own columns, so those have to be set first. */
@OptIn(ExperimentalTime::class)
fun SChapter.applyMetadata(metadata: ChapterMetadata) {
    volume = metadata.volume
    if (metadata.isUnnumbered) {
        number = null
    } else if (metadata.number != null) {
        number = metadata.number
    }
    if (metadata.scanlators.isNotEmpty()) scanlators = metadata.scanlators
    language = metadata.language
    contentAccess = when (metadata.contentAccess) {
        ACCESS_OPEN -> SChapter.ContentAccess.Open
        ACCESS_UNLOCKED -> SChapter.ContentAccess.Unlocked
        ACCESS_SCHEDULED -> metadata.unlockAt
            ?.let { SChapter.ContentAccess.Scheduled(Instant.fromEpochMilliseconds(it)) }
            ?: SChapter.ContentAccess.Locked
        // Never show a chapter as open when its access can't be read back
        else -> SChapter.ContentAccess.Locked
    }
    note = metadata.note
    thumbnail = metadata.thumbnailUrl?.let { SChapter.Thumbnail(it, metadata.thumbnailAspectRatio) }
    stats = SChapter.Stats(metadata.views, metadata.likes)
    hasMusic = metadata.hasMusic
}
