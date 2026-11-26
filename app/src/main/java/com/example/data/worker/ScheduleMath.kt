package com.example.data.worker

import com.example.data.db.Settings
import java.util.Calendar

/** After a failed rotation, wait at least this long before trying again. */
const val FAILURE_RETRY_SECONDS = 30 * 60L

data class ScheduleDecision(
    val delaySeconds: Long,
    val runImmediately: Boolean,
    val reason: String = ""
)

/**
 * When should the next rotation run? Pure so it can be tested.
 *
 * After a FAILED attempt `lastUpdateTime` has not moved, so the plain rules would say
 * "interval elapsed, run now" and the worker would loop every few seconds, burning the
 * 50/hour Unsplash quota. [afterFailure] therefore never returns an immediate run: it waits
 * [FAILURE_RETRY_SECONDS] or the quota cooldown ([cooldownSeconds]), whichever is longer
 * (capped at the interval in interval mode).
 */
fun computeSchedule(
    settings: Settings,
    nowMs: Long,
    afterFailure: Boolean = false,
    cooldownSeconds: Int = 0
): ScheduleDecision {
    val failureWait = maxOf(FAILURE_RETRY_SECONDS, cooldownSeconds.toLong())

    if (settings.preferredScheduleHour in 0..23) {
        val now = Calendar.getInstance().apply { timeInMillis = nowMs }
        val target = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, settings.preferredScheduleHour)
            set(Calendar.MINUTE, settings.preferredScheduleMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        // Target in the past, or less than a minute away.
        if (target.before(now) || target.timeInMillis - now.timeInMillis < 60_000) {
            if (settings.lastUpdateTime < target.timeInMillis) {
                val reason = "Missed today's preferred update at " +
                    "${settings.preferredScheduleHour}:${String.format("%02d", settings.preferredScheduleMinute)}"
                return if (afterFailure) ScheduleDecision(failureWait, false, "Retry after failed attempt")
                else ScheduleDecision(0L, true, reason)
            }
            target.add(Calendar.DAY_OF_YEAR, 1)
        }
        val diffSeconds = ((target.timeInMillis - nowMs) / 1000).coerceAtLeast(0L)
        return ScheduleDecision(diffSeconds, false)
    }

    // A zero/negative interval would mean "run constantly"; treat it as one hour.
    val intervalSeconds = settings.intervalHours.coerceAtLeast(1).toLong() * 3600L
    val elapsedMs = nowMs - settings.lastUpdateTime
    val due = elapsedMs >= intervalSeconds * 1000L
    val remainingSeconds = ((intervalSeconds * 1000L - elapsedMs) / 1000).coerceAtLeast(0L)

    if (afterFailure && (due || remainingSeconds == 0L || settings.lastUpdateTime <= 0)) {
        return ScheduleDecision(minOf(failureWait, intervalSeconds), false, "Retry after failed attempt")
    }
    if (due && settings.lastUpdateTime > 0) {
        return ScheduleDecision(0L, true, "Interval of ${settings.intervalHours}h elapsed")
    }
    return ScheduleDecision(remainingSeconds, remainingSeconds == 0L)
}
