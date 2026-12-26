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

    @Test
    fun rejectsAProviderPreviewThatIsMuchShorterThanTheKnownTitle() {
        val expectedMovieRuntime = 152 * 60 * 1000L

        assertTrue(isRejectedPreviewDuration(15 * 60 * 1000L, expectedMovieRuntime))
        assertFalse(isRejectedPreviewDuration(80 * 60 * 1000L, expectedMovieRuntime))
        assertFalse(isRejectedPreviewDuration(0L, expectedMovieRuntime))
    }

    @Test
    fun explainsWhenAProviderReturnedAnIncompleteTitle() {
        assertEquals(
            "Source is only 15:00 long, but this title is about 2:32:00. " +
                "This provider returned a preview or incomplete stream; choose another source.",
            shortPreviewFailureMessage(15 * 60 * 1000L, 152 * 60 * 1000L),
        )
    }
}
