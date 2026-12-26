package com.dt.streamz.data

import java.util.Locale

/**
 * Small, explicit catalog notes for titles whose metadata is useful before a
 * full-length source is available. This is not a playback allow/deny list:
 * the title stays searchable and the user can recheck the current providers.
 */
object KnownTitleAvailability {

    private const val FULL_PLAYBACK_PENDING =
        "Full playback pending: no full-length source has passed the current provider checks yet. " +
            "You can recheck later."

    fun noteFor(title: String): String? = when (normalize(title)) {
        "avengers doomsday" -> FULL_PLAYBACK_PENDING
        else -> null
    }

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{Nd}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
}
