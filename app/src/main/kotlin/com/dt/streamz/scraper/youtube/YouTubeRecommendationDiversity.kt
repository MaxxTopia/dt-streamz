package com.dt.streamz.scraper.youtube

import java.util.Locale

/**
 * Small, deterministic guard against recommendation shelves cloning the exact
 * subject of a recently watched video. YouTube's related graph is still the
 * primary signal; this only removes obvious title-topic duplicates such as
 * "another creator explores the Jane Doe case" after the user watched an Ash
 * Alk video about that same case. Broad categories such as Fortnite, gaming,
 * anime, music, or movie trailers are deliberately not treated as one topic:
 * those are the interests the user wants more of.
 */
internal object YouTubeRecommendationDiversity {
    private val stopWords = setOf(
        "a", "about", "after", "again", "all", "an", "and", "another", "are", "as", "at",
        "be", "by", "case", "channel", "creator", "documentary", "episode", "explore",
        "explores", "exploring", "for", "from", "full", "game", "games", "gameplay",
        "gaming", "highlights", "in", "into", "is", "it", "movie", "movies", "music",
        "new", "official", "of", "on", "or", "other", "podcast", "reaction", "review",
        "same", "season", "series", "show", "shows", "short", "stream", "streaming",
        "the", "this", "that", "to", "trailer", "true", "update", "video", "videos",
        "watch", "with", "youtube", "anime", "fortnite", "minecraft",
    )

    /**
     * Returns true only when a candidate shares enough meaningful title words
     * with a reference title to look like the same story/topic. One distinctive
     * long token is enough (a named person/place); otherwise require two words
     * so generic category overlap does not collapse the whole shelf.
     */
    fun sameTopic(candidateTitle: String, referenceTitles: Collection<String>): Boolean {
        val candidate = topicTokens(candidateTitle)
        if (candidate.isEmpty()) return false
        return referenceTitles.any { referenceTitle ->
            val overlap = candidate.intersect(topicTokens(referenceTitle))
            overlap.size >= 2 || overlap.any { it.length >= 8 }
        }
    }

    internal fun topicTokens(title: String): Set<String> = title
        .lowercase(Locale.ROOT)
        .split(Regex("[^\\p{L}\\p{Nd}]+"))
        .asSequence()
        .map(String::trim)
        .filter { it.length >= 3 && it !in stopWords }
        .toSet()

    /**
     * Returns a short query that represents a watched title's subject without
     * replaying the whole title (which would mostly produce clones of the same
     * story). Generic category words are removed by [stopWords].
     */
    internal fun recommendationQuery(title: String): String? {
        val rawTokens = title
            .lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{Nd}]+"))
            .asSequence()
            .map(String::trim)
            .filter(String::isNotBlank)
            .toList()
        // Titles commonly start with a channel/creator name followed by a
        // framing verb ("Ash Alk explores the Jane Doe case"). Start the
        // interest query after that marker so the graph is seeded by the
        // watched subject instead of the uploader's name.
        val subjectStart = rawTokens.indexOfFirst {
            it in setOf("explores", "examines", "investigates", "covers", "breaks", "discusses")
        }.let { index -> if (index >= 0) index + 1 else 0 }
        val tokens = rawTokens
            .drop(subjectStart)
            .asSequence()
            .filter { it.length >= 3 && it !in stopWords }
            .distinct()
            .take(3)
            .toList()
        return tokens.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }
}
