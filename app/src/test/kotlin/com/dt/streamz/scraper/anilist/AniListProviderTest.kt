package com.dt.streamz.scraper.anilist

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AniListProviderTest {

    @Test
    fun recognizesAnisrcPageWithEncodedEmptySourceList() {
        val html = """
            <div data-cfg="{&quot;sources&quot;:[],&quot;message&quot;:&quot;Video not available right now.&quot;}" />
        """.trimIndent()

        assertTrue(anisrcHasExplicitlyEmptySources(html))
    }

    @Test
    fun keepsAnisrcPageWithAPlayableSourceList() {
        val html = """
            <div data-cfg="{&quot;sources&quot;:[{&quot;file&quot;:&quot;https://example.test/video.m3u8&quot;}]}" />
        """.trimIndent()

        assertFalse(anisrcHasExplicitlyEmptySources(html))
    }
}
