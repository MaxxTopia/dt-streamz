package com.dt.streamz.scraper.youtube

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PipedStreamEnvelopePolicyTest {
    @Test
    fun rejectsAnHttp200EnvelopeWithNoMediaTracks() {
        assertFalse(PipedStreamEnvelopePolicy.hasUsable("""{"title":"verification"}"""))
        assertFalse(PipedStreamEnvelopePolicy.hasUsable("""{"videoStreams":[],"audioStreams":[]}"""))
    }

    @Test
    fun acceptsAProgressiveMuxedTrack() {
        assertTrue(
            PipedStreamEnvelopePolicy.hasUsable(
                """{"videoStreams":[{"url":"https://media.example/video.mp4","videoOnly":false}]}""",
            ),
        )
    }

    @Test
    fun acceptsPairedAdaptiveTracks() {
        assertTrue(
            PipedStreamEnvelopePolicy.hasUsable(
                """{"videoStreams":[{"url":"https://media.example/video","videoOnly":true}],"audioStreams":[{"url":"https://media.example/audio"}]}""",
            ),
        )
    }

    @Test
    fun acceptsLiveHlsAndDashEnvelopes() {
        assertTrue(
            PipedStreamEnvelopePolicy.hasUsable(
                """{"livestream":true,"hls":"https://media.example/live.m3u8"}""",
            ),
        )
        assertTrue(
            PipedStreamEnvelopePolicy.hasUsable(
                """{"dash":"https://media.example/manifest.mpd"}""",
            ),
        )
    }
}
