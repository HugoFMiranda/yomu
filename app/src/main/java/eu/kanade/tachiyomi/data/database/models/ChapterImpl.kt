package eu.kanade.tachiyomi.data.database.models

import eu.kanade.tachiyomi.source.model.ChapterNumber
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.UNKNOWN_CHAPTER_NUMBER
import eu.kanade.tachiyomi.util.chapter.ChapterUtil
import kotlinx.serialization.json.JsonObject

class ChapterImpl : Chapter {

    override var id: Long? = null

    override var manga_id: Long? = null

    override lateinit var url: String

    override lateinit var name: String

    override var scanlator: String? = null
        set(value) {
            field = value
            scanlatorList = null
        }

    // Only set with several scanlators, a lone one stays in scanlator as the source wrote it
    private var scanlatorList: List<String>? = null

    override var scanlators: List<String>
        get() = scanlatorList ?: listOfNotNull(scanlator?.trim()?.ifEmpty { null })
        set(value) {
            val names = value.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            // Joined the way the scanlator filter and the library's unread count split it
            scanlator = names.joinToString(ChapterUtil.scanlatorSeparator).ifEmpty { null }
            scanlatorList = names.takeIf { it.size > 1 }
        }

    @Transient
    override var memo: JsonObject = JsonObject(emptyMap())

    override var read: Boolean = false

    override var bookmark: Boolean = false

    override var last_page_read: Int = 0

    override var pages_left: Int = 0

    override var date_fetch: Long = 0

    override var date_upload: Long = 0

    override var chapter_number: Float = 0f
        set(value) {
            field = value
            hasNumberText = false
            numberText = null
        }

    // Only used for a number chapter_number can't express, like "12a" or null
    private var hasNumberText = false
    private var numberText: String? = null

    override var number: String?
        get() = if (hasNumberText) numberText else ChapterNumber.fromFloat(chapter_number)
        set(value) {
            if (value == number) return
            chapter_number = ChapterNumber.toFloat(value)
            if (value != ChapterNumber.fromFloat(chapter_number)) {
                hasNumberText = true
                numberText = value
            }
        }

    override var volume: String? = UNKNOWN_CHAPTER_NUMBER

    override var source_order: Int = 0

    override var language: String? = null

    @Transient
    override var contentAccess: SChapter.ContentAccess = SChapter.ContentAccess.Open

    override var note: String? = null

    @Transient
    override var stats: SChapter.Stats = SChapter.Stats()

    override var hasMusic: Boolean = false

    @Transient
    override var thumbnail: SChapter.Thumbnail? = null

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || javaClass != other.javaClass) return false

        val chapter = other as Chapter
        return url == chapter.url
    }

    override fun hashCode(): Int {
        return url.hashCode()
    }
}
