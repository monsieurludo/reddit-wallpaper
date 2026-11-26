package com.example.ui

import com.example.data.api.QuotaState

/** Quota info older than its reset time says nothing about the new window. */
private fun QuotaState.liveRemaining(nowMs: Long): Int? {
    val reset = resetAtMs ?: return null
    return if (nowMs >= reset) null else remaining
}

private fun minutesUntil(resetAtMs: Long?, nowMs: Long): Int =
    (((resetAtMs ?: nowMs) - nowMs + 59_999) / 60_000).toInt().coerceAtLeast(1)

fun quotaLabel(quota: QuotaState, nowMs: Long = System.currentTimeMillis()): String {
    val remaining = quota.liveRemaining(nowMs)
        ?: return "Unsplash requests this hour: unknown until the first request"
    val mins = minutesUntil(quota.resetAtMs, nowMs)
    return if (remaining <= 0) "Hourly limit reached. Resets in $mins min."
    else "$remaining/${quota.limit} Unsplash requests left this hour (resets in $mins min)"
}

fun quotaIsLow(quota: QuotaState, nowMs: Long = System.currentTimeMillis()): Boolean {
    val remaining = quota.liveRemaining(nowMs) ?: return false
    return remaining <= 5
}
