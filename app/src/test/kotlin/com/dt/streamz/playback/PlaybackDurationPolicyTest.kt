package com.dt.streamz.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackDurationPolicyTest {

    @Test
    fun rejectsFiniteDurationsBelowFiveMinutesOnly() {
        assertTrue(isShortPreviewDuration(60_000L))
        assertTrue(isShortPreviewDuration(MIN_PLAYABLE_DURATION_MS - 1L))
        assertFalse(isShortPreviewDuration(MIN_PLAYABLE_DURATION_MS))
        assertFalse(isShortPreviewDuration(0L))
        assertFalse(isShortPreviewDuration(-1L))
    }

    @Test
    fun formatsTheExactPreviewAndMinimumInTheFailureReason() {
        assertEquals("1:00", formatPlaybackDuration(60_000L))
        assertEquals(
            "Source is only 1:00 long. Previews under 5:00 are blocked; choose another source.",
            shortPreviewFailureMessage(60_000L),
        )
    }
}
