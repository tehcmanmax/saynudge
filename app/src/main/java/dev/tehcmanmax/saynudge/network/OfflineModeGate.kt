package dev.tehcmanmax.saynudge.network

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Thrown whenever an outbound network call is attempted while Offline Mode is enabled.
 */
class OfflineModeBlockedException(
    message: String = "Offline Mode is enabled in Saynudge. Outbound network requests are strictly blocked."
) : IOException(message)

/**
 * Process-wide synchronous privacy gate mirrored from DataStore.
 * Checked at the lowest HTTP layer by [OfflineGuardInterceptor] before any socket or DNS call occurs.
 */
class OfflineModeGate(initialOffline: Boolean = false) {
    private val offline = AtomicBoolean(initialOffline)
    private val blockedRequests = AtomicInteger(0)

    fun isOffline(): Boolean = offline.get()

    fun setOffline(enabled: Boolean) {
        offline.set(enabled)
    }

    fun recordBlockedAttempt(): Int = blockedRequests.incrementAndGet()

    fun blockedCount(): Int = blockedRequests.get()

    fun resetBlockedCount() {
        blockedRequests.set(0)
    }
}

/**
 * OkHttp interceptor installed on every HTTP client in Saynudge.
 * Guarantees zero bytes leave the device when the user turns on in-app Offline Mode.
 */
class OfflineGuardInterceptor(
    private val gate: OfflineModeGate
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (gate.isOffline()) {
            gate.recordBlockedAttempt()
            throw OfflineModeBlockedException()
        }
        return chain.proceed(chain.request())
    }
}
