package com.dt.streamz.data

import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogIdentityTest {

    @Test
    fun canonicalAnimeResultWinsOverTougenTvDuplicate() {
        val results = mergeCatalogSearchResults(
            listOf(
                SearchResult(
                    providerId = "tmdb",
                    id = "tv/253811",
                    title = "Tougen Anki: Dark Demon of Paradise",
                    poster = null,
                    kind = MediaKind.Series,
                ),
                SearchResult(
                    providerId = CANONICAL_ANILIST_PROVIDER_ID,
                    id = "204650",
                    title = "TOUGEN ANKI: Nikko Kegon Falls Arc",
                    poster = null,
                    kind = MediaKind.Anime,
                ),
            ),
        )

        assertEquals(listOf("204650"), results.map { it.id })
    }

    @Test
    fun tougenTvResultRemainsWhenAnimeCatalogIsUnavailable() {
        val results = mergeCatalogSearchResults(
            listOf(
                SearchResult(
                    providerId = "tmdb",
                    id = "tv/253811",
                    title = "Tougen Anki: Dark Demon of Paradise",
                    poster = null,
                    kind = MediaKind.Series,
                ),
            ),
        )

        assertEquals(listOf("tv/253811"), results.map { it.id })
    }
}
