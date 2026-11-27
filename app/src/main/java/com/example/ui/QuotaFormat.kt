package com.example.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.data.api.QuotaState
import kotlinx.coroutines.delay

/** Quota info older than its reset time says nothing about the new window. */
private fun QuotaState.liveRemaining(nowMs: Long): Int? {
    val reset = resetAtMs ?: return null
    return if (nowMs >= reset) null else remaining
}

private fun minutesUntil(resetAtMs: Long?, nowMs: Long): Int =
    (((resetAtMs ?: nowMs) - nowMs + 59_999) / 60_000).toInt().coerceAtLeast(1)

fun quotaLabel(quota: QuotaState, nowMs: Long = System.currentTimeMillis()): String {
    val remaining = quota.liveRemaining(nowMs)
        ?: return "Not checked yet. Tap Check now to see how many requests are left."
    val mins = minutesUntil(quota.resetAtMs, nowMs)
    return if (remaining <= 0) "Hourly limit reached. Resets in $mins min."
    else "$remaining/${quota.limit} Unsplash requests left this hour (resets in $mins min)"
}

fun quotaIsLow(quota: QuotaState, nowMs: Long = System.currentTimeMillis()): Boolean {
    val remaining = quota.liveRemaining(nowMs) ?: return false
    return remaining <= 5
}

/** Milliseconds until the shown reading goes stale (the hour resets); null when there is nothing to expire. */
fun msUntilQuotaExpiry(quota: QuotaState, nowMs: Long = System.currentTimeMillis()): Long? {
    val reset = quota.resetAtMs ?: return null
    return if (nowMs >= reset) null else reset - nowMs + 1
}

/**
 * "Now" for quota text. It ticks once, exactly when the reading expires, so last hour's
 * number can never stay on screen just because nothing else triggered a redraw.
 */
@Composable
fun rememberQuotaNow(quota: QuotaState): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(quota) {
        now = System.currentTimeMillis()
        msUntilQuotaExpiry(quota, now)?.let {
            delay(it)
            now = System.currentTimeMillis()
        }
    }
    return now
}
