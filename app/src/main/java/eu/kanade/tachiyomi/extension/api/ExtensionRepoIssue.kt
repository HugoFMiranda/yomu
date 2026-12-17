package eu.kanade.tachiyomi.extension.api

import eu.kanade.tachiyomi.network.HttpException

/** A problem with a saved repo that only the user can fix, by changing its url. */
enum class ExtensionRepoIssue {
    /** Saved by its legacy index, but it has a v2 one now, which was just loaded successfully. */
    OUTDATED,

    /** There's no index at the saved url, or it's in a format we can't read. */
    UNAVAILABLE,
}

private val missingHttpCodes = setOf(404, 410)

/** Whether the index is missing or unreadable, rather than the connection or server failing. */
internal fun Throwable.isUnusableIndex(): Boolean = when (this) {
    is HttpException -> code in missingHttpCodes
    // Includes SerializationException
    is IllegalArgumentException -> true
    else -> false
}
