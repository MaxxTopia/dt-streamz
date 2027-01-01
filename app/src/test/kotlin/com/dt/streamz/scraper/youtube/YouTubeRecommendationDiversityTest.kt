package com.dt.streamz.scraper.youtube

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeRecommendationDiversityTest {
    private val watched = listOf("Ash Alk explores the Jane Doe case")

    @Test
    fun suppressesAnotherCreatorCoveringTheSameNamedCase() {
        assertTrue(
            YouTubeRecommendationDiversity.sameTopic(
                "Another creator explores the Jane Doe case",
                watched,
            ),
        )
    }

    @Test
    fun keepsARecommendationWithADifferentSubject() {
        assertFalse(
            YouTubeRecommendationDiversity.sameTopic(
                "Beginner PC build guide for competitive gaming",
                watched,
            ),
        )
    }

    @Test
    fun ignoresGenericTrueCrimeWords() {
        assertFalse(
            YouTubeRecommendationDiversity.sameTopic(
                "Another true crime documentary",
                watched,
            ),
        )
    }

    @Test
    fun keepsBroadCategoriesAvailableForTheUserWhoWatchesThem() {
        assertFalse(
            YouTubeRecommendationDiversity.sameTopic(
                "Fortnite tournament highlights",
                listOf("Fortnite ranked gameplay"),
            ),
        )
    }

    @Test
    fun makesACompactInterestQueryFromAWatchedTitle() {
        assertEquals(
            "jane doe",
            YouTubeRecommendationDiversity.recommendationQuery(
                "Ash Alk explores the Jane Doe case",
            ),
        )
    }
}
