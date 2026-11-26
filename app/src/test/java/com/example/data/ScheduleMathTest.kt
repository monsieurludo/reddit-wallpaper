package com.example.data

import com.example.data.db.Settings
import com.example.data.worker.FAILURE_RETRY_SECONDS
import com.example.data.worker.computeSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class ScheduleMathTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L

    private fun interval(hours: Int, lastUpdate: Long) =
        Settings(isRotationEnabled = true, intervalHours = hours, lastUpdateTime = lastUpdate, preferredScheduleHour = -1)

    @Test fun `interval elapsed after a success runs immediately`() {
        val d = computeSchedule(interval(4, now - 5 * hour), now)
        assertEquals(0L, d.delaySeconds)
        assertTrue(d.runImmediately)
    }

    @Test fun `interval not yet elapsed waits the remainder`() {
        val d = computeSchedule(interval(4, now - 1 * hour), now)
        assertEquals(3 * 3600L, d.delaySeconds)
        assertFalse(d.runImmediately)
    }

    @Test fun `after a failure the next run is never immediate even though the interval elapsed`() {
        val d = computeSchedule(interval(4, now - 5 * hour), now, afterFailure = true)
        assertEquals(FAILURE_RETRY_SECONDS, d.delaySeconds)
        assertFalse(d.runImmediately)
    }

    @Test fun `after a failure with no previous update the next run is still delayed`() {
        val d = computeSchedule(interval(4, 0L), now, afterFailure = true)
        assertEquals(FAILURE_RETRY_SECONDS, d.delaySeconds)
    }

    @Test fun `after a failure the delay waits out the quota cooldown`() {
        val d = computeSchedule(interval(4, now - 5 * hour), now, afterFailure = true, cooldownSeconds = 3000)
        assertEquals(3000L, d.delaySeconds)
    }

    @Test fun `failure retry is capped at the interval`() {
        val d = computeSchedule(interval(1, now - 2 * hour), now, afterFailure = true, cooldownSeconds = 99_999)
        assertEquals(3600L, d.delaySeconds)
    }

    @Test fun `zero interval is treated as one hour so rotation cannot run constantly`() {
        val ok = computeSchedule(interval(0, now - 30 * 60_000L), now)
        assertEquals(1800L, ok.delaySeconds)
        assertFalse(ok.runImmediately)
    }

    private fun at(hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        set(Calendar.YEAR, 2027); set(Calendar.MONTH, Calendar.MARCH); set(Calendar.DAY_OF_MONTH, 10)
        set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun preferred(h: Int, m: Int, lastUpdate: Long) = Settings(
        isRotationEnabled = true, intervalHours = 24, lastUpdateTime = lastUpdate,
        preferredScheduleHour = h, preferredScheduleMinute = m
    )

    @Test fun `preferred time later today waits until then`() {
        val d = computeSchedule(preferred(18, 0, at(8, 0)), at(12, 0))
        assertEquals(6 * 3600L, d.delaySeconds)
    }

    @Test fun `missed preferred time runs immediately after a success but waits after a failure`() {
        val settings = preferred(8, 0, at(0, 30) - 24 * hour)
        val ok = computeSchedule(settings, at(12, 0))
        assertTrue(ok.runImmediately)
        assertEquals(0L, ok.delaySeconds)
        val failed = computeSchedule(settings, at(12, 0), afterFailure = true)
        assertFalse(failed.runImmediately)
        assertEquals(FAILURE_RETRY_SECONDS, failed.delaySeconds)
    }

    @Test fun `already updated today targets tomorrow`() {
        val d = computeSchedule(preferred(8, 0, at(8, 5)), at(12, 0))
        assertEquals(20 * 3600L, d.delaySeconds)
    }
}
