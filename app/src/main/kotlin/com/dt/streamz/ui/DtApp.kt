package com.dt.streamz.ui

import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Tab
import androidx.tv.material3.TabRow
import androidx.tv.material3.TabRowDefaults
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import com.dt.streamz.R
import androidx.tv.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import com.dt.streamz.DtApplication
import com.dt.streamz.data.CANONICAL_ANILIST_PROVIDER_ID
import com.dt.streamz.data.MediaKind
import com.dt.streamz.data.ProgressMath
import com.dt.streamz.data.RecommendationRanking
import com.dt.streamz.data.CatalogVisibility
import com.dt.streamz.data.StreamKind
import com.dt.streamz.data.StreamSource
import com.dt.streamz.data.WatchEntry
import com.dt.streamz.data.canonicalSearchTitle
import com.dt.streamz.data.canonicalizedForCatalog
import com.dt.streamz.data.completedEpisodeIds
import com.dt.streamz.data.displayLabel
import com.dt.streamz.networkmonitor.NetworkIndicator
import com.dt.streamz.scraper.Binge
import com.dt.streamz.scraper.BrowseCache
import com.dt.streamz.ui.brand.DtLogo
import com.dt.streamz.ui.brand.UpdateChip
import androidx.compose.runtime.collectAsState
import com.dt.streamz.ui.details.DetailsScreen
import com.dt.streamz.ui.genres.GenresScreen
import com.dt.streamz.ui.home.CuratedRow
import com.dt.streamz.ui.home.GenreFilter
import com.dt.streamz.ui.home.HomeScreen
import com.dt.streamz.scraper.tmdb.TmdbProvider
import com.dt.streamz.ui.library.LibraryScreen
import com.dt.streamz.ui.player.PlayerScreen
import com.dt.streamz.ui.search.SearchScreen
import com.dt.streamz.ui.settings.SettingsScreen
import com.dt.streamz.ui.sourcepicker.SourcePickerScreen
import com.dt.streamz.twitch.TwitchStreamResolver
import com.dt.streamz.twitch.TwitchResult
import com.dt.streamz.twitch.TwitchVod
import com.dt.streamz.ui.twitch.TwitchScreen
import com.dt.streamz.ui.webplayer.WebPlayerScreen
import com.dt.streamz.ui.youtube.YouTubeTabScreen
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

private const val MAX_ANIME_PLAYBACK_RECOVERY_ATTEMPTS = 2
private const val ANIME_PLAYBACK_RECOVERY_BACKOFF_MS = 1_200L

private suspend fun <T> twitchPlaybackRequest(
    action: suspend () -> TwitchResult<T>,
): TwitchResult<T> = try {
    kotlinx.coroutines.withTimeout(12_000) { action() }
} catch (_: kotlinx.coroutines.TimeoutCancellationException) {
    TwitchResult.Failure("Twitch playback request timed out after 12 seconds.")
} catch (error: kotlinx.coroutines.CancellationException) {
    throw error
} catch (error: Throwable) {
    TwitchResult.Failure(
        "Twitch playback request failed: ${error.message ?: "unknown error"}.",
    )
}

private enum class Section(val label: String) {
    Home("Home"),
    Anime("Anime"),
    Movies("Movies"),
    TV("TV"),
    YouTube("YouTube"),
    Search("Search"),
    Genres("Genres"),
    Twitch("Twitch"),
    Library("Library"),
    Settings("Settings"),
}

@Composable
fun DtApp() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as DtApplication
    val registry = app.providerRegistry
    val scope = rememberCoroutineScope()
    val twitchResolver = remember { TwitchStreamResolver() }

    // Navigation back-stack. Tabs is the permanent root (index 0, never popped);
    // pushing a Route makes it the visible screen and BACK pops one level. This
    // replaces the old flat single-route model where EVERY screen's BACK jumped
    // straight to Tabs — which collapsed past the episode list and the Sub/Dub
    // picker, so BACK from an episode dumped you back on the search grid and the
    // picker was unreachable once you'd chosen a version. With a real stack:
    // Tabs -> Details(episodes) -> SourcePicker(sub/dub) -> Player, and BACK
    // walks back through each.
    val backStack = remember { mutableStateListOf<Route>(Route.Tabs) }
    val route: Route = backStack.last()
    fun push(to: Route) { backStack.add(to) }
    // Swap the current top in place (no new back-entry) — used when a player
    // rolls into the next episode / a related video / an embed fallback, so the
    // stack doesn't grow a player-on-player chain.
    fun replaceTop(to: Route) { backStack[backStack.lastIndex] = to }
    fun popToTabs() { while (backStack.size > 1) backStack.removeAt(backStack.lastIndex) }
    fun back() { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) }
    // Hoisted out of TabsDestination so the selected tab survives a trip into
    // a player route (TabsDestination leaves composition while a video plays);
    // otherwise BACK always dumped the user on Home instead of the tab they
    // were browsing, and the tab highlight desynced from the content.
    var selectedTab: Section by remember { mutableStateOf(Section.Home) }

    // YouTube tab search state, hoisted here (like selectedTab) so it survives
    // the player route — without this, BACK from a searched YouTube video drops
    // to the recommended grid instead of the search results you came from.
    var ytSearchQuery by remember { mutableStateOf("") }
    var ytSearchResults by remember {
        mutableStateOf<List<com.dt.streamz.data.SearchResult>?>(null)
    }
    // Prevent repeated OK presses from launching several concurrent YouTube
    // resolvers while the first native source is still being selected.
    var youtubeOpeningId by remember { mutableStateOf<String?>(null) }
    // The same guard applies to Resume and episode buttons. TV remotes can
    // repeat an OK press while a provider is resolving; one pending route is
    // enough and prevents duplicate players/source pickers.
    var openingPlaybackKey by remember { mutableStateOf<String?>(null) }
    // Two bounded refreshes per failed anime route. The first prefers an
    // already-probed same-language sibling; later attempts request a fresh
    // signed URL. The URL history prevents a provider from returning the same
    // dead edge until the player is stuck again.
    var playbackRecoveryKey by remember { mutableStateOf<String?>(null) }
    // An end event can arrive through both the JS bridge and the compatibility
    // URL sentinel on some WebView builds. Keep only one source-probing walk
    // active so autoplay cannot replace the player twice.
    val youtubeAutoplayInFlight = remember { AtomicBoolean(false) }

    fun beginPlayback(key: String, work: suspend () -> Unit) {
        if (openingPlaybackKey != null) return
        openingPlaybackKey = key
        Toast.makeText(ctx, "Opening playback…", Toast.LENGTH_SHORT).show()
        scope.launch {
            try {
                work()
            } finally {
                if (openingPlaybackKey == key) openingPlaybackKey = null
            }
        }
    }

    fun playbackFailureMessage(error: Throwable?): String {
        val message = error?.message?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        return message.takeIf { it.isNotBlank() }
            ?.take(360)
            ?: "No verified playable source was returned by the provider."
    }

    // Central source -> route: single source plays; explicit Sub/Dub variants
    // always stay a user choice. Older builds stored a global audio preference
    // and used it to skip this picker, which could hide English Dub forever
    // after a user had once chosen Sub on a different title.
    fun routeForSources(
        label: String, sources: List<StreamSource>,
        pid: String?, tid: String?, eid: String?, startMs: Long = 0,
        failureReason: String? = null,
    ): Route? {
        if (sources.isEmpty()) {
            val reason = failureReason?.trim()?.takeIf { it.isNotBlank() }
                ?: "No verified playable source was returned. The episode may be unreleased, that audio mode may be unavailable, or the provider may be rate-limited."
            Toast.makeText(ctx, "Playback unavailable: $reason", Toast.LENGTH_LONG).show()
            com.dt.streamz.diag.Telemetry.report(
                "no_source",
                mapOf(
                    "provider" to pid,
                    "reason" to reason,
                ),
            )
            return null
        }
        if (sources.size == 1) {
            return playRouteFor(sources.first(), label, sources, pid, tid, eid, startMs)
        }
        // YouTube returns [embed, watch-page] as primary + fallback, not a
        // user-facing server choice. Play the embed straight away and let
        // WebPlayer walk to the watch page if embedding is blocked — never
        // show the Sub/Dub-style source picker for it.
        if (pid == "youtube") {
            return playRouteFor(sources.first(), label, sources, pid, tid, eid, startMs)
        }
        // Sub/Dub is a real user choice -> keep the picker. Otherwise the
        // multiple entries are just servers (movies/TV): auto-play the most
        // reliable one and let WebPlayer walk the rest, ranked, on failure.
        // The picker is still reachable as a last resort if all of them fail.
        val isAudioChoice = sources.any {
            val l = it.serverLabel ?: ""
            l.contains("sub", ignoreCase = true) || l.contains("dub", ignoreCase = true)
        }
        if (!isAudioChoice) {
            val ranked = rankSources(app, sources)
            return playRouteFor(ranked.first(), label, ranked, pid, tid, eid, startMs)
        }
        return Route.SourcePicker(label, sources, pid, tid, eid, startMs)
    }

    // Record + resolve + route to a specific episode (fresh start, position 0).
    // Checks the prefetch cache first so Next/auto-play feel instant.
    // [replace] = true swaps the current player in place (Next/Prev/auto-play
    // from inside a player), so the stack doesn't grow a player-on-player chain;
    // false pushes a new entry (opening an episode fresh from a tab/list).
    suspend fun playEpisode(
        pid: String, tid: String, ep: com.dt.streamz.data.Episode,
        titleName: String, poster: String?, kindName: String?,
        replace: Boolean = false,
    ) {
        val episodeLabel = ep.displayLabel()
        Toast.makeText(ctx, "▶ $episodeLabel", Toast.LENGTH_SHORT).show()
        app.interests.recordWatch(titleName)
        val existing = app.continueWatching.find(pid, tid)
        app.continueWatching.record(
            WatchEntry(
                providerId = pid, titleId = tid, titleName = titleName, poster = poster,
                episodeId = ep.id, episodeNumber = ep.number,
                episodeTitle = ep.title,
                timestamp = System.currentTimeMillis(), kind = kindName,
                watchedEpisodeIds = existing?.completedEpisodeIds()?.toList().orEmpty(),
            ),
        )
        val label = "$titleName · $episodeLabel"
        val cachedSources = Binge.peekStreams(pid, tid, ep.id)
        val sourcesResult = cachedSources?.let { Result.success<List<StreamSource>>(it) }
            ?: runCatching { registry.get(pid).streams(tid, ep) }
        val sources = sourcesResult.getOrElse { error ->
            Log.w(TAG, "streams() failed for $pid:$tid:${ep.id}", error)
            routeForSources(
                label,
                emptyList(),
                pid,
                tid,
                ep.id,
                failureReason = playbackFailureMessage(error),
            )
            return
        }
        if (sources.isNotEmpty()) Binge.cacheStreams(pid, tid, ep.id, sources)
        val r = routeForSources(label, sources, pid, tid, ep.id) ?: return
        if (replace) replaceTop(r) else push(r)
    }

    // Resolve + play the episode [delta] steps from [r]'s current one
    // (+1 = next, -1 = previous). Shared by the Next/Prev buttons (manual =
    // true, toasts when there's nothing there) and auto-play-on-end
    // (manual = false, +1, returns to tabs at the finale).
    // Resolve + play the episode [delta] steps from (pid,tid,eid). Works for
    // both the native player and the embed (WebPlayer) routes. manual=true
    // toasts when there's nothing there; manual=false (auto-play-on-end)
    // silently returns to the tabs at the finale.
    fun advanceFrom(
        pid: String?, tid: String?, eid: String?, fallbackTitle: String,
        delta: Int, manual: Boolean,
    ) {
        if (pid == null || tid == null || eid == null) {
            if (!manual) popToTabs()
            return
        }
        scope.launch {
            val details = Binge.details(registry.get(pid), tid)
            val eps = details?.episodes.orEmpty()
            val idx = eps.indexOfFirst { it.id == eid }
            val target = if (idx >= 0) eps.getOrNull(idx + delta) else null
            if (target == null) {
                val which = if (delta > 0) "next" else "previous"
                if (manual) Toast.makeText(ctx, "No $which episode", Toast.LENGTH_SHORT).show()
                else popToTabs()
                return@launch
            }
            // Next/Prev/auto-play swap the player in place — BACK from episode N
            // returns to the episode list, not a stack of every prior episode.
            playEpisode(pid, tid, target, details?.title ?: fallbackTitle, details?.poster, details?.kind?.name, replace = true)
        }
    }

    fun advanceEpisode(r: Route.Player, delta: Int, manual: Boolean) =
        advanceFrom(r.providerId, r.titleId, r.episodeId, r.title, delta, manual)

    fun refreshAnimePlayback(
        r: Route.Player,
        resumePositionMs: Long,
        failureReason: String? = null,
    ) {
        if (
            r.providerId != CANONICAL_ANILIST_PROVIDER_ID ||
                r.automaticRecoveryAttempt >= MAX_ANIME_PLAYBACK_RECOVERY_ATTEMPTS
        ) return
        val titleId = r.titleId ?: return
        val episodeId = r.episodeId ?: return
        val failedSource = r.sourceChoices.firstOrNull { it.url == r.url }
        val audioKey = failedSource?.serverLabel ?: r.preferredAudioLanguage ?: "anime"
        val recoveryKey = "${r.providerId}:$titleId:$episodeId:$audioKey"
        if (playbackRecoveryKey == recoveryKey) return

        playbackRecoveryKey = recoveryKey
        val nextAttempt = r.automaticRecoveryAttempt + 1
        val attemptedUrls = (r.recoveryAttemptedUrls + r.url).distinct()
        val resume = resumePositionMs.coerceAtLeast(0L)
        val modeLabel = if (r.preferredAudioLanguage == "en") "English" else "Japanese"
        Toast.makeText(
            ctx,
            if (nextAttempt == 1) {
                "Switching to another verified $modeLabel route…"
            } else {
                "Refreshing the verified $modeLabel source…"
            },
            Toast.LENGTH_SHORT,
        ).show()
        scope.launch {
            try {
                // Give a rate-limited edge a short recovery window before the
                // next request. This remains bounded and keeps the normal
                // failure path responsive on a TV remote.
                delay(ANIME_PLAYBACK_RECOVERY_BACKOFF_MS * nextAttempt)

                Binge.invalidateStreams(CANONICAL_ANILIST_PROVIDER_ID, titleId, episodeId)
                val number = episodeId.removePrefix("ep:").toIntOrNull() ?: 1
                val episode = com.dt.streamz.data.Episode(
                    id = episodeId,
                    number = number,
                    title = "Episode $number",
                )
                // A second native edge that was already admitted belongs ahead
                // of a provider refresh: it makes recovery instant and avoids
                // asking a rate-limited resolver for work we already possess.
                val localCandidate = (r.fallbacks + r.sourceChoices)
                    .firstOrNull { source ->
                        source.url !in attemptedUrls && sameAudioVariant(
                            failedSource?.serverLabel,
                            r.url,
                            source.serverLabel,
                            source.url,
                        )
                    }
                val refreshedSources = if (localCandidate == null) {
                    runCatching {
                        registry.get(CANONICAL_ANILIST_PROVIDER_ID).streamsFresh(titleId, episode)
                    }.getOrElse { error ->
                        Log.w(TAG, "anime source refresh failed: ${error.javaClass.simpleName}")
                        emptyList()
                    }
                } else {
                    emptyList()
                }
                val refreshed = localCandidate ?: refreshedSources.firstOrNull { source ->
                    source.url !in attemptedUrls && sameAudioVariant(
                        failedSource?.serverLabel,
                        r.url,
                        source.serverLabel,
                        source.url,
                    )
                }
                if (refreshed == null) {
                    val reason = failureReason?.trim()?.takeIf { it.isNotBlank() }
                        ?: if (refreshedSources.isEmpty()) {
                            "$modeLabel playback could not get a different verified route. " +
                                "The provider may be rate-limited or temporarily unavailable."
                        } else {
                            "$modeLabel playback returned only a route that already failed. " +
                                "Choose Change source or retry in a moment."
                        }
                    Log.w(TAG, "anime recovery exhausted candidate URLs for $titleId:$episodeId")
                    Toast.makeText(
                        ctx,
                        reason,
                        Toast.LENGTH_LONG,
                    ).show()
                    replaceTop(
                        r.copy(
                            startPositionMs = resume,
                            automaticRecoveryAttempt = nextAttempt,
                            recoveryAttemptedUrls = attemptedUrls,
                            playbackFailureReason = reason,
                        ),
                    )
                    return@launch
                }
                val sources = if (localCandidate != null) {
                    r.sourceChoices
                } else {
                    refreshedSources
                }
                if (sources.isNotEmpty()) {
                    Binge.cacheStreams(CANONICAL_ANILIST_PROVIDER_ID, titleId, episodeId, sources)
                }
                replaceTop(
                    playRouteFor(
                        refreshed,
                        r.title,
                        sources.ifEmpty { listOf(refreshed) },
                        r.providerId,
                        titleId,
                        episodeId,
                        resume,
                        automaticRecoveryAttempt = nextAttempt,
                        recoveryAttemptedUrls = attemptedUrls,
                    ),
                )
            } finally {
                if (playbackRecoveryKey == recoveryKey) playbackRecoveryKey = null
            }
        }
    }

    // YouTube autoplay-next: when a video ends, keep the current player route
    // and try a small set of rich related candidates in parallel. The old
    // single-candidate path sent the user back to the tabs whenever the top
    // related item was unplayable, which felt like autoplay was off.
    fun playYouTubeRelated(videoId: String?) {
        if (!youtubeAutoplayInFlight.compareAndSet(false, true)) return
        if (videoId == null) {
            Toast.makeText(ctx, "No next YouTube video is available", Toast.LENGTH_SHORT).show()
            youtubeAutoplayInFlight.set(false)
            return
        }
        scope.launch {
            try {
                val provider = registry.get("youtube")
                val ep = com.dt.streamz.data.Episode(id = "watch", number = 1, title = "Watch")
                val rich = runCatching { provider.relatedResults(videoId) }
                    .getOrDefault(emptyList())
                val ids = (rich.map { it.id } +
                    if (rich.isNotEmpty()) emptyList() else {
                        runCatching { provider.related(videoId) }.getOrDefault(emptyList())
                    })
                    .filter { it.isNotBlank() && it != videoId }
                    .distinct()
                    .take(6)

                if (ids.isEmpty()) {
                    Toast.makeText(ctx, "No next YouTube video is available", Toast.LENGTH_SHORT).show()
                    return@launch
                }

                val resolved = kotlinx.coroutines.supervisorScope {
                    ids.map { nextId ->
                        async {
                            val sources = runCatching { provider.streams(nextId, ep) }
                                .getOrDefault(emptyList())
                            nextId to routeForSources("YouTube", sources, "youtube", nextId, "watch")
                        }
                    }.awaitAll()
                }
                val selected = resolved.firstOrNull { it.second != null }
                if (selected == null) {
                    // Keep the current player visible. A broken recommendation
                    // is not a navigation event and must not eject the user to
                    // tabs.
                    Toast.makeText(ctx, "Next video is unavailable; staying in YouTube", Toast.LENGTH_SHORT).show()
                    return@launch
                }

                val nextId = selected.first
                val metadata = rich.firstOrNull { it.id == nextId }
                app.youtubeInterests.recordWatch(nextId, metadata?.title, metadata?.poster)
                com.dt.streamz.scraper.BrowseCache.invalidate("youtube")
                // Swap the finished video for the next in place (BACK still
                // returns to the YouTube tab, not a chain of auto-played
                // videos).
                replaceTop(selected.second!!)
            } finally {
                youtubeAutoplayInFlight.set(false)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        colors = SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
    ) {
        when (val r = route) {
            Route.Tabs -> TabsDestination(
                selected = selectedTab,
                onSelect = { selectedTab = it },
                ytQuery = ytSearchQuery,
                onYtQueryChange = { ytSearchQuery = it },
                ytResults = ytSearchResults,
                onYtResultsChange = { ytSearchResults = it },
                youtubeOpeningId = youtubeOpeningId,
                onOpenTitle = { providerId, titleId ->
                    if (providerId == "youtube") {
                        if (youtubeOpeningId == null) {
                            // Resolve native sources immediately in the
                            // background; the card stays visible with an
                            // Opening… state and duplicate taps are ignored.
                            youtubeOpeningId = titleId
                            scope.launch {
                                try {
                                    // YouTube-only watch signal: record the
                                    // opened video so the next feed uses its
                                    // related graph for personalization.
                                    app.youtubeInterests.recordWatch(titleId)
                                    val resumeMs = app.youtubeInterests.resumePosition(titleId)
                                    com.dt.streamz.scraper.BrowseCache.invalidate("youtube")
                                    val ep = com.dt.streamz.data.Episode(
                                        id = "watch", number = 1, title = "Watch",
                                    )
                                    val sources = runCatching {
                                        registry.get("youtube").streams(titleId, ep)
                                    }.getOrDefault(emptyList())
                                    routeForSources(
                                        "YouTube", sources, "youtube", titleId, "watch", resumeMs,
                                    )
                                        ?.let { push(it) }
                                } finally {
                                    if (youtubeOpeningId == titleId) youtubeOpeningId = null
                                }
                            }
                        }
                    } else {
                        push(Route.Details(providerId, titleId))
                    }
                },
                onOpenTwitchChannel = { channel ->
                    // Runs in DtApp's scope so it survives a Tab focus-
                    // snap unmounting TwitchScreen mid-flight.
                    Log.i(TAG, "onOpenTwitchChannel($channel)")
                    scope.launch {
                        when (val result = twitchPlaybackRequest {
                            twitchResolver.resolveHlsResult(channel)
                        }) {
                            is TwitchResult.Failure -> Toast.makeText(
                                ctx,
                                "$channel: ${result.reason}",
                                Toast.LENGTH_LONG,
                            ).show()
                            is TwitchResult.Success -> {
                                val url = result.value
                                Log.i(TAG, "route -> Player(twitch=$channel, urlLen=${url.length})")
                                push(
                                    Route.Player(
                                        url = url,
                                        title = "twitch.tv/$channel",
                                        twitchChannel = channel,
                                        kind = StreamKind.Hls,
                                    ),
                                )
                            }
                        }
                    }
                },
                onOpenTwitchBroadcast = { channel, broadcast ->
                    Log.i(TAG, "onOpenTwitchBroadcast($channel, ${broadcast.id})")
                    scope.launch {
                        when (val result = twitchPlaybackRequest {
                            twitchResolver.resolveVodHlsResult(channel, broadcast.id)
                        }) {
                            is TwitchResult.Failure -> Toast.makeText(
                                ctx,
                                "${broadcast.title}: ${result.reason}",
                                Toast.LENGTH_LONG,
                            ).show()
                            is TwitchResult.Success -> {
                                val resumeMs = ProgressMath.resumePosition(
                                    app.twitchVodProgress.resumePosition(broadcast.id),
                                    broadcast.lengthSeconds * 1000L,
                                )
                                push(
                                    Route.Player(
                                        url = result.value,
                                        title = "$channel · ${broadcast.title}",
                                        providerId = "twitch-vod",
                                        titleId = broadcast.id,
                                        episodeId = "vod",
                                        startPositionMs = resumeMs,
                                        kind = StreamKind.Hls,
                                        // VODs are intentionally not tagged as live:
                                        // no live buffer tuning and no live chat pane.
                                        isLive = false,
                                    ),
                                )
                            }
                        }
                    }
                },
                onRemoveContinue = { entry ->
                    scope.launch { app.continueWatching.remove(entry.providerId, entry.titleId) }
                },
                onResume = { entry ->
                    beginPlayback("resume:${entry.providerId}:${entry.titleId}:${entry.episodeId}") {
                        // The store normally canonicalizes known aliases, but
                        // normalize again at this boundary so an old in-memory
                        // row can never route through a stale provider key.
                        val resumeEntry = entry.canonicalizedForCatalog()
                        // A source resolved during this process is already
                        // title/episode-bound and has passed the media probe.
                        // Route it before reloading catalog metadata so Resume
                        // is immediate; the full identity check remains the
                        // fallback after a process restart or cache expiry.
                        if (!isFinished(resumeEntry)) {
                            val cachedSources = Binge.peekStreams(
                                resumeEntry.providerId,
                                resumeEntry.titleId,
                                resumeEntry.episodeId,
                            )
                            if (cachedSources != null) {
                                routeForSources(
                                    resumeEntry.titleName,
                                    cachedSources,
                                    resumeEntry.providerId,
                                    resumeEntry.titleId,
                                    resumeEntry.episodeId,
                                    resumeStartMs(resumeEntry, resumeEntry.episodeId),
                                )?.let { push(it) }
                                return@beginPlayback
                            }
                        }
                        // Continue Watching is persisted across process restarts,
                        // while several providers keep search metadata only in
                        // memory. Re-hydrate and verify the canonical title
                        // before asking any provider for a stream. In particular,
                        // never reconstruct an episode from only the saved number:
                        // a provider must confirm the exact episode id and kind.
                        val provider = runCatching { registry.get(resumeEntry.providerId) }.getOrNull()
                        if (provider == null) {
                            app.continueWatching.remove(resumeEntry.providerId, resumeEntry.titleId)
                            Toast.makeText(ctx, "Saved item was removed because its source is no longer available", Toast.LENGTH_SHORT).show()
                            return@beginPlayback
                        }
                        val details = Binge.details(provider, resumeEntry.titleId)
                        if (details == null) {
                            // API unreachable — do NOT delete the entry. The
                            // user can retry once the source comes back online.
                            Log.w(TAG, "resume deferred: details unavailable for ${resumeEntry.providerId}:${resumeEntry.titleId}")
                            Toast.makeText(ctx, "Resume unavailable: catalog metadata did not respond; your progress was kept", Toast.LENGTH_LONG).show()
                            return@beginPlayback
                        }
                        if (details.providerId != resumeEntry.providerId ||
                            details.id != resumeEntry.titleId ||
                            canonicalSearchTitle(details.title) != canonicalSearchTitle(resumeEntry.titleName)
                        ) {
                            Log.e(TAG, "resume refused: saved title identity did not match ${resumeEntry.providerId}:${resumeEntry.titleId}")
                            app.continueWatching.remove(resumeEntry.providerId, resumeEntry.titleId)
                            Toast.makeText(ctx, "Saved item no longer matches its source and was removed", Toast.LENGTH_SHORT).show()
                            return@beginPlayback
                        }
                        val savedKind = resumeEntry.kind?.let { raw ->
                            runCatching { MediaKind.valueOf(raw) }.getOrNull()
                        }
                        if (savedKind != null && savedKind != details.kind) {
                            Log.e(
                                TAG,
                                "resume refused: kind mismatch ${resumeEntry.providerId}:${resumeEntry.titleId} " +
                                    "saved=$savedKind resolved=${details.kind}",
                            )
                            app.continueWatching.remove(resumeEntry.providerId, resumeEntry.titleId)
                            Toast.makeText(ctx, "This saved entry was invalid and was removed", Toast.LENGTH_SHORT).show()
                            return@beginPlayback
                        }
                        val ep = details.episodes.firstOrNull { it.id == resumeEntry.episodeId }
                        if (ep == null) {
                            Log.e(
                                TAG,
                                "resume refused: episode ${resumeEntry.episodeId} is not in " +
                                    "${resumeEntry.providerId}:${resumeEntry.titleId}",
                            )
                            app.continueWatching.remove(resumeEntry.providerId, resumeEntry.titleId)
                            Toast.makeText(ctx, "This saved episode is no longer available", Toast.LENGTH_SHORT).show()
                            return@beginPlayback
                        }

                        // Persist the verified identity/title/poster after a
                        // successful migration so the old provider cannot come
                        // back after the next process restart.
                        val verifiedEntry = resumeEntry.copy(
                            titleName = details.title,
                            poster = details.poster ?: resumeEntry.poster,
                            episodeId = ep.id,
                            episodeNumber = ep.number,
                            episodeTitle = ep.title,
                            kind = details.kind.name,
                        )
                        app.continueWatching.record(verifiedEntry)

                        // Up Next: if the saved episode is finished, roll into
                        // the next canonical episode instead of replaying it.
                        if (isFinished(verifiedEntry)) {
                            val idx = details.episodes.indexOfFirst { it.id == ep.id }
                            val next = if (idx >= 0) details.episodes.getOrNull(idx + 1) else null
                            if (next != null) {
                                playEpisode(
                                    verifiedEntry.providerId, verifiedEntry.titleId, next,
                                    details.title, details.poster ?: entry.poster,
                                    details.kind.name,
                                )
                                return@beginPlayback
                            }
                            // Last episode -> replay the exact verified episode.
                        }

                        val resumeMs = resumeStartMs(verifiedEntry, ep.id)
                        val cachedSources = Binge.peekStreams(verifiedEntry.providerId, verifiedEntry.titleId, ep.id)
                        val sourcesResult = cachedSources?.let {
                            Result.success<List<StreamSource>>(it)
                        } ?: runCatching { provider.streams(verifiedEntry.titleId, ep) }
                        val sources = sourcesResult.getOrElse { error ->
                            Log.w(TAG, "resume failed", error)
                            routeForSources(
                                "${details.title} · ${ep.displayLabel()}",
                                emptyList(),
                                verifiedEntry.providerId,
                                verifiedEntry.titleId,
                                ep.id,
                                resumeMs,
                                playbackFailureMessage(error),
                            )
                            return@beginPlayback
                        }
                        if (sources.isEmpty()) {
                            Log.e(TAG, "resume refused: provider returned no verified sources for ${verifiedEntry.providerId}:${verifiedEntry.titleId}:${ep.id}")
                            routeForSources(
                                "${details.title} · ${ep.displayLabel()}",
                                emptyList(),
                                verifiedEntry.providerId,
                                verifiedEntry.titleId,
                                ep.id,
                                resumeMs,
                                "The provider returned no verified source for this episode.",
                            )
                            return@beginPlayback
                        }
                        Binge.cacheStreams(verifiedEntry.providerId, verifiedEntry.titleId, ep.id, sources)
                        routeForSources(
                            "${details.title} · ${ep.displayLabel()}", sources,
                            verifiedEntry.providerId, verifiedEntry.titleId, ep.id, resumeMs,
                        )?.let { push(it) }
                    }
                },
            )
            is Route.Details -> {
                BackHandler { back() }
                DetailsScreen(
                    registry = registry,
                    providerId = r.providerId,
                    titleId = r.titleId,
                    onPlayEpisode = { titleId, ep, providerId, titleName, poster, kind ->
                        beginPlayback("episode:$providerId:$titleId:${ep.id}") {
                            // Resume if we left this exact episode partway through.
                            val existing = app.continueWatching.find(providerId, titleId)
                            val resumeMs = resumeStartMs(existing, ep.id)
                            app.interests.recordWatch(titleName)
                            app.continueWatching.record(
                                WatchEntry(
                                    providerId = providerId,
                                    titleId = titleId,
                                    titleName = titleName,
                                    poster = poster,
                                    episodeId = ep.id,
                                    episodeNumber = ep.number,
                                    episodeTitle = ep.title,
                                    timestamp = System.currentTimeMillis(),
                                    kind = kind.name,
                                    positionMs = resumeMs,
                                    durationMs = if (existing?.episodeId == ep.id) existing.durationMs else 0,
                                    watchedEpisodeIds = existing?.completedEpisodeIds()?.toList().orEmpty(),
                                ),
                            )
                            val cachedSources = Binge.peekStreams(providerId, titleId, ep.id)
                            val sourcesResult = cachedSources?.let {
                                Result.success<List<StreamSource>>(it)
                            } ?: runCatching { registry.get(providerId).streams(titleId, ep) }
                            val sources = sourcesResult.getOrElse { error ->
                                Log.w(TAG, "streams() failed", error)
                                routeForSources(
                                    "$titleName · ${ep.displayLabel()}",
                                    emptyList(),
                                    providerId,
                                    titleId,
                                    ep.id,
                                    resumeMs,
                                    playbackFailureMessage(error),
                                )
                                return@beginPlayback
                            }
                            if (sources.isEmpty()) {
                                routeForSources(
                                    "$titleName · ${ep.displayLabel()}",
                                    emptyList(),
                                    providerId,
                                    titleId,
                                    ep.id,
                                    resumeMs,
                                    "The provider returned no verified source for this episode.",
                                )
                                return@beginPlayback
                            }
                            Binge.cacheStreams(providerId, titleId, ep.id, sources)
                            routeForSources(
                                "$titleName · ${ep.displayLabel()}", sources,
                                providerId, titleId, ep.id, resumeMs,
                            )?.let { push(it) }
                        }
                    },
                )
            }
            is Route.SourcePicker -> {
                BackHandler { back() }
                SourcePickerScreen(
                    title = r.title,
                    sources = r.sources,
                    onPick = { picked ->
                        // PUSH the player on top of the picker so BACK from
                        // playback returns here to choose the other version
                        // (Sub <-> Dub) instead of replaying the same one.
                        push(
                            playRouteFor(
                                picked, r.title, r.sources,
                                providerId = r.providerId,
                                titleId = r.titleId,
                                episodeId = r.episodeId,
                                startPositionMs = r.startPositionMs,
                            ),
                        )
                    },
                )
            }
            is Route.Player -> {
                BackHandler {
                    Log.i(TAG, "BackHandler fired from PlayerScreen -> back()")
                    back()
                }
                // Prefetch the next episode ~8s in (past this stream's startup)
                // so Next / auto-play land instantly.
                LaunchedEffect(r.providerId, r.titleId, r.episodeId) {
                    val pid = r.providerId
                    val tid = r.titleId
                    val eid = r.episodeId
                    if (pid != null && tid != null && eid != null) {
                        kotlinx.coroutines.delay(8_000)
                        Binge.prefetchNext(registry.get(pid), tid, eid)
                    }
                }
                val isYouTube = r.providerId == "youtube"
                PlayerScreen(
                    url = r.url,
                    streamKind = r.kind,
                    headers = r.headers,
                    title = r.title,
                    twitchChannel = r.twitchChannel,
                    isLive = r.isLive,
                    startPositionMs = r.startPositionMs,
                    expectedDurationMs = r.expectedDurationMs,
                    audioUrl = r.audioUrl,
                    dashManifest = r.dashManifest,
                    audioDashManifest = r.audioDashManifest,
                    subtitles = r.subtitles,
                    audioTracks = r.audioTracks,
                    preferredAudioLanguage = r.preferredAudioLanguage,
                    introStartMs = r.introStartMs,
                    introEndMs = r.introEndMs,
                    // Captions stay OFF by default for YouTube (English audio,
                    // never auto-on) but remember the user's last CC choice;
                    // anime/movies use the per-source default; English Dub
                    // sources can start with captions off.
                    captionsDefaultOn = if (isYouTube) false else r.captionsDefaultOn,
                    rememberCaptions = isYouTube,
                    onProgress = { posMs, durMs ->
                        val pid = r.providerId
                        val tid = r.titleId
                        val eid = r.episodeId
                        if (isYouTube && tid != null) {
                            app.youtubeInterests.updateWatchProgress(tid, posMs, durMs)
                        } else if (pid == "twitch-vod" && tid != null) {
                            app.twitchVodProgress.update(
                                vodId = tid,
                                channel = r.title.substringBefore(" · ").removePrefix("twitch.tv/"),
                                title = r.title.substringAfter(" · ", r.title),
                                thumbnail = null,
                                positionMs = posMs,
                                durationMs = durMs,
                            )
                        } else if (pid != null && tid != null && eid != null) {
                            scope.launch {
                                app.continueWatching.updatePosition(pid, tid, eid, posMs, durMs)
                            }
                        }
                    },
                    // Episode Next/Prev only make sense for episodic content.
                    // YouTube uses autoplay-next-related on end instead.
                    showNextButton = r.episodeId != null && !isYouTube && r.providerId != "twitch-vod",
                    onNext = { advanceEpisode(r, delta = 1, manual = true) },
                    onPrev = { advanceEpisode(r, delta = -1, manual = true) },
                    onEnded = {
                        if (isYouTube) {
                            r.titleId?.let { app.youtubeInterests.completeWatch(it) }
                            playYouTubeRelated(r.titleId)
                        } else if (r.providerId == "twitch-vod") {
                            r.titleId?.let { app.twitchVodProgress.complete(it) }
                        }
                        else scope.launch {
                            val pid = r.providerId
                            val tid = r.titleId
                            val eid = r.episodeId
                            if (pid != null && tid != null && eid != null) {
                                app.continueWatching.markEpisodeWatched(pid, tid, eid)
                            }
                            advanceEpisode(r, delta = 1, manual = false)
                        }
                    },
                    // YouTube native playback failed (bot wall, codec, URL, or
                    // box quirk) — consume the next native source first. This
                    // is important now that Piped is a real backup, not merely
                    // a search backend. Only fall into the IFrame/watch page
                    // pair after every native source has failed.
                    onPlaybackError = if (isYouTube) {
                        { resumePositionMs, failureReason ->
                            val resume = if (failureReason != null) 0L else {
                                resumePositionMs.coerceAtLeast(0L)
                            }
                            val next = r.fallbacks.firstOrNull()
                            if (next != null) {
                                val nextLabel = next.serverLabel ?: "YouTube backup"
                                Log.i(TAG, "YT native failed -> $nextLabel")
                                Toast.makeText(
                                    ctx,
                                    if (failureReason != null) {
                                        "Short preview skipped — trying $nextLabel"
                                    } else {
                                        "YouTube source failed — trying $nextLabel"
                                    },
                                    Toast.LENGTH_SHORT,
                                ).show()
                                replaceTop(
                                    playRouteFor(
                                        next,
                                        r.title,
                                        r.sourceChoices.ifEmpty { r.fallbacks },
                                        providerId = r.providerId,
                                        titleId = r.titleId,
                                        episodeId = r.episodeId,
                                        startPositionMs = resume,
                                    ),
                                )
                            } else if (failureReason != null) {
                                replaceTop(
                                    r.copy(
                                        startPositionMs = 0L,
                                        playbackFailureReason = failureReason,
                                    ),
                                )
                            } else {
                                val vid = r.titleId.orEmpty()
                                Log.i(TAG, "YT native failed -> embed fallback for $vid")
                                replaceTop(Route.WebPlayer(
                                    embedUrl = "ytembed://$vid",
                                    title = r.title,
                                    fallbacks = listOf(
                                        StreamSource(
                                            url = "https://www.youtube.com/watch?v=$vid",
                                            kind = StreamKind.DirectEmbed,
                                            serverLabel = "YouTube (page)",
                                            headers = mapOf("Referer" to "https://www.youtube.com/"),
                                        ),
                                    ),
                                    providerId = "youtube",
                                    titleId = vid,
                                    episodeId = "watch",
                                    startPositionMs = resume,
                                ))
                            }
                        }
                    } else if (
                        r.providerId == CANONICAL_ANILIST_PROVIDER_ID &&
                            r.titleId != null &&
                            r.episodeId != null &&
                            r.automaticRecoveryAttempt < MAX_ANIME_PLAYBACK_RECOVERY_ATTEMPTS
                    ) {
                        { resumePositionMs, failureReason ->
                            refreshAnimePlayback(r, resumePositionMs, failureReason)
                        }
                    } else if (r.fallbacks.isNotEmpty()) {
                        { resumePositionMs, failureReason ->
                            val resume = if (failureReason != null) 0L else {
                                resumePositionMs.coerceAtLeast(0L)
                            }
                            val next = r.fallbacks.first()
                            val nextLabel = next.serverLabel ?: "backup server"
                            val sourceChoices = r.sourceChoices.ifEmpty { r.fallbacks }
                            Log.w(TAG, "${r.title} failed -> trying $nextLabel")
                            Toast.makeText(
                                ctx,
                                if (failureReason != null) {
                                    "Short preview skipped — trying $nextLabel"
                                } else {
                                    "Server failed — trying $nextLabel"
                                },
                                Toast.LENGTH_SHORT,
                            ).show()
                            // Keep the failed route out of the next candidate
                            // list so a provider outage cannot loop forever.
                            replaceTop(
                                playRouteFor(
                                    next,
                                    r.title,
                                    sourceChoices,
                                    providerId = r.providerId,
                                    titleId = r.titleId,
                                    episodeId = r.episodeId,
                                    startPositionMs = resume,
                                ),
                            )
                        }
                    } else null,
                    onChangeSource = if (r.sourceChoices.size > 1) {
                        {
                            replaceTop(
                                Route.SourcePicker(
                                    title = r.title,
                                    sources = r.sourceChoices,
                                    providerId = r.providerId,
                                    titleId = r.titleId,
                                    episodeId = r.episodeId,
                                    startPositionMs = r.startPositionMs,
                                ),
                            )
                        }
                    } else null,
                    startupFallbackDelayMs = r.startupFallbackDelayMs,
                    playbackFailureReason = r.playbackFailureReason,
                    onExit = {
                        Log.i(TAG, "PlayerScreen.onExit() called -> back()")
                        back()
                    },
                )
            }
            is Route.WebPlayer -> {
                BackHandler { back() }
                val sameAudioSources = r.allSources.filter { source ->
                    sameAudioVariant(
                        r.selectedSourceLabel,
                        r.embedUrl,
                        source.serverLabel,
                        source.url,
                    )
                }
                WebPlayerScreen(
                    embedUrl = r.embedUrl,
                    title = r.title,
                    headers = r.headers,
                    fallbacks = r.fallbacks,
                    captionsDefaultOn = r.captionsDefaultOn,
                    startPositionMs = r.startPositionMs,
                    expectedDurationMs = r.expectedDurationMs,
                    onProgress = { posMs, durMs ->
                        val pid = r.providerId
                        val tid = r.titleId
                        val eid = r.episodeId
                        if (r.providerId == "youtube" && tid != null) {
                            app.youtubeInterests.updateWatchProgress(tid, posMs, durMs)
                        } else if (pid != null && tid != null && eid != null) {
                            scope.launch {
                                app.continueWatching.updatePosition(pid, tid, eid, posMs, durMs)
                            }
                        }
                    },
                    // YouTube-style autoplay: resolve related videos for the
                    // embed player to cycle through. Only the YouTube provider
                    // returns anything; everything else opts out (empty list).
                    youtubeRelated = { videoId ->
                        runCatching {
                            registry.all.firstOrNull { it.supportsYouTube }?.related(videoId)
                        }.getOrNull().orEmpty()
                    },
                    // Rich related videos for the in-player "Up next" rail.
                    youtubeRelatedResults = { videoId ->
                        runCatching {
                            registry.all.firstOrNull { it.supportsYouTube }?.relatedResults(videoId)
                        }.getOrNull().orEmpty()
                    },
                    onYoutubeAutoplay = { videoId, videoTitle, poster ->
                        app.youtubeInterests.recordWatch(videoId, videoTitle, poster)
                        com.dt.streamz.scraper.BrowseCache.invalidate("youtube")
                    },
                    onYoutubeAutoplayNext = { videoId -> playYouTubeRelated(videoId) },
                    // Episodic embed (TV/anime, not movies/YouTube) gets the
                    // Netflix-style D-pad control bar (press UP) + best-effort
                    // auto-play-next when the embed reports the video ended.
                    showNextPrev = r.episodeId != null && r.providerId != "youtube",
                    onNext = { advanceFrom(r.providerId, r.titleId, r.episodeId, r.title, +1, manual = true) },
                    onPrev = { advanceFrom(r.providerId, r.titleId, r.episodeId, r.title, -1, manual = true) },
                    onEmbedEnded = {
                        scope.launch {
                            if (r.providerId == "youtube") {
                                r.titleId?.let { app.youtubeInterests.completeWatch(it) }
                            }
                            val pid = r.providerId
                            val tid = r.titleId
                            val eid = r.episodeId
                            if (pid != null && tid != null && eid != null) {
                                app.continueWatching.markEpisodeWatched(pid, tid, eid)
                            }
                            advanceFrom(pid, tid, eid, r.title, +1, manual = false)
                        }
                    },
                    // Last-resort manual server picker when every ranked mirror
                    // failed (not YouTube's embed/page pair).
                    // Anime sources can contain both Dub and Sub siblings; a
                    // failed English route must not present the Japanese route
                    // as though it were another English server.
                    onPickServer = if (sameAudioSources.size > 1 && r.providerId != "youtube") {
                        {
                            // Replace the dead embed with the picker so BACK from
                            // it returns to the list/tab, not the failed player.
                            replaceTop(
                                Route.SourcePicker(
                                    r.title, sameAudioSources, r.providerId,
                                    r.titleId, r.episodeId, r.startPositionMs,
                                ),
                            )
                        }
                    } else null,
                    // Mid-watch Sub<->Dub switch from the control bar. Only when
                    // this title actually has both a sub and a dub variant —
                    // otherwise there's nothing to switch to. Re-opens the picker
                    // (replacing the live player); the picker re-pushes the new
                    // player, so BACK from it lands back on the picker.
                    onSwitchAudio = run {
                        val hasSub = r.allSources.any { (it.serverLabel ?: "").contains("sub", ignoreCase = true) }
                        val hasDub = r.allSources.any { (it.serverLabel ?: "").contains("dub", ignoreCase = true) }
                        if (hasSub && hasDub && r.providerId != "youtube") {
                            {
                                replaceTop(
                                    Route.SourcePicker(
                                        r.title, r.allSources, r.providerId,
                                        r.titleId, r.episodeId, r.startPositionMs,
                                    ),
                                )
                            }
                        } else null
                    },
                    onExit = { back() },
                )
            }
        }
    }
    if (route !is Route.Tabs) androidx.compose.foundation.layout.Row(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .statusBarsPadding()
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
    ) {
        val update by app.availableUpdate.collectAsState()
        // Hide the DT watermark while a video is on screen — it shouldn't
        // sit over playback. NetworkIndicator stays (it self-hides when the
        // connection is healthy and is useful mid-stream) but goes faint
        // during playback so it doesn't take away from the video.
        val watching = route is Route.Player || route is Route.WebPlayer
        UpdateChip(update = update)
        NetworkIndicator(monitor = app.networkMonitor, dim = watching)
        // (DtLogo watermark removed — the viewmaxxing logo now lives in the tab
        // bar, so a second corner mark was redundant and crowded the tabs.)
    }
    }
}

@Composable
private fun TabsDestination(
    selected: Section,
    onSelect: (Section) -> Unit,
    onOpenTitle: (providerId: String, titleId: String) -> Unit,
    onOpenTwitchChannel: (String) -> Unit,
    onOpenTwitchBroadcast: (String, TwitchVod) -> Unit,
    onResume: (com.dt.streamz.data.WatchEntry) -> Unit,
    onRemoveContinue: (com.dt.streamz.data.WatchEntry) -> Unit,
    ytQuery: String,
    onYtQueryChange: (String) -> Unit,
    ytResults: List<com.dt.streamz.data.SearchResult>?,
    onYtResultsChange: (List<com.dt.streamz.data.SearchResult>?) -> Unit,
    youtubeOpeningId: String? = null,
) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as DtApplication
    val scraperConfig by app.scraperConfig.config.collectAsState()
    val privateSession = app.interests.isLearningPaused()

    val tabTint = tabTintFor(selected)
    val bgColor = MaterialTheme.colorScheme.background
    // Keep the content selection separate from the D-pad highlight. The
    // highlight must follow the tab under the remote before OK is pressed,
    // while content should still change only on an explicit activation.
    var focusedTab by remember { mutableStateOf<Section?>(null) }
    val tintBrush = remember(tabTint, bgColor) {
        androidx.compose.ui.graphics.Brush.verticalGradient(
            0f to tabTint.copy(alpha = 0.28f),
            0.45f to bgColor,
            1f to bgColor,
        )
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(tintBrush),
    ) {
        androidx.compose.foundation.layout.Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.viewmaxxing_logo),
                contentDescription = "viewmaxxing",
                modifier = Modifier
                    .padding(start = 12.dp, end = 4.dp)
                    .size(34.dp)
                    .clip(RoundedCornerShape(8.dp)),
            )
            // Status chips stay off this row so every tab, including Settings,
            // remains visible and fully clickable.
            TabRow(
                selectedTabIndex = selected.ordinal,
                // Keep focus traversal inside the tab strip before it falls
                // back to content. A scrolled grid must never land on a tab
                // and silently change the section.
                modifier = Modifier.weight(1f).padding(end = 8.dp).focusGroup(),
                indicator = { tabPositions, doesTabRowHaveFocus ->
                    val indicatorSection = focusedTab ?: selected
                    val indicatorIndex = indicatorSection.ordinal
                    if (indicatorIndex in tabPositions.indices) {
                        TabRowDefaults.PillIndicator(
                            currentTabPosition = tabPositions[indicatorIndex],
                            doesTabRowHaveFocus = doesTabRowHaveFocus,
                        )
                    }
                },
            ) {
                Section.entries.forEach { section ->
                    Tab(
                        selected = selected == section,
                        onFocus = { focusedTab = section },
                        modifier = Modifier
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .onFocusChanged { state ->
                                if (state.isFocused) {
                                    focusedTab = section
                                } else if (focusedTab == section) {
                                    focusedTab = null
                                }
                            }
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown &&
                                    event.key.nativeKeyCode in setOf(
                                        android.view.KeyEvent.KEYCODE_ENTER,
                                        android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
                                        android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                                    )
                                ) {
                                    onSelect(section)
                                    true
                                } else {
                                    false
                                }
                            }
                            .pointerClickable { onSelect(section) },
                    ) {
                        TabLabel(section = section, selected = selected == section)
                    }
                }
            }
        }
        // The tab strip is part of this Column, so the destination must own
        // only the remaining viewport height. Letting each destination's
        // fillMaxSize() measure against the full window made a lazy grid
        // extend behind the bottom edge of the TV, clipping the last card's
        // title/subtitle/date even though the grid itself had scroll padding.
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when (selected) {
            Section.Home -> HomeScreen(
                registry = app.providerRegistry,
                providerFilter = { true },
                continueWatching = app.continueWatching,
                favorites = app.favorites,
                onOpenTitle = onOpenTitle,
                onResume = onResume,
                onRemoveContinue = onRemoveContinue,
                showMustWatch = true,
                showHero = true,
                forYou = recommenderFor(app, { true }, { true }),
                forYouFilter = { it.providerId != "youtube" },
                contentFeedback = app.contentFeedback,
                interests = app.interests,
                forYouLabel = if (app.interests.hasData()) "✨ For You" else "✨ For You · starter mix",
            )
            // Each content tab gets its OWN search bar, scoped to that tab's
            // kind — searching Anime returns only anime, Movies only movies, so
            // results never mix. Browse rows show until you search.
            Section.Anime -> SearchScreen(
                registry = app.providerRegistry,
                favorites = app.favorites,
                onOpenTitle = onOpenTitle,
                scopeKey = "anime",
                kindFilter = { it == MediaKind.Anime },
                providerFilter = { it.id == CANONICAL_ANILIST_PROVIDER_ID },
                resultFilter = { it.kind == MediaKind.Anime && it.providerId == CANONICAL_ANILIST_PROVIDER_ID },
                privateSession = privateSession,
                placeholder = "🔍  Search anime…",
                idleContent = {
                    HomeScreen(
                        title = "Anime",
                        registry = app.providerRegistry,
                        providerFilter = { it.id == CANONICAL_ANILIST_PROVIDER_ID },
                        kindFilter = { it == MediaKind.Anime },
                        cwKind = MediaKind.Anime,
                        continueWatching = app.continueWatching,
                        favorites = app.favorites,
                        onOpenTitle = onOpenTitle,
                        onResume = onResume,
                        onRemoveContinue = onRemoveContinue,
                        forYou = recommenderFor(app, { it.supportsAnime }, { it == MediaKind.Anime }),
                        forYouFilter = { it.kind == MediaKind.Anime && it.providerId != "youtube" },
                        contentFeedback = app.contentFeedback,
                        interests = app.interests,
                        forYouLabel = if (app.interests.hasData()) "✨ For You" else "✨ For You · starter mix",
                    )
                },
            )
            Section.Movies -> SearchScreen(
                registry = app.providerRegistry,
                favorites = app.favorites,
                onOpenTitle = onOpenTitle,
                scopeKey = "movies",
                kindFilter = { it == MediaKind.Movie },
                resultFilter = { it.kind == MediaKind.Movie && it.providerId != "youtube" },
                privateSession = privateSession,
                placeholder = "🔍  Search movies…",
                idleContent = {
                    HomeScreen(
                        title = "Movies",
                        registry = app.providerRegistry,
                        providerFilter = { it.supportsMovies },
                        kindFilter = { it == MediaKind.Movie },
                        cwKind = MediaKind.Movie,
                        continueWatching = app.continueWatching,
                        favorites = app.favorites,
                        onOpenTitle = onOpenTitle,
                        onResume = onResume,
                        onRemoveContinue = onRemoveContinue,
                        // Curated TMDb rows replace the single mixed Must-Watch row.
                        forYou = recommenderFor(app, { it.supportsMovies }, { it == MediaKind.Movie }),
                        forYouFilter = { it.kind == MediaKind.Movie && it.providerId != "youtube" },
                        curatedRows = curatedRowsFor(app, tv = false),
                        contentFeedback = app.contentFeedback,
                        interests = app.interests,
                        forYouLabel = if (app.interests.hasData()) "✨ For You" else "✨ For You · starter mix",
                        genreFilters = movieGenreFilters,
                        loadGenre = { genre, key ->
                            (app.providerRegistry.all.firstOrNull { it.id == "tmdb" } as? TmdbProvider)
                                ?.genreRow("movie", genre.id, key).orEmpty()
                        },
                    )
                },
            )
            Section.TV -> SearchScreen(
                registry = app.providerRegistry,
                favorites = app.favorites,
                onOpenTitle = onOpenTitle,
                scopeKey = "tv",
                kindFilter = { it == MediaKind.Series },
                resultFilter = { it.kind == MediaKind.Series && it.providerId != "youtube" },
                privateSession = privateSession,
                placeholder = "🔍  Search TV shows…",
                idleContent = {
                    HomeScreen(
                        title = "TV Shows",
                        registry = app.providerRegistry,
                        providerFilter = { it.supportsMovies },
                        kindFilter = { it == MediaKind.Series },
                        cwKind = MediaKind.Series,
                        continueWatching = app.continueWatching,
                        favorites = app.favorites,
                        onOpenTitle = onOpenTitle,
                        onResume = onResume,
                        onRemoveContinue = onRemoveContinue,
                        forYou = recommenderFor(app, { it.supportsMovies }, { it == MediaKind.Series }),
                        forYouFilter = { it.kind == MediaKind.Series && it.providerId != "youtube" },
                        curatedRows = curatedRowsFor(app, tv = true),
                        contentFeedback = app.contentFeedback,
                        interests = app.interests,
                        forYouLabel = if (app.interests.hasData()) "✨ For You" else "✨ For You · starter mix",
                        genreFilters = tvGenreFilters,
                        loadGenre = { genre, key ->
                            (app.providerRegistry.all.firstOrNull { it.id == "tmdb" } as? TmdbProvider)
                                ?.genreRow("tv", genre.id, key).orEmpty()
                        },
                    )
                },
            )
            Section.YouTube -> YouTubeTabScreen(
                registry = app.providerRegistry,
                onOpenTitle = onOpenTitle,
                openingVideoId = youtubeOpeningId,
                query = ytQuery,
                onQueryChange = onYtQueryChange,
                results = ytResults,
                onResultsChange = onYtResultsChange,
            )
            Section.Library -> LibraryScreen(
                continueWatching = app.continueWatching,
                favorites = app.favorites,
                onOpenTitle = onOpenTitle,
                onResume = onResume,
                onRemoveContinue = onRemoveContinue,
            )
            Section.Genres -> GenresScreen(
                registry = app.providerRegistry,
                favorites = app.favorites,
                continueWatching = app.continueWatching,
                onOpenTitle = onOpenTitle,
            )
            Section.Twitch -> TwitchScreen(
                onOpenChannel = onOpenTwitchChannel,
                onOpenBroadcast = onOpenTwitchBroadcast,
            )
            Section.Search -> SearchScreen(
                registry = app.providerRegistry,
                favorites = app.favorites,
                onOpenTitle = onOpenTitle,
                providerFilter = { !it.supportsYouTube },
                resultFilter = { it.providerId != "youtube" },
                privateSession = privateSession,
            )
            Section.Settings -> SettingsScreen(remoteConfig = scraperConfig)
            }
        }
    }
}

private val AnimeRed = androidx.compose.ui.graphics.Color(0xFFE51C23)
private val MoviesGold = androidx.compose.ui.graphics.Color(0xFFFFC107)
private val TwitchPurple = androidx.compose.ui.graphics.Color(0xFF9146FF)
private val TvBlue = androidx.compose.ui.graphics.Color(0xFF1E88E5)
private val LibraryTeal = androidx.compose.ui.graphics.Color(0xFF26A69A)
private val GenresPink = androidx.compose.ui.graphics.Color(0xFFE91E63)
private val YouTubeRed = androidx.compose.ui.graphics.Color(0xFFFF0000)

private fun tabTintFor(section: Section): androidx.compose.ui.graphics.Color = when (section) {
    Section.Home -> androidx.compose.ui.graphics.Color(0xFF3F51B5)
    Section.Anime -> AnimeRed
    Section.Movies -> MoviesGold
    Section.TV -> TvBlue
    Section.YouTube -> YouTubeRed
    Section.Library -> LibraryTeal
    Section.Genres -> GenresPink
    Section.Twitch -> TwitchPurple
    Section.Search -> androidx.compose.ui.graphics.Color(0xFF37474F)
    Section.Settings -> androidx.compose.ui.graphics.Color(0xFF37474F)
}

@Composable
private fun TabLabel(section: Section, selected: Boolean) {
    val color = when (section) {
        Section.Anime -> if (selected) AnimeRed else androidx.compose.ui.graphics.Color(0xFFCFCFCF)
        Section.Movies -> if (selected) MoviesGold else androidx.compose.ui.graphics.Color(0xFFCFCFCF)
        Section.Twitch -> if (selected) TwitchPurple else androidx.compose.ui.graphics.Color(0xFFCFCFCF)
        Section.TV -> if (selected) TvBlue else androidx.compose.ui.graphics.Color(0xFFCFCFCF)
        Section.YouTube -> if (selected) YouTubeRed else androidx.compose.ui.graphics.Color(0xFFCFCFCF)
        Section.Library -> if (selected) LibraryTeal else androidx.compose.ui.graphics.Color(0xFFCFCFCF)
        Section.Genres -> if (selected) GenresPink else androidx.compose.ui.graphics.Color(0xFFCFCFCF)
        else -> androidx.compose.ui.graphics.Color.White
    }
    val weight = if (section == Section.Anime && selected)
        androidx.compose.ui.text.font.FontWeight.ExtraBold else androidx.compose.ui.text.font.FontWeight.SemiBold
    Text(
        text = section.label.uppercase(),
        style = MaterialTheme.typography.labelLarge.copy(
            color = color,
            fontWeight = weight,
            letterSpacing = if (section == Section.Anime) 2.sp else 1.sp,
        ),
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

private fun playRouteFor(
    source: StreamSource,
    label: String,
    siblings: List<StreamSource> = emptyList(),
    providerId: String? = null,
    titleId: String? = null,
    episodeId: String? = null,
    startPositionMs: Long = 0,
    automaticRecoveryAttempt: Int = 0,
    recoveryAttemptedUrls: List<String> = emptyList(),
): Route = when (source.kind) {
    StreamKind.Hls,
    StreamKind.Mp4,
    StreamKind.Dash -> Route.Player(
        url = source.url,
        title = label,
        kind = source.kind,
        headers = source.headers,
        providerId = providerId,
        titleId = titleId,
        episodeId = episodeId,
        startPositionMs = startPositionMs,
        expectedDurationMs = source.expectedDurationMs,
        fallbacks = siblings
            .dropWhile { it.url != source.url }
            .drop(1)
            .filter { candidate ->
                sameAudioVariant(
                    source.serverLabel,
                    source.url,
                    candidate.serverLabel,
                    candidate.url,
                )
            },
        sourceChoices = siblings,
        startupFallbackDelayMs = if (
            source.serverLabel.orEmpty().contains("MegaPlay", ignoreCase = true)
                || source.serverLabel.orEmpty().contains("MegaVid", ignoreCase = true)
                || source.serverLabel.orEmpty().contains("VidNest Native", ignoreCase = true)
        ) {
            12_000L
        } else {
            null
        },
        audioUrl = source.audioUrl,
        dashManifest = source.dashManifest,
        audioDashManifest = source.audioDashManifest,
        subtitles = source.subtitles,
        audioTracks = source.audioTracks,
        captionsDefaultOn = source.captionsDefaultOn,
        isLive = source.isLive,
        preferredAudioLanguage = source.preferredAudioLanguage,
        introStartMs = source.introStartMs,
        introEndMs = source.introEndMs,
        automaticRecoveryAttempt = automaticRecoveryAttempt,
        recoveryAttemptedUrls = recoveryAttemptedUrls,
    )
    StreamKind.DirectEmbed -> {
        // Auto-fallback list = every other DirectEmbed source we know about,
        // preserving the (already reliability-ranked) order. Lets WebPlayer
        // walk past a dead mirror without dumping the user back to the picker.
        val fallbacks = siblings
            .filter { it.kind == StreamKind.DirectEmbed && it.url != source.url }
            .filter { candidate ->
                sameAudioVariant(
                    source.serverLabel,
                    source.url,
                    candidate.serverLabel,
                    candidate.url,
                )
            }
        Route.WebPlayer(
            embedUrl = source.url,
            title = label,
            headers = source.headers,
            fallbacks = fallbacks,
            allSources = siblings,
            selectedSourceLabel = source.serverLabel,
            providerId = providerId,
            titleId = titleId,
            episodeId = episodeId,
            startPositionMs = startPositionMs,
            expectedDurationMs = source.expectedDurationMs,
            captionsDefaultOn = source.captionsDefaultOn,
        )
    }
}

// Resume thresholds: ignore a saved position under 10s (barely started),
// and treat anything within 20s of the end as finished — both start fresh.
private const val RESUME_MIN_MS = 10_000L
private const val RESUME_END_GUARD_MS = 20_000L

private fun resumeStartMs(entry: WatchEntry?, episodeId: String): Long {
    if (entry == null || entry.episodeId != episodeId) return 0
    val pos = entry.positionMs
    if (pos < RESUME_MIN_MS) return 0
    val dur = entry.durationMs
    if (dur > 0 && pos > dur - RESUME_END_GUARD_MS) return 0
    return pos
}

/** True when the saved episode was watched (essentially) to the end. */
private fun isFinished(entry: WatchEntry): Boolean =
    entry.durationMs > 0 && entry.positionMs > entry.durationMs - RESUME_END_GUARD_MS

/** Host used as the reliability-stats key (e.g. "vidlink.pro"). */
private fun hostKey(url: String): String =
    runCatching { android.net.Uri.parse(url).host?.lowercase() }.getOrNull().orEmpty()

/**
 * Orders native media before page embeds, then uses learned reliability with
 * any host marked dead this session shoved to the back. This keeps the
 * popup-free APKBox route ahead of a provider shell while retaining the
 * existing fallback chain.
 */
private fun rankSources(app: DtApplication, sources: List<StreamSource>): List<StreamSource> =
    sources.sortedWith(
        compareByDescending<StreamSource> { if (it.kind == StreamKind.DirectEmbed) 0 else 1 }
            .thenByDescending { src ->
                if (com.dt.streamz.ui.webplayer.DeadHostRegistry.isDead(src.url)) -1.0
                else app.serverStats.score(hostKey(src.url))
            },
    )

private enum class AudioVariant {
    Dub,
    Sub,
    Neutral,
}

private val DUB_LABEL_TOKEN = Regex("\\bdub\\b", RegexOption.IGNORE_CASE)
private val SUB_LABEL_TOKEN = Regex("\\bsub(?:titles?)?\\b", RegexOption.IGNORE_CASE)
private val AUDIO_PATH_TOKEN = Regex("/(dub|sub)(?:/|$|[?&#])", RegexOption.IGNORE_CASE)

/**
 * Identifies the language carried by a source without trusting the display
 * order. VidNest encodes the mode in the URL (`/dub` or `/sub`), while other
 * providers only expose it in the server label.
 */
private fun audioVariant(label: String?, url: String): AudioVariant {
    val labelText = label.orEmpty()
    val pathMode = AUDIO_PATH_TOKEN.find(url)?.groupValues?.getOrNull(1)
    val isDub = DUB_LABEL_TOKEN.containsMatchIn(labelText) ||
        pathMode.equals("dub", ignoreCase = true)
    val isSub = SUB_LABEL_TOKEN.containsMatchIn(labelText) ||
        pathMode.equals("sub", ignoreCase = true)
    return when {
        isDub && !isSub -> AudioVariant.Dub
        isSub && !isDub -> AudioVariant.Sub
        else -> AudioVariant.Neutral
    }
}

/** Only same-language sources may participate in automatic fallback. */
private fun sameAudioVariant(
    selectedLabel: String?,
    selectedUrl: String,
    candidateLabel: String?,
    candidateUrl: String,
): Boolean = audioVariant(selectedLabel, selectedUrl) == audioVariant(candidateLabel, candidateUrl)

/**
 * Curated TMDb rows for the Movies / TV tabs — Popular / Top Rated / Trending /
 * etc. — so those tabs are full browsable listings (most-popular to least, plus
 * what's airing now) instead of a single mixed "Must Watch" row. Empty if TMDb
 * isn't available (no API key), in which case the tabs fall back to their
 * provider browse rows.
 */
private fun curatedRowsFor(app: DtApplication, tv: Boolean): List<CuratedRow> {
    val tmdb = app.providerRegistry.all.firstOrNull { it.id == "tmdb" } as? TmdbProvider
        ?: return emptyList()
    return if (tv) listOf(
        CuratedRow("Popular") { refresh -> tmdb.categoryRow("tv/popular", refresh) },
        CuratedRow("Top Rated") { refresh -> tmdb.categoryRow("tv/top_rated", refresh) },
        CuratedRow("Trending this week") { refresh -> tmdb.categoryRow("trending/tv/week", refresh) },
        CuratedRow("New Episodes") { refresh -> tmdb.categoryRow("tv/on_the_air", refresh) },
        CuratedRow("Airing Today") { refresh -> tmdb.categoryRow("tv/airing_today", refresh) },
    ) else listOf(
        CuratedRow("Popular") { refresh -> tmdb.categoryRow("movie/popular", refresh) },
        CuratedRow("Top Rated") { refresh -> tmdb.categoryRow("movie/top_rated", refresh) },
        CuratedRow("New this week") { refresh -> tmdb.categoryRow("movie/now_playing", refresh) },
        CuratedRow("Trending this week") { refresh -> tmdb.categoryRow("trending/movie/week", refresh) },
        CuratedRow("Upcoming") { refresh -> tmdb.categoryRow("movie/upcoming", refresh) },
    )
}

private val movieGenreFilters = listOf(
    GenreFilter(28, "Action"),
    GenreFilter(35, "Comedy"),
    GenreFilter(18, "Drama"),
    GenreFilter(27, "Horror"),
    GenreFilter(878, "Sci-Fi"),
    GenreFilter(53, "Thriller"),
    GenreFilter(16, "Animation"),
)

private val tvGenreFilters = listOf(
    GenreFilter(10759, "Action & Adventure"),
    GenreFilter(35, "Comedy"),
    GenreFilter(18, "Drama"),
    GenreFilter(99, "Documentary"),
    GenreFilter(10765, "Sci-Fi & Fantasy"),
    GenreFilter(80, "Crime"),
    GenreFilter(16, "Animation"),
)

/**
 * Builds the per-tab "For You" recommender: searches the tab's providers with
 * the user's top learned interest terms, interleaves the result buckets for
 * variety, and falls back to popular browse data on a cold start or provider
 * search miss. Runs lazily — HomeScreen calls it when the tab paints.
 */
private fun recommenderFor(
    app: DtApplication,
    providerFilter: (com.dt.streamz.scraper.Provider) -> Boolean,
    kindFilter: (MediaKind) -> Boolean,
): suspend () -> List<com.dt.streamz.data.SearchResult> = recommend@{
    // tmdb has no real search() — it feeds the Must-Watch row only. YouTube
    // has its own tab and must never bleed into a catalog For You row; its
    // loose video metadata can otherwise look like a movie to a category.
    val provs = app.providerRegistry.all
        .filter(providerFilter)
        .filter { it.id != "tmdb" && it.id != "youtube" }
    if (provs.isEmpty()) return@recommend emptyList()
    val terms = app.interests.topTerms(6)
    // Each provider/term (or provider browse) remains a separate bucket. A
    // round-robin pass below prevents one large provider response from
    // crowding every other source out of the row.
    var buckets: List<List<com.dt.streamz.data.SearchResult>> = if (terms.isEmpty()) {
        kotlinx.coroutines.coroutineScope {
            provs.map { provider ->
                async { runCatching { BrowseCache.browse(provider) }.getOrDefault(emptyList()) }
            }.awaitAll()
        }
    } else {
        kotlinx.coroutines.coroutineScope {
            terms.flatMap { term ->
                provs.map { provider ->
                    async { runCatching { provider.search(term) }.getOrDefault(emptyList()) }
                }
            }.awaitAll()
        }
    }
    val out = LinkedHashMap<String, com.dt.streamz.data.SearchResult>()
    fun addBuckets(source: List<List<com.dt.streamz.data.SearchResult>>) {
        val maxBucketSize = source.maxOfOrNull { it.size } ?: 0
        for (position in 0 until maxBucketSize) {
            for (bucket in source) {
                val r = bucket.getOrNull(position) ?: continue
                if (!kindFilter(r.kind)) continue
                if (CatalogVisibility.isSearchOnly(r)) continue
                if (app.contentFeedback.isDismissed(r.providerId, r.id)) continue
                out.putIfAbsent("${r.providerId}:${r.id}", r)
                if (out.size >= 24) return
            }
        }
    }
    addBuckets(buckets)
    // Search is personalized but browse is the useful safety net when a
    // provider's search endpoint is temporarily sparse or a new profile has
    // only one interest term. The result still respects the selected tab kind.
    if (out.size < 12) {
        buckets = kotlinx.coroutines.coroutineScope {
            provs.map { provider ->
                async { runCatching { BrowseCache.browse(provider) }.getOrDefault(emptyList()) }
            }.awaitAll()
        }
        addBuckets(buckets)
    }
    // For on-demand catalogs (movies / anime / TV), `isLive` only ever marks a
    // genuine livestream; those pass through, and any live-flagged one is
    // re-confirmed live-now so an ended broadcast doesn't linger. Everything
    // non-live there passes straight through. YouTube is intentionally absent
    // above because it has its own dedicated tab and recommendation surface.
    val provById = provs.associateBy { it.id }
    suspend fun liveNow(r: com.dt.streamz.data.SearchResult): Boolean =
        provById[r.providerId]
            ?.let { runCatching { it.isLiveNow(r.id) }.getOrDefault(false) } == true
    val liveResults = kotlinx.coroutines.coroutineScope {
        out.values.map { r ->
            async {
                when {
                    !r.isLive -> r
                    liveNow(r) -> r
                    else -> null
                }
            }
        }.awaitAll().filterNotNull()
    }
    RecommendationRanking.rank(
        items = liveResults,
        key = { "${it.providerId}:${it.id}" },
        score = { app.contentFeedback.score(it.providerId, it.id) },
        limit = 24,
    )
}

private const val TAG = "DtApp"
