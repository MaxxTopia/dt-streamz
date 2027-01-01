package com.dt.streamz.ui.youtube

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.dt.streamz.DtApplication
import com.dt.streamz.data.MediaKind
import com.dt.streamz.data.SearchResult
import com.dt.streamz.data.YouTubeWatchEntry
import com.dt.streamz.scraper.BrowseCache
import com.dt.streamz.scraper.Provider
import com.dt.streamz.scraper.ProviderRegistry
import com.dt.streamz.ui.onMenuKeyUp
import com.dt.streamz.ui.pointerClickable
import com.dt.streamz.ui.search.SearchEditorDialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import com.dt.streamz.ui.theme.GlowYouTube
import com.dt.streamz.ui.theme.focusGlow
import kotlinx.coroutines.launch

/**
 * YouTube tab — search-first instead of browse-first. Top row is a search
 * bar; results render as a grid below. With no query, the screen falls
 * back to the YouTube provider's trending feed (browse()), so the tab is
 * never empty.
 */
@Composable
fun YouTubeTabScreen(
    registry: ProviderRegistry,
    onOpenTitle: (providerId: String, titleId: String) -> Unit,
    openingVideoId: String? = null,
    // Search state is hoisted to DtApp scope so it survives the player route —
    // without this, BACK from a searched video lands on the recommended grid
    // instead of the search results you opened the video from.
    query: String,
    onQueryChange: (String) -> Unit,
    results: List<SearchResult>?,
    onResultsChange: (List<SearchResult>?) -> Unit,
) {
    val provider = remember { registry.all.firstOrNull { it.supportsYouTube } }
    if (provider == null) {
        Box(
            modifier = Modifier.fillMaxSize().padding(48.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "YouTube provider unavailable.",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
            )
        }
        return
    }

    var editorOpen by remember { mutableStateOf(false) }
    var trending by remember { mutableStateOf<List<SearchResult>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var searchJob by remember { mutableStateOf<Job?>(null) }

    // Recent YouTube searches, persisted so the on-screen keyboard isn't
    // needed to re-run a past query (shown as chips in the search dialog).
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val dtApp = ctx.applicationContext as? DtApplication
    val hasPersonalProfile = dtApp?.youtubeInterests?.hasData() == true
    val ytPrefs = remember {
        ctx.getSharedPreferences("yt_search_history", android.content.Context.MODE_PRIVATE)
    }
    var historyTick by remember { mutableStateOf(0) }
    val recentSearches = remember(historyTick) {
        ytPrefs.getString("queries", "").orEmpty().split("\n").filter { it.isNotBlank() }
    }
    val watchEntries = remember(historyTick) {
        dtApp?.youtubeInterests?.watchEntries(8).orEmpty()
    }
    fun rememberSearch(q: String) {
        val t = q.trim()
        if (t.length < 2) return
        val dtApp = ctx.applicationContext as? com.dt.streamz.DtApplication
        // YouTube-only signal: this search personalises the YouTube grid.
        dtApp?.youtubeInterests?.recordSearch(t)
        // Also feed the cross-app model for the (non-YouTube) "For You" rows.
        dtApp?.interests?.recordSearch(t)
        BrowseCache.invalidate(provider.id)
        val cur = ytPrefs.getString("queries", "").orEmpty().split("\n").filter { it.isNotBlank() }
        val next = (listOf(t) + cur.filterNot { it.equals(t, ignoreCase = true) }).take(12)
        ytPrefs.edit().putString("queries", next.joinToString("\n")).apply()
        historyTick++
    }

    suspend fun loadRecommendations(force: Boolean) {
        if (force) BrowseCache.invalidate(provider.id)
        trending = null
        trending = runCatching {
            kotlinx.coroutines.withTimeoutOrNull(8_000) { BrowseCache.browse(provider) } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    LaunchedEffect(provider.id) {
        // BrowseCache is invalidated after a YouTube watch/search, so a return
        // to this tab immediately reflects the new profile instead of showing
        // the old five-minute generic shelf.
        refreshing = true
        loadRecommendations(force = false)
        refreshing = false
    }

    fun refreshRecommendations() {
        if (refreshing) return
        scope.launch {
            refreshing = true
            loadRecommendations(force = true)
            refreshing = false
        }
    }

    // Debounced live search — typing in the dialog will pre-warm results
    // before submit, but we also re-fire on submit to be safe.
    fun runSearch(q: String) {
        searchJob?.cancel()
        if (q.length < 2) {
            onResultsChange(null)
            searching = false
            return
        }
        searching = true
        searchJob = scope.launch {
            delay(300)
            val out = runCatching { provider.search(q) }.getOrDefault(emptyList())
            onResultsChange(out)
            searching = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            YouTubeSearchBar(
                query = query,
                onClick = { editorOpen = true },
                modifier = Modifier.weight(1f),
            )
            if (query.isNotBlank()) {
                ClearButton(onClick = {
                    onQueryChange("")
                    onResultsChange(null)
                    searching = false
                    searchJob?.cancel()
                })
            }
            RefreshButton(
                label = if (refreshing) "Refreshing…" else "Refresh",
                onClick = ::refreshRecommendations,
            )
        }

        when {
            query.isBlank() -> {
                val list = trending
                if (watchEntries.isNotEmpty()) {
                    Text(
                        text = "Continue watching  ·  Press MENU to remove",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f),
                    )
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth().height(188.dp),
                    ) {
                        rowItems(
                            watchEntries,
                            key = { it.videoId },
                        ) { entry ->
                            VideoCard(
                                result = entry.toSearchResult(),
                                modifier = Modifier.width(220.dp),
                                onRequestRemove = {
                                    dtApp?.youtubeInterests?.removeWatch(entry.videoId)
                                    historyTick++
                                },
                                onClick = {
                                    dtApp?.youtubeInterests?.recordWatch(
                                        entry.videoId,
                                        entry.title,
                                        entry.poster,
                                    )
                                    onOpenTitle("youtube", entry.videoId)
                                },
                            )
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = if (hasPersonalProfile) "Recommended for you" else "Popular picks",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Hint(
                        if (hasPersonalProfile) {
                            "Built from your recent YouTube watches and searches."
                        } else {
                            "Watch or search a few videos and this row will adapt to you."
                        },
                    )
                }
                when {
                    list == null -> Hint("Loading recommendations…")
                    list.isEmpty() -> Hint(
                        "Recommendations unavailable on this network — use Search to look up a video by name.",
                    )
                    else -> ResultsGrid(
                        list,
                        onOpenTitle,
                        openingVideoId = openingVideoId,
                        onRecordWatch = { result ->
                            dtApp?.youtubeInterests?.recordWatch(
                                result.id,
                                result.title,
                                result.poster,
                            )
                        },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
            }
            searching && results == null -> Hint("Searching YouTube for \"$query\"…")
            else -> {
                val r = results
                Text(
                    text = "Results for \"$query\"",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                when {
                    r == null -> Hint("Searching…")
                    r.isEmpty() -> Hint("No results.")
                    else -> ResultsGrid(
                        r,
                        onOpenTitle,
                        openingVideoId = openingVideoId,
                        onRecordWatch = { result ->
                            dtApp?.youtubeInterests?.recordWatch(
                                result.id,
                                result.title,
                                result.poster,
                            )
                        },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
            }
        }
    }

    if (editorOpen) {
        SearchEditorDialog(
            initialQuery = query,
            onDismiss = { editorOpen = false },
            onSubmit = { text ->
                onQueryChange(text)
                editorOpen = false
                rememberSearch(text)
                runSearch(text)
            },
            suggestionsProvider = { provider.suggest(it) },
            recentSearches = recentSearches,
        )
    }
}

@Composable
private fun YouTubeSearchBar(
    query: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = modifier
            .height(46.dp)
            .onFocusChanged { focused = it.isFocused }
            .pointerClickable(onClick),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surface,
            focusedContainerColor = MaterialTheme.colorScheme.surface,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(8.dp))
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    color = if (focused) Color(0xFFFF0000)
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                    shape = RoundedCornerShape(8.dp),
                )
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "🔍",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                )
                Box(modifier = Modifier.width(10.dp))
                Text(
                    text = query.ifBlank { "Search YouTube…" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (query.isBlank())
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                    else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun ClearButton(onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = Modifier
            .height(46.dp)
            .onFocusChanged { focused = it.isFocused }
            .pointerClickable(onClick),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surface,
            focusedContainerColor = MaterialTheme.colorScheme.surface,
        ),
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    color = if (focused) Color(0xFFFF0000)
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                    shape = RoundedCornerShape(8.dp),
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Clear",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun RefreshButton(
    label: String,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = Modifier
            .height(46.dp)
            .onFocusChanged { focused = it.isFocused }
            .pointerClickable(onClick),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surface,
            focusedContainerColor = MaterialTheme.colorScheme.surface,
        ),
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    color = if (focused) Color(0xFFFF0000)
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
                    shape = RoundedCornerShape(8.dp),
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
    )
}

@Composable
private fun ResultsGrid(
    results: List<SearchResult>,
    onOpen: (String, String) -> Unit,
    openingVideoId: String? = null,
    onRecordWatch: (SearchResult) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        // Keep enough scroll room for the complete card, including its
        // metadata, to be brought above the TV safe area/remote-navigation
        // edge. The card also owns an explicit bring-into-view request below;
        // padding alone only moves the thumbnail's focus target reliably.
        contentPadding = PaddingValues(top = 4.dp, bottom = 160.dp),
        modifier = modifier,
    ) {
        items(results, key = { "${it.providerId}:${it.id}" }) { result ->
            VideoCard(
                result = result,
                isOpening = openingVideoId == result.id,
                onClick = {
                    if (openingVideoId != result.id) {
                        onRecordWatch(result)
                        onOpen(result.providerId, result.id)
                    }
                },
            )
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun VideoCard(
    result: SearchResult,
    modifier: Modifier = Modifier,
    isOpening: Boolean = false,
    onRequestRemove: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val bringIntoViewScope = rememberCoroutineScope()
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .padding(bottom = 4.dp)
            .bringIntoViewRequester(bringIntoViewRequester)
            .onFocusChanged {
                focused = it.hasFocus
                if (it.hasFocus) {
                    bringIntoViewScope.launch {
                        bringIntoViewRequester.bringIntoView()
                    }
                }
            }
            .then(
                onRequestRemove?.let { remove ->
                    Modifier.onMenuKeyUp(focused, remove)
                } ?: Modifier,
            )
            .pointerClickable { if (!isOpening) onClick() },
    ) {
        Surface(
            onClick = { if (!isOpening) onClick() },
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .focusGlow(focused || result.isLive, GlowYouTube),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surface,
                focusedContainerColor = MaterialTheme.colorScheme.surface,
            ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(8.dp))
                    .border(
                        width = when {
                            result.isLive -> 3.dp
                            focused -> 2.dp
                            else -> 0.dp
                        },
                        color = when {
                            result.isLive -> Color(0xFFFF3333)
                            focused -> Color.White
                            else -> Color.Transparent
                        },
                        shape = RoundedCornerShape(8.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                com.dt.streamz.ui.components.PosterImage(
                    model = result.poster,
                    title = result.title,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                )
                if (result.isLive) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFFFF0000))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "● LIVE",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                        )
                    }
                }
                if (isOpening) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.62f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Opening…",
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                        )
                    }
                }
                result.progressFraction?.let { rawFraction ->
                    val fraction = rawFraction.coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(4.dp)
                            .background(Color.Black.copy(alpha = 0.62f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .height(4.dp)
                                .background(Color(0xFFFF0000)),
                        )
                    }
                }
            }
        }
        Text(
            text = result.title,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = if (focused) MaterialTheme.colorScheme.onBackground
            else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f),
        )
        result.subtitle?.takeIf { it.isNotBlank() }?.let { subtitle ->
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f),
            )
        }
        result.publishedLabel?.takeIf { it.isNotBlank() }?.let { age ->
            Text(
                text = age,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (result.isLive) Color(0xFFFF6B6B)
                else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.48f),
            )
        }
    }
}

private fun YouTubeWatchEntry.toSearchResult(): SearchResult = SearchResult(
    providerId = "youtube",
    id = videoId,
    title = title,
    poster = poster,
    kind = MediaKind.Movie,
    progressFraction = if (durationMs > 0) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        null
    },
)
