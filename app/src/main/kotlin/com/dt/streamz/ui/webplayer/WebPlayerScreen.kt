package com.dt.streamz.ui.webplayer

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.dt.streamz.BuildConfig
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.tv.material3.Button
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.dt.streamz.DtApplication
import com.dt.streamz.adblock.HostBlocker
import com.dt.streamz.data.StreamSource
import com.dt.streamz.diag.DebugLog
import com.dt.streamz.playback.isRejectedPreviewDuration
import com.dt.streamz.playback.shortPreviewFailureMessage
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

private sealed interface LoadState {
    data object Loading : LoadState
    data object Loaded : LoadState
    data class Failed(val reason: String, val errorCode: Int = 0) : LoadState
}

private data class WebProgress(
    val positionMs: Long,
    val durationMs: Long,
)

private data class PlayerProbe(
    val signal: String,
    val durationMs: Long = 0L,
)

// Adaptive per-mirror timeouts. The first mirror is the reliability-ranked
// best, so it gets a generous window to load + start; every fallback after it
// is a less-likely server we want to fail FAST through. These shorter windows
// (plus best-first ordering + the dead-host skip) are what make a working
// title load quickly and a broken one give up in seconds instead of ~20s.
//
// FIRST_* = mirror 0 (best server); NEXT_* = any fallback mirror.
private const val FIRST_LOAD_TIMEOUT_MS = 12_000L
private const val NEXT_LOAD_TIMEOUT_MS = 6_000L

/**
 * VidNest's outer page can load while its client-side server lookup returns a
 * transient 404. Retry that page a small, bounded number of times before the
 * mirror walker gives up; an unbounded reload would trap the TV remote in a
 * spinner when the provider is genuinely offline.
 */
private const val VIDNEST_AUTO_RETRY_COUNT = 2

/**
 * After page-finished, how long to wait for actual media traffic
 * (.m3u8 / .ts / .mp4 / etc.) before deciding the embed is a dead wrapper.
 * The best server gets the full window to fetch player JS, decode the URL and
 * start the first segment; fallbacks are abandoned quickly.
 */
private const val FIRST_MEDIA_CHECK_MS = 12_000L
private const val NEXT_MEDIA_CHECK_MS = 6_000L

/**
 * If no player element of any kind shows up within this window after
 * page-finish, treat the mirror as a blank/dead wrapper and walk on —
 * instead of waiting the full media-check window.
 */
private const val FIRST_BLANK_CUTOFF_MS = 6_000L
private const val NEXT_BLANK_CUTOFF_MS = 3_500L

/** A visible player still has to start; never leave that state unbounded. */
private const val PENDING_PLAYBACK_GRACE_MS = 10_000L
private const val START_REQUEST_TIMEOUT_MS = 8_000L

/**
 * VidFast chooses its highest rendition when its `level` preference is
 * missing or set to Auto. That is commonly 1080p, which leaves too little
 * throughput headroom on the TV box. Preserve an existing explicit choice,
 * but make a fresh/Auto session start at the box-safe 720p level.
 */
private val PREPARE_VIDFAST_PLAYBACK_JS = """
    (function(){
      if (window.__dtVidfastPlaybackPrep) return;
      window.__dtVidfastPlaybackPrep = true;
      function apply(){
        try {
          var host = (location.hostname || '').toLowerCase();
          if (host !== 'vidfast.pro' && host !== 'vidfast.vc') return;
          var level = localStorage.getItem('level');
          if (!level || level.toLowerCase() === 'auto') localStorage.setItem('level', '720');
          var media = document.querySelectorAll('video');
          for (var i = 0; i < media.length; i++) media[i].preload = 'auto';
        } catch (e) {}
      }
      // The provider mounts its React player after the first document
      // callback, so retry only during startup rather than polling forever.
      [0, 150, 500, 1200, 2500, 5000].forEach(function(delayMs){
        setTimeout(apply, delayMs);
      });
    })();
""".trimIndent()

/**
 * VidNest owns the actual HTML5 player for the canonical anime route. Its
 * intro preference is safe to set before the React player mounts. For outro
 * and provider variants that expose a real skip button, click only a visible
 * control in the lower player area; never invent a timestamp or seek blindly.
 * The watcher is bounded and does not interfere with normal playback after
 * its startup window expires.
 */
private val AUTO_SKIP_INTRO_OUTRO_JS = """
    (function(){
      try {
        var host = (location.hostname || '').toLowerCase();
        if (host !== 'vidnest.fun' && host !== 'www.vidnest.fun' &&
            host.slice(-12) !== '.vidnest.fun') return;
        try { localStorage.setItem('vidnest-skip-intro', 'true'); } catch (e) {}
        if (window.__dtAutoSkipIntroOutro) return;
        window.__dtAutoSkipIntroOutro = true;

        var observer = null;
        var scanTimer = 0;
        var stopTimer = 0;
        var stopped = false;

        function visible(node) {
          try {
            var style = window.getComputedStyle(node);
            var rect = node.getBoundingClientRect();
            return style.display !== 'none' && style.visibility !== 'hidden' &&
              parseFloat(style.opacity || '1') > 0 && rect.width > 0 && rect.height > 0 &&
              rect.bottom >= 0 && rect.top <= window.innerHeight &&
              rect.top >= window.innerHeight * 0.4 && rect.left >= window.innerWidth * 0.25;
          } catch (e) { return false; }
        }

        function isSkipControl(node) {
          if (!visible(node)) return false;
          var aria = node.getAttribute('aria-label') || '';
          var title = node.getAttribute('title') || '';
          var text = (node.innerText || '').trim();
          var cls = String(node.className || '');
          var labels = (aria + ' ' + title + ' ' + text + ' ' + cls).toLowerCase();
          var skip = /skip\s+(intro|outro|opening|ending|recap)|skip\s+(op|ed)\b/i.test(labels);
          if (!skip) return false;
          // Do not click a large parent/container just because a child says
          // Skip. Exact text or an explicit accessibility/title label is safer.
          return /skip\s+(intro|outro|opening|ending|recap)|skip\s+(op|ed)\b/i.test(aria + ' ' + title) ||
            /^(skip\s+(intro|outro|opening|ending|recap)|skip\s+(op|ed))$/i.test(text) ||
            /skip/i.test(cls);
        }

        function scan() {
          if (stopped) return;
          try {
            var nodes = document.querySelectorAll('button,[role="button"],a,input[type="button"],[class*="skip"],[id*="skip"]');
            for (var i = 0; i < nodes.length; i++) {
              var node = nodes[i];
              if (!isSkipControl(node)) continue;
              var signature = String(node.getAttribute('aria-label') || '') + '|' +
                String(node.getAttribute('title') || '') + '|' +
                String((node.innerText || '').trim());
              if (node.__dtAutoSkipSignature === signature) continue;
              node.__dtAutoSkipSignature = signature;
              try { node.click(); } catch (e) {
                try { node.dispatchEvent(new MouseEvent('click', { bubbles: true })); } catch (x) {}
              }
            }
          } catch (e) {}
        }

        function stop() {
          if (stopped) return;
          stopped = true;
          if (observer) observer.disconnect();
          if (scanTimer) clearInterval(scanTimer);
          if (stopTimer) clearTimeout(stopTimer);
        }

        try {
          observer = new MutationObserver(scan);
          if (document.documentElement) observer.observe(document.documentElement, { childList: true, subtree: true });
        } catch (e) {}
        scan();
        scanTimer = setInterval(scan, 750);
        stopTimer = setTimeout(stop, 180000);
      } catch (e) {}
    })();
""".trimIndent()

// WebView embeds do not expose ExoPlayer's position callbacks. Polling the
// HTML5 media element keeps the saved position current without installing a
// JavaScript bridge into an untrusted third-party page.
private const val WEB_PROGRESS_SAVE_INTERVAL_MS = 2_000L

/**
 * WebView error codes that indicate the embed host itself is unreachable
 * (TCP reset, DNS failure, TLS handshake refused, etc.). When we hit one
 * of these AND we have a [WebPlayerScreen.fallbacks] list, walking to the
 * next mirror is almost always the right move — the user shouldn't have
 * to back out and re-pick because vidsrc.to's CDN got banned that hour.
 *
 * 200-class errors (HTTP 4xx/5xx delivered as content) won't reach
 * onReceivedError as main-frame errors, so we don't need to enumerate
 * those here.
 */
private val TRANSPORT_ERROR_CODES = setOf(
    android.webkit.WebViewClient.ERROR_HOST_LOOKUP,
    android.webkit.WebViewClient.ERROR_CONNECT,
    android.webkit.WebViewClient.ERROR_TIMEOUT,
    android.webkit.WebViewClient.ERROR_FAILED_SSL_HANDSHAKE,
    android.webkit.WebViewClient.ERROR_PROXY_AUTHENTICATION,
    android.webkit.WebViewClient.ERROR_IO,
    android.webkit.WebViewClient.ERROR_REDIRECT_LOOP,
    android.webkit.WebViewClient.ERROR_UNSUPPORTED_SCHEME,
    android.webkit.WebViewClient.ERROR_BAD_URL,
    android.webkit.WebViewClient.ERROR_UNKNOWN,
)

/**
 * Renders an embed (iframe-style) URL inside a WebView so episodes from
 * providers that surface an opaque embed link (vidsrc, 2embed, megacloud
 * etc.) can play without a per-host Kotlin extractor.
 *
 * Headers are per-source: each `StreamSource.headers` flows in via
 * [Route.WebPlayer] -> here. If no `Referer` is supplied, we default to
 * the embed's own origin, which is the safe baseline most embeds expect.
 *
 * Shows a retry/back overlay if the page doesn't finish loading in time
 * or if the main frame reports a network error — WebView
 * otherwise just sits blank, indistinguishable from buffering.
 */
@Composable
fun WebPlayerScreen(
    embedUrl: String,
    title: String = "",
    headers: Map<String, String> = emptyMap(),
    fallbacks: List<StreamSource> = emptyList(),
    // Some providers mark English captions DEFAULT even on their English Dub
    // route. Apply this only to the selected source; the provider controls
    // remain available so the user can turn captions back on.
    captionsDefaultOn: Boolean = true,
    // Resume context for HTML5 embeds. DirectEmbed pages are responsible for
    // their own media element, so WebPlayer applies this best-effort and
    // reports the position back to Continue Watching when the element exposes
    // currentTime/duration.
    startPositionMs: Long = 0,
    // Provider runtime metadata used to reject a short preview or incomplete
    // embed before it is presented as the full title.
    expectedDurationMs: Long? = null,
    onProgress: (positionMs: Long, durationMs: Long) -> Unit = { _, _ -> },
    // Related-video resolver for YouTube autoplay. Given the current videoId,
    // returns related IDs (most-relevant first). Only used for `ytembed://`
    // sources; null disables cycling.
    youtubeRelated: (suspend (String) -> List<String>)? = null,
    // Rich related videos (title + thumbnail) for the in-player "Up next"
    // rail the user opens with D-pad DOWN. YouTube-only; null hides the rail.
    youtubeRelatedResults: (suspend (String) -> List<com.dt.streamz.data.SearchResult>)? = null,
    // Records a video selected by autoplay or the native Up next rail with its
    // metadata, so the next recommendation refresh has the actual watch title.
    onYoutubeAutoplay: (videoId: String, title: String?, poster: String?) -> Unit = { _, _, _ -> },
    // Preferred autoplay handoff. DtApp uses this to probe related candidates
    // through the normal playable-source resolver before replacing the player.
    // The in-place resolver below remains as a fallback for standalone callers.
    onYoutubeAutoplayNext: ((videoId: String) -> Unit)? = null,
    // Episodic embed (TV/anime): show the D-pad control bar (press UP) with
    // Prev/Next-episode, and wire best-effort auto-play-next.
    showNextPrev: Boolean = false,
    onNext: () -> Unit = {},
    onPrev: () -> Unit = {},
    // Fired when a non-YouTube embed reports the video ended (best-effort,
    // via a postMessage listener). Used for auto-play-next on TV/anime.
    onEmbedEnded: () -> Unit = {},
    // Shown as a last-resort "Choose server" action on the failure overlay
    // when every ranked mirror failed. Null hides it (single source / YouTube).
    onPickServer: (() -> Unit)? = null,
    // Re-opens the Sub/Dub picker from the in-player control bar (D-pad UP).
    // Non-null only when this title actually has a Sub *and* a Dub variant, so
    // a user who started in the wrong audio can switch mid-watch instead of
    // being locked in by the remembered audio preference. Null hides it.
    onSwitchAudio: (() -> Unit)? = null,
    onExit: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as? DtApplication
    val blocker = app?.hostBlocker
    val monitor = app?.networkMonitor
    val serverStats = app?.serverStats
    val onProgressCb by rememberUpdatedState(onProgress)
    val onYoutubeAutoplayCb by rememberUpdatedState(onYoutubeAutoplay)
    val onYoutubeAutoplayNextCb by rememberUpdatedState(onYoutubeAutoplayNext)
    val resumeAtMs = startPositionMs.coerceAtLeast(0L)

    // Active mirror walks: 0 = original embedUrl, 1.. = fallbacks[i-1].
    var mirrorIndex by remember(embedUrl) { mutableStateOf(0) }
    val activeSource = remember(embedUrl, mirrorIndex, fallbacks, captionsDefaultOn) {
        if (mirrorIndex == 0) ActiveSource(embedUrl, headers, captionsDefaultOn)
        else fallbacks.getOrNull(mirrorIndex - 1)
            ?.let { ActiveSource(it.url, it.headers, it.captionsDefaultOn) }
            ?: ActiveSource(embedUrl, headers, captionsDefaultOn)
    }
    val activeUrl = activeSource.url
    val activeCaptionsDefaultOn = rememberUpdatedState(activeSource.captionsDefaultOn)
    val totalMirrors = 1 + fallbacks.size

    val effectiveHeaders = remember(activeUrl, activeSource.headers) {
        if (activeSource.headers.keys.any { it.equals("Referer", ignoreCase = true) })
            activeSource.headers
        else activeSource.headers + ("Referer" to defaultReferer(activeUrl))
    }

    // CRITICAL: these states must NOT be `remember(activeUrl)` because
    // the WebView factory captures their setters/getters in closures
    // (onMainFrameFinished, onResourceBlocked, onMainFrameStarted, etc.).
    // factory runs ONCE; on subsequent mirror advances the WebView is
    // reused and the closures still write to the original MutableState.
    // If we re-key these to activeUrl, every advance creates a *new*
    // MutableState that the closures can't see — Loaded never arrives,
    // mirror walker hits the 20s LOAD_TIMEOUT every time.
    // Reset these manually in LaunchedEffect(activeUrl) below instead.
    var loadState by remember { mutableStateOf<LoadState>(LoadState.Loading) }
    // A real <video> element can be present before a provider has received a
    // user gesture. Keep that mirror on screen and expose a D-pad start action
    // instead of silently walking to a known-bad fallback.
    var pendingPlayback by remember { mutableStateOf(false) }
    // True after the user presses Start playback. Keep the pending state until
    // a real media/video-ready signal arrives so a failed play() cannot turn
    // into a permanent black spinner.
    var playbackStartRequested by remember { mutableStateOf(false) }
    // Keep the last verified short duration across mirror advances so an
    // exhausted chain can explain that a provider returned a preview instead
    // of hiding the useful reason behind a generic network error.
    var lastShortPreviewDurationMs by remember(embedUrl) { mutableStateOf<Long?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var chromeClientRef by remember { mutableStateOf<FullscreenChromeClient?>(null) }
    var attempt by remember(activeUrl) { mutableStateOf(0) }
    val blockedHosts = remember { mutableStateListOf<String>() }
    var mainFrameHost by remember { mutableStateOf<String?>(hostOf(activeUrl)) }
    // The normal blocker remains active while playback runs. Media paths and
    // known stream CDNs are allowlisted below, while ad and unsafe hosts stay
    // filtered so a late provider request cannot replace the selected title.

    // True while the active mirror is our hosted YouTube embed (`ytembed://`).
    // Drives the D-pad handler: on our own wrapper page we seek via the
    // IFrame API; on cross-origin embeds we can only let the key through.
    // Held as a State object (not a delegate) so the WebView's key listener —
    // captured once in the factory — reads the live value.
    val ytEmbedActive = remember { mutableStateOf(activeUrl.startsWith(YT_EMBED_SCHEME)) }
    // YouTube autoplay cycle bookkeeping: the video currently playing in the
    // embed (starts as the source's id, then follows each loadVideoById) and
    // the set already played this session so related-video walks don't repeat.
    val ytScope = rememberCoroutineScope()
    val ytCurrentId = remember { mutableStateOf<String?>(null) }
    val ytSeen = remember { mutableSetOf<String>() }
    val ytAutoplayInFlight = remember { AtomicBoolean(false) }
    // Tracks what URL/embed we've actually told the WebView to load. We can't
    // rely on `webView.url` for this: a `ytembed://` source is loaded via
    // loadDataWithBaseURL, after which webView.url is the base origin, not the
    // source key — so the naive `wv.url != activeUrl` reload guard would loop.
    var lastLoadedUrl by remember { mutableStateOf<String?>(null) }

    /**
     * VidNest renders an error state from a client-side server lookup even
     * when the outer document returned HTTP 200. Reload that exact route with
     * a cache-busting query a couple of times so a transient upstream 404 can
     * recover without making the user press Retry. The URL is still the
     * canonical route; the query is only a reload key and is ignored by the
     * provider's route handler.
     */
    fun retryVidNest(webView: WebView, reason: String): Boolean {
        if (!isVidNestUrl(activeUrl) || attempt >= VIDNEST_AUTO_RETRY_COUNT) return false
        val nextAttempt = attempt + 1
        val retryUrl = vidNestRetryUrl(activeUrl, nextAttempt)
        DebugLog.w(
            TAG,
            "retry VidNest attempt=$nextAttempt/$VIDNEST_AUTO_RETRY_COUNT reason=$reason url=${truncUrl(activeUrl)}",
        )
        attempt = nextAttempt
        lastShortPreviewDurationMs = null
        loadState = LoadState.Loading
        blockedHosts.clear()
        webView.stopLoading()
        lastLoadedUrl = activeUrl
        webView.loadUrl(retryUrl, effectiveHeaders)
        return true
    }

    // In-player "Up next" rail (YouTube). `relatedList` is loaded for the
    // currently-playing video; `railVisible` is toggled by D-pad DOWN. The
    // rail is native Compose, so while it's focused the WebView's key
    // listener is dormant — Left/Right move between cards instead of seeking.
    var relatedList by remember { mutableStateOf<List<com.dt.streamz.data.SearchResult>>(emptyList()) }
    var railVisible by remember { mutableStateOf(false) }
    val railFocus = remember { FocusRequester() }

    // Netflix-style D-pad control bar (Prev/Next episode + Back), opened with
    // DPAD_UP on episodic embeds. Native Compose, owns focus while shown.
    var controlsVisible by remember { mutableStateOf(false) }
    val controlsFocus = remember { FocusRequester() }
    LaunchedEffect(controlsVisible) {
        if (controlsVisible) {
            delay(60)
            runCatching { controlsFocus.requestFocus() }
        }
    }

    // Load related videos for whatever is currently playing in the YT embed.
    LaunchedEffect(ytCurrentId.value, ytEmbedActive.value) {
        if (!ytEmbedActive.value || youtubeRelatedResults == null) {
            relatedList = emptyList()
            return@LaunchedEffect
        }
        val vid = ytCurrentId.value ?: return@LaunchedEffect
        relatedList = runCatching { youtubeRelatedResults(vid) }.getOrNull().orEmpty()
    }

    // Bring the rail's focus into Compose once it's shown (the WebView holds
    // focus during playback; this hands it to the first card).
    LaunchedEffect(railVisible) {
        if (railVisible) {
            delay(60) // let the rail compose before requesting focus
            runCatching { railFocus.requestFocus() }
        }
    }

    // Feed the reliability model: did the mirror at [url] deliver video or
    // fail? Skips the YouTube embed (not a user-pickable server) and records
    // by host so the next pick tries the most reliable server first. Declared
    // here so the load/media-gate effects below can call it.
    fun reportMirror(url: String, success: Boolean) {
        if (ytEmbedActive.value) return
        val host = hostOf(url) ?: return
        if (success) serverStats?.recordSuccess(host) else serverStats?.recordFailure(host)
    }

    DisposableEffect(activeUrl) {
        monitor?.setActiveHost(activeUrl)
        onDispose { monitor?.setActiveHost(null) }
    }

    // Persist HTML5 embed progress while the page is usable. This is the
    // missing half of Continue Watching for anime/movie DirectEmbed sources:
    // native PlayerScreen already reports ExoPlayer position, but a WebView
    // otherwise leaves the entry at its initial zero position forever.
    LaunchedEffect(activeUrl, loadState) {
        if (loadState !is LoadState.Loaded) return@LaunchedEffect
        while (true) {
            delay(WEB_PROGRESS_SAVE_INTERVAL_MS)
            val webView = webViewRef ?: return@LaunchedEffect
            val progress = readWebProgress(webView) ?: continue
            if (isRejectedPreviewDuration(progress.durationMs, expectedDurationMs)) {
                lastShortPreviewDurationMs = progress.durationMs
                val reason = shortPreviewFailureMessage(progress.durationMs, expectedDurationMs)
                DebugLog.w(
                    TAG,
                    "rejecting short preview duration=${progress.durationMs}ms mirror=$mirrorIndex",
                )
                reportMirror(activeUrl, success = false)
                if (mirrorIndex + 1 < totalMirrors) {
                    mirrorIndex += 1
                } else {
                    loadState = LoadState.Failed(reason)
                }
                return@LaunchedEffect
            }
            if (progress.positionMs > 0) {
                onProgressCb(progress.positionMs, progress.durationMs)
            }
        }
    }

    // Capture a final position when the player route is left. The periodic
    // save above handles normal playback; this covers backing out between
    // polls or after a user seek/pause.
    DisposableEffect(webViewRef) {
        val activeWebView = webViewRef
        onDispose {
            if (activeWebView != null) {
                readWebProgressAsync(activeWebView) { progress ->
                    if (progress.positionMs > 0) {
                        onProgressCb(progress.positionMs, progress.durationMs)
                    }
                }
            }
        }
    }

    // Per-mirror state reset — replaces the `remember(activeUrl)` keying
    // we can't use (see above). Runs whenever the WebPlayer points at a
    // new mirror URL: clear the per-mirror book-keeping so the next
    // load starts clean.
    LaunchedEffect(activeUrl) {
        loadState = LoadState.Loading
        pendingPlayback = false
        playbackStartRequested = false
        blockedHosts.clear()
        mainFrameHost = hostOf(activeUrl)
        ytEmbedActive.value = activeUrl.startsWith(YT_EMBED_SCHEME)
        webViewRef?.apply {
            // A previous failed mirror may have been made non-focusable so
            // its error buttons own the remote. Restore the WebView only when
            // a new mirror is actually being loaded.
            isFocusable = true
            isFocusableInTouchMode = true
            requestFocus()
        }
        // Re-evaluate the cursor for the new mirror (YT embed hides it; a
        // watch-page / cross-origin fallback restores a normal pointer).
        webViewRef?.pointerIcon = pointerIconFor(ctx, activeUrl.startsWith(YT_EMBED_SCHEME))
        if (activeUrl.startsWith(YT_EMBED_SCHEME)) {
            val vid = activeUrl.removePrefix(YT_EMBED_SCHEME)
            ytCurrentId.value = vid
            ytSeen.clear()
            ytSeen.add(vid)
        }
    }

    // Auto-report a fully-failed playback (all mirrors exhausted) so dead
    // embeds surface without the user screenshotting the debug log.
    LaunchedEffect(loadState) {
        val f = loadState
        if (f is LoadState.Failed) {
            // Release WebView focus so the error overlay's Retry/Back buttons
            // can take it — otherwise the WebView keeps eating D-pad input.
            railVisible = false
            controlsVisible = false
            webViewRef?.apply {
                // WebView can retain native focus after Compose draws the
                // failure screen, swallowing D-pad input and mouse clicks.
                // Disable it until Retry or a new mirror explicitly restores
                // focus so the overlay is the only interactive surface.
                clearFocus()
                isFocusable = false
                isFocusableInTouchMode = false
            }
            com.dt.streamz.diag.Telemetry.report(
                "playback_failed",
                mapOf(
                    "embed" to hostOf(embedUrl),
                    "mirrors" to totalMirrors,
                    "code" to f.errorCode,
                    "reason" to f.reason.take(140),
                    "blocked" to blockedHosts.joinToString(",").take(200).ifBlank { null },
                ),
            )
        }
    }

    // Pre-flight: if this mirror's host has been marked dead this session
    // (transport err on a prior pick), skip it without waiting for a
    // 20-second timeout to confirm the obvious. Walks forward until we
    // find a candidate that hasn't been marked, or exhaust the list.
    LaunchedEffect(mirrorIndex, fallbacks, embedUrl) {
        if (DeadHostRegistry.isDead(activeUrl) && mirrorIndex + 1 < totalMirrors) {
            DebugLog.i(TAG, "skip mirror=$mirrorIndex (host dead) -> ${mirrorIndex + 1}")
            mirrorIndex += 1
        }
    }

    LaunchedEffect(activeUrl, attempt) {
        DebugLog.i(TAG, "load mirror=$mirrorIndex/${totalMirrors - 1} url=${truncUrl(activeUrl)}")
        if (loadState !is LoadState.Loading) loadState = LoadState.Loading
        // Poll-based timeout instead of single delay — bail the moment
        // loadState transitions out of Loading (page-finish, transport
        // error, etc.). Single-delay had a race where the timeout branch
        // fired late even after Loaded was set. The best server (mirror 0)
        // gets a generous window; fallbacks fail fast.
        val loadTimeout = if (mirrorIndex == 0) FIRST_LOAD_TIMEOUT_MS else NEXT_LOAD_TIMEOUT_MS
        val deadline = System.currentTimeMillis() + loadTimeout
        while (System.currentTimeMillis() < deadline) {
            delay(500)
            if (loadState !is LoadState.Loading) return@LaunchedEffect
        }
        if (loadState is LoadState.Loading) {
            DebugLog.w(TAG, "timeout ${loadTimeout}ms mirror=$mirrorIndex url=${truncUrl(activeUrl)}")
            // VidNest can return a healthy outer document while one episode's
            // client-side server lookup is unavailable. Do not poison the
            // whole host from a route-specific timeout; transport errors still
            // mark a genuinely unreachable host below.
            if (!isVidNestUrl(activeUrl)) DeadHostRegistry.markIfHost(activeUrl)
            reportMirror(activeUrl, success = false)
            if (mirrorIndex + 1 < totalMirrors) {
                DebugLog.i(TAG, "advance ${mirrorIndex} -> ${mirrorIndex + 1} (timeout)")
                mirrorIndex += 1
            } else {
                loadState = LoadState.Failed(
                    "Stream didn't load — embed may be blocked or offline.",
                )
            }
        }
    }

    // Media-traffic gate: WebView fires "page finished" even when the
    // embed body is just a wrapper that never starts playing — common
    // when ISP/system adblock kills the player iframe (vidsrc ->
    // cloudnestra) or the embed is rate-limited. We poll Resource Timing
    // every 500ms; the embed has to actually fetch a media segment
    // (m3u8/ts/mp4/...) within MEDIA_CHECK_MS for us to consider it
    // alive. No segment? Walk to the next mirror.
    LaunchedEffect(activeUrl, attempt, loadState) {
        if (loadState !is LoadState.Loaded) return@LaunchedEffect
        // The hosted YouTube embed manages its own lifecycle (autoplay +
        // onError -> watch-page fallback). Don't subject it to the blank-walk
        // probe: the IFrame API can take several seconds to spin up on the box,
        // and walking it to the watch page mid-init is exactly the slow
        // "failed to fetch, then click Watch" detour the user hit.
        if (ytEmbedActive.value) return@LaunchedEffect
        // Best server (mirror 0) gets the full window to start; fallbacks are
        // failed fast so a dud is abandoned in a few seconds, not ~18.
        val mediaCheck = if (mirrorIndex == 0) FIRST_MEDIA_CHECK_MS else NEXT_MEDIA_CHECK_MS
        val blankCutoff = if (mirrorIndex == 0) FIRST_BLANK_CUTOFF_MS else NEXT_BLANK_CUTOFF_MS
        val start = System.currentTimeMillis()
        val deadline = start + mediaCheck
        var lastSignal = "none"
        var sawPlayer = false
        while (System.currentTimeMillis() < deadline) {
            delay(500)
            val wv = webViewRef ?: return@LaunchedEffect
            val probe = probeForPlayer(wv)
            val signal = probe.signal
            lastSignal = signal
            if (isRejectedPreviewDuration(probe.durationMs, expectedDurationMs)) {
                lastShortPreviewDurationMs = probe.durationMs
                val reason = shortPreviewFailureMessage(probe.durationMs, expectedDurationMs)
                DebugLog.w(
                    TAG,
                    "rejecting short preview duration=${probe.durationMs}ms mirror=$mirrorIndex",
                )
                reportMirror(activeUrl, success = false)
                if (mirrorIndex + 1 < totalMirrors) {
                    mirrorIndex += 1
                } else {
                    loadState = LoadState.Failed(reason)
                }
                return@LaunchedEffect
            }
            if (signal == "media" || signal == "video-ready" || signal == "iframe-video-ready") {
                DebugLog.i(TAG, "play confirmed mirror=$mirrorIndex via $signal")
                pendingPlayback = false
                playbackStartRequested = false
                reportMirror(activeUrl, success = true)
                return@LaunchedEffect
            }
            if (signal == "iframe-cross-origin" || signal == "video-pending") sawPlayer = true
            if (signal == "vidnest-error") break
            // Fast-fail a dead wrapper: if NO player element of any kind has
            // appeared within BLANK_CUTOFF_MS, this mirror is blank — don't
            // burn the full 18s before walking to the next one. (Players that
            // showed an iframe get the full window in case they just need a
            // moment / a tap.)
            if (!sawPlayer && System.currentTimeMillis() - start >= blankCutoff) break
        }
        // Timed out without confirmed media traffic. IMPORTANT: a lot of
        // modern players (vidlink, vidsrc.cc, cloudnestra) either (a) proxy
        // the stream through their own domain with no .m3u8/.ts extension so
        // Resource Timing can't see it, or (b) wait for a tap before they
        // fetch anything. In both cases a *player iframe is present* even
        // though we saw no media bytes. Auto-walking away from those (the old
        // behavior) is exactly why nothing played. So:
        //   - player iframe/video present -> expose a bounded Start playback
        //     action. The follow-up watchdog below either confirms media or
        //     advances; it never leaves the mirror pending forever.
        //   - genuinely blank (none) -> walk to the next mirror; only error
        //     once every mirror came back blank.
        if (lastSignal == "iframe-cross-origin" || lastSignal == "video-pending") {
            pendingPlayback = true
            playbackStartRequested = false
            DebugLog.i(TAG, "keeping mirror=$mirrorIndex — player present, no autostart traffic (press play)")
            return@LaunchedEffect
        }
        if (lastSignal == "vidnest-error") {
            val retried = webViewRef?.let { retryVidNest(it, "client error state") } == true
            if (retried) return@LaunchedEffect
        }
        reportMirror(activeUrl, success = false)
        if (mirrorIndex + 1 < totalMirrors) {
            DebugLog.i(TAG, "blank after ${mediaCheck}ms (signal=$lastSignal) mirror=$mirrorIndex; advancing")
            mirrorIndex += 1
        } else {
            DebugLog.w(TAG, "exhausted ${totalMirrors} mirrors — last signal=$lastSignal")
            if (!isVidNestUrl(activeUrl)) DeadHostRegistry.markIfHost(activeUrl)
            val previewNote = lastShortPreviewDurationMs?.let { durationMs ->
                "\n\nA checked source was rejected: ${shortPreviewFailureMessage(durationMs, expectedDurationMs)}"
            }.orEmpty()
            loadState = LoadState.Failed(
                "Couldn't play this title — none of the mirrors delivered video. " +
                    previewNote +
                    "Two common causes: (1) the streaming mirrors are temporarily down " +
                    "or got taken offline (these sites die/move often) — try again, pick a " +
                    "different title, or use 'Choose server'; (2) the box's network DNS is " +
                    "filtering the streaming domains. If lots of titles fail, fix DNS on the " +
                    "box: Settings → Network → Private DNS → Off, or set DNS to an unfiltered " +
                    "resolver (1.1.1.1 / 8.8.8.8). The app can't override system DNS, and " +
                    "in-app 'Block ads in player' is NOT the cause.",
                0,
            )
        }
    }

    // A provider can render a player shell without ever starting a stream (or
    // can reject the first play() call behind an interaction gate). Give the
    // user a fair, explicit window to press Start, then walk the same bounded
    // mirror chain used for transport failures. This is the guard that turns
    // "Player ready" from an infinite loading state into a recoverable state.
    LaunchedEffect(activeUrl, pendingPlayback, playbackStartRequested) {
        if (!pendingPlayback || ytEmbedActive.value) return@LaunchedEffect
        val waitMs = if (playbackStartRequested) START_REQUEST_TIMEOUT_MS else PENDING_PLAYBACK_GRACE_MS
        val deadline = System.currentTimeMillis() + waitMs
        while (System.currentTimeMillis() < deadline) {
            delay(500)
            if (!pendingPlayback) return@LaunchedEffect
            val wv = webViewRef ?: return@LaunchedEffect
            val probe = probeForPlayer(wv)
            val signal = probe.signal
            if (isRejectedPreviewDuration(probe.durationMs, expectedDurationMs)) {
                lastShortPreviewDurationMs = probe.durationMs
                val reason = shortPreviewFailureMessage(probe.durationMs, expectedDurationMs)
                DebugLog.w(
                    TAG,
                    "rejecting short preview after start duration=${probe.durationMs}ms mirror=$mirrorIndex",
                )
                reportMirror(activeUrl, success = false)
                pendingPlayback = false
                playbackStartRequested = false
                if (mirrorIndex + 1 < totalMirrors) {
                    mirrorIndex += 1
                } else {
                    loadState = LoadState.Failed(reason)
                }
                return@LaunchedEffect
            }
            if (signal == "media" || signal == "video-ready" || signal == "iframe-video-ready") {
                DebugLog.i(TAG, "play confirmed mirror=$mirrorIndex after pending start via $signal")
                pendingPlayback = false
                playbackStartRequested = false
                reportMirror(activeUrl, success = true)
                return@LaunchedEffect
            }
            if (signal == "vidnest-error") break
        }
        if (!pendingPlayback) return@LaunchedEffect
        val reason = if (playbackStartRequested) {
            "start request produced no playable media"
        } else {
            "player stayed pending without a start action"
        }
        DebugLog.w(TAG, "$reason mirror=$mirrorIndex; advancing")
        reportMirror(activeUrl, success = false)
        pendingPlayback = false
        playbackStartRequested = false
        if (mirrorIndex + 1 < totalMirrors) {
            mirrorIndex += 1
        } else {
            loadState = LoadState.Failed(
                "The player opened but did not start playback. " +
                    "The provider may be offline or this title may be unavailable there. " +
                    "Try Retry or Choose server.",
            )
        }
    }

    // Inner BACK handler: while in HTML5 fullscreen, BACK exits fullscreen
    // first instead of bubbling up to the route-level handler. This shadows
    // DtApp's `BackHandler { route = Route.Tabs }` only while a custom view
    // is showing, so normal navigation is unaffected.
    BackHandler(enabled = chromeClientRef?.isInCustomView() == true) {
        DebugLog.i(TAG, "BACK while in custom view — exiting fullscreen")
        chromeClientRef?.forceExit()
    }

    // BACK while the "Up next" rail is open closes the rail and returns focus
    // to the video, instead of exiting the player.
    BackHandler(enabled = railVisible) {
        railVisible = false
        webViewRef?.requestFocus()
    }

    // BACK while the control bar is open closes it (doesn't exit the player).
    BackHandler(enabled = controlsVisible) {
        controlsVisible = false
        webViewRef?.requestFocus()
    }

    // Single load entry-point. A `ytembed://<id>` source is expanded into our
    // hosted IFrame-API player and loaded via loadDataWithBaseURL (so the YT
    // API gets a real origin); everything else is a plain headered loadUrl.
    fun loadInto(wv: WebView, url: String, hdrs: Map<String, String>) {
        if (url.startsWith(YT_EMBED_SCHEME)) {
            val vid = url.removePrefix(YT_EMBED_SCHEME)
            DebugLog.i(TAG, "load yt-embed vid=$vid")
            wv.loadDataWithBaseURL(YT_EMBED_BASE, buildYtEmbedHtml(vid), "text/html", "utf-8", YT_EMBED_BASE)
        } else {
            wv.loadUrl(url, hdrs)
        }
    }

    // YouTube autoplay: when a video ends the wrapper pings `ytnext://`; we
    // hand the current ID to DtApp's playable-source resolver when available.
    // Standalone callers still use the old in-place related-ID fallback.
    fun cycleToNextYouTube() {
        if (onYoutubeAutoplayNextCb == null && youtubeRelatedResults == null && youtubeRelated == null) return
        val cur = ytCurrentId.value ?: return
        if (!ytAutoplayInFlight.compareAndSet(false, true)) return
        ytScope.launch {
            try {
                onYoutubeAutoplayNextCb?.let { resolver ->
                    DebugLog.i(TAG, "yt autoplay handoff to playable-source resolver for $cur")
                    resolver(cur)
                    return@launch
                }
                val rich = runCatching {
                    youtubeRelatedResults?.invoke(cur).orEmpty()
                }.getOrDefault(emptyList())
                val related = if (rich.isNotEmpty()) {
                    rich.map { it.id }
                } else {
                    runCatching { youtubeRelated?.invoke(cur).orEmpty() }
                        .getOrDefault(emptyList())
                }
                val next = related.firstOrNull { it.isNotBlank() && it !in ytSeen }
                if (next != null) {
                    val safeId = next.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
                    if (safeId.isBlank()) return@launch
                    val metadata = rich.firstOrNull { it.id == next }
                    ytSeen.add(next)
                    ytCurrentId.value = next
                    onYoutubeAutoplayCb(next, metadata?.title, metadata?.poster)
                    DebugLog.i(TAG, "yt autoplay $cur -> $next")
                    webViewRef?.evaluateJavascript("ytPlay('$safeId');", null)
                } else {
                    DebugLog.i(TAG, "yt autoplay: no fresh related for $cur — staying in player")
                }
            } finally {
                ytAutoplayInFlight.set(false)
            }
        }
    }

    // Play a related video the user picked from the "Up next" rail, in-place
    // in the same embed (no reload, keeps fullscreen). Closes the rail and
    // hands focus back to the player so OK resumes pausing the new video.
    fun playYouTubeInPlace(id: String) {
        val safeId = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        if (safeId.isBlank()) return
        val metadata = relatedList.firstOrNull { it.id == id }
        ytSeen.add(id)
        ytCurrentId.value = id
        onYoutubeAutoplayCb(id, metadata?.title, metadata?.poster)
        DebugLog.i(TAG, "yt rail pick -> $id")
        webViewRef?.evaluateJavascript("ytPlay('$safeId');", null)
        railVisible = false
        webViewRef?.requestFocus()
    }

    // D-pad seek policy. Cross-origin embeds (anime/movies): Left/Right are
    // swallowed so the embed never seeks on them — the user drives the
    // player's own on-screen controls with the remote's air-mouse (hover +
    // OK). Our YouTube wrapper has no reachable native controls, so there a
    // SINGLE Left/Right is swallowed (avoids accidental jumps) and a DOUBLE-tap
    // within DPAD_DOUBLE_MS drives a ±10s seek through the IFrame API.
    val dpadState = remember { DpadSeekState() }
    val dpadListener = remember {
        android.view.View.OnKeyListener { _, keyCode, event ->
            // While the error overlay is up, let EVERY key through to Compose so
            // its Retry/Back buttons are reachable. Otherwise Left/Right keep
            // seeking the dead embed and the overlay is unusable (you had to
            // spam BACK to escape).
            if (loadState is LoadState.Failed) return@OnKeyListener false
            val isCenter = keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                keyCode == android.view.KeyEvent.KEYCODE_ENTER ||
                keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
            val isPlayPause = keyCode == android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
                keyCode == android.view.KeyEvent.KEYCODE_MEDIA_PLAY ||
                keyCode == android.view.KeyEvent.KEYCODE_MEDIA_PAUSE ||
                keyCode == android.view.KeyEvent.KEYCODE_SPACE
            // D-pad UP on a cross-origin embed opens the native control bar
            // (Reconnect always; Prev/Next episode when episodic; Back).
            // Reconnect is the escape hatch from an infinite buffer stall — it
            // reloads the mirror with a fresh CDN token. Consume so it doesn't
            // reach the embed. (Our own YouTube wrapper handles its own UI.)
            if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP &&
                !ytEmbedActive.value && !controlsVisible && !railVisible
            ) {
                if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    controlsVisible = true
                }
                return@OnKeyListener true
            }
            // D-pad DOWN on our YouTube embed opens the native "Up next" rail
            // (if we have related videos). Consume so the keystroke doesn't
            // reach the embed's own end-screen. While the rail is up, focus
            // lives in Compose and this listener is dormant.
            if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN &&
                ytEmbedActive.value && !railVisible && relatedList.isNotEmpty()
            ) {
                if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    railVisible = true
                }
                return@OnKeyListener true
            }
            // OK / Play-Pause on OUR YouTube embed: toggle playback through the
            // IFrame API so the video can be paused with the remote's OK button
            // — no need to flip the box into mouse-cursor mode. Guarded by
            // !railVisible so that pressing OK on a related-video card plays
            // that video (handled in Compose) instead of toggling pause. On a
            // cross-origin embed (vidsrc etc.) we can't reach the player, so
            // let the key fall through to that embed's own on-screen controls.
            if ((isCenter || isPlayPause) && ytEmbedActive.value && !railVisible) {
                if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    webViewRef?.evaluateJavascript("ytTogglePlay();", null)
                }
                return@OnKeyListener true // consume down + up so it never reaches the player
            }
            val isLR = keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT ||
                keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
            if (!isLR) return@OnKeyListener false // up/down pass through
            // Cross-origin embeds (anime/movies): SWALLOW Left/Right so the
            // embed's player never seeks on them. These players bind arrows to
            // +-seek, which the user doesn't want — they operate the player's
            // own on-screen buttons with the remote's air-mouse (hover + OK to
            // click; the cursor is left enabled over cross-origin embeds for
            // exactly this). A stray D-pad arrow should never jump the video.
            // (Our YouTube wrapper has no reachable native controls, so it
            // keeps the double-press +-10s seek through the IFrame API.)
            if (!ytEmbedActive.value) return@OnKeyListener true
            if (event.action != android.view.KeyEvent.ACTION_DOWN) return@OnKeyListener true
            if (event.repeatCount > 0) return@OnKeyListener true // ignore key-repeat
            val dir = if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
            val now = event.eventTime
            val isDouble = keyCode == dpadState.lastKey && now - dpadState.lastTime <= DPAD_DOUBLE_MS
            dpadState.lastKey = keyCode
            dpadState.lastTime = now
            if (!isDouble) return@OnKeyListener true // single tap: swallow
            dpadState.lastKey = 0 // consume the pair so a 3rd tap starts fresh
            webViewRef?.evaluateJavascript("ytSeek(${dir * 10});", null)
            true
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = {
                val webView = WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    // A live embed can be visually quiet while still
                    // playing. Keep Android TV from putting the app behind a
                    // screen-saver/home overlay until the player is exited.
                    keepScreenOn = true
                    configureForEmbedPlayback()
                    val cosmeticCss = runCatching {
                        ctx.assets.open("filters/cosmetic_rules.css")
                            .bufferedReader()
                            .use { it.readText() }
                    }.getOrNull() ?: ""
                    // The wrapper is app-owned, so a narrow JS bridge gives
                    // the IFrame API a reliable end signal on WebView builds
                    // that do not dispatch custom-scheme navigations through
                    // shouldOverrideUrlLoading. Third-party pages get the
                    // bridge object too, but the live ytembed guard makes it
                    // inert outside our YouTube wrapper.
                    addJavascriptInterface(
                        YouTubePlaybackBridge {
                            if (ytEmbedActive.value) {
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    cycleToNextYouTube()
                                }
                            }
                        },
                        YOUTUBE_BRIDGE_NAME,
                    )
                    webViewClient = EmbedWebViewClient(
                        blocker = blocker,
                        cosmeticCss = cosmeticCss,
                        mainFrameHost = { mainFrameHost },
                        captionsDefaultOn = { activeCaptionsDefaultOn.value },
                        startPositionMs = resumeAtMs,
                        onMainFrameStarted = { url ->
                            hostOf(url)?.let { mainFrameHost = it }
                        },
                        onMainFrameFinished = { loadState = LoadState.Loaded },
                        onMainFrameError = { code, reason, failedUrl ->
                            val transport = code in TRANSPORT_ERROR_CODES
                            DebugLog.w(TAG, "main-frame err code=$code reason=$reason mirror=$mirrorIndex")
                            if (transport) {
                                // Mark the URL that ACTUALLY failed, not the
                                // factory-captured (stale) activeUrl — otherwise
                                // an error on mirror N poisons mirror 0's host.
                                DeadHostRegistry.markIfHost(failedUrl ?: activeUrl)
                                reportMirror(failedUrl ?: activeUrl, success = false)
                            }
                            if (transport && mirrorIndex + 1 < totalMirrors) {
                                DebugLog.i(TAG, "advance ${mirrorIndex} -> ${mirrorIndex + 1} (transport err $code)")
                                mirrorIndex += 1
                            } else {
                                loadState = LoadState.Failed(reason, code)
                            }
                        },
                        onMainFrameHttpError = { status, failedUrl ->
                            val actualUrl = failedUrl ?: activeUrl
                            DebugLog.w(
                                TAG,
                                "main-frame HTTP $status mirror=$mirrorIndex url=${truncUrl(actualUrl)}",
                            )
                            val retried = if (status >= 400 && isVidNestUrl(actualUrl)) {
                                webViewRef?.let { retryVidNest(it, "HTTP $status") } == true
                            } else {
                                false
                            }
                            if (!retried) {
                                // An HTTP 404/5xx is a route/content failure,
                                // not proof that the entire host is dead. Keep
                                // the host registry for transport failures.
                                reportMirror(actualUrl, success = false)
                                if (mirrorIndex + 1 < totalMirrors) {
                                    mirrorIndex += 1
                                } else {
                                    loadState = LoadState.Failed(
                                        "Server returned HTTP $status while loading this mirror.",
                                        status,
                                    )
                                }
                            }
                        },
                        onResourceBlocked = { host ->
                            // Bounded — we only need a hint for the error overlay.
                            if (blockedHosts.size < 16 && host !in blockedHosts) {
                                blockedHosts.add(host)
                            }
                        },
                        onAdGateDetected = { view ->
                            DebugLog.w(TAG, "mirror returned an ad/verification page mirror=$mirrorIndex")
                            view.stopLoading()
                            val failedUrl = view.url ?: activeUrl
                            val youtubeVerification = VerificationGatePolicy.isYouTubeHost(hostOf(failedUrl).orEmpty())
                            // A YouTube verification wall is usually an
                            // account/IP challenge, not proof that youtube.com
                            // is permanently dead. Do not poison the session's
                            // host registry; report it as a clean source
                            // failure and show a useful recovery message.
                            if (!youtubeVerification) DeadHostRegistry.markIfHost(failedUrl)
                            reportMirror(failedUrl, success = false)
                            if (mirrorIndex + 1 < totalMirrors) {
                                mirrorIndex += 1
                            } else {
                                loadState = LoadState.Failed(
                                    if (youtubeVerification) {
                                        "YouTube asked for verification instead of video. Try again later or use another source."
                                    } else {
                                        "This mirror returned an ad or verification page instead of video."
                                    },
                                )
                            }
                        },
                        onUnsafeContentDetected = { view ->
                            DebugLog.e(TAG, "mirror returned unsafe content metadata mirror=$mirrorIndex")
                            view.stopLoading()
                            val failedUrl = view.url ?: activeUrl
                            DeadHostRegistry.markIfHost(failedUrl)
                            reportMirror(failedUrl, success = false)
                            if (mirrorIndex + 1 < totalMirrors) {
                                mirrorIndex += 1
                            } else {
                                loadState = LoadState.Failed(
                                    "This mirror returned unrelated or unsafe content and was blocked.",
                                )
                            }
                        },
                        onEmbedBlocked = {
                            // YT IFrame API reported the uploader disabled
                            // embedding (error 101/150). Walk to the next
                            // mirror — for YouTube that's the watch page,
                            // which plays embed-blocked videos.
                            if (mirrorIndex + 1 < totalMirrors) {
                                DebugLog.i(TAG, "yt embed blocked -> watch-page fallback")
                                mirrorIndex += 1
                            } else {
                                loadState = LoadState.Failed(
                                    "This video can't be embedded and the fallback is unavailable.",
                                )
                            }
                        },
                        onVideoEnded = { cycleToNextYouTube() },
                        onEmbedEnded = onEmbedEnded,
                        injectEndedHook = showNextPrev,
                    )
                    val chrome = FullscreenChromeClient(
                        getActivity = { ctx.findActivity() },
                        getWebView = { webViewRef },
                    )
                    chromeClientRef = chrome
                    webChromeClient = chrome
                    CookieManager.getInstance().setAcceptCookie(true)
                    // Third-party cookies are not needed for our player
                    // controls and let unrelated embeds carry tracking state
                    // across domains. Keep the embed session first-party only.
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                    setDownloadListener { _, _, _, _, _ ->
                        // Provider pages must never hand arbitrary downloads
                        // to the box. Media is loaded as a WebView resource;
                        // download prompts are treated as an unsafe redirect.
                        DebugLog.w(TAG, "blocked WebView download request")
                    }
                    isFocusable = true
                    isFocusableInTouchMode = true
                    requestFocus()
                    setOnKeyListener(dpadListener)
                    // Hide the OS mouse pointer over our own YouTube embed.
                    // The box's remote can flip into air-mouse mode, and the
                    // pointer it draws then lingers over the player even after
                    // switching back to D-pad — ugly, and now unnecessary since
                    // OK pauses directly. Only suppressed for the YT embed;
                    // cross-origin embeds keep a normal cursor in case the user
                    // needs it to click their player's controls.
                    pointerIcon = pointerIconFor(ctx, activeUrl.startsWith(YT_EMBED_SCHEME))
                    if (BuildConfig.DEBUG) {
                        WebView.setWebContentsDebuggingEnabled(true)
                    }
                    loadInto(this, activeUrl, effectiveHeaders)
                }
                lastLoadedUrl = activeUrl
                webViewRef = webView
                webView
            },
            update = { wv ->
                // Re-load when the active mirror changes (auto-advance after a
                // transport error, or the YT embed falling back to the watch
                // page). Compare against lastLoadedUrl, not wv.url, so the
                // loadDataWithBaseURL'd YT embed doesn't look like a stale page
                // and reload on every recomposition.
                if (activeUrl != lastLoadedUrl) {
                    lastLoadedUrl = activeUrl
                    wv.stopLoading()
                    loadInto(wv, activeUrl, effectiveHeaders)
                }
            },
            onRelease = { wv ->
                // Force-exit any in-progress HTML5 fullscreen BEFORE we
                // tear down the WebView. Without this, an embed that
                // entered fullscreen leaves the activity with a detached
                // video surface, immersive system-UI flags still applied,
                // and the WebView holding focus — that's the freeze that
                // required a hard reboot. Hiding the custom view restores
                // system UI, returns focus to Compose, and lets BACK work.
                chromeClientRef?.forceExit()
                chromeClientRef = null
                webViewRef = null
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.removeAllViews()
                wv.destroy()
            },
        )

        // Mirror-walk indicator while auto-advancing so the user knows the screen isn't dead.
        if (mirrorIndex > 0 && loadState is LoadState.Loading) {
            MirrorWalkChip(
                modifier = Modifier.align(Alignment.TopStart).padding(16.dp),
                index = mirrorIndex + 1,
                total = totalMirrors,
            )
        }

        if (pendingPlayback && loadState is LoadState.Loaded &&
            !controlsVisible && !railVisible
        ) {
            MirrorWalkChip(
                modifier = Modifier.align(Alignment.TopCenter).padding(16.dp),
                index = 0,
                total = 0,
                text = if (playbackStartRequested) "Starting playback…"
                else "Player ready — press UP, then Start playback",
            )
        }

        if (loadState is LoadState.Failed) {
            val failed = loadState as LoadState.Failed
            val baseReason = failed.reason
            val codeSuffix = if (failed.errorCode != 0) " (code ${failed.errorCode})" else ""
            val mirrorSuffix = if (totalMirrors > 1)
                "\n\nTried ${totalMirrors} mirror" +
                    (if (totalMirrors == 1) "" else "s") +
                    " — all unavailable or unusable."
            else ""
            val reason = baseReason + codeSuffix + mirrorSuffix +
                if (blockedHosts.isEmpty()) ""
                else "\n\nAdblock blocked ${blockedHosts.size} request" +
                    (if (blockedHosts.size == 1) "" else "s") +
                    " (e.g. ${blockedHosts.last()}). Try Settings → 'Block ads in player' → off."
            ErrorOverlay(
                message = reason,
                onPickServer = onPickServer,
                onRetry = {
                    // Restart the walk from the original embed.
                    webViewRef?.let { wv ->
                        wv.isFocusable = true
                        wv.isFocusableInTouchMode = true
                        wv.requestFocus()
                        wv.stopLoading()
                        blockedHosts.clear()
                        lastShortPreviewDurationMs = null
                        mirrorIndex = 0
                        loadState = LoadState.Loading
                        pendingPlayback = false
                        playbackStartRequested = false
                        // A user-requested Retry starts a fresh bounded
                        // VidNest retry budget; it must not inherit an
                        // exhausted automatic-retry counter.
                        attempt = 0
                        lastLoadedUrl = embedUrl
                        loadInto(wv, embedUrl, headers + ("Referer" to defaultReferer(embedUrl)))
                    }
                },
                onBack = onExit,
            )
        }

        // Netflix-style control bar — opened with D-pad UP on any cross-origin
        // embed. Reconnect (always) + Prev/Next episode (episodic) + Back;
        // native Compose, owns focus while shown.
        if (controlsVisible && !ytEmbedActive.value) {
            PlayerControlBar(
                firstFocus = controlsFocus,
                showNextPrev = showNextPrev,
                onStartPlayback = if (pendingPlayback && !playbackStartRequested) {
                    {
                        if (!playbackStartRequested) {
                            DebugLog.i(TAG, "user start — requesting pending HTML5 video playback")
                            playbackStartRequested = true
                            webViewRef?.evaluateJavascript(UNMUTE_MEDIA_JS, null)
                            webViewRef?.evaluateJavascript(START_PENDING_MEDIA_JS, null)
                            controlsVisible = false
                            webViewRef?.requestFocus()
                        }
                    }
                } else null,
                onSwitchAudio = onSwitchAudio?.let {
                    {
                        controlsVisible = false
                        it()
                    }
                },
                onReconnect = {
                    // Escape hatch from an infinite buffer stall: reload the
                    // current mirror so its expired CDN token is re-minted.
                    // (Cross-origin embeds can't restore position, so this
                    // restarts the title — the only fix for a dead token.)
                    DebugLog.i(TAG, "user reconnect — reloading mirror=$mirrorIndex")
                    controlsVisible = false
                    blockedHosts.clear()
                    lastShortPreviewDurationMs = null
                    loadState = LoadState.Loading
                    pendingPlayback = false
                    playbackStartRequested = false
                    attempt = 0
                    lastLoadedUrl = activeUrl
                    webViewRef?.let {
                        it.stopLoading()
                        loadInto(it, activeUrl, effectiveHeaders)
                    }
                    webViewRef?.requestFocus()
                },
                onPrev = {
                    controlsVisible = false
                    onPrev()
                },
                onNext = {
                    controlsVisible = false
                    onNext()
                },
                onBack = onExit,
                onDismiss = {
                    controlsVisible = false
                    webViewRef?.requestFocus()
                },
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }

        // In-player "Up next" rail — opened with D-pad DOWN on the YouTube
        // embed. Native Compose, so it owns focus while open (Left/Right move
        // between cards, OK plays the picked video in-place).
        if (railVisible && ytEmbedActive.value && relatedList.isNotEmpty()) {
            RelatedRail(
                videos = relatedList,
                firstFocus = railFocus,
                onPlay = { id -> playYouTubeInPlace(id) },
                onDismiss = {
                    railVisible = false
                    webViewRef?.requestFocus()
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

private data class ActiveSource(
    val url: String,
    val headers: Map<String, String>,
    val captionsDefaultOn: Boolean,
)

@Composable
private fun MirrorWalkChip(
    modifier: Modifier,
    index: Int,
    total: Int,
    text: String? = null,
) {
    Box(
        modifier = modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = text ?: "Trying mirror $index of $total…",
            color = Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

/**
 * Bottom "Up next" rail of related YouTube videos, opened with D-pad DOWN.
 * Left/Right scrolls between cards; OK plays the picked video in-place; UP
 * (or BACK) closes it and returns to the video.
 */
@Composable
private fun RelatedRail(
    videos: List<com.dt.streamz.data.SearchResult>,
    firstFocus: FocusRequester,
    onPlay: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.95f)),
                ),
            )
            .padding(horizontal = 24.dp, vertical = 14.dp)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp) {
                    onDismiss(); true
                } else false
            },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Up next",
            style = MaterialTheme.typography.titleSmall,
            color = Color.White,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(videos, key = { _, v -> v.id }) { i, v ->
                RelatedCard(
                    result = v,
                    focusRequester = if (i == 0) firstFocus else null,
                    onClick = { onPlay(v.id) },
                )
            }
        }
    }
}

@Composable
private fun RelatedCard(
    result: com.dt.streamz.data.SearchResult,
    focusRequester: FocusRequester?,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .width(200.dp)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged { focused = it.isFocused },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(
            onClick = onClick,
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color(0xFF1A1A1A),
                focusedContainerColor = Color(0xFF1A1A1A),
            ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    .border(
                        width = if (focused) 2.dp else 0.dp,
                        color = if (focused) Color.White else Color.Transparent,
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                    ),
            ) {
                if (result.poster != null) {
                    coil3.compose.AsyncImage(
                        model = result.poster,
                        contentDescription = result.title,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        Text(
            text = result.title,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = if (focused) 1f else 0.8f),
            maxLines = 2,
        )
    }
}

/**
 * Top control bar (Prev episode / Back / Next episode), opened with D-pad UP
 * on episodic embeds. D-pad DOWN closes it and returns to the video.
 */
@Composable
private fun PlayerControlBar(
    firstFocus: FocusRequester,
    showNextPrev: Boolean,
    onStartPlayback: (() -> Unit)? = null,
    onReconnect: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
    onSwitchAudio: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.95f), Color.Transparent),
                ),
            )
            .padding(horizontal = 24.dp, vertical = 16.dp)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionDown) {
                    onDismiss(); true
                } else false
            },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onStartPlayback != null) {
            ControlButton(
                "▶  Start playback",
                onClick = onStartPlayback,
                modifier = Modifier.focusRequester(firstFocus),
            )
        }
        // Reconnect is the default first control; when a player is waiting for
        // a gesture, Start playback takes initial focus instead.
        ControlButton(
            "↻  Reconnect",
            onClick = onReconnect,
            modifier = if (onStartPlayback == null) Modifier.focusRequester(firstFocus) else Modifier,
        )
        if (showNextPrev) {
            ControlButton("⏮  Prev", onClick = onPrev)
            ControlButton("Next Episode  ▶|", onClick = onNext)
        }
        if (onSwitchAudio != null) {
            ControlButton("Audio  (Sub/Dub)", onClick = onSwitchAudio)
        }
        ControlButton("⟵  Back", onClick = onBack)
    }
}

@Composable
private fun ControlButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = modifier.onFocusChanged { focused = it.isFocused },
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Black.copy(alpha = 0.55f),
            focusedContainerColor = Color.White.copy(alpha = 0.92f),
        ),
        shape = ClickableSurfaceDefaults.shape(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)),
    ) {
        Text(
            text = label,
            color = if (focused) Color.Black else Color.White,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}

/**
 * Best-effort seek for HTML5 media exposed by the embed's top document or a
 * same-origin iframe. Cross-origin iframe media remains intentionally opaque
 * to WebView JavaScript; those providers can still play, but cannot expose a
 * safe generic resume hook to the app.
 */
private fun resumePlaybackScript(positionMs: Long): String {
    val targetMs = positionMs.coerceAtLeast(1L)
    return """
        (function() {
          var targetMs = $targetMs;
          var targetSeconds = targetMs / 1000.0;
          var state = window.__dtResumePlayback;
          if (!state || state.targetMs !== targetMs) {
            state = { targetMs: targetMs, applied: false, attempts: 0, media: null };
            window.__dtResumePlayback = state;
          }

          function findMedia(root) {
            try {
              var media = root.querySelector('video');
              if (media) return media;
              var frames = root.querySelectorAll('iframe');
              for (var i = 0; i < frames.length; i++) {
                try {
                  var doc = frames[i].contentDocument;
                  if (doc) {
                    var nested = findMedia(doc);
                    if (nested) return nested;
                  }
                } catch (e) {}
              }
            } catch (e) {}
            return null;
          }

          function retry() {
            if (state.attempts++ < 120) setTimeout(apply, 250);
          }

          function apply() {
            var media = findMedia(document);
            if (!media) { retry(); return; }
            if (state.applied && state.media === media) return;
            var duration = Number(media.duration);
            if (!isFinite(duration) || duration <= 0) { retry(); return; }
            try {
              media.currentTime = Math.min(targetSeconds, Math.max(0, duration - 0.25));
              state.media = media;
              state.applied = true;
            } catch (e) { retry(); }
          }

          apply();
        })();
    """.trimIndent()
}

/** Ask a same-document/same-origin HTML5 player to start after a user
 * gesture. [probeForPlayer] only reports `video-pending` when it can see this
 * media element, so this never attempts to pierce an opaque cross-origin
 * frame. */
private val START_PENDING_MEDIA_JS = """
    (function() {
      function visible(el) {
        try {
          var s = window.getComputedStyle(el);
          var r = el.getBoundingClientRect();
          return s.display !== 'none' && s.visibility !== 'hidden' &&
            Number(s.opacity || 1) > 0 && r.width > 0 && r.height > 0;
        } catch (e) { return false; }
      }
      function clickPlayControls(root) {
        try {
          var controls = root.querySelectorAll(
            'button,[role="button"],[aria-label],[title],.play,.start'
          );
          for (var i = 0; i < controls.length; i++) {
            var el = controls[i];
            if (!visible(el)) continue;
            var label = ((el.getAttribute('aria-label') || '') + ' ' +
              (el.getAttribute('title') || '') + ' ' +
              (el.textContent || '')).toLowerCase();
            if (!/(^|\\b)(play|start|watch|resume|unmute)(\\b|$)/.test(label)) continue;
            try { el.focus(); } catch (e) {}
            try { el.click(); } catch (e) {}
            try { el.dispatchEvent(new MouseEvent('click', {bubbles:true})); } catch (e) {}
            return true;
          }
        } catch (e) {}
        return false;
      }
      function findMedia(root) {
        try {
          var media = root.querySelector('video');
          if (media) return media;
          var frames = root.querySelectorAll('iframe');
          for (var i = 0; i < frames.length; i++) {
            try {
              var doc = frames[i].contentDocument;
              if (doc) {
                var nested = findMedia(doc);
                if (nested) return nested;
              }
            } catch (e) {}
          }
        } catch (e) {}
        return null;
      }
      clickPlayControls(document);
      var frames = document.querySelectorAll('iframe');
      for (var f = 0; f < frames.length; f++) {
        try {
          if (visible(frames[f])) {
            frames[f].focus();
            frames[f].click();
          }
        } catch (e) {}
      }
      var media = findMedia(document);
      if (media) {
        try { media.focus(); } catch (e) {}
        try {
          media.muted = false;
          media.defaultMuted = false;
          media.volume = 1.0;
        } catch (e) {}
        try { media.load(); } catch (e) {}
        try { media.dispatchEvent(new Event('play', {bubbles:true})); } catch (e) {}
        try {
          var p = media.play();
          if (p && p.catch) p.catch(function() {});
        } catch (e) {}
      }
    })();
""".trimIndent()

/**
 * Providers commonly mount their HTML5 element after the outer page finishes,
 * and some explicitly start it muted. Apply audio state for a short, bounded
 * startup window so a successful route starts audible without keeping a
 * permanent DOM observer or changing a viewer's later mute choice.
 * Cross-origin frames remain opaque to WebView; those providers must expose
 * their own audio controls or use the native player path.
 */
private val UNMUTE_MEDIA_JS = """
    (function() {
      var run = (window.__dtUnmuteRun || 0) + 1;
      window.__dtUnmuteRun = run;

      function unmuteControls(root) {
        try {
          var controls = root.querySelectorAll(
            'button,[role="button"],[aria-label],[title]'
          );
          for (var i = 0; i < controls.length; i++) {
            var el = controls[i];
            var label = ((el.getAttribute('aria-label') || '') + ' ' +
              (el.getAttribute('title') || '') + ' ' +
              (el.textContent || '')).toLowerCase().trim();
            if (!/(unmute|turn sound on|enable audio|sound on)/.test(label)) continue;
            try { el.click(); } catch (e) {}
          }
        } catch (e) {}
      }

      function apply(root) {
        try {
          var media = root.querySelectorAll('video,audio');
          for (var i = 0; i < media.length; i++) {
            try {
              media[i].muted = false;
              media[i].defaultMuted = false;
              media[i].volume = 1.0;
            } catch (e) {}
          }
          unmuteControls(root);
          var frames = root.querySelectorAll('iframe');
          for (var j = 0; j < frames.length; j++) {
            try {
              var doc = frames[j].contentDocument;
              if (doc) apply(doc);
            } catch (e) {}
          }
        } catch (e) {}
      }

      function applyIfCurrent() {
        if (window.__dtUnmuteRun === run) apply(document);
      }

      applyIfCurrent();
      [0, 150, 500, 1200, 2500, 5000, 9000].forEach(function(delayMs) {
        setTimeout(applyIfCurrent, delayMs);
      });
    })();
""".trimIndent()

private val WEB_PROGRESS_JS = """
    (function() {
      function findMedia(root) {
        try {
          var media = root.querySelector('video');
          if (media) return media;
          var frames = root.querySelectorAll('iframe');
          for (var i = 0; i < frames.length; i++) {
            try {
              var doc = frames[i].contentDocument;
              if (doc) {
                var nested = findMedia(doc);
                if (nested) return nested;
              }
            } catch (e) {}
          }
        } catch (e) {}
        return null;
      }

      var media = findMedia(document);
      if (!media) return null;
      var position = Number(media.currentTime);
      var duration = Number(media.duration);
      if (!isFinite(position) || position <= 0) return null;
      return {
        positionMs: Math.round(position * 1000),
        durationMs: isFinite(duration) && duration > 0 ? Math.round(duration * 1000) : 0
      };
    })();
""".trimIndent()

private fun parseWebProgress(raw: String?): WebProgress? {
    val payload = raw?.trim()?.takeUnless { it.isEmpty() || it == "null" } ?: return null
    val json = runCatching { JSONObject(payload) }.getOrNull() ?: return null
    val positionMs = json.optLong("positionMs", 0L).coerceAtLeast(0L)
    if (positionMs <= 0) return null
    return WebProgress(
        positionMs = positionMs,
        durationMs = json.optLong("durationMs", 0L).coerceAtLeast(0L),
    )
}

private suspend fun readWebProgress(webView: WebView): WebProgress? {
    val raw = runCatching {
        kotlinx.coroutines.suspendCancellableCoroutine<String?> { cont ->
            val posted = runCatching {
                webView.post {
                    runCatching {
                        webView.evaluateJavascript(WEB_PROGRESS_JS) { value ->
                            if (cont.isActive) cont.resumeWith(Result.success(value))
                        }
                    }.onFailure {
                        if (cont.isActive) cont.resumeWith(Result.failure(it))
                    }
                }
            }.getOrDefault(false)
            if (!posted && cont.isActive) cont.resumeWith(Result.success(null))
        }
    }.getOrNull()
    return parseWebProgress(raw)
}

private fun readWebProgressAsync(webView: WebView, onProgress: (WebProgress) -> Unit) {
    runCatching {
        if (!webView.post {
                runCatching {
                    webView.evaluateJavascript(WEB_PROGRESS_JS) { value ->
                        parseWebProgress(value)?.let(onProgress)
                    }
                }
            }) return
    }
}

/**
 * "Is the embed actually playing?" check, two-stage:
 *
 *  1) DOM probe — `<video>` in the main doc or same-origin iframes.
 *     Cross-origin iframes (where most embeds live) are noted but NOT
 *     trusted on their own — too easy to be tricked by an empty wrapper.
 *  2) Resource Timing API probe — has the page actually fetched any
 *     media bytes (.m3u8 / .ts / .mp4 / .m4s / .key / .webm)? Resource
 *     Timing entries are visible across origins (they don't expose
 *     content, just URLs/timings), so this works through the
 *     vidsrc -> vsembed -> cloudnestra iframe chain.
 *
 * Returns a [PlayerProbe] with one of these signals: "media" (real playback
 * confirmed by network traffic), "video-ready" / "iframe-video-ready" (a
 * DOM-side player has metadata and can play), "video-pending" (a player tag
 * exists but its media has not loaded), "iframe-cross-origin" (a wrapper we
 * cannot inspect), or "none". When the DOM exposes a finite duration, it is
 * returned in milliseconds so short previews can be rejected consistently
 * with native ExoPlayer routes.
 *
 * Caller decides what to accept. Strong gate = require "media".
 */
private suspend fun probeForPlayer(webView: WebView): PlayerProbe {
    val js = """
        (function(){
          function result(signal, durationMs) {
            var duration = Number(durationMs);
            return signal + '|' + (isFinite(duration) && duration > 0 ?
              Math.round(duration) : 0);
          }

          // Resource Timing tells us if any media segment has been fetched.
          // Cross-origin entries are visible by URL — perfect for the
          // vidsrc -> cloudnestra iframe chain where we can't poke into
          // contentDocument but CAN see the network it fired. Keep this as a
          // hint until after the DOM probe so a readable <video> duration can
          // reject a short preview instead of being hidden by a generic
          // "media" result.
          var sawMedia = false;
          try {
            var entries = (performance.getEntriesByType('resource') || []);
            for (var i = 0; i < entries.length; i++) {
              var name = entries[i].name || '';
              if (/\.(m3u8|ts|mp4|m4s|webm|aac|key)(\?|$)/i.test(name)) {
                sawMedia = true;
                break;
              }
            }
          } catch (e) {}

          // VidNest's normal page shell is often HTTP 200 even when its
          // client-side server lookup has exhausted all mirrors. Use visible
          // text only so hidden Next.js/RSC metadata containing "404" cannot
          // turn a healthy player into a false failure.
          try {
            var host = (location.hostname || '').toLowerCase();
            var bodyText = (document.body && document.body.innerText || '').toLowerCase();
            var vidnest = host === 'vidnest.fun' || host === 'www.vidnest.fun' ||
              host.slice(-12) === '.vidnest.fun';
            if (vidnest && (bodyText.indexOf('404') >= 0 ||
                bodyText.indexOf('not found') >= 0 ||
                bodyText.indexOf('server returned') >= 0 ||
                bodyText.indexOf('failed to load from') >= 0)) {
              return result('vidnest-error', 0);
            }
          } catch (e) {}

          var sawVideo = false;
          var sawCrossOrigin = false;
          function inspect(root, nested) {
            try {
              var media = root.querySelectorAll('video');
              for (var m = 0; m < media.length; m++) {
                sawVideo = true;
                var v = media[m];
                var duration = Number(v.duration);
                if (v.readyState >= 2 || (isFinite(duration) && duration > 0)) {
                  return result(
                    nested ? 'iframe-video-ready' : 'video-ready',
                    isFinite(duration) && duration > 0 ? duration * 1000 : 0
                  );
                }
              }
              var frames = root.querySelectorAll('iframe');
              for (var i = 0; i < frames.length; i++) {
                var src = frames[i].getAttribute('src') || '';
                if (!src || src.indexOf('about:') === 0) continue;
                try {
                  var doc = frames[i].contentDocument;
                  if (doc) {
                    var nestedResult = inspect(doc, true);
                    if (nestedResult) return nestedResult;
                  }
                } catch (e) {
                  sawCrossOrigin = true;
                }
              }
            } catch (e) {}
            return null;
          }
          var inspected = inspect(document, false);
          if (inspected) return inspected;
          if (sawMedia) return result('media', 0);
          if (sawCrossOrigin) return result('iframe-cross-origin', 0);
          if (sawVideo) return result('video-pending', 0);
          return result('none', 0);
        })();
    """.trimIndent()
    val raw = kotlinx.coroutines.suspendCancellableCoroutine<String> { cont ->
        webView.post {
            webView.evaluateJavascript(js) { value ->
                cont.resumeWith(Result.success(value ?: "\"none|0\""))
            }
        }
    }
    return parsePlayerProbe(raw)
}

private fun parsePlayerProbe(raw: String?): PlayerProbe {
    val value = raw?.trim()?.removeSurrounding("\"").orEmpty()
    if (value.isBlank()) return PlayerProbe("none")
    val parts = value.split('|', limit = 2)
    return PlayerProbe(
        signal = parts.firstOrNull().orEmpty().ifBlank { "none" },
        durationMs = parts.getOrNull(1)
            ?.toLongOrNull()
            ?.coerceAtLeast(0L)
            ?: 0L,
    )
}

@Composable
private fun ErrorOverlay(
    message: String,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onPickServer: (() -> Unit)? = null,
) {
    // The WebView under us holds focus while playing. When the overlay
    // shows up, the remote keeps sending events to the WebView and the
    // buttons feel unclickable. Request focus on the first action as soon
    // as the overlay enters composition so D-pad lands on it.
    val retryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(60)
        runCatching { retryFocus.requestFocus() }
        delay(150)
        runCatching { retryFocus.requestFocus() }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(10f)
            // Never leave a failed embed/ad wall visible behind the error
            // message. A failed mirror is a clean, opaque app state. Consume
            // pointer input at the final pass too: the WebView is still in
            // the composition behind this Box until the user chooses an
            // action, and an air-mouse click must not land on provider HTML.
                .background(Color.Black)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Final)
                            .changes
                            .forEach { it.consume() }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(40.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (onPickServer != null) {
                    Button(
                        onClick = onPickServer,
                        modifier = Modifier.focusRequester(retryFocus),
                    ) {
                        Text("Choose server", modifier = Modifier.padding(horizontal = 8.dp))
                    }
                    Button(onClick = onRetry) {
                        Text("Retry", modifier = Modifier.padding(horizontal = 8.dp))
                    }
                } else {
                    Button(
                        onClick = onRetry,
                        modifier = Modifier.focusRequester(retryFocus),
                    ) {
                        Text("Retry", modifier = Modifier.padding(horizontal = 8.dp))
                    }
                }
                Spacer(Modifier.width(4.dp))
                Button(onClick = onBack) {
                    Text("Back", modifier = Modifier.padding(horizontal = 8.dp))
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun WebView.configureForEmbedPlayback() {
    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        mediaPlaybackRequiresUserGesture = false
        loadWithOverviewMode = true
        useWideViewPort = true
        mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        allowFileAccess = false
        allowContentAccess = false
        @Suppress("DEPRECATION")
        run {
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
        }
        userAgentString = DESKTOP_UA
        javaScriptCanOpenWindowsAutomatically = false
        // Keep the single-window contract explicit. onCreateWindow also
        // rejects attempts, but false prevents the WebView from allocating a
        // secondary window before that callback is reached.
        setSupportMultipleWindows(false)
    }
}

private class EmbedWebViewClient(
    private val blocker: HostBlocker?,
    private val cosmeticCss: String,
    private val mainFrameHost: () -> String?,
    private val captionsDefaultOn: () -> Boolean,
    private val startPositionMs: Long,
    private val onMainFrameStarted: (String) -> Unit,
    private val onMainFrameFinished: () -> Unit,
    private val onMainFrameError: (Int, String, String?) -> Unit,
    private val onMainFrameHttpError: (Int, String?) -> Unit,
    private val onResourceBlocked: (String) -> Unit,
    private val onAdGateDetected: (WebView) -> Unit = {},
    private val onUnsafeContentDetected: (WebView) -> Unit = {},
    private val onEmbedBlocked: () -> Unit = {},
    private val onVideoEnded: () -> Unit = {},
    // Best-effort "video ended" from a non-YouTube embed (postMessage hook).
    private val onEmbedEnded: () -> Unit = {},
    // Inject the embed-ended postMessage listener after page load.
    private val injectEndedHook: Boolean = false,
) : WebViewClient() {

    private val blockedHostsLogged = ConcurrentHashMap.newKeySet<String>()
    private val gateUrlsHandled = ConcurrentHashMap.newKeySet<String>()

    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
        super.onPageStarted(view, url, favicon)
        url?.let(gateUrlsHandled::remove)
        view.evaluateJavascript(ANTI_REDIRECT_JS, null)
        view.evaluateJavascript(PREPARE_VIDFAST_PLAYBACK_JS, null)
        view.evaluateJavascript(AUTO_SKIP_INTRO_OUTRO_JS, null)
        view.evaluateJavascript(UNMUTE_MEDIA_JS, null)
        view.evaluateJavascript(HIDE_PLAYER_TITLE_JS, null)
        if (!captionsDefaultOn()) view.evaluateJavascript(DISABLE_CAPTIONS_JS, null)
        if (startPositionMs > 0) view.evaluateJavascript(resumePlaybackScript(startPositionMs), null)
        if (url != null && url != "about:blank") {
            DebugLog.d(TAG, "page-start ${truncUrl(url)}")
            onMainFrameStarted(url)
        }
    }

    override fun onPageFinished(view: WebView, url: String?) {
        super.onPageFinished(view, url)
        view.evaluateJavascript(ANTI_REDIRECT_JS, null)
        view.evaluateJavascript(PREPARE_VIDFAST_PLAYBACK_JS, null)
        view.evaluateJavascript(AUTO_SKIP_INTRO_OUTRO_JS, null)
        view.evaluateJavascript(UNMUTE_MEDIA_JS, null)
        view.evaluateJavascript(HIDE_PLAYER_TITLE_JS, null)
        if (!captionsDefaultOn()) view.evaluateJavascript(DISABLE_CAPTIONS_JS, null)
        if (startPositionMs > 0) view.evaluateJavascript(resumePlaybackScript(startPositionMs), null)
        // Only the top document's onPageFinished fires with the WebView's own URL.
        if (url != null && url != "about:blank" && url == view.url) {
            DebugLog.i(TAG, "page-finish ${truncUrl(url)}")
            view.evaluateJavascript(UNSAFE_CONTENT_DETECT_JS) { unsafeResult ->
                if (view.url != url) return@evaluateJavascript
                if (unsafeResult?.trim() == "true") {
                    DebugLog.w(TAG, "unsafe content metadata detected ${truncUrl(url)}")
                    onUnsafeContentDetected(view)
                } else {
                    scanForGate(view, url, markLoaded = true)
                    // YouTube can render its verification wall after the
                    // initial page-finished callback. Recheck twice while the
                    // same top-level page is still active; this remains
                    // bounded and avoids leaving a delayed HTTP-200 wall on
                    // screen.
                    view.postDelayed({ scanForGate(view, url, markLoaded = false) }, 1_200L)
                    view.postDelayed({ scanForGate(view, url, markLoaded = false) }, 3_500L)
                }
            }
        }
        if (injectEndedHook) {
            view.evaluateJavascript(ENDED_HOOK_JS, null)
        }

        if (cosmeticCss.isBlank()) return
        val jsLiteral = JSONObject.quote(cosmeticCss)
        val script = """
            (function () {
              var s = document.createElement('style');
              s.setAttribute('data-dt-streamz','cosmetic');
              s.textContent = $jsLiteral;
              document.head.appendChild(s);
            })();
        """.trimIndent()
        view.evaluateJavascript(script, null)
    }

    private fun scanForGate(view: WebView, expectedUrl: String, markLoaded: Boolean) {
        if (view.url != expectedUrl) return
        view.evaluateJavascript(AD_GATE_DETECT_JS) { gateResult ->
            if (view.url != expectedUrl) return@evaluateJavascript
            if (gateResult?.trim() == "true") {
                if (gateUrlsHandled.add(expectedUrl)) {
                    DebugLog.w(TAG, "ad/verification gate detected ${truncUrl(expectedUrl)}")
                    onAdGateDetected(view)
                }
            } else if (markLoaded) {
                onMainFrameFinished()
            }
        }
    }

    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceError,
    ) {
        super.onReceivedError(view, request, error)
        if (!request.isForMainFrame) return
        DebugLog.w(TAG, "main-frame err code=${error.errorCode} desc=${error.description} url=${truncUrl(request.url?.toString().orEmpty())}")
        onMainFrameError(error.errorCode, "Embed failed to load: ${error.description}", request.url?.toString())
    }

    override fun onReceivedHttpError(
        view: WebView,
        request: WebResourceRequest,
        errorResponse: WebResourceResponse,
    ) {
        super.onReceivedHttpError(view, request, errorResponse)
        if (!request.isForMainFrame) return
        onMainFrameHttpError(errorResponse.statusCode, request.url?.toString())
    }

    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest,
    ): Boolean {
        val url = request.url ?: return false
        val scheme = url.scheme
        // Sentinel from our YouTube embed wrapper: the IFrame API reported the
        // video can't be embedded. Trigger the watch-page fallback and consume.
        if (scheme == YT_FALLBACK_SCHEME) {
            onEmbedBlocked()
            return true
        }
        // Our YouTube wrapper pinged us that the video ended — queue the next
        // related one (autoplay cycle). Consume; nothing actually navigates.
        if (scheme == YT_NEXT_SCHEME) {
            onVideoEnded()
            return true
        }
        // Best-effort "video ended" from a non-YouTube embed's postMessage hook.
        if (scheme == DT_NEXT_SCHEME) {
            DebugLog.i(TAG, "embed reported ended -> auto-next")
            onEmbedEnded()
            return true
        }
        if (scheme != "http" && scheme != "https") return true
        if (scheme == "http") {
            DebugLog.w(TAG, "blocked cleartext navigation host=${url.host?.lowercase() ?: "unknown"}")
            return true
        }

        // Intercept top-level main frame navigation hijacks (e.g. ad popups redirecting to investing pages)
        if (request.isForMainFrame) {
            val reqHost = url.host?.lowercase() ?: ""
            val mainHost = mainFrameHost()
            if (mainHost != null && reqHost.isNotBlank() && !shareEffectiveDomain(mainHost, reqHost)) {
                val isAllowed = CDN_ALLOWLIST_SUFFIXES.any { reqHost == it || reqHost.endsWith(".$it") } ||
                    ALLOWED_EMBED_DOMAINS.any { reqHost == it || reqHost.endsWith(".$it") }
                if (!isAllowed) {
                    DebugLog.w(TAG, "Blocked top-level ad redirect to $reqHost from $mainHost")
                    return true
                }
            }
        }
        return false
    }

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest,
    ): WebResourceResponse? {
        val url = request.url ?: return null
        if (url.scheme.equals("http", ignoreCase = true)) {
            DebugLog.w(TAG, "blocked cleartext resource host=${url.host?.lowercase() ?: "unknown"}")
            onResourceBlocked(url.host?.lowercase().orEmpty())
            return blockedResourceResponse()
        }
        val host = url.host?.lowercase() ?: return null
        val path = url.path.orEmpty()
        // This boundary remains active even when the normal adblock setting is
        // off. It prevents known explicit hosts and paths from becoming a
        // playable subresource or redirect inside an otherwise valid mirror.
        if (isUnsafeRequest(host, path)) {
            DebugLog.w(TAG, "blocked unsafe request host=$host")
            onResourceBlocked(host)
            return blockedResourceResponse()
        }
        if (!HostBlocker.isEnabled()) return null
        // 1. Never block the main frame — that just bricks the screen.
        if (request.isForMainFrame) return null
        // Keep the blocker active during playback. Media paths and known CDNs
        // remain allowed below, while late ad/telemetry hosts stay filtered.
        // The old blanket playback bypass was broad enough to let an embed's
        // unrelated adult video through.
        // 2. Never block 1st-party requests of whatever the embed loaded.
        val main = mainFrameHost()
        if (main != null && shareEffectiveDomain(main, host)) return null
        // 3. Never block media-y file types — even if the host is on the
        //    list, killing chunks/manifests/keys turns the embed into a
        //    blank page with no actual ad value gained.
        if (MEDIA_PATH.containsMatchIn(path)) return null
        // 4. Allow well-known stream CDNs by suffix.
        if (CDN_ALLOWLIST_SUFFIXES.any { host == it || host.endsWith(".$it") }) return null

        if (blocker?.isBlocked(host) == true) {
            // Ad-heavy mirrors can request the same blocked host hundreds of
            // times. Keep a diagnostic hint, but do not turn the debug ring
            // and logcat into playback work themselves.
            if (blockedHostsLogged.add(host)) {
                DebugLog.d(TAG, "blocked $host main=$main")
            }
            onResourceBlocked(host)
            return blockedResourceResponse()
        }
        return super.shouldInterceptRequest(view, request)
    }
}

/**
 * HTML5 fullscreen handler + window creation suppressor.
 */
private class FullscreenChromeClient(
    private val getActivity: () -> Activity?,
    private val getWebView: () -> WebView?,
) : WebChromeClient() {
    private var customView: View? = null
    private var callback: CustomViewCallback? = null
    private var savedSystemUi: Int = 0

    override fun onCreateWindow(
        view: WebView?,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: android.os.Message?,
    ): Boolean {
        DebugLog.w(TAG, "onCreateWindow suppressed (popup attempt blocked, gesture=$isUserGesture)")
        return false
    }

    override fun onShowCustomView(view: View, cb: CustomViewCallback) {
        if (customView != null) {
            // Player tried to enter fullscreen twice without hiding —
            // dismiss the new request to avoid leaking an orphan view.
            cb.onCustomViewHidden()
            return
        }
        val activity = getActivity() ?: run {
            DebugLog.w(TAG, "onShowCustomView: no activity — dismissing")
            cb.onCustomViewHidden()
            return
        }
        // Diagnostic marker for the "D-pad does nothing during anime playback"
        // report: when the embed enters HTML5 fullscreen the WebView is hidden
        // and the video custom view takes the remote's keys, so our D-pad key
        // listener (on the now-hidden WebView) never fires. If this line shows
        // up in the debug log right before the D-pad goes dead, that's the cause.
        DebugLog.i(TAG, "fullscreen ENTER — embed took a custom view; d-pad now routes to the video surface, not our key listener")
        customView = view
        callback = cb
        getWebView()?.visibility = View.GONE
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        content.addView(
            view,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        @Suppress("DEPRECATION")
        run {
            savedSystemUi = activity.window.decorView.systemUiVisibility
            activity.window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
        }
    }

    override fun onHideCustomView() {
        val view = customView ?: return
        DebugLog.i(TAG, "fullscreen EXIT — WebView visible again, d-pad listener restored")
        val activity = getActivity()
        (view.parent as? ViewGroup)?.removeView(view)
        getWebView()?.let {
            it.visibility = View.VISIBLE
            it.requestFocus()
        }
        if (activity != null) {
            @Suppress("DEPRECATION")
            activity.window.decorView.systemUiVisibility = savedSystemUi
        }
        callback?.onCustomViewHidden()
        customView = null
        callback = null
    }

    /** Idempotent escape hatch for AndroidView.onRelease + BACK. */
    fun forceExit() {
        if (customView != null) onHideCustomView()
    }

    fun isInCustomView(): Boolean = customView != null

    override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
        val tag = "WebPlayer/js"
        val body = "${msg.message()} @${msg.sourceId()?.substringAfterLast('/')}:${msg.lineNumber()}"
        when (msg.messageLevel()) {
            ConsoleMessage.MessageLevel.ERROR -> Log.w(tag, body)
            ConsoleMessage.MessageLevel.WARNING -> Log.w(tag, body)
            else -> Log.i(tag, body)
        }
        return true
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/**
 * Approximate eTLD+1 comparison without the full Public Suffix List.
 * Takes the last two labels — works for typical streaming hosts (.com,
 * .net, .to, .ru, .xyz). Misses .co.uk-style TLDs but those are rare in
 * this corner of the web; false-positive direction is "let it through",
 * which is the safer bias for a player.
 */
private fun shareEffectiveDomain(a: String, b: String): Boolean {
    val ad = a.split('.').takeLast(2).joinToString(".")
    val bd = b.split('.').takeLast(2).joinToString(".")
    return ad.isNotBlank() && ad == bd
}

private fun hostOf(url: String): String? = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull()

private fun isVidNestUrl(url: String): Boolean =
    hostOf(url)?.let { host ->
        host == "vidnest.fun" || host == "www.vidnest.fun" || host.endsWith(".vidnest.fun")
    } == true

private fun vidNestRetryUrl(url: String, attempt: Int): String =
    runCatching {
        Uri.parse(url).buildUpon()
            .appendQueryParameter("dt_retry", attempt.toString())
            .build()
            .toString()
    }.getOrDefault(url)

/**
 * Pointer icon for the player WebView. [hidden] = our own YouTube embed,
 * where we suppress the OS mouse cursor entirely (TYPE_NULL); otherwise a
 * normal arrow so cross-origin embeds stay clickable.
 */
private fun pointerIconFor(ctx: Context, hidden: Boolean): android.view.PointerIcon =
    android.view.PointerIcon.getSystemIcon(
        ctx,
        if (hidden) android.view.PointerIcon.TYPE_NULL else android.view.PointerIcon.TYPE_ARROW,
    )

/**
 * Returns only the origin for diagnostics. Search terms, title slugs, IDs,
 * query parameters, and redirect tokens must never enter the debug ring or a
 * user-initiated debug upload.
 */
private fun truncUrl(url: String, max: Int = 90): String {
    val parsed = runCatching { Uri.parse(url) }.getOrNull()
    val scheme = parsed?.scheme ?: return "<invalid-url>"
    val host = parsed.host ?: return "$scheme://<no-host>"
    return "$scheme://${host.lowercase()}".take(max)
}

private fun defaultReferer(embedUrl: String): String {
    val uri = runCatching { Uri.parse(embedUrl) }.getOrNull()
    val scheme = uri?.scheme ?: "https"
    val host = uri?.host ?: return "https://www.google.com/"
    return "$scheme://$host/"
}

private val MEDIA_PATH = Regex(
    """\.(m3u8|m3u|mpd|ts|mp4|m4s|m4a|aac|flac|webm|ogg|opus|vtt|srt|ass|key)(?:$|\?)""",
    RegexOption.IGNORE_CASE,
)

private val UNSAFE_HOST_MARKERS = listOf(
    "porn", "pornhub", "xvideos", "xhamster", "youporn", "redtube",
    "spankbang", "chaturbate", "onlyfans", "gayporn", "gaytube",
    "adultfriendfinder", "adultworld",
)

private val UNSAFE_PATH_MARKERS = listOf(
    "/porn", "/xxx", "/xvideos", "/xhamster", "/pornhub", "/redtube",
    "/youporn", "/spankbang", "/chaturbate", "/onlyfans", "/gayporn",
    "/gaytube",
)

private fun isUnsafeRequest(host: String, path: String): Boolean =
    UNSAFE_HOST_MARKERS.any { host == it || host.contains(it) } ||
        UNSAFE_PATH_MARKERS.any { path.contains(it, ignoreCase = true) }

private fun blockedResourceResponse(): WebResourceResponse = WebResourceResponse(
    "text/plain",
    "utf-8",
    403,
    "Blocked",
    emptyMap(),
    ByteArrayInputStream(ByteArray(0)),
)

/**
 * Streaming CDN suffixes seen in vidsrc/megacloud/2embed playback paths.
 * Matched by exact host or as a parent-domain suffix. Keep tight — the
 * adblock list is the long tail; this is just the must-allow shortlist.
 */
private val CDN_ALLOWLIST_SUFFIXES = setOf(
    "akamaized.net",
    "akamaihd.net",
    "cloudfront.net",
    "edgesuite.net",
    "fastly.net",
    "googlevideo.com",
    "ytimg.com",
    // YouTube embed player (ytembed:// wrapper) core resources — keep these
    // off the adblock chopping block or the IFrame player can't initialise.
    "youtube.com",
    "youtube-nocookie.com",
    "ggpht.com",
    "gstatic.com",
    "cloudnestra.com",
    "vsembed.ru",
    "tmstr.shop",
    "tmstr2.shop",
    "megacloud.tv",
    "megacloud.club",
    "megacloud.blog",
    "megacloud.store",
    "megaup.cc",
    "megaup.site",
    "rabbitstream.net",
    "streamtape.com",
    "streamtape.net",
    "doodstream.com",
    "dood.la",
    "filemoon.sx",
    "filemoon.to",
    "vidplay.online",
    "vidplay.site",
    "mycloud.to",
    "mixdrop.co",
    "upcloud.to",
)

private val ALLOWED_EMBED_DOMAINS = setOf(
    "vidsrc.to", "vidsrc.cc", "vidsrc.mov", "vidsrc.me", "vidsrc.xyz", "vidsrc.in", "vidsrc.pm", "vidsrc.net",
    "vidlink.pro", "vidfast.pro", "vidfast.vc", "multiembed.mov", "2embed.cc", "2embed.skin", "megacloud.tv",
    "animekai.to", "anikai.to", "gogoanime.by", "gogoanime.cl", "megavid.buzz", "anisrc.com", "youtube.com", "youtube-nocookie.com"
)

private val ANTI_REDIRECT_JS = """
    (function(){
      if (window.__dtAntiRedirect) return; window.__dtAntiRedirect = true;
      try {
        window.open = function() { console.log('[viewmaxxing] Blocked window.open popup'); return null; };
      } catch (x) {}
      try {
        Object.defineProperty(window, 'onbeforeunload', { get: function(){ return null; }, set: function(){} });
      } catch (x) {}
      document.addEventListener('click', function(e) {
        var target = e.target;
        while (target && target !== document) {
          if (target.tagName === 'A') {
            if (target.getAttribute('target') === '_blank') {
              target.removeAttribute('target');
            }
          }
          target = target.parentNode;
        }
      }, true);
    })();
""".trimIndent()

/**
 * Some embed hosts render their own "You're Watching / title" banner inside
 * the WebView. The app already owns title presentation everywhere outside the
 * player, so hide only a small, top-of-player element with that exact marker.
 * A short retry window covers pages that add the header after the first load.
 */
private val HIDE_PLAYER_TITLE_JS = """
    (function(){
      if (window.__dtHidePlayerTitle) return;
      window.__dtHidePlayerTitle = true;
      function hideTitle() {
        try {
          var nodes = document.querySelectorAll('body *');
          for (var i = 0; i < nodes.length; i++) {
            var el = nodes[i];
            var text = (el.innerText || '').replace(/\s+/g, ' ').trim();
            if (!/^you'?re watching\b/i.test(text) || text.length > 220) continue;
            var rect = el.getBoundingClientRect();
            if (rect.top > 240 || rect.height > 160 || rect.width < 120) continue;
            var target = el;
            while (target.parentElement) {
              var parent = target.parentElement;
              var parentText = (parent.innerText || '').replace(/\s+/g, ' ').trim();
              var parentRect = parent.getBoundingClientRect();
              if (!/^you'?re watching\b/i.test(parentText) || parentText.length > 220 ||
                  parentRect.top > 240 || parentRect.height > 160) break;
              target = parent;
            }
            target.style.setProperty('display', 'none', 'important');
            return;
          }
        } catch (e) {}
      }
      // Providers often replace their fetching shell with the real player
      // controls well after the first page-finished callback. Use sparse
      // retries instead of a permanent DOM poll so this cosmetic repair cannot
      // become a source of playback jank on a low-power box.
      var delays = [0, 1000, 2000, 4000, 8000, 16000, 32000, 64000];
      for (var i = 0; i < delays.length; i++) {
        setTimeout(hideTitle, delays[i]);
      }
    })();
""".trimIndent()

/**
 * VidNest currently marks an English text track DEFAULT even on `/dub`, adds
 * tracks asynchronously, and can restore a saved caption preference. Watch
 * only the bounded startup window so late tracks are disabled without
 * fighting a later user click that intentionally turns captions on.
 */
private val DISABLE_CAPTIONS_JS = """
    (function(){
      var existing = window.__dtCaptionBootstrap;
      if (existing) {
        try { existing.disable(); } catch (e) {}
        return;
      }

      var stopped = false;
      var observer = null;
      var scanTimer = 0;
      var stopTimer = 0;
      var scanQueued = false;
      var storageReset = false;

      function isCaptionKind(kind) {
        kind = (kind || '').toLowerCase();
        return kind === 'captions' || kind === 'subtitles';
      }

      function resetProviderCaptionPreference() {
        if (storageReset) return;
        storageReset = true;
        try {
          var raw = localStorage.getItem('vds-player');
          var prefs = raw ? JSON.parse(raw) : {};
          if (!prefs || typeof prefs !== 'object' || Array.isArray(prefs)) prefs = {};
          prefs.captions = false;
          localStorage.setItem('vds-player', JSON.stringify(prefs));
        } catch (e) {}
      }

      function disableCaptions(root) {
        if (stopped) return;
        resetProviderCaptionPreference();
        try {
          root = root && typeof root.querySelectorAll === 'function' ? root : document;
          var tracks = root.querySelectorAll('track');
          for (var i = 0; i < tracks.length; i++) {
            if (isCaptionKind(tracks[i].kind)) {
              tracks[i].default = false;
              tracks[i].removeAttribute('default');
            }
          }
          var media = root.querySelectorAll('video, audio');
          for (var j = 0; j < media.length; j++) {
            var textTracks = media[j].textTracks || [];
            for (var k = 0; k < textTracks.length; k++) {
              if (isCaptionKind(textTracks[k].kind)) {
                textTracks[k].mode = 'disabled';
              }
            }
          }
        } catch (e) {}
      }

      function hookMedia(media) {
        if (media.__dtCaptionHooks) return;
        media.__dtCaptionHooks = true;
        try {
          media.textTracks.addEventListener('addtrack', disableCaptions);
          media.textTracks.addEventListener('change', disableCaptions);
        } catch (e) {}
        ['loadstart', 'loadedmetadata', 'durationchange', 'canplay'].forEach(function(name) {
          try { media.addEventListener(name, disableCaptions); } catch (e) {}
        });
      }

      function scan() {
        if (stopped) return;
        try {
          function visit(root, nested) {
            var media = root.querySelectorAll('video, audio');
            for (var i = 0; i < media.length; i++) hookMedia(media[i]);
            disableCaptions(root);
            // VidNest currently renders in the top document, but walking
            // same-origin frames makes the default deterministic if its
            // player shell moves without granting access to cross-origin ads.
            var frames = root.querySelectorAll('iframe');
            for (var j = 0; j < frames.length; j++) {
              try {
                if (frames[j].contentDocument) visit(frames[j].contentDocument, true);
              } catch (e) {}
            }
          }
          visit(document, false);
        } catch (e) {}
      }

      function scheduleScan() {
        if (stopped || scanQueued) return;
        scanQueued = true;
        setTimeout(function() {
          scanQueued = false;
          scan();
        }, 0);
      }

      function isCaptionControl(node) {
        for (var i = 0; node && node !== document.body && i < 6; i++, node = node.parentElement) {
          var tag = (node.tagName || '').toLowerCase();
          var role = (node.getAttribute && node.getAttribute('role')) || '';
          if (tag !== 'button' && role !== 'button' && tag !== 'media-captions-button') continue;
          var text = [
            node.getAttribute && node.getAttribute('aria-label'),
            node.getAttribute && node.getAttribute('title'),
            node.innerText,
            node.className
          ].join(' ').toLowerCase();
          if (/caption|subtitle|closed.?caption/.test(text)) return true;
        }
        return false;
      }

      function stopForUser(event) {
        if (event && event.type === 'keydown' &&
            event.key !== 'Enter' && event.key !== ' ' &&
            event.keyCode !== 13 && event.keyCode !== 23 && event.keyCode !== 66) return;
        if (isCaptionControl(event && event.target)) stop();
      }

      function stop() {
        if (stopped) return;
        stopped = true;
        if (observer) observer.disconnect();
        if (scanTimer) clearInterval(scanTimer);
        if (stopTimer) clearTimeout(stopTimer);
        document.removeEventListener('pointerdown', stopForUser, true);
        document.removeEventListener('click', stopForUser, true);
        document.removeEventListener('keydown', stopForUser, true);
      }

      window.__dtCaptionBootstrap = { disable: disableCaptions, stop: stop };
      document.addEventListener('pointerdown', stopForUser, true);
      document.addEventListener('click', stopForUser, true);
      document.addEventListener('keydown', stopForUser, true);
      try {
        observer = new MutationObserver(function() { scheduleScan(); });
        if (document.documentElement) {
          observer.observe(document.documentElement, { childList: true, subtree: true });
        }
      } catch (e) {}
      scan();
      // A slower bounded sweep avoids competing with media decoding on the
      // low-power box while the MutationObserver still catches late tracks.
      scanTimer = setInterval(scan, 750);
      stopTimer = setTimeout(stop, 120000);
    })();
""".trimIndent()

/**
 * Mirrors sometimes return an ad/verification wall with HTTP 200, so WebView
 * reports a successful page load even though there is no player. Detect the
 * known gate language before marking the mirror usable; this keeps the wall
 * from flashing behind the error UI or being mistaken for playback.
 */
private val AD_GATE_DETECT_JS = """
    (function(){
      var host = (window.location.hostname || '').toLowerCase();
      var text = ((document.title || '') + ' ' + ((document.body && document.body.innerText) || '')).toLowerCase();
      var genericMarkers = [${VerificationGatePolicy.genericMarkersJavaScript()}];
      for (var i = 0; i < genericMarkers.length; i++) {
        if (text.indexOf(genericMarkers[i]) !== -1) return true;
      }
      var youtubeHost = host === 'youtube.com' || host.endsWith('.youtube.com') ||
        host === 'youtube-nocookie.com' || host.endsWith('.youtube-nocookie.com');
      if (youtubeHost) {
        var youtubeMarkers = [${VerificationGatePolicy.youtubeMarkersJavaScript()}];
        for (var j = 0; j < youtubeMarkers.length; j++) {
          if (text.indexOf(youtubeMarkers[j]) !== -1) return true;
        }
      }
      return false;
    })();
""".trimIndent()

/**
 * A provider can return HTTP 200 for the wrong catalog type. The cold-start
 * TV->movie bug was especially dangerous because one such numeric-id collision
 * returned an adult movie page. Reject explicit markers and structured
 * `adult:true` metadata before the mirror is accepted as playable.
 */
private val UNSAFE_CONTENT_DETECT_JS = """
    (function(){
      try {
        var root = document.documentElement;
        var body = (document.body && document.body.innerText) || '';
        var title = document.title || '';
        var html = (root && root.innerHTML) || '';
        var text = (title + ' ' + body + ' ' + html).toLowerCase();
        var markers = [
          /\bporn\b/i, /xvideos/i, /xhamster/i, /pornhub/i,
          /redtube/i, /youporn/i, /spankbang/i, /chaturbate/i,
          /onlyfans/i, /gay\s*porn/i, /lesbian\s*porn/i, /sex\s*cam/i
        ];
        for (var i = 0; i < markers.length; i++) {
          if (markers[i].test(text)) return true;
        }
        if (/['\"]adult['\"]\s*:\s*true/i.test(text)) return true;
      } catch (e) {}
      return false;
    })();
""".trimIndent()

private const val TAG = "WebPlayer"
private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

// --- YouTube embed player ---------------------------------------------------

/** Source-URL marker for a YouTube video to play via our hosted embed. */
private const val YT_EMBED_SCHEME = "ytembed://"
/** Base origin we host the embed under so the IFrame API has a real origin. */
private const val YT_EMBED_BASE = "https://www.youtube-nocookie.com"
/** Narrow bridge used only by the app-owned YouTube wrapper document. */
private class YouTubePlaybackBridge(
    private val onVideoEnded: () -> Unit,
) {
    @JavascriptInterface
    fun onVideoEnded() = onVideoEnded.invoke()
}

private const val YOUTUBE_BRIDGE_NAME = "DtStreamzYouTube"

/** Navigation sentinel the wrapper hits when the video blocks embedding. */
private const val YT_FALLBACK_SCHEME = "ytfallback"
/** Navigation sentinel the wrapper hits when the current video ends. */
private const val YT_NEXT_SCHEME = "ytnext"
/** Sentinel a non-YouTube embed's postMessage hook hits when the video ends. */
private const val DT_NEXT_SCHEME = "dtnext"

/**
 * Best-effort "video ended" listener injected into non-YouTube embeds. Many
 * players (vidsrc/vidlink/vidnest families) postMessage a player-event to the
 * top window; we can't read the cross-origin <video>, but we can catch that.
 * Conservative: only fires on a clear "ended" signal, only after a 60s arm
 * window (so an early ad/buffer event can't skip mid-episode), and only once.
 * If the embed emits nothing, the manual Next button (D-pad UP) covers it.
 */
private val ENDED_HOOK_JS = """
    (function(){
      if (window.__dtEndedHook) return; window.__dtEndedHook = 1;
      var armed = false, fired = false;
      setTimeout(function(){ armed = true; }, 60000);
      window.addEventListener('message', function(e){
        try {
          var d = e.data;
          var s = (typeof d === 'string') ? d : JSON.stringify(d || '');
          if (!s) return;
          // Clear end-of-video signals only (NOT generic "complete").
          // Many players post periodic status objects like {"ended":false,...}
          // every second — the old broad match treated those as a real end and
          // skipped to the next episode mid-show. Require a POSITIVE ended
          // signal AND explicitly reject the negated/false form.
          var positive = /(^|[^a-z])ended([^a-z]|$)|videoended|playbackended|video[_-]?end\b/i.test(s);
          var negated = /ended['"]?\s*[:=]\s*(false|0|null|undefined|"false")/i.test(s) || /not[_-]?ended/i.test(s);
          if (positive && !negated) {
            if (armed && !fired) { fired = true; window.location.href = 'dtnext://end'; }
          }
        } catch (x) {}
      }, false);
    })();
""".trimIndent()
/** Max gap between two Left/Right taps to count as a double (seek). */
private const val DPAD_DOUBLE_MS = 400L

/** Mutable holder for the double-tap detector (kept in remember{}). */
private class DpadSeekState {
    var lastKey: Int = 0
    var lastTime: Long = 0
}

/**
 * Full-bleed YouTube player page built around the IFrame Player API. It's our
 * own document (same-origin under [YT_EMBED_BASE]), so:
 *   - it autoplays the video and fills the screen (the clean, app-like player
 *     instead of the desktop watch page), and
 *   - native can drive it through `ytSeek()` (the double-press D-pad handler).
 * If the uploader disabled embedding, onError 101/150 navigates to the
 * [YT_FALLBACK_SCHEME] sentinel, which native turns into a watch-page fallback.
 */
private fun buildYtEmbedHtml(videoId: String): String {
    val safe = videoId.filter { it.isLetterOrDigit() || it == '_' || it == '-' }
    return YT_EMBED_TEMPLATE.replace("__VID__", safe)
}

private val YT_EMBED_TEMPLATE = """
<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no">
<style>
  html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden}
  #player,iframe{position:absolute;top:0;left:0;width:100%;height:100%;border:0}
</style>
</head>
<body>
<div id="player"></div>
<script>
  var player = null;
  function onYouTubeIframeAPIReady() {
    player = new YT.Player('player', {
      width: '100%', height: '100%',
      videoId: '__VID__',
      host: 'https://www.youtube-nocookie.com',
      playerVars: {
        autoplay: 1, mute: 0, controls: 1, rel: 0, fs: 1, modestbranding: 1,
        playsinline: 1, iv_load_policy: 3, origin: 'https://www.youtube-nocookie.com'
      },
      events: {
        onReady: function (e) {
          try { e.target.unMute(); e.target.setVolume(100); } catch (x) {}
          try { e.target.playVideo(); } catch (x) {}
        },
        onStateChange: function (e) {
          // ENDED (0): tell native to queue a related video so playback
          // cycles YouTube-style instead of stopping on the end screen.
          if (e.data === 0) { notifyVideoEnded(); }
        },
        onError: function (e) {
          if (e.data == 101 || e.data == 150) {
            window.location.href = 'ytfallback://blocked';
          }
        }
      }
    });
  }
  function notifyVideoEnded() {
    try {
      if (window.DtStreamzYouTube && DtStreamzYouTube.onVideoEnded) {
        DtStreamzYouTube.onVideoEnded();
        return;
      }
    } catch (x) {}
    // Compatibility fallback for WebView builds where the bridge is not
    // exposed; native consumes this sentinel in shouldOverrideUrlLoading.
    window.location.href = 'ytnext://end';
  }
  // Native D-pad bridge (called via evaluateJavascript).
  function ytSeek(d) {
    try {
      if (player && player.getCurrentTime) {
        var t = player.getCurrentTime() || 0;
        player.seekTo(Math.max(0, t + d), true);
      }
    } catch (x) {}
  }
  // Native OK / Play-Pause bridge: toggle playback. State 1 = playing,
  // 3 = buffering -> pause; anything else (paused/ended/cued) -> play.
  // Pausing surfaces YouTube's own control bar, so the pause state is visible.
  function ytTogglePlay() {
    try {
      if (!player || !player.getPlayerState) return;
      var s = player.getPlayerState();
      if (s === 1 || s === 3) {
        player.pauseVideo();
      } else {
        try { player.unMute(); player.setVolume(100); } catch (x) {}
        player.playVideo();
      }
    } catch (x) {}
  }
  // Native autoplay bridge: load + play the next related video in-place
  // (no page reload, so the player keeps its fullscreen/controls state).
  function ytPlay(id) {
    try {
      if (player && player.loadVideoById) {
        try { player.unMute(); player.setVolume(100); } catch (x) {}
        player.loadVideoById(id);
      }
    } catch (x) {}
  }
</script>
<script src="https://www.youtube.com/iframe_api"></script>
</body>
</html>
""".trimIndent()
