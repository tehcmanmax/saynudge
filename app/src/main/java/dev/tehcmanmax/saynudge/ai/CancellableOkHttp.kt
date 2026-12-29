package dev.tehcmanmax.saynudge.ai

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Runs [action] the moment the calling coroutine is cancelled, while the caller is still
 * blocked in a non-suspending call.
 *
 * `Job.invokeOnCompletion` is not enough here: its handler runs only once the job has
 * completed, and a job stuck in `Call.execute()` or a socket read cannot complete until that
 * blocking call returns. This starts a child coroutine on [Dispatchers.Unconfined], so its
 * `finally` block runs on the cancelling thread at cancellation time. Dispose the returned
 * handle once the blocking work ends; disposing never runs [action].
 */
internal suspend fun invokeOnCancellation(action: () -> Unit): DisposableHandle {
    val context = currentCoroutineContext()
    if (context[Job] == null) return DisposableHandle { }
    val disposed = AtomicBoolean(false)
    val watcher = CoroutineScope(context).launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            if (!disposed.get()) action()
        }
    }
    return DisposableHandle {
        disposed.set(true)
        watcher.cancel()
    }
}

/**
 * Executes [call] and passes the response to [block], cancelling the call as soon as the
 * calling coroutine is cancelled. Cancellation interrupts both the wait for headers and any
 * body read inside [block]. An I/O error caused by that cancel surfaces as
 * [CancellationException], so callers never mistake it for a network failure.
 */
internal suspend inline fun <T> Call.executeCancellable(block: (Response) -> T): T {
    currentCoroutineContext().ensureActive()
    val call = this
    val cancelHandle = invokeOnCancellation { call.cancel() }
    return try {
        call.execute().use(block)
    } catch (ce: CancellationException) {
        throw ce
    } catch (error: Throwable) {
        if (!currentCoroutineContext().isActive) {
            currentCoroutineContext().ensureActive()
        }
        throw error
    } finally {
        cancelHandle.dispose()
    }
}

internal suspend inline fun <T> OkHttpClient.executeCancellable(
    request: Request,
    block: (Response) -> T
): T = newCall(request).executeCancellable(block)
