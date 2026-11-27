package com.example.data

import com.example.data.api.QuotaState
import com.example.ui.msUntilQuotaExpiry
import com.example.ui.quotaIsLow
import com.example.ui.quotaLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotaFormatTest {
    private val now = 1_000_000L
    private val minute = 60_000L

    @Test fun `unknown quota says so`() {
        assertEquals(
            "Not checked yet. Tap Check now to see how many requests are left.",
            quotaLabel(QuotaState(remaining = null, resetAtMs = null), now)
        )
    }

    @Test fun `known quota shows remaining out of limit and minutes to reset`() {
        assertEquals(
            "34/50 Unsplash requests left this hour (resets in 12 min)",
            quotaLabel(QuotaState(remaining = 34, limit = 50, resetAtMs = now + 11 * minute + 1), now)
        )
    }

    @Test fun `exhausted quota says the limit is reached`() {
        assertEquals(
            "Hourly limit reached. Resets in 3 min.",
            quotaLabel(QuotaState(remaining = 0, limit = 50, resetAtMs = now + 3 * minute), now)
        )
    }

    @Test fun `quota whose window has passed is treated as unknown`() {
        val stale = QuotaState(remaining = 0, limit = 50, resetAtMs = now - 1)
        assertEquals("Not checked yet. Tap Check now to see how many requests are left.", quotaLabel(stale, now))
        assertFalse(quotaIsLow(stale, now))
    }

    @Test fun `low means five or fewer remaining and a live window`() {
        assertTrue(quotaIsLow(QuotaState(5, 50, now + minute), now))
        assertTrue(quotaIsLow(QuotaState(0, 50, now + minute), now))
        assertFalse(quotaIsLow(QuotaState(6, 50, now + minute), now))
        assertFalse(quotaIsLow(QuotaState(null, 50, null), now))
    }

    @Test fun `expiry delay is the time to the reset, and none when unknown or already passed`() {
        assertEquals(minute + 1, msUntilQuotaExpiry(QuotaState(34, 50, now + minute), now))
        assertEquals(null, msUntilQuotaExpiry(QuotaState(null, 50, null), now))
        assertEquals(null, msUntilQuotaExpiry(QuotaState(34, 50, now - 1), now))
        assertEquals(null, msUntilQuotaExpiry(QuotaState(34, 50, now), now))
    }
}
