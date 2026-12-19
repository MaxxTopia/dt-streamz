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

    private val sensitivePhrases = listOf(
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
        listOf("lolita", "interstellar", "space"),
        listOf("bikini", "bowl", "rama"),
    ).map { phrase -> phrase.map(::stemToken) }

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

    private val separators = Regex("[^\\p{L}\\p{Nd}]+")
    private val stopWords = setOf("a", "an", "and", "for", "in", "of", "the", "to")

    fun isSearchOnly(result: SearchResult): Boolean = isSearchOnlyTitle(result.title)

    /** Filter a browse, home, genre, or recommendation list. */
    fun filterBrowse(results: List<SearchResult>): List<SearchResult> =
        results.filterNot(::isSearchOnly)

    /**
     * Filter a result set for an explicit search. Ordinary titles pass
     * through; search-only titles require a close, intentional wording match.
     */
    fun filterExplicitSearch(query: String, results: List<SearchResult>): List<SearchResult> =
        results.filter { result ->
            !isSearchOnly(result) || isCloseSearch(query, result.title)
        }

    /** Same gate for provider type-ahead labels, before they become chips. */
    fun isSuggestionVisible(query: String, label: String): Boolean =
        !isSearchOnlyTitle(label) || isCloseSearch(query, label)

    internal fun isSearchOnlyTitle(title: String): Boolean {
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
