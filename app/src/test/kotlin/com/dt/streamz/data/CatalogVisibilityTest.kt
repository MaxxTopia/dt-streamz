package com.dt.streamz.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogVisibilityTest {

    @Test
    fun sensitiveTitlesStayOutOfBrowseButCloseSearchCanRevealThem() {
        val hidden = result("Girls Gone Wild: College Girls Exposed")
        val ordinary = result("Black Clover")

        assertTrue(CatalogVisibility.isSearchOnly(hidden))
        assertEquals(listOf(ordinary), CatalogVisibility.filterBrowse(listOf(hidden, ordinary)))
        assertTrue(CatalogVisibility.filterExplicitSearch("girls gone wild", listOf(hidden)).isEmpty())
    }

    @Test
    fun broadSearchDoesNotUnlockSearchOnlyTitles() {
        val hidden = result("Bikini Time Machine")
        val relatedHidden = result("Bikini Jones and the Temple of Eros")

        assertTrue(CatalogVisibility.isSearchOnly(hidden))
        assertTrue(CatalogVisibility.isSearchOnly(relatedHidden))
        assertTrue(CatalogVisibility.filterExplicitSearch("bikini", listOf(hidden)).isEmpty())
        assertTrue(CatalogVisibility.filterExplicitSearch("bikini", listOf(relatedHidden)).isEmpty())
        assertTrue(CatalogVisibility.filterExplicitSearch("bikini jones", listOf(relatedHidden)).isEmpty())
        assertFalse(CatalogVisibility.isSuggestionVisible("girls", "Girls Gone Wild Games"))
        assertFalse(CatalogVisibility.isSuggestionVisible("girls gone", "Girls Gone Wild Games"))
    }

    @Test
    fun privateSessionCanSearchHiddenTitlesWithoutChangingBrowsePolicy() {
        val requested = listOf(
            result("Bikini Royale"),
            result("Bikini Jones and the Temple of Eros"),
            result("Sexy Wives Sindrome"),
            result("Busty Cops 2"),
            result("The Bare Wench Project"),
            result("Hypnotika"),
            result("Feel"),
        )

        assertTrue(requested.all(CatalogVisibility::isSearchOnly))
        assertTrue(CatalogVisibility.filterBrowse(requested).isEmpty())
        assertTrue(CatalogVisibility.filterExplicitSearch("bikini", requested).isEmpty())
        assertEquals(
            requested.take(2),
            CatalogVisibility.filterExplicitSearch("bikini", requested, allowSearchOnly = true),
        )
        assertFalse(CatalogVisibility.isSuggestionVisible("bikini", "Bikini Royale"))
        assertTrue(
            CatalogVisibility.isSuggestionVisible(
                "bikini",
                "Bikini Royale",
                allowSearchOnly = true,
            ),
        )
    }

    @Test
    fun requestedPrivateSessionTitlesStaySearchOnly() {
        val requestedTitles = listOf(
            "Sexy Wives Sindrome",
            "Sexy Wives Sinsations",
            "Housewives from Another World",
            "The Sex Spa",
            "The Sex Substitute",
            "The Client List",
            "Rub & Tug",
            "Full Body Massage",
            "Feel",
            "Busty Cops 2",
            "Busty Cops Go Hawaiian",
            "Busty Cops and the Jewel of Denial",
            "The Bare Wench Project",
            "Scared Topless",
            "Nymphs of Mystery Mountain",
            "The Witches of Breastwick",
            "The Devil Wears Nada",
            "Cleavagefield",
            "The Hills Have Thighs",
            "Alabama Jones and the Busty Crusade",
            "Hypnotika",
            "Poon Raider: A DP XXX Parody",
            "The Bewitcher: A DP XXX Parody",
            "Batman XXX: A Porn Parody",
            "The Big Lebowski: A XXX Parody",
            "Barbarella XXX: An Axel Braun Parody",
            "This Ain't Avatar XXX",
            "Sex Wars: A Star Wars Parody",
            "Blair Witch Project: A Hardcore Parody",
            "Digital Playground: Superhero Parody",
            "Wicked: Horror Parody",
            "Brazzers: Franchise Parody",
            "Emmanuelle",
            "Red Shoe Diaries",
            "The Girlfriend Experience",
            "Secret Diary of a Call Girl",
            "Nymphomaniac",
            "Shortbus",
        )

        assertTrue(requestedTitles.all(CatalogVisibility::isSearchOnlyTitle))
    }

    @Test
    fun newlyAddedAdultTitlesRequirePrivateSearchMode() {
        val requested = listOf(
            result("Emmanuelle"),
            result("Red Shoe Diaries"),
            result("The Girlfriend Experience"),
            result("Secret Diary of a Call Girl"),
            result("Nymphomaniac"),
            result("Shortbus"),
        )

        assertTrue(CatalogVisibility.filterBrowse(requested).isEmpty())
        assertTrue(CatalogVisibility.filterExplicitSearch("red shoe", requested).isEmpty())
        assertEquals(
            listOf(requested[1]),
            CatalogVisibility.filterExplicitSearch("red shoe", requested, allowSearchOnly = true),
        )
    }

    @Test
    fun exactPrivateXxxUnlockRevealsOnlyInPausedSession() {
        val requested = listOf(
            result("Batman XXX: A Porn Parody"),
            result("The Dark Knight XXX: A Porn Parody"),
            result("Black Clover"),
        )

        assertTrue(CatalogVisibility.isPrivateAdultUnlockQuery("XXX"))
        assertFalse(CatalogVisibility.isPrivateAdultUnlockQuery("xxx movies"))
        assertEquals(
            listOf(requested[2]),
            CatalogVisibility.filterExplicitSearch("xxx", requested),
        )
        assertEquals(
            listOf(requested[2]),
            CatalogVisibility.filterExplicitSearch("xxx", requested, allowSearchOnly = true),
        )
        assertTrue(CatalogVisibility.privateAdultSearchQueries("xxx", allowSearchOnly = true).isEmpty())
        assertTrue(CatalogVisibility.privateAdultSearchQueries("xxx", allowSearchOnly = false).isEmpty())
        assertFalse(CatalogVisibility.isPrivateAdultCatalogTitle("Batman XXX: A Porn Parody"))
        assertFalse(CatalogVisibility.isSuggestionVisible("xxx", "Batman XXX: A Porn Parody"))
        assertFalse(
            CatalogVisibility.isSuggestionVisible(
                "xxx",
                "Batman XXX: A Porn Parody",
                allowSearchOnly = true,
            ),
        )
    }

    @Test
    fun screenshotTitlesStayOutOfBrowseUntilCloseSearch() {
        val hypnotika = result("Hypnotika")
        val cinderella = result("Cinderella's Hot Night")
        val ordinary = result("Naruto: Shippuden")

        assertTrue(CatalogVisibility.isSearchOnly(hypnotika))
        assertTrue(CatalogVisibility.isSearchOnly(cinderella))
        assertEquals(listOf(ordinary), CatalogVisibility.filterBrowse(listOf(hypnotika, cinderella, ordinary)))
        assertTrue(CatalogVisibility.filterExplicitSearch("hypnotika", listOf(hypnotika)).isEmpty())
        assertTrue(CatalogVisibility.filterExplicitSearch("cinderella hot night", listOf(cinderella)).isEmpty())
    }

    @Test
    fun ordinaryTitlesRemainVisibleForBrowseAndSearch() {
        val ordinary = result("Naruto: Shippuden")

        assertFalse(CatalogVisibility.isSearchOnly(ordinary))
        assertEquals(listOf(ordinary), CatalogVisibility.filterBrowse(listOf(ordinary)))
        assertEquals(listOf(ordinary), CatalogVisibility.filterExplicitSearch("naruto", listOf(ordinary)))
    }

    private fun result(title: String) = SearchResult(
        providerId = "test",
        id = title,
        title = title,
        poster = null,
        kind = MediaKind.Movie,
    )
}
