@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.dt.streamz.ui.player

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import com.dt.streamz.MainActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.ui.PlayerView
import com.dt.streamz.DtApplication
import com.dt.streamz.data.AudioOption
import com.dt.streamz.data.StreamKind
import com.dt.streamz.data.SubtitleTrack
import com.dt.streamz.diag.DebugLog
import com.dt.streamz.playback.isRejectedPreviewDuration
import com.dt.streamz.playback.shortPreviewFailureMessage
import com.dt.streamz.ui.twitchchat.TwitchChatOverlay
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** How often we persist the resume position while a stream is playing. */
private const val PROGRESS_SAVE_INTERVAL_MS = 10_000L

/** Transport-controller (and overlay-chip) auto-hide delay after last input. */
private const val CONTROLLER_TIMEOUT_MS = 4_000

/** Poll interval for detecting a decoder/network stall without a fatal error. */
private const val STALL_POLL_INTERVAL_MS = 2_000L

/** A previously-playing VOD/live source gets two bounded recovery attempts. */
// Match the reference player's bounded no-progress window closely enough to
// tolerate a slow segment without immediately throwing the viewer into a
// reconnect loop. This only changes post-start VOD recovery; fatal HTTP and
// decoder errors still surface immediately through Media3's error callback.
private const val VOD_STALL_TIMEOUT_MS = 20_000L
private const val LIVE_STALL_TIMEOUT_MS = 10_000L
private const val MAX_STALL_RECOVERY_ATTEMPTS = 2
private const val INTRO_SKIP_POLL_INTERVAL_MS = 500L
/** Repeat a held TV seek key at a readable rate without changing tap semantics. */
private const val SEEK_REPEAT_INTERVAL_MS = 220L
private const val BUFFER_PROGRESS_STEP_MS = 500L
private const val HEALTHY_BUFFER_AHEAD_MS = 10_000L
private const val MIN_BUFFER_FOR_GROWTH_WAIT_MS = 3_000L
// Give an HLS VOD that still has a few seconds buffered time to grow its
// cushion. The viewer can remain on the current source instead of repeatedly
// discarding useful data while a slow segment catches up.
private const val BUFFER_GROWTH_GRACE_MS = 12_000L
/** Three post-start buffering transitions in this window warrant a user choice. */
private const val REBUFFER_BURST_WINDOW_MS = 45_000L
private const val REBUFFER_BURST_LIMIT = 3
/** Do not count buffering caused by an intentional seek as route failure. */
private const val SEEK_REBUFFER_SUPPRESS_MS = 1_500L
/**
 * A route that has not played for this long is still in startup territory.
 * Once it has crossed this boundary, a later provider/decoder failure must
 * stay on the current player so a route refresh cannot eject the viewer from
 * a watch that had already started.
 */
private const val STABLE_PLAYBACK_POSITION_MS = 15_000L

/**
 * Media3 1.5 moved subtitle parsing into extraction by default. External
 * anime WebVTT tracks still use SingleSampleMediaSource, so keep the legacy
 * renderer enabled for that path until every subtitle source is migrated to
 * the new cue representation. Without this, the text renderer aborts the
 * whole merged Japanese playback source with FAILED_RUNTIME_CHECK.
 */
private class LegacySubtitleRenderersFactory(context: Context) :
    DefaultRenderersFactory(context) {
    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>,
    ) {
        val firstNewRenderer = out.size
        super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, out)
        for (index in firstNewRenderer until out.size) {
            (out[index] as? TextRenderer)?.experimentalSetLegacyDecodingEnabled(true)
        }
    }
}

@Composable
fun PlayerScreen(
    url: String,
    streamKind: StreamKind = StreamKind.Hls,
    headers: Map<String, String> = emptyMap(),
    title: String = "",
    twitchChannel: String? = null,
    // True for a live broadcast (YouTube live; Twitch is also detected via
    // twitchChannel). Drives a live-tuned buffer + live target offset so the
    // stream starts a few seconds behind the edge instead of stalling on it.
    isLive: Boolean = false,
    startPositionMs: Long = 0,
    expectedDurationMs: Long? = null,
    audioUrl: String? = null,
    // Pre-built DASH manifests (YouTube wrapped-progressive). When non-null the
    // matching track is played via DashMediaSource (ranged segment GETs) instead
    // of a single open-ended progressive GET that googlevideo throttles into a
    // never-ending buffer. See StreamSource.dashManifest.
    dashManifest: String? = null,
    audioDashManifest: String? = null,
    subtitles: List<SubtitleTrack> = emptyList(),
    // Selectable audio-language tracks (YouTube multi-audio). When >1 the
    // player shows an "Audio" chip that cycles languages, rebuilding playback
    // at the same position. Empty/single = no chip.
    audioTracks: List<AudioOption> = emptyList(),
    // Whether captions start visible absent a remembered choice. Anime/movies
    // pass true (keeps existing default-on); YouTube passes false (English
    // audio — captions are opt-in, never auto-on).
    captionsDefaultOn: Boolean = true,
    // Explicit HLS audio rendition requested by the source route. Anime
    // English-Dub masters can still mark Japanese as DEFAULT, so the route
    // must select English instead of trusting the manifest default.
    preferredAudioLanguage: String? = null,
    // Verified provider chapter range for native intro auto-skip.
    introStartMs: Long? = null,
    introEndMs: Long? = null,
    // When true, the user's CC on/off choice is read at start and persisted on
    // change (YouTube only) so it sticks across videos.
    rememberCaptions: Boolean = false,
    onProgress: (positionMs: Long, durationMs: Long) -> Unit = { _, _ -> },
    onEnded: () -> Unit = {},
    showNextButton: Boolean = false,
    onNext: () -> Unit = {},
    onPrev: () -> Unit = {},
    // Fatal-playback-error hook. When non-null it's called INSTEAD of the
    // toast+exit (e.g. YouTube native -> drop straight to the embed). The
    // current position is supplied so a mid-video recovery can resume there.
    // Null keeps the default error overlay behavior.
    onPlaybackError: ((positionMs: Long, reason: String?) -> Unit)? = null,
    // Route-level recovery can fail before a new ExoPlayer instance exists.
    // Surface that exact, user-safe reason through the same controller-focus
    // overlay used for native Media3 errors.
    playbackFailureReason: String? = null,
    // Optional manual source picker when every automatic retry has failed.
    onChangeSource: (() -> Unit)? = null,
    // Some native providers can remain in BUFFERING on a particular TV box
    // without ever emitting a fatal error. Give their same-language fallback
    // a bounded chance to take over instead of leaving a black spinner up.
    startupFallbackDelayMs: Long? = null,
    onExit: () -> Unit = {},
) {
    val context = LocalContext.current
    val monitor = (context.applicationContext as? DtApplication)?.networkMonitor
    var chatOpen by remember(twitchChannel) { mutableStateOf(twitchChannel != null) }
    var speedIdx by remember { mutableStateOf(SPEEDS.indexOf(1f)) }

    // Player "options" panel (audio language / captions / speed / episode
    // nav). Opens on D-pad UP as a focusable Compose overlay that GRABS focus:
    // the ExoPlayer controller won't hand D-pad focus to sibling Compose
    // chips, so the old always-on overlay was unreachable by remote.
    var optionsOpen by remember { mutableStateOf(false) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var retryNonce by remember(url) { mutableStateOf(0) }
    var playbackError by remember(url) { mutableStateOf(playbackFailureReason) }
    var recoveryNotice by remember(url) { mutableStateOf<String?>(null) }
    var rebufferChoiceVisible by remember(url, retryNonce) { mutableStateOf(false) }
    var rebufferChoicePositionMs by remember(url, retryNonce) { mutableStateOf(0L) }
    var allowRecoverableRebuffering by remember(url, retryNonce) { mutableStateOf(false) }
    var lastSeekHandledAtMs by remember { mutableStateOf(0L) }
    val rebufferChoiceOpenState = rememberUpdatedState(rebufferChoiceVisible)
    val allowRecoverableRebufferingState = rememberUpdatedState(allowRecoverableRebuffering)
    val rebufferChoiceFocus = remember(url, retryNonce) { FocusRequester() }

    LaunchedEffect(playbackFailureReason) {
        if (!playbackFailureReason.isNullOrBlank()) {
            rebufferChoiceVisible = false
            playbackError = playbackFailureReason
        }
    }

    // Keep the latest callbacks without restarting the player/effects.
    val onProgressCb by rememberUpdatedState(onProgress)
    val onEndedCb by rememberUpdatedState(onEnded)
    val onExitCb by rememberUpdatedState(onExit)
    val onPlaybackErrorCb by rememberUpdatedState(onPlaybackError)

    fun releasePlayerFocusForOverlay() {
        playerViewRef?.apply {
            // PlayerView is a native focus owner. Clearing focus alone is not
            // enough on some Android-TV boxes: it can immediately reclaim the
            // D-pad while the Compose error buttons are on screen.
            isFocusable = false
            isFocusableInTouchMode = false
            clearFocus()
            hideController()
        }
    }

    fun restorePlayerFocus() {
        playerViewRef?.apply {
            isFocusable = true
            isFocusableInTouchMode = true
            requestFocus()
        }
    }

    // Remembered-captions plumbing + audio-language switching state.
    val playbackPrefs = remember {
        (context.applicationContext as? DtApplication)?.playbackPrefs
    }
    val initialCaptionsOn = remember(url) {
        (if (rememberCaptions) playbackPrefs?.captionsOn() else null) ?: captionsDefaultOn
    }
    // Live caption on/off, kept in sync by the player's onTracksChanged so the
    // options panel can show "Captions: On/Off" and toggle it.
    var captionsShown by remember(url) { mutableStateOf(initialCaptionsOn) }
    // Dynamic HLS can expose a DVR window only after the first playlist
    // refresh. Keep a state bit so the remote can reach that window even when
    // Media3 collapses the live scrubber on a particular box.
    var liveDvrAvailable by remember(url) { mutableStateOf(false) }
    // Brief "press ▲ for options" hint at playback start (discoverability).
    var hintVisible by remember(url) { mutableStateOf(true) }
    // Audio switch: when the user cycles languages we swap [effectiveAudioUrl]
    // and capture the current position into [resumeAtMs] so the rebuilt player
    // (keyed on the audio URL) resumes exactly where it left off.
    var audioOverrideUrl by remember(url) { mutableStateOf<String?>(null) }
    val effectiveAudioUrl = audioOverrideUrl ?: audioUrl
    // The pre-built audio DASH manifest matches only the DEFAULT audio track.
    // Once the user switches language we have no manifest for the new track, so
    // it plays progressively (audio is small — far less throttle-prone than
    // video, which keeps its DASH manifest regardless).
    val effectiveAudioManifest = if (audioOverrideUrl == null) audioDashManifest else null
    var resumeAtMs by remember(url) { mutableStateOf(startPositionMs) }
    val rebufferTracker = remember(url, effectiveAudioUrl, retryNonce) {
        PlaybackRebufferTracker(windowMs = REBUFFER_BURST_WINDOW_MS)
    }

    // Player is hoisted out of the AndroidView factory so the progress
    // ticker + dispose handler below can read currentPosition off it. The
    // factory only attaches it to a PlayerView.
    // Live (YouTube live / Twitch) needs very different buffering than a
    // throttled VOD: a live stream's window is small, so the big VOD start-gate
    // can never be filled at the live edge and the player stalls forever in
    // STATE_BUFFERING until a manual seek moves it into the DVR window. Live
    // gets a small start buffer; VOD keeps the deep cushion.
    val live = isLive || twitchChannel != null
    fun updateLiveDvrState(exoPlayer: ExoPlayer) {
        liveDvrAvailable = live &&
            exoPlayer.isCurrentMediaItemSeekable &&
            exoPlayer.duration != C.TIME_UNSET &&
            exoPlayer.duration > 0
    }
    val player = remember(url, effectiveAudioUrl, retryNonce, playbackFailureReason) {
        val createdAtMs = SystemClock.elapsedRealtime()
        var reachedReadyForRebuffer = false
        var suppressRebufferUntilMs = 0L
        var rejectedShortPreview = false
        // Deep buffers (VOD): fixed-bitrate and HLS routes can briefly lose
        // throughput on a TV box, so keep a real cushion before and after a
        // rebuffer. This cannot make Wi-Fi faster; it gives the player time to
        // ride out short dips without presenting a reconnect state. Live uses a
        // small start-gate so it starts promptly behind the edge.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ if (live) 8_000 else 45_000,
                /* maxBufferMs = */ if (live) 50_000 else 180_000,
                // Keep the deep VOD cushion above, but do not make every
                // manual 10-second seek wait for a long refill before
                // resuming. Media3 uses this gate for user-action seeks and
                // initial startup; the larger post-rebuffer gate below still
                // protects normal playback from short network dips.
                /* bufferForPlaybackMs = */ if (live) 1_500 else 3_000,
                /* bufferForPlaybackAfterRebufferMs = */ if (live) 2_000 else 8_000,
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val exoPlayer = ExoPlayer.Builder(context)
            .setRenderersFactory(LegacySubtitleRenderersFactory(context))
            .setLoadControl(loadControl)
            // ±10s jumps for the controller's rewind/fast-forward buttons
            // (and D-pad seek) instead of Media3's 5s/15s defaults.
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()

        fun rejectShortPreviewIfNeeded(): Boolean {
            if (live || rejectedShortPreview) return rejectedShortPreview
            val duration = exoPlayer.duration
            if (!isRejectedPreviewDuration(duration, expectedDurationMs)) return false

            rejectedShortPreview = true
            val reason = shortPreviewFailureMessage(duration, expectedDurationMs)
            exoPlayer.playWhenReady = false
            rebufferChoiceVisible = false
            optionsOpen = false
            DebugLog.w(
                "DtPlayer",
                "rejecting short preview duration=${duration}ms host=${Uri.parse(url).host.orEmpty()}",
            )
            val fallback = onPlaybackErrorCb
            if (fallback != null) {
                // A preview is not a recoverable playback position. The next
                // candidate must start from zero, and the reason travels with
                // the callback so an exhausted chain can explain the exact
                // rejection instead of showing a generic source error.
                fallback(0L, reason)
            } else {
                playbackError = reason
            }
            return true
        }

        exoPlayer.apply {
                // Make the native route's initial audio state explicit. The
                // viewer can still mute it later through the player controls.
                volume = 1f
                // HLS's default closest-sync seek can round a resume/recovery
                // target by a keyframe. Exact seeks prevent that from looking
                // like a random one-to-two-second jump. The player still
                // decodes from the preceding keyframe internally.
                setSeekParameters(SeekParameters.EXACT)
                preferredAudioLanguage?.let { language ->
                    trackSelectionParameters = trackSelectionParameters.buildUpon()
                        .setPreferredAudioLanguage(language)
                        .build()
                }
                setMediaSource(
                    buildMediaSource(
                        url, streamKind, subtitles, headers, effectiveAudioUrl, initialCaptionsOn, live,
                        videoDashManifest = dashManifest,
                        audioDashManifest = effectiveAudioManifest,
                    ),
                )
                addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        DebugLog.i(
                            "DtPlayer",
                            "first frame after ${SystemClock.elapsedRealtime() - createdAtMs}ms " +
                                "host=${Uri.parse(url).host.orEmpty()}",
                        )
                    }

                    override fun onIsLoadingChanged(isLoading: Boolean) {
                        DebugLog.d(
                            "DtPlayer",
                            "loading=$isLoading state=${playbackStateName(exoPlayer.playbackState)} " +
                                "pos=${exoPlayer.currentPosition.coerceAtLeast(0L)} " +
                                "buffered=${exoPlayer.bufferedPosition.coerceAtLeast(0L)}",
                        )
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        DebugLog.d(
                            "DtPlayer",
                            "playing=$isPlaying state=${playbackStateName(exoPlayer.playbackState)} " +
                                "pos=${exoPlayer.currentPosition.coerceAtLeast(0L)}",
                        )
                    }

                    override fun onPositionDiscontinuity(
                        oldPosition: Player.PositionInfo,
                        newPosition: Player.PositionInfo,
                        reason: Int,
                    ) {
                        if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                            suppressRebufferUntilMs =
                                SystemClock.elapsedRealtime() + SEEK_REBUFFER_SUPPRESS_MS
                        }
                        val deltaMs = newPosition.positionMs - oldPosition.positionMs
                        // Natural HLS progression does not generate a position
                        // discontinuity. Record every explicit jump so a box
                        // report can distinguish a seek/intro skip from a
                        // provider timestamp gap or decoder correction.
                        DebugLog.w(
                            "DtPlayer",
                            "position discontinuity delta=${deltaMs}ms reason=$reason " +
                                "from=${oldPosition.positionMs} to=${newPosition.positionMs}",
                        )
                    }

                    // Persist the user's CC choice (YouTube only) so it sticks
                    // across videos. Fires on the initial selection too — that
                    // just re-saves the current value, which is harmless.
                    override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                        val textOn = tracks.groups.any {
                            it.type == C.TRACK_TYPE_TEXT && it.isSelected
                        }
                        captionsShown = textOn
                        // Persist the choice across videos (YouTube only).
                        if (rememberCaptions) playbackPrefs?.setCaptionsOn(textOn)
                    }

                    // Dynamic HLS timelines can become seekable only after the
                    // first playlist refresh. Re-check after every timeline
                    // and playback-state change.
                    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                        updateLiveDvrState(exoPlayer)
                        rejectShortPreviewIfNeeded()
                    }

                    // Surface fatal failures instead of sitting on a black
                    // screen — the native player has no mirror-walk, so the
                    // useful move is to tell the user and bounce them back.
                    override fun onPlayerError(error: PlaybackException) {
                        val position = exoPlayer.currentPosition.coerceAtLeast(0L)
                        val duration = exoPlayer.duration
                        val stablePlayback = hasStablePlayback(
                            reachedReady = reachedReadyForRebuffer,
                            positionMs = position,
                        )
                        DebugLog.e(
                            "DtPlayer",
                            "error=${error.errorCodeName} position=$position " +
                                "state=${playbackStateName(exoPlayer.playbackState)} " +
                                "stable=$stablePlayback",
                        )
                        findHttpResponseFailure(error)?.let { failure ->
                            Log.e(
                                "DtPlayer",
                                "Playback HTTP ${failure.responseCode} at ${failure.dataSpec.uri.host}${failure.dataSpec.uri.path}",
                            )
                        }
                        if (position > 0L) {
                            onProgressCb(position, if (duration > 0L) duration else 0L)
                        }
                        // A source that fails before it becomes stable may use
                        // the route fallback. Once the viewer has actually
                        // watched it, keep this player in place and show a
                        // focusable error instead of replacing the player
                        // mid-watch with a black screen or a new provider.
                        val fallback = onPlaybackErrorCb
                        rebufferChoiceVisible = false
                        optionsOpen = false
                        if (fallback != null && !stablePlayback) {
                            fallback(position, null)
                        } else {
                            playbackError = nativePlaybackErrorMessage(error, stablePlayback)
                        }
                    }

                    // Auto-play next: when the episode finishes, let the host
                    // resolve + play the next one. No-op for movies / last
                    // episode / live (the host guards on episode context).
                    override fun onPlaybackStateChanged(state: Int) {
                        updateLiveDvrState(exoPlayer)
                        if (rejectShortPreviewIfNeeded()) return
                        val now = SystemClock.elapsedRealtime()
                        if (state == Player.STATE_READY) {
                            reachedReadyForRebuffer = true
                        } else if (
                            state == Player.STATE_BUFFERING &&
                            reachedReadyForRebuffer &&
                            exoPlayer.playWhenReady &&
                            now >= suppressRebufferUntilMs
                        ) {
                            rebufferTracker.record(now)
                            DebugLog.w(
                                "DtPlayer",
                                "rebuffer event count=${rebufferTracker.recentCount(now)} " +
                                    "pos=${exoPlayer.currentPosition.coerceAtLeast(0L)} " +
                                    "buffered=${exoPlayer.bufferedPosition.coerceAtLeast(0L)}",
                            )
                        }
                        DebugLog.i(
                            "DtPlayer",
                            "state=${playbackStateName(state)} loading=${exoPlayer.isLoading} " +
                                "pos=${exoPlayer.currentPosition.coerceAtLeast(0L)} " +
                                "buffered=${exoPlayer.bufferedPosition.coerceAtLeast(0L)}",
                        )
                        if (state == Player.STATE_ENDED) onEndedCb()
                    }
                })
                if (resumeAtMs > 0) seekTo(resumeAtMs)
                prepare()
                // A route-level failure reason is an intentionally paused
                // terminal state (for example, every candidate was only a
                // short preview). Do not let the freshly-created player start
                // underneath the focusable error overlay.
                playWhenReady = playbackFailureReason.isNullOrBlank()
            }
    }

    // WebView playback can click a provider's own "Skip Intro" control, but
    // native HLS has no DOM to drive. Use only verified provider chapter data;
    // never guess a title-wide timestamp. This runs on every rebuilt player so
    // Retry and same-position recovery retain the behavior.
    LaunchedEffect(player, introStartMs, introEndMs) {
        val startMs = introStartMs ?: return@LaunchedEffect
        val endMs = introEndMs ?: return@LaunchedEffect
        if (endMs <= startMs) return@LaunchedEffect
        var skipped = false
        while (isActive) {
            delay(INTRO_SKIP_POLL_INTERVAL_MS)
            val position = player.currentPosition.coerceAtLeast(0L)
            if (position >= endMs) {
                skipped = true
            } else if (!skipped && player.isPlaying && position >= startMs) {
                val duration = player.duration
                val target = if (duration > 0L) endMs.coerceAtMost(duration) else endMs
                player.seekTo(target)
                skipped = true
                recoveryNotice = "Intro skipped"
            }
        }
    }

    // Media3 does not always surface a terminal error when a TV box cannot
    // reach a provider's manifest/segments. The route-level fallback still
    // needs a signal in that case, but only after the provider's normal start
    // window has elapsed. A READY player is left alone, even if the user later
    // pauses it manually.
    LaunchedEffect(player, startupFallbackDelayMs) {
        val delayMs = startupFallbackDelayMs ?: return@LaunchedEffect
        delay(delayMs)
        if (player.playbackState != Player.STATE_READY &&
            player.playbackState != Player.STATE_ENDED
        ) {
            val position = player.currentPosition.coerceAtLeast(0L)
            // This timer belongs to startup only. A resumed episode can still
            // be BUFFERING when the timer fires even though the viewer has
            // already watched this source for minutes. Never replace that
            // player from a stale startup timer; the stall watchdog owns the
            // post-start failure path and keeps the current source selected.
            if (position >= STABLE_PLAYBACK_POSITION_MS) {
                DebugLog.w(
                    "DtPlayer",
                    "ignoring startup timeout after stable playback position=$position",
                )
            } else if (onPlaybackErrorCb != null) {
                onPlaybackErrorCb?.invoke(position, null)
            } else {
                playbackError = "Startup timed out before the source began playback."
            }
        }
    }

    // A segment request can freeze in BUFFERING (or a decoder can stop
    // advancing) without ExoPlayer emitting onPlayerError. Once playback has
    // reached READY, retry the current source twice and then hand the current
    // position to the route fallback. This covers the long-video freeze and
    // stale-live-playlist cases without interfering with an intentional pause.
    LaunchedEffect(player, live) {
        var lastPositionMs = player.currentPosition.coerceAtLeast(0L)
        var lastBufferedPositionMs = player.bufferedPosition.coerceAtLeast(lastPositionMs)
        var lastProgressAt = SystemClock.elapsedRealtime()
        var lastBufferedProgressAt = lastProgressAt
        var recoveryAttempts = 0
        var reachedReady = false

        while (isActive) {
            delay(STALL_POLL_INTERVAL_MS)
            val state = player.playbackState
            val position = player.currentPosition.coerceAtLeast(0L)
            val bufferedPosition = player.bufferedPosition.coerceAtLeast(position)
            val bufferedAheadMs = (bufferedPosition - position).coerceAtLeast(0L)
            val now = SystemClock.elapsedRealtime()

            if (state == Player.STATE_READY) reachedReady = true
            if (position > lastPositionMs + 250L) {
                lastPositionMs = position
                lastProgressAt = now
                recoveryAttempts = 0
            } else if (position != lastPositionMs) {
                lastPositionMs = position
            }
            val bufferProgressed = bufferedPosition > lastBufferedPositionMs + BUFFER_PROGRESS_STEP_MS
            if (bufferProgressed) {
                lastBufferedPositionMs = bufferedPosition
                lastBufferedProgressAt = now
            }

            // playWhenReady is false for a real user pause. Reset the clock so
            // resuming later does not immediately trigger a false recovery.
            if (!player.playWhenReady || state == Player.STATE_ENDED || !reachedReady) {
                if (!player.playWhenReady) {
                    lastProgressAt = now
                    recoveryAttempts = 0
                }
                continue
            }

            val bufferStillGrowing = !live &&
                state == Player.STATE_BUFFERING &&
                bufferedAheadMs >= MIN_BUFFER_FOR_GROWTH_WAIT_MS &&
                now - lastBufferedProgressAt < BUFFER_GROWTH_GRACE_MS
            if (bufferStillGrowing) {
                // A slow HLS download is not a dead player. Let LoadControl keep
                // filling the buffer instead of re-preparing the same route.
                lastProgressAt = now
                continue
            }

            val timeoutMs = if (live) LIVE_STALL_TIMEOUT_MS else VOD_STALL_TIMEOUT_MS

            // A route can keep advancing while still rebuffering often enough
            // to be visibly broken. The long non-progress watchdog cannot see
            // that pattern because every brief recovery resets lastProgressAt.
            // After READY, give the viewer a choice for this pattern; the long
            // watchdog below still owns automatic recovery for no progress.
            val rebufferBurst = !live &&
                !allowRecoverableRebufferingState.value &&
                rebufferTracker.recentCount(now) >= REBUFFER_BURST_LIMIT
            if (rebufferBurst) {
                val resumePosition = position
                if (resumePosition > 0L) {
                    val duration = player.duration
                    onProgressCb(resumePosition, if (duration > 0L) duration else 0L)
                }
                // Repeated short stalls are not proof that the route is dead:
                // the playhead may still be advancing and the user may prefer
                // to wait rather than change language/source. Stop counting
                // this burst and put the choice in a focusable Compose layer.
                // The long no-progress watchdog below remains responsible for
                // genuinely stalled playback.
                rebufferChoicePositionMs = resumePosition
                rebufferChoiceVisible = true
                optionsOpen = false
                rebufferTracker.clear()
                DebugLog.w(
                    "DtPlayer",
                    "rebuffer burst count=${REBUFFER_BURST_LIMIT} " +
                        "prompting user position=$resumePosition buffered=$bufferedPosition",
                )
                continue
            }

            if (now - lastProgressAt < timeoutMs) continue

            val resumePosition = position
            val duration = player.duration
            if (resumePosition > 0L) {
                onProgressCb(resumePosition, if (duration > 0L) duration else 0L)
            }

            if (recoveryAttempts < MAX_STALL_RECOVERY_ATTEMPTS) {
                recoveryAttempts++
                val hasBufferedRecoveryPath = !live && bufferedAheadMs >= HEALTHY_BUFFER_AHEAD_MS
                val retainBufferedPath = hasBufferedRecoveryPath && recoveryAttempts == 1
                recoveryNotice = when {
                    live -> "Reconnecting live stream…"
                    retainBufferedPath -> "Resuming playback…"
                    hasBufferedRecoveryPath -> "Resetting playback…"
                    state == Player.STATE_BUFFERING -> "Waiting for stream data…"
                    else -> "Reconnecting…"
                }
                DebugLog.w(
                    "DtPlayer",
                    "stall recovery attempt=$recoveryAttempts state=${playbackStateName(state)} " +
                        "position=$resumePosition buffered=$bufferedPosition " +
                        "bufferAhead=$bufferedAheadMs bufferProgressed=$bufferProgressed " +
                            "mode=${if (retainBufferedPath) "buffered-seek" else "reprepare"}",
                )
                runCatching {
                    if (retainBufferedPath) {
                        // The old path re-prepared even when tens of seconds
                        // were already buffered, which discarded the healthy
                        // cushion and caused the visible reconnect loop. A
                        // precise in-buffer seek nudges a stuck renderer while
                        // retaining the downloaded media.
                        player.seekTo(resumePosition)
                    } else {
                        // For a genuinely empty/expired buffer, re-prepare the
                        // existing source. Media3 1.5 does not expose a public
                        // retry() method; prepare() is the supported path.
                        rebufferTracker.clear()
                        player.prepare()
                        if (live) player.seekToDefaultPosition() else player.seekTo(resumePosition)
                    }
                    player.playWhenReady = true
                }
                lastProgressAt = now
                continue
            }

            val stablePlayback = hasStablePlayback(
                reachedReady = reachedReady,
                positionMs = resumePosition,
            )
            val fallback = onPlaybackErrorCb
            if (fallback != null && !stablePlayback && bufferedAheadMs < HEALTHY_BUFFER_AHEAD_MS) {
                fallback(resumePosition, null)
            } else if (bufferedAheadMs >= HEALTHY_BUFFER_AHEAD_MS) {
                playbackError =
                    "The stream buffered successfully, but the device decoder stopped. Retry resets playback at " +
                        "the current position."
            } else {
                playbackError = stalledPlaybackMessage(live, resumePosition, stablePlayback)
            }
            break
        }
    }

    fun seekLiveBy(deltaMs: Long) {
        val duration = player.duration
        val rawTarget = (player.currentPosition + deltaMs).coerceAtLeast(0L)
        val target = if (duration != C.TIME_UNSET && duration > 0) {
            rawTarget.coerceAtMost(duration)
        } else {
            rawTarget
        }
        player.seekTo(target)
    }

    DisposableEffect(url) {
        monitor?.setActiveHost(url)
        onDispose { monitor?.setActiveHost(null) }
    }

    // Apply the chosen playback speed (and re-apply if the player is rebuilt).
    LaunchedEffect(player, speedIdx) {
        runCatching { player.setPlaybackSpeed(SPEEDS[speedIdx]) }
    }

    // Auto-hide the options hint a few seconds in.
    LaunchedEffect(url) { delay(5_000); hintVisible = false }

    // Keep the recovery message brief and non-blocking. It is useful feedback
    // on a TV where the native controller may be hidden while a retry runs.
    LaunchedEffect(recoveryNotice) {
        if (recoveryNotice != null) {
            delay(2_000)
            recoveryNotice = null
        }
    }

    fun continueOnCurrentSource() {
        // A user decision is scoped to this URL/retry instance. It lets a
        // watchable-but-annoying route continue without reopening the prompt
        // after every small buffering recovery.
        allowRecoverableRebuffering = true
        rebufferChoiceVisible = false
        rebufferTracker.clear()
        player.playWhenReady = true
        recoveryNotice = "Continuing on this source"
        restorePlayerFocus()
    }

    fun trySameLanguageSource() {
        val position = rebufferChoicePositionMs.coerceAtLeast(player.currentPosition.coerceAtLeast(0L))
        rebufferChoiceVisible = false
        recoveryNotice = "Trying another same-language source…"
        onPlaybackErrorCb?.invoke(position, null)
    }

    val activePlayerState = rememberUpdatedState(player)
    val optionsOpenState = rememberUpdatedState(optionsOpen)
    val playbackErrorState = rememberUpdatedState(playbackError)

    // Route D-pad UP (while this player is on screen) to the options panel.
    // Intercepted at the Activity because PlayerView eats D-pad keys first.
    // Returns true (consume + open) only when the panel is closed; while it's
    // open, UP passes through so Compose can navigate the panel's chips.
    DisposableEffect(Unit) {
        val activity = context.findActivity()
        activity?.playerOptionsHandler = {
            if (optionsOpen) false else { optionsOpen = true; true }
        }
        activity?.playerTransportHandler = { event ->
            if (optionsOpenState.value ||
                playbackErrorState.value != null ||
                rebufferChoiceOpenState.value
            ) {
                false
            } else {
                val currentPlayer = activePlayerState.value
                when (event.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT,
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        // A tap remains one exact 10-second jump. Android TV
                        // also emits repeat ACTION_DOWN events while the
                        // remote button is held; consume those at a bounded
                        // rate so an intro can be crossed with one hold
                        // instead of a long series of individual taps.
                        val nowMs = SystemClock.elapsedRealtime()
                        val shouldSeek = event.action == android.view.KeyEvent.ACTION_DOWN &&
                            (event.repeatCount == 0 ||
                                nowMs - lastSeekHandledAtMs >= SEEK_REPEAT_INTERVAL_MS)
                        if (shouldSeek) {
                            lastSeekHandledAtMs = nowMs
                            if (event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT) {
                                currentPlayer.seekForRemote(-10_000L)
                                recoveryNotice = "−10 seconds"
                            } else {
                                currentPlayer.seekForRemote(10_000L)
                                recoveryNotice = "+10 seconds"
                            }
                            // Do not let Media3 move focus into its time bar or
                            // action buttons. The app-level seek feedback keeps
                            // the remote on the video surface.
                            playerViewRef?.hideController()
                            playerViewRef?.requestFocus()
                        }
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                    android.view.KeyEvent.KEYCODE_ENTER,
                    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
                    android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (event.action == android.view.KeyEvent.ACTION_DOWN &&
                            event.repeatCount == 0
                        ) {
                            val wasPlaying = currentPlayer.isPlaying
                            if (wasPlaying) currentPlayer.pause() else currentPlayer.play()
                            recoveryNotice = if (wasPlaying) "Paused" else "Playing"
                            playerViewRef?.hideController()
                            playerViewRef?.requestFocus()
                        }
                        true
                    }
                    android.view.KeyEvent.KEYCODE_MEDIA_PLAY -> {
                        if (event.action == android.view.KeyEvent.ACTION_DOWN &&
                            event.repeatCount == 0
                        ) currentPlayer.play()
                        true
                    }
                    android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                        if (event.action == android.view.KeyEvent.ACTION_DOWN &&
                            event.repeatCount == 0
                        ) currentPlayer.pause()
                        true
                    }
                    else -> false
                }
            }
        }
        onDispose {
            activity?.playerOptionsHandler = null
            activity?.playerTransportHandler = null
        }
    }

    // Periodically persist resume position while actually playing.
    LaunchedEffect(player) {
        while (true) {
            delay(PROGRESS_SAVE_INTERVAL_MS)
            val pos = player.currentPosition
            val dur = player.duration
            if (player.isPlaying && pos > 0) {
                onProgressCb(pos, if (dur > 0) dur else 0)
            }
        }
    }

    // Final save + release on leaving the screen.
    DisposableEffect(player) {
        val activity = context.findActivity()
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val pos = player.currentPosition
            val dur = player.duration
            if (pos > 0) onProgressCb(pos, if (dur > 0) dur else 0)
            player.release()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Row(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        this.player = player
                        // Keep Android TV from launching its screen saver/home
                        // overlay during a quiet live stream or paused VOD.
                        keepScreenOn = true
                        useController = true
                        controllerAutoShow = true
                        controllerShowTimeoutMs = CONTROLLER_TIMEOUT_MS
                        setShowNextButton(false)
                        setShowPreviousButton(false)
                        // CC button toggles the subtitle track (when present).
                        setShowSubtitleButton(subtitles.isNotEmpty())
                        playerViewRef = this
                    }
                },
                update = { view -> view.player = player },
                onRelease = { view ->
                    view.player = null
                    if (playerViewRef === view) playerViewRef = null
                },
            )
            // Discoverability hint: tell the user UP opens the options panel.
            if (hintVisible && !optionsOpen) {
                Text(
                    text = "▲ audio · captions · speed",
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 16.dp)
                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }

            // Options panel — opened by D-pad UP, grabs focus so it's reliably
            // remote-navigable (the transport controller keeps play/pause/seek
            // + CC). BACK or DOWN closes it and hands focus back to the player.
            if (optionsOpen) {
                BackHandler(enabled = true) {
                    optionsOpen = false
                    playerViewRef?.requestFocus()
                }
                val panelFocus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { panelFocus.requestFocus() } }

                // Build the visible options in order; the first one gets initial
                // focus. Live DVR controls come first so a current broadcast
                // remains rewindable when the native live time bar is hidden.
                val rows = buildList<@Composable (Modifier) -> Unit> {
                    if (live && liveDvrAvailable) {
                        add { m ->
                            PlayerChip("DVR: start", modifier = m) {
                                player.seekTo(0L)
                            }
                        }
                        add { m ->
                            PlayerChip("DVR: -30 min", modifier = m) {
                                seekLiveBy(-30 * 60 * 1_000L)
                            }
                        }
                        add { m ->
                            PlayerChip("DVR: +30 min", modifier = m) {
                                seekLiveBy(30 * 60 * 1_000L)
                            }
                        }
                        add { m ->
                            PlayerChip("Go live", modifier = m) {
                                player.seekToDefaultPosition()
                            }
                        }
                    }
                    if (audioTracks.size > 1) {
                        val curIdx = audioTracks.indexOfFirst { it.url == effectiveAudioUrl }
                            .let { if (it < 0) 0 else it }
                        add { m ->
                            PlayerChip("Audio: ${audioTracks[curIdx].label}", modifier = m) {
                                val next = (curIdx + 1) % audioTracks.size
                                resumeAtMs = player.currentPosition.coerceAtLeast(0)
                                audioOverrideUrl = audioTracks[next].url
                                Toast.makeText(
                                    context, "Audio: ${audioTracks[next].label}", Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    }
                    if (subtitles.isNotEmpty()) {
                        add { m ->
                            PlayerChip(
                                if (captionsShown) "Captions: On" else "Captions: Off",
                                modifier = m,
                            ) {
                                val turnOn = !captionsShown
                                player.trackSelectionParameters =
                                    player.trackSelectionParameters.buildUpon()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !turnOn)
                                        .apply {
                                            if (turnOn) {
                                                setPreferredTextLanguage(
                                                    subtitles.first().language,
                                                )
                                            }
                                        }
                                        .build()
                            }
                        }
                    }
                    add { m ->
                        PlayerChip(speedLabel(SPEEDS[speedIdx]), modifier = m) {
                            speedIdx = (speedIdx + 1) % SPEEDS.size
                        }
                    }
                    if (twitchChannel != null) {
                        add { m ->
                            PlayerChip(
                                if (chatOpen) "Fullscreen video" else "Show live chat",
                                modifier = m,
                            ) {
                                chatOpen = !chatOpen
                            }
                        }
                    }
                    if (showNextButton) {
                        add { m -> PlayerChip("Next Episode ▶|", modifier = m, onClick = onNext) }
                        add { m -> PlayerChip("⏮ Prev", modifier = m, onClick = onPrev) }
                    }
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 24.dp)
                        .background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(12.dp))
                        .padding(14.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rows.forEachIndexed { i, row ->
                        row(if (i == 0) Modifier.focusRequester(panelFocus) else Modifier)
                    }
                    Text(
                        text = "BACK to close",
                        color = Color.White.copy(alpha = 0.6f),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
        if (twitchChannel != null && chatOpen) {
            TwitchChatOverlay(
                channel = twitchChannel,
                onClose = { chatOpen = false },
                modifier = Modifier
                    .width(380.dp)
                    .fillMaxHeight(),
            )
        }
        }
        if (playbackError != null) {
            BackHandler(enabled = true) { onExitCb() }
        }
        playbackError?.let { reason ->
            val errorFocus = remember { FocusRequester() }
            LaunchedEffect(reason) {
                // PlayerView is a native focus owner and can keep swallowing
                // D-pad events after the error overlay is drawn. Release it,
                // then request focus after Compose has committed the chips.
                releasePlayerFocusForOverlay()
                delay(50)
                runCatching { errorFocus.requestFocus() }
                delay(150)
                runCatching { errorFocus.requestFocus() }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(10f)
                    .background(Color.Black.copy(alpha = 0.9f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(32.dp),
                ) {
                    Text(
                        text = "Playback could not continue",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                    )
                    Text(
                        text = "Source error: $reason",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.72f),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PlayerChip(
                            label = "Retry",
                            modifier = Modifier.focusRequester(errorFocus),
                        ) {
                            playbackError = null
                            retryNonce++
                            restorePlayerFocus()
                        }
                        if (onChangeSource != null) {
                            PlayerChip("Change source", onClick = onChangeSource)
                        }
                        PlayerChip("Back", onClick = onExitCb)
                    }
                }
            }
        }
        if (rebufferChoiceVisible && playbackError == null) {
            BackHandler(enabled = true) {
                // BACK dismisses the decision and keeps the current route. A
                // second BACK can then leave the player normally.
                continueOnCurrentSource()
            }
            LaunchedEffect(Unit) {
                // PlayerView is a native focus owner and otherwise keeps
                // swallowing the remote even though this overlay is visible.
                releasePlayerFocusForOverlay()
                delay(50)
                runCatching { rebufferChoiceFocus.requestFocus() }
                delay(150)
                runCatching { rebufferChoiceFocus.requestFocus() }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(10f)
                    .background(Color.Black.copy(alpha = 0.78f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(32.dp),
                ) {
                    Text(
                        text = "Stream is buffering",
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                    )
                    Text(
                        text = "Playback is still available, but this source has paused several times.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.72f),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PlayerChip(
                            label = "Keep watching",
                            modifier = Modifier.focusRequester(rebufferChoiceFocus),
                            onClick = ::continueOnCurrentSource,
                        )
                        PlayerChip("Retry", onClick = {
                            rebufferChoiceVisible = false
                            allowRecoverableRebuffering = false
                            retryNonce++
                            restorePlayerFocus()
                        })
                        if (onPlaybackErrorCb != null) {
                            PlayerChip("Try same language", onClick = ::trySameLanguageSource)
                        }
                        if (onChangeSource != null) {
                            PlayerChip("Change source", onClick = {
                                rebufferChoiceVisible = false
                                onChangeSource()
                            })
                        }
                        PlayerChip("Back", onClick = onExitCb)
                    }
                }
            }
        }
        recoveryNotice?.let { notice ->
            Text(
                text = notice,
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 16.dp, vertical = 9.dp),
            )
        }
    }
}

private fun findHttpResponseFailure(error: PlaybackException): HttpDataSource.InvalidResponseCodeException? {
    var cause: Throwable? = error
    while (cause != null) {
        if (cause is HttpDataSource.InvalidResponseCodeException) return cause
        cause = cause.cause
    }
    return null
}

private fun hasStablePlayback(reachedReady: Boolean, positionMs: Long): Boolean =
    reachedReady && positionMs >= STABLE_PLAYBACK_POSITION_MS

private fun nativePlaybackErrorMessage(error: PlaybackException, stablePlayback: Boolean): String {
    val http = findHttpResponseFailure(error)
    val detail = if (http != null) {
        "provider returned HTTP ${http.responseCode}"
    } else {
        "Media3 reported ${error.errorCodeName}"
    }
    return if (stablePlayback) {
        "This source stopped after playback had started ($detail). Retry stays on this source; " +
            "Change source chooses another route."
    } else {
        "Playback failed before the source became stable ($detail). Retry or choose another route."
    }
}

private fun stalledPlaybackMessage(live: Boolean, positionMs: Long, stablePlayback: Boolean): String {
    val elapsedSeconds = positionMs.coerceAtLeast(0L) / 1_000L
    val kind = if (live) "Live playback" else "This source"
    val phase = if (stablePlayback) "after playback had started" else "during startup"
    return "$kind stopped advancing $phase at ${elapsedSeconds}s after two recovery attempts. " +
        "Retry stays on this source; Change source chooses another route."
}

private fun playbackStateName(state: Int): String = when (state) {
    Player.STATE_IDLE -> "IDLE"
    Player.STATE_BUFFERING -> "BUFFERING"
    Player.STATE_READY -> "READY"
    Player.STATE_ENDED -> "ENDED"
    else -> "UNKNOWN($state)"
}

/**
 * Make remote skips feel immediate without changing resume or intro-marker
 * accuracy. Sync-point seeking lets Media3 start decoding from the nearest
 * keyframe for the user action; the player returns to exact seeking before
 * the next programmatic resume/marker seek.
 */
private fun ExoPlayer.seekForRemote(deltaMs: Long) {
    setSeekParameters(SeekParameters.CLOSEST_SYNC)
    try {
        if (deltaMs < 0L) seekBack() else seekForward()
    } finally {
        setSeekParameters(SeekParameters.EXACT)
    }
}

/** Walk the ContextWrapper chain to the hosting MainActivity (or null). */
private fun Context.findActivity(): MainActivity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is MainActivity) return c
        c = c.baseContext
    }
    return null
}

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

private fun speedLabel(s: Float): String =
    (if (s % 1f == 0f) s.toInt().toString() else s.toString()) + "× speed"

@Composable
private fun PlayerChip(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = modifier
            .focusable()
            .onFocusChanged { focused = it.isFocused },
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Black.copy(alpha = 0.55f),
            focusedContainerColor = Color.White.copy(alpha = 0.92f),
        ),
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(8.dp)),
    ) {
        Text(
            text = label,
            color = if (focused) Color.Black else Color.White,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

/**
 * Pick the right [MediaSource] factory for the stream type. HLS stays on
 * HlsMediaSource (live + VOD). MP4 / progressive containers go through
 * ProgressiveMediaSource. DASH manifests use DashMediaSource — needed for
 * YouTube where most modern videos no longer expose progressive streams.
 *
 * Any sideloaded [subtitles] are merged in as extra tracks via
 * MergingMediaSource so the standalone per-type factories (which don't
 * read MediaItem.subtitleConfigurations themselves) still surface them.
 *
 * DirectEmbed never reaches here (it routes to WebPlayer instead).
 */
@Suppress("DEPRECATION") // SingleSampleMediaSource still the simplest sideload path
private fun buildMediaSource(
    url: String,
    kind: StreamKind,
    subtitles: List<SubtitleTrack>,
    headers: Map<String, String> = emptyMap(),
    audioUrl: String? = null,
    // When true the subtitle track is flagged DEFAULT so ExoPlayer auto-shows
    // it (anime/movies, or YouTube when the user's remembered CC choice is ON).
    // When false the track is available but starts hidden — the CC button
    // toggles it (YouTube default).
    subtitleDefaultOn: Boolean = true,
    // Live broadcast: attach a live target offset + chunkless HLS prep so the
    // player starts ~15s behind the edge (where segments exist) instead of
    // stalling pinned at the live edge. Ignored for VOD.
    isLive: Boolean = false,
    // YouTube wrapped-progressive DASH manifests. When non-null the track plays
    // via DashMediaSource (ranged segment GETs) instead of a throttle-prone
    // open-ended progressive GET. On a parse/build failure we fall back to the
    // progressive path so playback still works.
    videoDashManifest: String? = null,
    audioDashManifest: String? = null,
): MediaSource {
    val httpFactory = DefaultHttpDataSource.Factory()
        // A weak or busy box connection can pause for several seconds without
        // being genuinely dead. Keep the segment request alive so the larger
        // VOD buffer can absorb the dip instead of turning it into a fatal
        // playback error.
        .setConnectTimeoutMs(15_000)
        .setReadTimeoutMs(30_000)
        .setUserAgent(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
        )
        .apply {
            if (headers.isNotEmpty()) setDefaultRequestProperties(headers)
        }
    // MegaPlay's HLS index currently emits absolute segment URLs on an
    // xhs*.sugevideo.xyz host that the Android TV resolver cannot reach. The
    // same path is served by the CDN host that supplied the master playlist.
    // Rewrite only that provider-specific segment host; all other providers
    // and all non-MegaPlay URLs pass through unchanged.
    val factory: DataSource.Factory = ResolvingDataSource.Factory(
        httpFactory,
        object : ResolvingDataSource.Resolver {
            override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
                val uri = dataSpec.uri
                val host = uri.host.orEmpty().lowercase()
                return if (host.endsWith(".sugevideo.xyz") && uri.path?.startsWith("/anime/") == true) {
                    dataSpec.withUri(
                        uri.buildUpon()
                            .authority("cdn.watching.onl")
                            .build(),
                    )
                } else {
                    dataSpec
                }
            }
        },
    )
    val (mime, builderFn) = when (kind) {
        StreamKind.Hls -> MimeTypes.APPLICATION_M3U8 to ::hlsSource
        StreamKind.Mp4 -> MimeTypes.VIDEO_MP4 to ::progressiveSource
        StreamKind.Dash -> MimeTypes.APPLICATION_MPD to ::dashSource
        StreamKind.DirectEmbed -> MimeTypes.VIDEO_MP4 to ::progressiveSource
    }
    val subConfigs = subtitles.map { st ->
        MediaItem.SubtitleConfiguration.Builder(Uri.parse(st.url))
            .setMimeType(st.mimeOverride ?: subtitleMime(st.url))
            .setLanguage(st.language)
            .setLabel(st.label)
            .setSelectionFlags(if (subtitleDefaultOn) C.SELECTION_FLAG_DEFAULT else 0)
            .build()
    }
    val item = MediaItem.Builder()
        .setUri(url)
        .setMimeType(mime)
        .setSubtitleConfigurations(subConfigs)
        .apply {
            if (isLive) {
                // Start ~15s behind the live edge — programmatically does what
                // the user's "seek into it and it plays" did. Ignored for VOD.
                setLiveConfiguration(
                    MediaItem.LiveConfiguration.Builder()
                        .setTargetOffsetMs(15_000)
                        .build(),
                )
            }
        }
        .build()
    val primary = when {
        // YouTube wrapped-progressive: play the video itag via DASH so ExoPlayer
        // makes ranged segment GETs (no googlevideo start-stall). Falls back to
        // the progressive source if the manifest can't be parsed.
        videoDashManifest != null ->
            dashSourceFromManifest(factory, videoDashManifest, item)
                ?: builderFn(factory, item)
        kind == StreamKind.Hls && isLive ->
            // Chunkless preparation lets a live HLS start without fetching every
            // segment first — faster, more reliable start on a laggy stream.
            HlsMediaSource.Factory(factory)
                // Keep HLS text tracks on the legacy parser to match the
                // external SingleSampleMediaSource path below. The custom
                // text renderer above is enabled for both paths.
                .experimentalParseSubtitlesDuringExtraction(false)
                .setAllowChunklessPreparation(true)
                .createMediaSource(item)
        else -> builderFn(factory, item)
    }
    // YouTube high-quality path: [url] is a video-only track and [audioUrl] is
    // the matching audio-only track. Merge them so ExoPlayer plays one video +
    // one audio track together (the only way past YouTube's 360p muxed cap).
    // The audio track gets the same DASH wrapping as the video when a manifest
    // is supplied; otherwise it plays progressively.
    val audioSource = audioUrl?.takeIf { it.isNotBlank() }?.let { au ->
        val audioItem = MediaItem.Builder().setUri(au).build()
        if (audioDashManifest != null) {
            dashSourceFromManifest(factory, audioDashManifest, audioItem)
                ?: ProgressiveMediaSource.Factory(factory).createMediaSource(audioItem)
        } else {
            ProgressiveMediaSource.Factory(factory).createMediaSource(audioItem)
        }
    }
    val subSources = subConfigs.map { cfg ->
        SingleSampleMediaSource.Factory(factory).createMediaSource(cfg, C.TIME_UNSET)
    }
    val extras = listOfNotNull(audioSource) + subSources
    if (extras.isEmpty()) return primary
    // A HLS VOD and a SingleSample subtitle source can publish slightly
    // different timeline offsets. The default merge performs a strict runtime
    // check and Media3 surfaces that as ERROR_CODE_FAILED_RUNTIME_CHECK before
    // the video ever starts. Align and clip the merged timelines when external
    // subtitles are present; this keeps the track selectable without deadening
    // the native route. Audio-only YouTube merges retain the old behavior.
    return if (subSources.isNotEmpty()) {
        MergingMediaSource(true, true, primary, *extras.toTypedArray())
    } else {
        MergingMediaSource(primary, *extras.toTypedArray())
    }
}

private fun subtitleMime(url: String): String = when {
    url.endsWith(".vtt", ignoreCase = true) -> MimeTypes.TEXT_VTT
    url.endsWith(".srt", ignoreCase = true) -> MimeTypes.APPLICATION_SUBRIP
    url.endsWith(".ass", ignoreCase = true) ||
        url.endsWith(".ssa", ignoreCase = true) -> MimeTypes.TEXT_SSA
    else -> MimeTypes.TEXT_VTT
}

private fun hlsSource(factory: DataSource.Factory, item: MediaItem): MediaSource =
    HlsMediaSource.Factory(factory)
        .experimentalParseSubtitlesDuringExtraction(false)
        .createMediaSource(item)

private fun progressiveSource(factory: DataSource.Factory, item: MediaItem): MediaSource =
    ProgressiveMediaSource.Factory(factory).createMediaSource(item)

private fun dashSource(factory: DataSource.Factory, item: MediaItem): MediaSource =
    DashMediaSource.Factory(factory).createMediaSource(item)

/**
 * Build a [DashMediaSource] from a pre-generated DASH manifest XML string (the
 * NewPipe YouTube wrapped-progressive manifest). The manifest embeds the
 * absolute googlevideo BaseURL, so the base [android.net.Uri] passed to the
 * parser is irrelevant. Returns null on any parse/build failure so the caller
 * can fall back to a progressive source rather than dead-ending playback.
 */
private fun dashSourceFromManifest(
    factory: DataSource.Factory,
    manifestXml: String,
    item: MediaItem,
): MediaSource? = runCatching {
    val manifest = DashManifestParser().parse(
        Uri.EMPTY,
        java.io.ByteArrayInputStream(manifestXml.toByteArray(Charsets.UTF_8)),
    )
    DashMediaSource.Factory(factory).createMediaSource(manifest, item)
}.getOrNull()
