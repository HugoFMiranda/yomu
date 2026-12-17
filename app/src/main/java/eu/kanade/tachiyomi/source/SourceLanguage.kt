package eu.kanade.tachiyomi.source

/**
 * The source's language in the form the app filters and groups by: [Source.lang], or for a source that
 * only gives [Source.language], that converted with [legacyLangOf].
 */
val Source.legacyLang: String
    get() = lang.ifEmpty { legacyLangOf(language) }

/** Maps the language tags of tachiyomix 1.7 to the app's own `all` and `other`. */
fun legacyLangOf(language: String): String = when (language) {
    "mul" -> "all"
    "und" -> "other"
    else -> language
}
