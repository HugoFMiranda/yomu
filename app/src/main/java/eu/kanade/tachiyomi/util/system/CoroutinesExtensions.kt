package eu.kanade.tachiyomi.util.system

import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

// Shorter on the main thread, where Android offers to close the app after 5 seconds without a response
private const val MAIN_THREAD_WAIT_MS = 10_000L
private const val BACKGROUND_THREAD_WAIT_MS = 60_000L

fun launchUI(block: suspend CoroutineScope.() -> Unit): Job =
    GlobalScope.launch(Dispatchers.Main, CoroutineStart.DEFAULT, block)

fun launchIO(block: suspend CoroutineScope.() -> Unit): Job =
    GlobalScope.launch(Dispatchers.IO, CoroutineStart.DEFAULT, block)

fun launchNow(block: suspend CoroutineScope.() -> Unit): Job =
    GlobalScope.launch(Dispatchers.Main, CoroutineStart.UNDISPATCHED, block)

/**
 * Blocks until this completes, for callers that can't suspend. Gives up eventually instead of
 * freezing the app for good, in case whatever completes it is itself waiting for this thread.
 */
fun CompletableDeferred<Unit>.awaitBlocking() {
    if (isCompleted) return
    val isMainThread = Looper.myLooper() == Looper.getMainLooper()
    val timeout = if (isMainThread) MAIN_THREAD_WAIT_MS else BACKGROUND_THREAD_WAIT_MS
    runBlocking { withTimeoutOrNull(timeout) { await() } } ?: Timber.e("Gave up waiting after $timeout ms")
}

fun CoroutineScope.launchIO(block: suspend CoroutineScope.() -> Unit): Job =
    launch(Dispatchers.IO, block = block)

fun CoroutineScope.launchUI(block: suspend CoroutineScope.() -> Unit): Job =
    launch(Dispatchers.Main, block = block)

fun CoroutineScope.launchNonCancellable(block: suspend CoroutineScope.() -> Unit): Job =
    launchIO { withContext(NonCancellable, block) }

suspend fun <T> withUIContext(block: suspend CoroutineScope.() -> T) = withContext(Dispatchers.Main, block)

suspend fun <T> withIOContext(block: suspend CoroutineScope.() -> T) = withContext(Dispatchers.IO, block)

suspend fun <T> withDefContext(block: suspend CoroutineScope.() -> T) = withContext(Dispatchers.Default, block)
