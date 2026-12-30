package com.dt.streamz.scraper.youtube

import java.util.Locale

/**
 * Small, deterministic guard against recommendation shelves cloning the exact
 * subject of a recently watched video. YouTube's related graph is still the
 * primary signal; this only removes obvious title-topic duplicates such as
 * "another creator explores the Jane Doe case" after the user watched an Ash
 * Alk video about that same case.
 */
internal object YouTubeRecommendationDiversity {
    private val stopWords = setOf(
        "a", "about", "after", "again", "all", "an", "and", "another", "are", "as", "at",
        "be", "by", "case", "channel", "creator", "documentary", "episode", "explore",
        "explores", "exploring", "for", "from", "full", "in", "into", "is", "it", "new",
        "of", "official", "on", "or", "other", "podcast", "reaction", "review", "same",
        "the", "this", "that", "to", "true", "update", "video", "videos", "watch", "with",
        "youtube",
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
}
