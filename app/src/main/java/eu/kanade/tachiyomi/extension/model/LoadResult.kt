package eu.kanade.tachiyomi.extension.model

sealed interface LoadResult {

    data class Success(val extension: Extension.Installed) : LoadResult
    data class Untrusted(val extension: Extension.Untrusted) : LoadResult
    data class Failed(val extension: Extension.NotLoaded) : LoadResult

    /** Not an extension, not installed, or hidden along with the other NSFW sources. */
    data object Ignored : LoadResult
}
