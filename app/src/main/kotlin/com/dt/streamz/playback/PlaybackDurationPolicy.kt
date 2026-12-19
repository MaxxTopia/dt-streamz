package com.dt.streamz.playback

import java.util.Locale

/** Minimum finite duration accepted as a playable on-demand source. */
const val MIN_PLAYABLE_DURATION_MS = 5 * 60 * 1000L

/**
 * Returns true only when a provider has reported a finite, positive duration
 * below the app's minimum. Unknown duration is deliberately not treated as a
 * short preview: live streams and opaque embeds often do not expose one.
 */
fun isShortPreviewDuration(
    durationMs: Long,
    minimumDurationMs: Long = MIN_PLAYABLE_DURATION_MS,
): Boolean = durationMs > 0L && durationMs < minimumDurationMs

fun formatPlaybackDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}

fun shortPreviewFailureMessage(
    durationMs: Long,
    minimumDurationMs: Long = MIN_PLAYABLE_DURATION_MS,
): String = "Source is only ${formatPlaybackDuration(durationMs)} long. " +
    "Previews under ${formatPlaybackDuration(minimumDurationMs)} are blocked; choose another source."
