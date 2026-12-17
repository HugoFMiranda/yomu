package eu.kanade.tachiyomi.source.model

import kotlinx.serialization.json.JsonObject

class SChapterImpl : SChapter {

    override lateinit var url: String

    override lateinit var name: String

    override var volume: String? = UNKNOWN_CHAPTER_NUMBER

    // Backed by number, so an extension that edits only chapter_number on a chapter the app passed in still updates it
    override var chapter_number: Float
        get() = ChapterNumber.toFloat(number)
        set(value) {
            number = ChapterNumber.fromFloat(value)
        }

    override var number: String? = UNKNOWN_CHAPTER_NUMBER

    // Backed by scanlators, so an extension that edits only scanlator on a chapter the app passed in still updates them
    override var scanlator: String?
        get() = scanlators.joinToString().ifEmpty { null }
        set(value) {
            scanlators = listOfNotNull(value?.trim()?.ifEmpty { null })
        }

    override var scanlators: List<String> = emptyList()

    override var date_upload: Long = 0

    override var language: String? = null

    @Transient
    override var contentAccess: SChapter.ContentAccess = SChapter.ContentAccess.Open

    override var note: String? = null

    @Transient
    override var stats: SChapter.Stats = SChapter.Stats()

    override var hasMusic: Boolean = false

    @Transient
    override var memo: JsonObject = JsonObject(emptyMap())

    @Transient
    override var thumbnail: SChapter.Thumbnail? = null
}
