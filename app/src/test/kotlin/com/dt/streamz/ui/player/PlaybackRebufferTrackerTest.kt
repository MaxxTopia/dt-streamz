package com.dt.streamz.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackRebufferTrackerTest {

    @Test
    fun keepsOnlyRecentRebufferEvents() {
        val tracker = PlaybackRebufferTracker(windowMs = 10_000L)

        tracker.record(1_000L)
        tracker.record(8_000L)

        assertEquals(2, tracker.recentCount(10_000L))
        assertEquals(1, tracker.recentCount(11_000L))
    }

    @Test
    fun clearDropsEventsAfterAnIntentionalRecovery() {
        val tracker = PlaybackRebufferTracker(windowMs = 45_000L)

        tracker.record(10_000L)
        tracker.record(20_000L)
        tracker.clear()

        assertEquals(0, tracker.recentCount(20_000L))
    }
}
