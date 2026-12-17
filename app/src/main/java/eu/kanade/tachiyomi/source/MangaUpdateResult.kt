package eu.kanade.tachiyomi.source

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope

class MangaUpdateResult(val manga: Result<SManga>, val chapters: Result<List<SChapter>>)

/** Runs both fetches of the update side by side, so that one failing doesn't lose the other. */
suspend fun SMangaUpdate.fetchAll(): MangaUpdateResult = supervisorScope {
    val chaptersAsync = async { resultOf { chapters() } }
    MangaUpdateResult(manga = resultOf { manga() }, chapters = chaptersAsync.await())
}

private inline fun <T> resultOf(block: () -> T): Result<T> {
    return try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
}
