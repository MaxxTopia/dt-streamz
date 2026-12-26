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
        assertEquals(
            listOf(hidden),
            CatalogVisibility.filterExplicitSearch("girls gone wild", listOf(hidden)),
        )
    }

    @Test
    fun broadSearchDoesNotUnlockSearchOnlyTitles() {
        val hidden = result("Bikini Time Machine")
        val relatedHidden = result("Bikini Jones and the Temple of Eros")

        assertTrue(CatalogVisibility.isSearchOnly(hidden))
        assertTrue(CatalogVisibility.isSearchOnly(relatedHidden))
        assertTrue(CatalogVisibility.filterExplicitSearch("bikini", listOf(hidden)).isEmpty())
        assertTrue(CatalogVisibility.filterExplicitSearch("bikini", listOf(relatedHidden)).isEmpty())
        assertEquals(
            listOf(relatedHidden),
            CatalogVisibility.filterExplicitSearch("bikini jones", listOf(relatedHidden)),
        )
        assertFalse(CatalogVisibility.isSuggestionVisible("girls", "Girls Gone Wild Games"))
        assertTrue(CatalogVisibility.isSuggestionVisible("girls gone", "Girls Gone Wild Games"))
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
        )

        assertTrue(requestedTitles.all(CatalogVisibility::isSearchOnlyTitle))
    }

    @Test
    fun screenshotTitlesStayOutOfBrowseUntilCloseSearch() {
        val hypnotika = result("Hypnotika")
        val cinderella = result("Cinderella's Hot Night")
        val ordinary = result("Naruto: Shippuden")

        assertTrue(CatalogVisibility.isSearchOnly(hypnotika))
        assertTrue(CatalogVisibility.isSearchOnly(cinderella))
        assertEquals(listOf(ordinary), CatalogVisibility.filterBrowse(listOf(hypnotika, cinderella, ordinary)))
        assertEquals(listOf(hypnotika), CatalogVisibility.filterExplicitSearch("hypnotika", listOf(hypnotika)))
        assertEquals(
            listOf(cinderella),
            CatalogVisibility.filterExplicitSearch("cinderella hot night", listOf(cinderella)),
        )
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
