package com.example.data.repository

import com.example.data.api.QuotaState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Unsplash throttled us (HTTP 403/429): the hourly demo quota is used up. */
class UnsplashRateLimitedException(
    message: String,
    val retryAfterSeconds: Int
) : Exception(message)

/** No access key was compiled into the app. */
class UnsplashKeyMissingException : Exception(
    "Unsplash key not configured. Add UNSPLASH_ACCESS_KEY to local.properties and rebuild."
)

/**
 * Process-wide view of Unsplash's hourly quota. The limit is per API key, so every caller
 * (browsing, rotation, worker) shares one bucket. The window resets on the hour boundary.
 */
object UnsplashRateLimiter {
    const val HOURLY_LIMIT = 50
    private const val HOUR_MS = 3_600_000L

    /** Overridable in tests. */
    @Volatile
    var clock: () -> Long = System::currentTimeMillis

    @Volatile
    private var cooldownUntilMs: Long = 0L

    private val _quota = MutableStateFlow(QuotaState(remaining = null, limit = HOURLY_LIMIT, resetAtMs = null))
    val quota: StateFlow<QuotaState> = _quota.asStateFlow()

    private fun nextHourBoundary(): Long = ((clock() / HOUR_MS) + 1) * HOUR_MS

    /** Called on 403/429: nothing left until the window resets. */
    fun noteRateLimited() {
        val reset = nextHourBoundary()
        cooldownUntilMs = reset
        _quota.value = QuotaState(remaining = 0, limit = HOURLY_LIMIT, resetAtMs = reset)
    }

    /** Called with the X-Ratelimit-Remaining header of every response. */
    fun noteRemaining(remaining: Int?) {
        if (remaining == null) return
        val reset = nextHourBoundary()
        if (remaining <= 0) cooldownUntilMs = reset
        _quota.value = QuotaState(remaining = remaining.coerceAtLeast(0), limit = HOURLY_LIMIT, resetAtMs = reset)
    }

    /** Once the window has reset, our knowledge is stale: back to unknown. */
    fun expireIfNeeded() {
        val reset = _quota.value.resetAtMs ?: return
        if (clock() >= reset) {
            _quota.value = QuotaState(remaining = null, limit = HOURLY_LIMIT, resetAtMs = null)
        }
    }

    /** Seconds until requests are allowed again; 0 if we're clear to request. */
    fun secondsRemaining(): Int {
        expireIfNeeded()
        val remainingMs = cooldownUntilMs - clock()
        return if (remainingMs <= 0) 0 else ((remainingMs + 999) / 1000).toInt()
    }

    fun reset() {
        cooldownUntilMs = 0L
        _quota.value = QuotaState(remaining = null, limit = HOURLY_LIMIT, resetAtMs = null)
    }
}
