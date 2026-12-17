package eu.kanade.tachiyomi.source.model

import java.math.RoundingMode

/** Number of a chapter whose source doesn't know it, so it can be recognized from its name. */
internal const val UNKNOWN_CHAPTER_NUMBER = "nan"

/** Converts between [SChapter.number] and the older [SChapter.chapter_number]. */
internal object ChapterNumber {

    fun toFloat(number: String?): Float {
        if (number.isNullOrEmpty()) return -1f
        val letter = number.last().takeIf { it in 'a'..'z' }
        val value = number.removeSuffix(letter?.toString().orEmpty()).toFloatOrNull()
            ?.takeIf { it.isFinite() }
            ?: return -1f
        val tenths = letter?.let { it - 'a' + 1 }
        return if (tenths != null && tenths < 10 && '.' !in number) value + tenths / 10f else value
    }

    fun fromFloat(number: Float): String {
        // -2 is how older sources mark a chapter that has no number
        val isKnown = number.isFinite() && (number > -1f || number == -2f)
        if (!isKnown) return UNKNOWN_CHAPTER_NUMBER
        return number.toBigDecimal().setScale(3, RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString()
    }
}
