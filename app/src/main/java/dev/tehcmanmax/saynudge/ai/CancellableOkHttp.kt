package dev.tehcmanmax.saynudge.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal suspend inline fun <T> OkHttpClient.executeCancellable(
    request: Request,
    block: (Response) -> T
): T {
    currentCoroutineContext().ensureActive()
    val call = newCall(request)
    val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
        if (cause is CancellationException) {
            call.cancel()
        }
    }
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
        cancelHandle?.dispose()
    }
}
