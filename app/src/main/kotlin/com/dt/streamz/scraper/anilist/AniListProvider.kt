package com.dt.streamz.scraper.anilist

import android.net.Uri
import com.dt.streamz.data.Episode
import com.dt.streamz.data.MediaKind
import com.dt.streamz.data.SearchResult
import com.dt.streamz.data.StreamKind
import com.dt.streamz.data.StreamSource
import com.dt.streamz.data.TitleDetails
import com.dt.streamz.diag.DebugLog
import com.dt.streamz.scraper.Http
import com.dt.streamz.scraper.Provider
import com.dt.streamz.scraper.megaplay.MegaPlayResolver
import com.dt.streamz.scraper.vidnest.VidNestNativeResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Anisrc embeds its player configuration in HTML. A page can return HTTP 200
 * while explicitly declaring that it has no playable media, so status alone
 * is not enough to decide whether to advertise the route.
 */
internal fun anisrcHasExplicitlyEmptySources(html: String): Boolean {
    val decoded = html
        .replace("&quot;", "\"", ignoreCase = true)
        .replace("&#34;", "\"", ignoreCase = true)
        .replace("&#x22;", "\"", ignoreCase = true)
        .replace("&#39;", "'", ignoreCase = true)
        .replace("&#x27;", "'", ignoreCase = true)
    return Regex("""[\"']sources[\"']\s*:\s*\[\s*]""").containsMatchIn(decoded)
}

/**
 * Anime via AniList (metadata) + the native first-party HLS relay (playback).
 * This sidesteps the Cloudflare wall that killed the scraping providers
 * (animekai and AllAnime both returned 403 from the box's IP) and keeps the
 * player on the same admitted-media path as movies and TV.
 *
 *   - AniList GraphQL (graphql.anilist.co) is a clean public API, no CF
 *     challenge: search / trending / episode counts / posters.
 *   - Playback hands the AniList id and audio choice to the first-party
 *     VidNest/MegaVid resolver, which admits a probed HLS playlist and relay.
 *
 * Title ids are the AniList numeric id (as a string). Episodes are a flat
 * 1..N list. Sub + Dub are offered as two sources so the picker's remembered
 * audio preference auto-selects after the first choice.
 */
class AniListProvider : Provider {
    override val id = "anilist"
    override val displayName = "Anime"
    override val supportsAnime = true

    // Details normally arrives before streams and supplies idMal. Keep the
    // small cache on the provider so resume/recovery can add the same opening
    // marker without making playback wait on another catalog request.
    private val malIdCache = ConcurrentHashMap<String, Int>()
    private val openingCache = ConcurrentHashMap<String, OpeningMarker>()

    override suspend fun browse(): List<SearchResult> = withContext(Dispatchers.IO) {
        val data = graphql(BROWSE_Q, "{}")
        if (data == null) {
            // AniList down — show hardcoded fallbacks so the Anime tab isn't empty.
            DebugLog.w(TAG, "browse() AniList down — returning fallbacks")
            return@withContext listOf(
                NARUTO_FALLBACK_RESULT,
                STREET_FIGHTER_FALLBACK_RESULT,
                BLACK_CLOVER_S2_RESULT,
                TOUGEN_ANKI_S2_RESULT,
            )
        }
        val media = data.path("data", "Page")?.get("media") as? JsonArray ?: return@withContext emptyList()
        val out = media.mapNotNull { (it as? JsonObject)?.toResult() }.toMutableList()
        if (out.none { it.id == STREET_FIGHTER_ID }) {
            out.add(STREET_FIGHTER_FALLBACK_RESULT)
        }
        ensureCurrentSeasonCatalog(out)
        DebugLog.i(TAG, "browse() -> ${out.size} trending anime")
        out
    }

    override suspend fun search(query: String): List<SearchResult> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val normalizedQuery = query.trim()
            .replace(Regex("(?i)streetfighter"), "street fighter")
        val data = graphql(SEARCH_Q, """{"s":${normalizedQuery.q()}}""") ?: run {
            DebugLog.w(TAG, "search(len=${query.trim().length}) null (AniList unreachable)")
            val q = normalizedQuery.lowercase()
            if (q.contains("naruto") || q.contains("shippuden")) {
                return@withContext listOf(NARUTO_FALLBACK_RESULT)
            }
            if (q.contains("street") || q.contains("fighter")) {
                return@withContext listOf(STREET_FIGHTER_FALLBACK_RESULT)
            }
            currentSeasonSearchResults(normalizedQuery).takeIf { it.isNotEmpty() }?.let {
                return@withContext it
            }
            return@withContext emptyList()
        }
        val media = data.path("data", "Page")?.get("media") as? JsonArray ?: return@withContext emptyList()
        val out = media.mapNotNull { (it as? JsonObject)?.toResult() }.toMutableList()
        val q = normalizedQuery.lowercase()
        if (q.contains("street") && q.contains("fighter")) {
            if (out.none { it.id == STREET_FIGHTER_ID }) {
                out.add(0, STREET_FIGHTER_FALLBACK_RESULT)
            }
        }
        currentSeasonSearchResults(normalizedQuery).asReversed().forEach { result ->
            if (out.none { it.id == result.id }) out.add(0, result)
        }
        DebugLog.i(TAG, "search(len=${normalizedQuery.length}) -> ${out.size} anime")
        out
    }

    override suspend fun details(titleId: String): TitleDetails = withContext(Dispatchers.IO) {
        val cached = cache[titleId]
        val data = graphql(DETAILS_Q, """{"id":${titleId.toIntOrNull() ?: 0}}""")
        val media = data?.path("data", "Media")
        if (media == null) {
            knownSeasonFallback(titleId)?.let {
                DebugLog.w(TAG, "AniList down — using current-season fallback for $titleId")
                return@withContext it
            }
        }
        if (media == null && cached == null) {
            // Hardcoded fallback for Naruto: Shippuden — Diggy's primary
            // watch target. The playback URLs (VidNest + MegaPlay) don't
            // need AniList at all, so a known-good metadata stub keeps the
            // show fully watchable even during extended API outages.
            if (titleId == NARUTO_FALLBACK_ID) {
                DebugLog.w(TAG, "AniList down — using hardcoded Naruto: Shippuden fallback")
                return@withContext TitleDetails(
                    providerId = id, id = titleId,
                    title = "Naruto: Shippuden",
                    poster = NARUTO_FALLBACK_POSTER,
                    backdrop = NARUTO_FALLBACK_POSTER,
                    synopsis = null, year = 2007,
                    kind = MediaKind.Anime,
                    episodes = (1..NARUTO_FALLBACK_EPISODES).map {
                        Episode(
                            id = "ep:$it", number = it,
                            title = "Episode $it",
                            isFiller = FillerCatalog.isNarutoShippudenFiller(titleId, it),
                        )
                    },
                )
            }
            if (titleId == STREET_FIGHTER_ID) {
                DebugLog.w(TAG, "AniList down — using hardcoded Street Fighter fallback")
                return@withContext TitleDetails(
                    providerId = id, id = titleId,
                    title = "Street Fighter II: The Animated Movie",
                    poster = STREET_FIGHTER_POSTER,
                    backdrop = STREET_FIGHTER_BACKDROP,
                    synopsis = "Bison, the ruthless leader of the international terrorist organization Shadowlaw, has been desperately searching for the greatest fighter on the planet for years. He finds it in Ryu, a young wanderer who never stays in one place long enough for Bison to find him.",
                    year = 1994,
                    kind = MediaKind.Anime,
                    episodes = listOf(
                        Episode(
                            id = "ep:1", number = 1,
                            title = "Street Fighter II: The Animated Movie (English Dub)",
                        ),
                    ),
                )
            }
            // For all other titles, propagate the failure so the resume
            // handler treats it as a transient error and keeps the entry.
            throw java.io.IOException("AniList API unavailable and no cached metadata for $titleId")
        }
        media?.get("idMal").int()?.takeIf { it > 0 }?.let { malIdCache[titleId] = it }
        val title = media?.let { animeTitle(it) } ?: cached?.title ?: titleId
        val poster = media?.path("coverImage")?.get("large").str() ?: cached?.poster
        val banner = media?.get("bannerImage").str() ?: poster
        val desc = media?.get("description").str()
            ?.replace(Regex("<[^>]+>"), "")?.replace("&quot;", "\"")?.replace("&#039;", "'")
        // Episode count: explicit `episodes`, else (airing - 1) for ongoing,
        // else a sensible default so the grid isn't empty.
        val explicitEpisodeCount = media?.get("episodes").int()
        val nextEpisode = media?.path("nextAiringEpisode")?.get("episode").int()
        val epCount = when {
            nextEpisode != null -> minOf(
                explicitEpisodeCount ?: Int.MAX_VALUE,
                (nextEpisode - 1).coerceAtLeast(1),
            )
            explicitEpisodeCount != null -> explicitEpisodeCount
            else -> 12
        }
        val n = epCount.coerceIn(1, 2000)
        // AniList's duration is in minutes; the playback model and AniSkip
        // both use seconds.
        val runtimeSeconds = media?.get("duration").int()
            ?.takeIf { it > 0 }
            ?.times(60)
        val streamingTitles = media?.get("streamingEpisodes") as? JsonArray
        val episodeTitles = fetchTvMazeEpisodeTitles(title) + mapStreamingTitles(streamingTitles, n)
        DebugLog.i(TAG, "details($titleId) -> $n episodes")
        TitleDetails(
            providerId = id, id = titleId, title = title, poster = poster, backdrop = banner,
            synopsis = desc, year = media?.get("seasonYear").int(),
            kind = MediaKind.Anime,
            episodes = (1..n).map {
                Episode(
                    id = "ep:$it",
                    number = it,
                    title = episodeTitles[it] ?: "Episode $it",
                    runtimeSeconds = runtimeSeconds,
                    isFiller = FillerCatalog.isNarutoShippudenFiller(titleId, it),
                )
            },
        )
    }

    override suspend fun streams(titleId: String, episode: Episode): List<StreamSource> =
        streamsInternal(titleId, episode, forceRefresh = false)

    override suspend fun streamsFresh(titleId: String, episode: Episode): List<StreamSource> =
        streamsInternal(titleId, episode, forceRefresh = true)

    private suspend fun streamsInternal(
        titleId: String,
        episode: Episode,
        forceRefresh: Boolean,
    ): List<StreamSource> {
        val ep = episode.id.removePrefix("ep:").toIntOrNull() ?: episode.number
        // Prefer the first-party gogoanime/megavid relay for every anime,
        // including Naruto. The old Naruto-only MegaPlay AJAX response changed
        // shape and no longer exposes `sources.file`, while this route currently
        // returns a probed HLS source that bypasses the stale VidNest 404 shell.
        // Keep that native route first, but also expose the authorized Anisrc
        // browser player as a real, independently selectable fallback. It is
        // intentionally not a raw/signed media URL: the existing WebPlayer
        // safety gates own the page, popup, and redirect handling.
        val (dubResolution, subResolution) = coroutineScope {
            val dub = async {
                VidNestNativeResolver.resolveAnimeWithReason(titleId, ep, "dub", forceRefresh)
            }
            val sub = async {
                VidNestNativeResolver.resolveAnimeWithReason(titleId, ep, "sub", forceRefresh)
            }
            dub.await() to sub.await()
        }
        val fallbackDub = if (dubResolution.source == null && titleId == NARUTO_FALLBACK_ID) {
            runCatching { MegaPlayResolver.resolveNarutoDub(titleId, ep) }.getOrNull()
        } else {
            null
        }
        val nativeDubSources = buildList {
            dubResolution.source?.let(::add)
            addAll(dubResolution.fallbackSources)
            if (isEmpty()) fallbackDub?.let(::add)
        }
        val nativeSubSources = buildList {
            subResolution.source?.let(::add)
            addAll(subResolution.fallbackSources)
        }
        // Check both browser-player pages in parallel. Anisrc may return a
        // successful HTML response whose embedded config has sources:[]; do
        // not advertise that known-empty route in the audio picker.
        val (anisrcDub, anisrcSub) = coroutineScope {
            val dub = async { anisrcSource(titleId, ep, "dub") }
            val sub = async { anisrcSource(titleId, ep, "sub") }
            dub.await() to sub.await()
        }
        val dubSources = nativeDubSources + listOfNotNull(anisrcDub)
        val subSources = nativeSubSources + listOfNotNull(anisrcSub)
        val nativeDub = nativeDubSources.firstOrNull()
        val nativeSub = nativeSubSources.firstOrNull()
        val availableDub = dubSources.firstOrNull()
        val availableSub = subSources.firstOrNull()
        val routeKinds = buildList {
            if (nativeDub != null || nativeSub != null) add("native")
            if (anisrcDub != null || anisrcSub != null) add("Anisrc")
        }
        val audioKinds = buildList {
            if (availableDub != null) add("Dub")
            if (availableSub != null) add("Sub")
        }.joinToString("/")
        DebugLog.i(
            TAG,
            "streams($titleId ep=$ep) -> " +
                if (audioKinds.isNotEmpty()) {
                    "${routeKinds.joinToString(" + ")} $audioKinds"
                } else "no playable source",
        )
        if (availableDub == null && availableSub == null) {
            val reasons = buildList {
                dubResolution.failureReason?.let { add("English Dub: $it") }
                subResolution.failureReason?.let { add("Japanese / Subtitles: $it") }
                if (titleId == NARUTO_FALLBACK_ID && fallbackDub == null) {
                    add("Naruto's secondary dub route also returned no verified source")
                }
            }.joinToString("; ")
            throw IllegalStateException(
                "Playback unavailable for episode $ep. " +
                    if (reasons.isBlank()) {
                        "Approved providers returned no verified playable source."
                    } else {
                        reasons
                    },
            )
        }
        val resolvedSources = (dubSources + subSources)
            .distinctBy { it.url }
        // Keep a provider-supplied chapter when one exists. Otherwise use a
        // bounded AniSkip lookup for a verified opening range; a miss simply
        // leaves the existing manual seek controls in place.
        val providerIntro = resolvedSources.asSequence()
            .mapNotNull { source ->
                val start = source.introStartMs
                val end = source.introEndMs
                if (start != null && end != null && end > start) {
                    OpeningMarker(start, end)
                } else {
                    null
                }
            }
            .firstOrNull()
        val intro = providerIntro ?: openingMarkerFor(titleId, episode, ep)
        return resolvedSources.map { source ->
            if (source.introStartMs != null && source.introEndMs != null || intro == null) {
                source
            } else {
                source.copy(introStartMs = intro.startMs, introEndMs = intro.endMs)
            }
        }
    }

    /**
     * Build the public Anisrc player URL without touching its signed HLS
     * playlist. The app opens this through the existing hardened WebView so
     * ad/redirect gates and controller-safe error handling remain centralized.
     */
    private suspend fun anisrcSource(
        titleId: String,
        episodeNumber: Int,
        audio: String,
    ): StreamSource? {
        val numericTitleId = titleId.toIntOrNull()?.takeIf { it > 0 } ?: return null
        if (episodeNumber <= 0 || audio !in setOf("dub", "sub")) return null
        val url = Uri.parse("https://anisrc.com/anilist/$numericTitleId/$episodeNumber/$audio")
            .buildUpon()
            .appendQueryParameter("autoplay", "1")
            .build()
            .toString()
        val explicitlyEmpty = withContext(Dispatchers.IO) {
            withTimeoutOrNull(ANISRC_PREFLIGHT_TIMEOUT_MS + 250L) {
                runCatching {
                    val request = Request.Builder()
                        .url(url)
                        .header("Accept", "text/html")
                        .header("User-Agent", Http.DESKTOP_UA)
                        .build()
                    val client = Http.client.newBuilder()
                        .connectTimeout(ANISRC_PREFLIGHT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        .readTimeout(ANISRC_PREFLIGHT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        .callTimeout(ANISRC_PREFLIGHT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        .build()
                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            false
                        } else {
                            anisrcHasExplicitlyEmptySources(response.body?.string().orEmpty())
                        }
                    }
                }.onFailure {
                    DebugLog.w(TAG, "Anisrc preflight failed for $titleId ep=$episodeNumber audio=$audio: ${it.message}")
                }.getOrDefault(false)
            }
        } == true
        if (explicitlyEmpty) {
            DebugLog.w(TAG, "Anisrc has no verified source for $titleId ep=$episodeNumber audio=$audio")
            return null
        }
        return StreamSource(
            url = url,
            kind = StreamKind.DirectEmbed,
            captionsDefaultOn = audio == "sub",
            serverLabel = if (audio == "dub") {
                "Anisrc · English Dub · Browser player"
            } else {
                "Anisrc · Japanese / Subtitles · Browser player"
            },
            preferredAudioLanguage = if (audio == "dub") "en" else "ja",
        )
    }

    // --- helpers ---

    private suspend fun openingMarkerFor(
        titleId: String,
        episode: Episode,
        episodeNumber: Int,
    ): OpeningMarker? {
        val cacheKey = "$titleId:$episodeNumber"
        openingCache[cacheKey]?.let { return it }
        val malId = malIdFor(titleId) ?: return null
        val marker = AniSkipResolver.opening(malId, episodeNumber, episode.runtimeSeconds)
        if (marker != null) openingCache[cacheKey] = marker
        return marker
    }

    private suspend fun malIdFor(titleId: String): Int? {
        malIdCache[titleId]?.let { return it }
        val lookupClient = Http.client.newBuilder()
            .callTimeout(MAL_ID_LOOKUP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
        val data = withContext(Dispatchers.IO) {
            withTimeoutOrNull(MAL_ID_LOOKUP_TIMEOUT_MS + 250L) {
                graphql(
                    ID_MAL_Q,
                    """{"id":${titleId.toIntOrNull() ?: 0}}""",
                    lookupClient,
                )
            }
        } ?: return null
        return data.path("data", "Media")?.get("idMal").int()
            ?.takeIf { it > 0 }
            ?.also { malIdCache[titleId] = it }
    }

    private fun ensureCurrentSeasonCatalog(out: MutableList<SearchResult>) {
        if (out.none { it.id == BLACK_CLOVER_S2_ID }) out.add(BLACK_CLOVER_S2_RESULT)
        if (out.none { it.id == TOUGEN_ANKI_S2_ID }) out.add(TOUGEN_ANKI_S2_RESULT)
    }

    private fun currentSeasonSearchResults(query: String): List<SearchResult> {
        val q = query.lowercase()
        val out = mutableListOf<SearchResult>()
        if (q.contains("black") && q.contains("clover")) out += BLACK_CLOVER_S2_RESULT
        if (q.contains("tougen") && q.contains("anki")) out += TOUGEN_ANKI_S2_RESULT
        return out
    }

    private fun knownSeasonFallback(titleId: String): TitleDetails? {
        val metadata = when (titleId) {
            BLACK_CLOVER_S2_ID -> Triple(
                "Black Clover Season 2",
                BLACK_CLOVER_S2_POSTER,
                2026,
            )
            TOUGEN_ANKI_S2_ID -> Triple(
                "TOUGEN ANKI: Nikko Kegon Falls Arc",
                TOUGEN_ANKI_S2_POSTER,
                2026,
            )
            else -> return null
        }
        return TitleDetails(
            providerId = id,
            id = titleId,
            title = metadata.first,
            poster = metadata.second,
            backdrop = metadata.second,
            synopsis = null,
            year = metadata.third,
            kind = MediaKind.Anime,
            episodes = (1..CURRENT_SEASON_FALLBACK_EPISODES).map {
                Episode(id = "ep:$it", number = it, title = "Episode $it")
            },
        )
    }

    private fun JsonObject.toResult(): SearchResult? {
        val aniId = this["id"].int()?.toString() ?: return null
        val title = animeTitle(this)
        val poster = path("coverImage")?.get("large").str()
        val r = SearchResult(
            providerId = id, id = aniId, title = title, poster = poster,
            year = this["seasonYear"].int(), kind = MediaKind.Anime,
        )
        cache[aniId] = r
        return r
    }

    private fun animeTitle(media: JsonObject): String {
        val t = media["title"] as? JsonObject
        return t?.get("english")?.str() ?: t?.get("romaji")?.str() ?: "Anime"
    }

    /**
     * AniList exposes streaming episode names as strings such as
     * "Episode 13 - You Aren't E-Rank, Are You?". Some seasonal entries use
     * absolute episode numbers, so when the provider returns exactly the
     * local season count we map them in numeric order to local 1..N.
     */
    private fun mapStreamingTitles(streaming: JsonArray?, episodeCount: Int): Map<Int, String> {
        val parsed = streaming.orEmpty()
            .mapNotNull { item ->
                val raw = (item as? JsonObject)?.get("title").str()?.trim()
                    ?: return@mapNotNull null
                val number = Regex("(?:episode|ep\\.?)\\s*(\\d+)", RegexOption.IGNORE_CASE)
                    .find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()
                val clean = raw.replace(
                    Regex("^\\s*(?:episode|ep\\.?)\\s*\\d+\\s*(?:-|:|\\|)\\s*", RegexOption.IGNORE_CASE),
                    "",
                ).trim()
                if (clean.isBlank()) null else number to clean
            }
            .sortedBy { it.first ?: 0 }

        if (parsed.size == episodeCount) {
            return parsed.mapIndexed { index, (_, title) -> index + 1 to title }.toMap()
        }
        return parsed.mapNotNull { (number, title) ->
            number?.takeIf { it in 1..episodeCount }?.let { it to title }
        }.toMap()
    }

    /** TVMaze fills the gaps for anime whose AniList stream metadata is empty. */
    private fun fetchTvMazeEpisodeTitles(title: String): Map<Int, String> = runCatching {
        val seasonHint = Regex("\\bseason\\s+(\\d+)", RegexOption.IGNORE_CASE)
            .find(title)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
        val queryTitle = title.replace(
            Regex("\\s+season\\s+\\d+.*$", RegexOption.IGNORE_CASE),
            "",
        ).trim()
        val encoded = java.net.URLEncoder.encode(queryTitle, "UTF-8").replace("+", "%20")
        val req = Request.Builder()
            .url("https://api.tvmaze.com/singlesearch/shows?q=$encoded&embed=episodes")
            .header("Accept", "application/json")
            .header("User-Agent", Http.DESKTOP_UA)
            .build()
        Http.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyMap()
            val root = Http.json.parseToJsonElement(resp.body?.string() ?: return@use emptyMap()).jsonObject
            val episodes = root.path("_embedded")?.get("episodes") as? JsonArray ?: return@use emptyMap()
            episodes.mapNotNull { raw ->
                val episode = raw as? JsonObject ?: return@mapNotNull null
                val season = episode["season"].int() ?: return@mapNotNull null
                val number = episode["number"].int() ?: return@mapNotNull null
                val name = episode["name"].str()?.trim() ?: return@mapNotNull null
                if (season == seasonHint) number to name else null
            }.toMap()
        }
    }.onFailure { DebugLog.w(TAG, "TVMaze episode names unavailable: ${it.message}") }
        .getOrDefault(emptyMap())

    private fun graphql(
        query: String,
        variables: String,
        client: OkHttpClient = Http.client,
    ): JsonObject? = runCatching {
        val body = """{"query":${query.q()},"variables":$variables}"""
        val req = Request.Builder()
            .url(API)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("User-Agent", Http.DESKTOP_UA)
            .post(body.toRequestBody(JSON_MEDIA))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                DebugLog.w(TAG, "AniList HTTP ${resp.code}")
                return@use null
            }
            Http.json.parseToJsonElement(resp.body?.string() ?: return@use null).jsonObject
        }
    }.onFailure { DebugLog.w(TAG, "AniList request failed: ${it.message}") }.getOrNull()

    private fun JsonObject.path(vararg keys: String): JsonObject? {
        var cur: JsonObject? = this
        for (k in keys) cur = cur?.get(k) as? JsonObject
        return cur
    }
    private fun kotlinx.serialization.json.JsonElement?.str(): String? =
        (this as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }
    private fun kotlinx.serialization.json.JsonElement?.int(): Int? =
        (this as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull
    private fun String.q(): String = "\"" + replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    companion object {
        private const val TAG = "AniList"
        private const val API = "https://graphql.anilist.co"
        private const val MAL_ID_LOOKUP_TIMEOUT_MS = 1_200L
        private const val ANISRC_PREFLIGHT_TIMEOUT_MS = 2_000L
        private val JSON_MEDIA = "application/json".toMediaType()
        private val cache = mutableMapOf<String, SearchResult>()

        // Hardcoded fallback for the canonical Naruto: Shippuden title so
        // playback survives extended AniList outages. Values sourced from
        // CatalogIdentity.kt — duplicated here to keep the fallback self-
        // contained and the CatalogIdentity constants private.
        private const val NARUTO_FALLBACK_ID = "1735"
        private const val NARUTO_FALLBACK_EPISODES = 500
        private const val NARUTO_FALLBACK_POSTER =
            "https://s4.anilist.co/file/anilistcdn/media/anime/cover/medium/bx1735-kGfVm0YqCPcu.png"
        private val NARUTO_FALLBACK_RESULT = SearchResult(
            providerId = "anilist", id = NARUTO_FALLBACK_ID,
            title = "Naruto: Shippuden", poster = NARUTO_FALLBACK_POSTER,
            year = 2007, kind = MediaKind.Anime,
        )

        private const val STREET_FIGHTER_ID = "1362"
        private const val STREET_FIGHTER_POSTER =
            "https://image.tmdb.org/t/p/w500/dZ1rqmE4eIhPbUCr7sn2Pw2wwGW.jpg"
        private const val STREET_FIGHTER_BACKDROP =
            "https://image.tmdb.org/t/p/w1280/ckjqoqCGbPyf8HknxXu4hXS9N4M.jpg"
        private val STREET_FIGHTER_FALLBACK_RESULT = SearchResult(
            providerId = "anilist", id = STREET_FIGHTER_ID,
            title = "Street Fighter II: The Animated Movie", poster = STREET_FIGHTER_POSTER,
            year = 1994, kind = MediaKind.Anime,
        )

        private const val BLACK_CLOVER_S2_ID = "195604"
        private const val BLACK_CLOVER_S2_POSTER =
            "https://s4.anilist.co/file/anilistcdn/media/anime/cover/medium/bx195604-tSZcfKbVqSEG.jpg"
        private val BLACK_CLOVER_S2_RESULT = SearchResult(
            providerId = "anilist", id = BLACK_CLOVER_S2_ID,
            title = "Black Clover Season 2", poster = BLACK_CLOVER_S2_POSTER,
            year = 2026, kind = MediaKind.Anime,
        )

        private const val TOUGEN_ANKI_S2_ID = "204650"
        private const val TOUGEN_ANKI_S2_POSTER =
            "https://s4.anilist.co/file/anilistcdn/media/anime/cover/medium/bx204650-cAQOzQ84Lwk8.png"
        private val TOUGEN_ANKI_S2_RESULT = SearchResult(
            providerId = "anilist", id = TOUGEN_ANKI_S2_ID,
            title = "TOUGEN ANKI: Nikko Kegon Falls Arc", poster = TOUGEN_ANKI_S2_POSTER,
            year = 2026, kind = MediaKind.Anime,
        )
        // Black Clover Season 2 is a 13-episode season. Keep the known season
        // complete when AniList is temporarily unreachable; source selection
        // still decides independently whether each episode has Sub or Dub.
        private const val CURRENT_SEASON_FALLBACK_EPISODES = 13

        private const val MEDIA_FIELDS =
            "id idMal duration title{romaji english} episodes coverImage{large} seasonYear format"
        private const val BROWSE_Q =
            "query{ Page(perPage:24){ media(type:ANIME, sort:TRENDING_DESC, isAdult:false){ $MEDIA_FIELDS } } }"
        private const val SEARCH_Q =
            "query(\$s:String){ Page(perPage:24){ media(search:\$s, type:ANIME, sort:SEARCH_MATCH, isAdult:false){ $MEDIA_FIELDS } } }"
        private const val DETAILS_Q =
            "query(\$id:Int){ Media(id:\$id, type:ANIME){ $MEDIA_FIELDS bannerImage description(asHtml:false) nextAiringEpisode{episode} streamingEpisodes{title} } }"
        private const val ID_MAL_Q =
            "query(\$id:Int){ Media(id:\$id, type:ANIME){ idMal } }"
    }
}
