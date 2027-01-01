package com.dt.streamz.data

import java.util.Locale

/**
 * Keeps sensitive or low-confidence catalog records out of unsolicited
 * discovery surfaces. They remain searchable when the user supplies a
 * deliberate, close title query.
 *
 * This is a presentation/discovery policy, not a playback guarantee. A
 * provider still has to pass the normal identity and playable-source checks
 * before a title can be opened.
 */
object CatalogVisibility {

    private val separators = Regex("[^\\p{L}\\p{Nd}]+")
    private val stopWords = setOf("a", "an", "and", "for", "in", "of", "the", "to")

    /**
     * Explicit parody titles are indexed only for the deliberate private
     * session unlock. They are never injected into browse or recommendation
     * shelves. SearchViewModel uses these as real provider queries, rather
     * than fabricating catalog records, so every returned item still has to
     * pass the provider's normal identity and playback admission checks.
     */
    /*
        "Poon Raider: A DP XXX Parody",
        "The Bewitcher: A DP XXX Parody",
        "Batman XXX: A Porn Parody",
        "The Dark Knight XXX: A Porn Parody",
        "The Big Lebowski: A XXX Parody",
        "Barbarella XXX: An Axel Braun Parody",
        "Peter Pan XXX: An Axel Braun Parody",
        "Wonder Woman XXX: An Axel Braun Parody",
        "Black Widow XXX: An Axel Braun Parody",
        "Captain Marvel XXX: An Axel Braun Parody",
        "Deadpool XXX: An Axel Braun Parody",
        "Suicide Squad XXX: An Axel Braun Parody",
        "Batman V. Superman XXX: An Axel Braun Parody",
        "Superman XXX: An Axel Braun Parody",
        "Supergirl XXX: An Axel Braun Parody",
        "Star Wars XXX: A Porn Parody",
        "Star Wars Underworld: A XXX Parody",
        "Star Wars: The Force Awakens, A XXX Parody",
        "This Ain't Avatar XXX",
        "This Ain't Avatar 2 XXX: Escape from Pandwhora",
        "Spider-Man XXX: A Porn Parody",
        "SpideyPool XXX: An Axel Braun Parody",
        "Tomb Raider XXX: An Exquisite Films Parody",
        "Xena XXX: An Exquisite Films Parody",
        "The Sex Files: A Dark XXX Parody",
        "The Sex Files 2: A Dark XXX Parody",
        "Simpsons: The XXX Parody",
        "Big Bang Theory: A XXX Parody",
        "Beverly Hillbillies: A XXX Parody",
        "Breaking Bad XXX: A Sweet Mess Films Parody",
        "True Detective: A XXX Parody",
        "Queen of Thrones: A Brazzers XXX Parody",
        "Ghostbusters: XXX Parody",
        "Kill Bill: A XXX Parody",
        "Hand Solo: A DP XXX Parody",
        "Meet the Fuckers: A DP XXX Parody",
        "The Gang Makes a Porno: A DP XXX Parody",
        "Blair Witch Project: A Hardcore Parody",
        "Digital Playground: Superhero Parody",
        "Wicked: Horror Parody",
        "This Ain't American Horror Story XXX",
        "This Ain't Game of Thrones XXX",
        "Game of Thrones XXX: A Porn Parody",
        "The Hobbit XXX: An Adult Parody",
        "Doctor Whore: A Porn Parody",
        "Beauty and the Beast XXX",
        "Cinderella XXX: An Axel Braun Parody",
        "Sleeping Beauty XXX: An Axel Braun Parody",
        "Snow White XXX: An Axel Braun Parody",
        "The Avengers XXX: A Porn Parody",
        "Iron Man XXX: An Axel Braun Parody",
        "Thor XXX: An Axel Braun Parody",
        "The Incredible Hulk XXX: An Axel Braun Parody",
    */

    // A title is added to this index only after its current provider route
    // passes a real playback probe. The previous candidate set had no such
    // route, so keeping the unlock empty avoids dead explicit cards.
    private val privateAdultTitleQueries = emptyList<String>()

    private const val PRIVATE_ADULT_UNLOCK_QUERY = "xxx"

    private val sensitivePhrases = (listOf(
        listOf("girls", "gone", "wild"),
        listOf("bikini", "time", "machine"),
        listOf("bikini", "warriors"),
        listOf("bikini", "squad"),
        listOf("teenie", "weenie", "bikini"),
        listOf("sexually", "bugged"),
        listOf("pleasure", "spa"),
        listOf("sexy", "wives"),
        listOf("busty", "coeds"),
        listOf("lusty", "cheerleaders"),
        listOf("sleeping", "beauties"),
        // Screenshot-derived titles that have no reliable adult flag in the
        // IMDb suggestion payload. Keep the exact wording search-only rather
        // than allowing them into browse/recommendation shelves.
        listOf("hypnotika"),
        listOf("cinderella", "hot", "night"),
        listOf("dirty", "blondes", "beyond"),
        listOf("bikini", "royale"),
        listOf("bikini", "jones", "temple", "eros"),
        listOf("tarzeena"),
        listOf("lolita", "interstellar", "space"),
        listOf("bikini", "bowl", "rama"),
        // Deliberate-search-only titles requested for private sessions. These
        // stay out of browse/For You even when a provider returns them.
        listOf("sexy", "wives", "sindrome"),
        listOf("sexy", "wives", "sinsations"),
        listOf("housewives", "another", "world"),
        listOf("sex", "spa"),
        listOf("sex", "substitute"),
        listOf("client", "list"),
        listOf("rub", "tug"),
        listOf("full", "body", "massage"),
        listOf("busty", "cops"),
        listOf("busty", "cops", "go", "hawaiian"),
        listOf("busty", "cops", "jewel", "denial"),
        listOf("bare", "wench", "project"),
        listOf("scared", "topless"),
        listOf("nymphs", "mystery", "mountain"),
        listOf("witches", "breastwick"),
        listOf("devil", "wears", "nada"),
        listOf("cleavagefield"),
        listOf("hills", "have", "thighs"),
        listOf("alabama", "jones", "busty", "crusade"),
        listOf("poon", "raider", "dp", "xxx", "parody"),
        listOf("bewitcher", "dp", "xxx", "parody"),
        listOf("batman", "xxx", "porn", "parody"),
        listOf("big", "lebowski", "xxx", "parody"),
        listOf("barbarella", "xxx", "axel", "braun", "parody"),
        listOf("this", "ain", "t", "avatar", "xxx"),
        listOf("sex", "wars"),
        listOf("star", "wars", "parody"),
        listOf("star", "wars", "spoof"),
        listOf("jedi", "parody"),
        listOf("jedi", "spoof"),
        listOf("blair", "witch", "project", "hardcore", "parody"),
        listOf("digital", "playground", "parody"),
        listOf("wicked", "parody"),
        listOf("brazzers", "parody"),
        // Additional adult-themed movies and shows requested for deliberate
        // private-session searches. These remain hidden from browse, For You,
        // and every unsolicited recommendation surface.
        listOf("emmanuelle"),
        listOf("red", "shoe", "diaries"),
        listOf("girlfriend", "experience"),
        listOf("secret", "diary", "call", "girl"),
        listOf("nymphomaniac"),
        listOf("shortbus"),
    ) + privateAdultTitleQueries.map(::meaningfulTokens)).map { phrase -> phrase.map(::stemToken) }

    // "Feel" is a legitimate one-word title. Keep the exact title search-only
    // without hiding every title that merely contains the word "feel".
    private val sensitiveExactTitles = setOf("feel")

    private val sensitiveTokens = setOf(
        "adult",
        // A single broad query such as "bikini" must not expose the
        // screenshot-derived adult shelf. Close multi-word title searches
        // still pass through isCloseSearch().
        "bikini",
        "busty",
        "erotic",
        "lusty",
        "naughty",
        "porn",
        "seduction",
        "sensations",
        "sex",
        "sexy",
        "sexual",
        "xxx",
    ).map(::stemToken).toSet()

    fun isSearchOnly(result: SearchResult): Boolean = isSearchOnlyTitle(result.title)

    /** Filter a browse, home, genre, or recommendation list. */
    fun filterBrowse(results: List<SearchResult>): List<SearchResult> =
        results.filterNot(::isSearchOnly)

    /**
     * Filter a result set for an explicit search. Ordinary titles pass
     * through; search-only titles require a close, intentional wording match.
     */
    fun filterExplicitSearch(
        query: String,
        results: List<SearchResult>,
        allowSearchOnly: Boolean = false,
    ): List<SearchResult> =
        results.filter { result ->
            !isSearchOnly(result) ||
                (allowSearchOnly &&
                    if (isPrivateAdultUnlockQuery(query)) {
                        isPrivateAdultCatalogTitle(result.title)
                    } else {
                        isPrivateSearchMatch(query, result.title)
                    })
        }

    /** Same gate for provider type-ahead labels, before they become chips. */
    fun isSuggestionVisible(
        query: String,
        label: String,
        allowSearchOnly: Boolean = false,
    ): Boolean =
        !isSearchOnlyTitle(label) ||
            (allowSearchOnly &&
                if (isPrivateAdultUnlockQuery(query)) {
                    isPrivateAdultCatalogTitle(label)
                } else {
                    isPrivateSearchMatch(query, label)
                })

    /** True only for the exact private-session unlock phrase. */
    fun isPrivateAdultUnlockQuery(query: String): Boolean =
        normalize(query) == PRIVATE_ADULT_UNLOCK_QUERY

    /**
     * Real title queries to fan out when the private `xxx` search is used.
     * The list is intentionally empty for normal search and for every other
     * private-session query so the index cannot leak into ordinary search.
     */
    fun privateAdultSearchQueries(query: String, allowSearchOnly: Boolean): List<String> =
        if (allowSearchOnly && isPrivateAdultUnlockQuery(query)) {
            privateAdultTitleQueries
        } else {
            emptyList()
        }

    /** Labels for the private search editor's type-ahead row. */
    fun privateAdultSearchLabels(query: String, allowSearchOnly: Boolean): List<String> =
        privateAdultSearchQueries(query, allowSearchOnly)

    /** True only for an explicit title admitted by the current playback probe. */
    fun isPrivateAdultCatalogTitle(title: String): Boolean =
        privateAdultTitleQueries.any { normalize(it) == normalize(title) }

    fun isSearchOnlyTitle(title: String): Boolean {
        if (normalize(title) in sensitiveExactTitles) return true
        val tokens = meaningfulTokens(title)
        if (tokens.isEmpty()) return false
        if (tokens.any { it in sensitiveTokens }) return true
        return sensitivePhrases.any { phrase -> phrase.all { it in tokens } }
    }

    internal fun isCloseSearch(query: String, title: String): Boolean {
        val normalizedQuery = normalize(query)
        val normalizedTitle = normalize(title)
        if (normalizedQuery.isBlank() || normalizedTitle.isBlank()) return false
        if (normalizedQuery == normalizedTitle) {
            return true
        }

        val queryTokens = meaningfulTokens(query)
        val titleTokens = meaningfulTokens(title)
        if (queryTokens.isEmpty() || titleTokens.isEmpty()) return false
        // A single broad word such as "girls" or "bikini" must not unlock
        // the shelf. An exact one-word title is still intentionally searchable.
        if (queryTokens.size < 2) return false
        if (normalizedTitle.contains(normalizedQuery)) return true

        val overlap = queryTokens.count { queryToken ->
            titleTokens.any { titleToken -> equivalentToken(queryToken, titleToken) }
        }
        val queryCoverage = overlap.toDouble() / queryTokens.size
        val titleCoverage = overlap.toDouble() / titleTokens.size
        return overlap >= 2 && queryCoverage >= 0.66 && titleCoverage >= 0.40
    }

    /**
     * Private mode makes deliberately hidden titles easier to find, but it
     * still requires the typed wording to occur in the title. A query such as
     * "bikini" can find Bikini Royale; an unrelated query cannot unlock it.
     */
    private fun isPrivateSearchMatch(query: String, title: String): Boolean {
        val normalizedQuery = normalize(query)
        val normalizedTitle = normalize(title)
        if (normalizedQuery.isBlank() || normalizedTitle.isBlank()) return false
        val queryTokens = meaningfulTokens(query)
        val titleTokens = meaningfulTokens(title)
        if (queryTokens.isEmpty() || titleTokens.isEmpty()) return false
        if (normalizedQuery.length < 3) return false
        return normalizedTitle.contains(normalizedQuery) || isCloseSearch(query, title)
    }

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(separators, " ")
            .trim()
            .replace(Regex("\\s+"), " ")

    private fun meaningfulTokens(value: String): List<String> =
        normalize(value)
            .split(' ')
            .filter { it.isNotBlank() && it !in stopWords }
            .map(::stemToken)

    private fun equivalentToken(left: String, right: String): Boolean {
        if (left == right) return true
        // Handle normal singular/plural wording without enabling fuzzy,
        // one-letter searches across unrelated titles.
        return stemToken(left) == stemToken(right)
    }

    private fun stemToken(token: String): String = when {
        token.length > 4 && token.endsWith("ies") -> token.dropLast(3) + "y"
        token.length > 4 && token.endsWith("es") -> token.dropLast(2)
        token.length > 3 && token.endsWith('s') -> token.dropLast(1)
        else -> token
    }
}
