package com.dt.streamz.ui.player

import java.util.ArrayDeque

/**
 * Keeps a bounded history of player rebuffer events for one source.
 *
 * A single buffering transition is normal during startup or a seek. Several
 * transitions after the player has reached READY are a stronger signal that
 * this particular route is unhealthy, even when playback keeps advancing
 * enough to avoid the long-stall watchdog.
 */
internal class PlaybackRebufferTracker(
    private val windowMs: Long = 45_000L,
) {
    private val events = ArrayDeque<Long>()

    @Synchronized
    fun record(atMs: Long) {
        prune(atMs)
        events.addLast(atMs)
    }

    @Synchronized
    fun recentCount(atMs: Long): Int {
        prune(atMs)
        return events.size
    }

    @Synchronized
    fun clear() {
        events.clear()
    }

    private fun prune(nowMs: Long) {
        while (events.isNotEmpty() && nowMs - events.first >= windowMs) {
            events.removeFirst()
        }
    }
}
