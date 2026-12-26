package com.dt.streamz.data

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnownTitleAvailabilityTest {

    @Test
    fun doomsdayIsMarkedAcrossPunctuationAndCase() {
        val note = KnownTitleAvailability.noteFor("Avengers: Doomsday")

        assertNotNull(note)
        assertTrue(note!!.contains("Full playback pending"))
    }

    @Test
    fun unrelatedTitleHasNoPendingMarker() {
        assertNull(KnownTitleAvailability.noteFor("Avengers: Endgame"))
    }
}
