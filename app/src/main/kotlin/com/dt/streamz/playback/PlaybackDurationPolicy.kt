package com.dt.streamz.playback

import java.util.Locale

/** Minimum finite duration accepted as a playable on-demand source. */
const val MIN_PLAYABLE_DURATION_MS = 5 * 60 * 1000L

/**
 * A source is considered materially incomplete when it is less than half of
 * the provider's expected runtime. Runtime metadata can differ by a few
 * minutes between cuts, so a 50% floor is deliberately conservative.
 */
private const val EXPECTED_RUNTIME_RATIO_DIVISOR = 2L

/**
 * Returns true only when a provider has reported a finite, positive duration
 * below the app's minimum. Unknown duration is deliberately not treated as a
 * short preview: live streams and opaque embeds often do not expose one.
 */
fun isShortPreviewDuration(
    durationMs: Long,
    minimumDurationMs: Long = MIN_PLAYABLE_DURATION_MS,
): Boolean = durationMs > 0L && durationMs < minimumDurationMs

/**
 * Returns true when a finite source duration is either below the absolute
 * minimum or materially shorter than the known title runtime. A zero/unknown
 * source duration is allowed because opaque embeds and live streams often do
 * not expose metadata before playback starts.
 */
fun isRejectedPreviewDuration(
    durationMs: Long,
    expectedDurationMs: Long? = null,
    minimumDurationMs: Long = MIN_PLAYABLE_DURATION_MS,
): Boolean {
    if (isShortPreviewDuration(durationMs, minimumDurationMs)) return true
    val expected = expectedDurationMs?.takeIf { it > 0L } ?: return false
    val expectedFloor = maxOf(minimumDurationMs, expected / EXPECTED_RUNTIME_RATIO_DIVISOR)
    return durationMs > 0L && durationMs < expectedFloor
}

fun formatPlaybackDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds / 60L) % 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

fun shortPreviewFailureMessage(
    durationMs: Long,
    expectedDurationMs: Long? = null,
    minimumDurationMs: Long = MIN_PLAYABLE_DURATION_MS,
): String {
    val expected = expectedDurationMs?.takeIf { it > 0L }
    return if (expected != null && !isShortPreviewDuration(durationMs, minimumDurationMs)) {
        "Source is only ${formatPlaybackDuration(durationMs)} long, but this title is about " +
            "${formatPlaybackDuration(expected)}. This provider returned a preview or incomplete " +
            "stream; choose another source."
    } else {
        "Source is only ${formatPlaybackDuration(durationMs)} long. " +
            "Previews under ${formatPlaybackDuration(minimumDurationMs)} are blocked; choose another source."
    }
}
