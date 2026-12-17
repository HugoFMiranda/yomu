package eu.kanade.tachiyomi.extension.api

/**
 * Index file names a repo can be added by. Legacy repos are saved as their base url, v2 stores as
 * the full url of their index.
 */
const val LEGACY_INDEX_SUFFIX = "/index.min.json"
const val STORE_INDEX_SUFFIX = "/index.pb"

/** The folder holding the repo's index, whichever form the repo was saved or entered in. */
fun String.toRepoBaseUrl(): String = removeSuffix(LEGACY_INDEX_SUFFIX).removeSuffix(STORE_INDEX_SUFFIX)

/** The index url shown to the user for a saved repo. */
fun String.toRepoIndexUrl(): String = if (endsWith(STORE_INDEX_SUFFIX)) this else "$this$LEGACY_INDEX_SUFFIX"

/** The v2 index url of a repo, whichever form the repo was saved or entered in. */
fun String.toStoreIndexUrl(): String = toRepoBaseUrl() + STORE_INDEX_SUFFIX
