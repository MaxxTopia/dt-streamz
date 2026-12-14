package com.dt.streamz.twitch

/** A public Twitch user returned by the channel search surface. */
data class TwitchChannel(
    val login: String,
    val displayName: String,
    val profileImageUrl: String? = null,
)

/** A saved Twitch broadcast (VOD) from a channel's archive. */
data class TwitchVod(
    val id: String,
    val title: String,
    val createdAt: String,
    val lengthSeconds: Int,
    val thumbnailUrl: String? = null,
)

data class TwitchVodPage(
    val vods: List<TwitchVod>,
    val endCursor: String? = null,
    val hasNextPage: Boolean = false,
)

/**
 * A typed result for Twitch's network-backed surfaces.
 *
 * Empty search/archive lists are valid Twitch data, not a safe representation
 * of a timeout, HTTP error, or a changed upstream response. Keeping failures
 * explicit lets the TV UI explain what happened and offer a real retry.
 */
sealed interface TwitchResult<out T> {
    data class Success<T>(val value: T) : TwitchResult<T>

    data class Failure(
        val reason: String,
        val retryable: Boolean = true,
    ) : TwitchResult<Nothing>
}
