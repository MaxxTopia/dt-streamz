package com.dt.streamz.scraper.vidnest

import android.net.Uri
import android.util.Log
import androidx.media3.common.MimeTypes
import com.dt.streamz.data.StreamKind
import com.dt.streamz.data.StreamSource
import com.dt.streamz.data.SubtitleTrack
import com.dt.streamz.scraper.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Native movie/TV playback using the existing APKBox/VidNest contract.
 *
 * The provider page is never opened in a WebView. The resolver asks the
 * first-party route for a title-bound HLS source, sends it through the same
 * allow-listed relay as the web app, and admits it only after a playlist and
 * a real media segment are reachable. A provider outage therefore falls
 * through cleanly instead of turning an ad/verification page into playback.
 */
object VidNestNativeResolver {
    private const val TAG = "VidNestNative"
    private const val API_BASE = "https://view.maxxtopia.com/api/vidnest"
    private const val RELAY_ENDPOINT = "$API_BASE/stream"
    private const val PROVIDER_BUDGET_MS = 15_000L
    private const val PROVIDER_TIMEOUT_MS = 8_500L
    private const val MAX_PLAYLIST_DEPTH = 2
    private const val SEGMENT_RANGE = "bytes=0-2047"

    // Keep this order aligned with the web APKBox's healthy movie/TV route.
    // Each entry is still admitted only after the relay can serve media.
    private val PROVIDERS = listOf(
        "catflix",
        "filxer",
        "delta",
        "videasy",
        "moviebox",
        "prime",
        "zeta",
        "lamda",
        // FlixHQ is part of the documented movie/TV backend contract. Keep
        // it at the end until an Android-TV native canary proves its media
        // shape; Blue VOD is the existing lamda/Ophim route, not a separate
        // failure domain.
        "flixhq",
    )

    // Gogo/MegaVid is currently the fastest title-bound anime HLS edge;
    // Aniwave remains the independent fallback for the same audio contract.
    private val ANIME_PROVIDERS = listOf("gogoanime", "aniwave")

    /** The relay policy's exact hosts plus its intentionally narrow suffixes. */
    private val EXACT_MEDIA_HOSTS = setOf(
        "tiktoks.animanga.fun",
        "pwcloud.animanga.fun",
        "akcloud.animanga.fun",
        "authenticbrandbuilders.site",
        "scalableimpactgroup.site",
        "innovationdrivenstudio.site",
        "conversionfocusedstudio.site",
        "streamvaultsrc.click",
        "cdn6.streamraiwind.stream",
        "s1.streamflixserver.site",
        "s8-t25.97bf1.com",
        "embed.vidrift.net",
        "i-arch-400.rasta428jem.com",
        // The current Gogo/MegaVid response uses this relay host for the
        // primary episode source. Keep it behind the existing HTTPS/HLS
        // checks and native playlist/segment probes.
        "megavid.buzz",
        "megacloud.animanga.fun",
        "upcloud.animanga.fun",
    )

    // The resolver has a shorter client budget than ordinary catalog calls so
    // a dead upstream cannot hold the Android-TV details screen indefinitely.
    private val resolverClient: OkHttpClient by lazy {
        Http.client.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .callTimeout(9, TimeUnit.SECONDS)
            .build()
    }

    // The web resolver reports a shared provider incident explicitly. Keep
    // that signal for the retry window instead of asking every provider in
    // sequence on every title/episode request. This lets the direct embed
    // fallback take over promptly while the upstream incident recovers.
    @Volatile
    private var nativePausedUntilMs: Long = 0L

    /** A source plus a short, user-safe explanation when admission failed. */
    data class AnimeResolution(
        val source: StreamSource? = null,
        val fallbackSources: List<StreamSource> = emptyList(),
        val failureReason: String? = null,
    )

    /**
     * Native movie/TV resolution also carries an incident signal. Callers must
     * keep this separate from an ordinary title miss: an incident can trigger
     * a guarded browser fallback, while an unverified result must never be
     * treated as a native source.
     */
    data class MovieTvResolution(
        val source: StreamSource? = null,
        val failureReason: String? = null,
        val suppressUnverifiedFallback: Boolean = false,
    )

    suspend fun resolveMovie(tmdbId: String): StreamSource? =
        resolveMovieWithReason(tmdbId).source

    suspend fun resolveMovieWithReason(tmdbId: String): MovieTvResolution =
        resolveWithReason("movie", tmdbId, null, null)

    suspend fun resolveTv(tmdbId: String, season: String, episode: String): StreamSource? =
        resolveTvWithReason(tmdbId, season, episode).source

    suspend fun resolveTvWithReason(
        tmdbId: String,
        season: String,
        episode: String,
    ): MovieTvResolution = resolveWithReason("tv", tmdbId, season, episode)

    suspend fun resolveAnime(
        anilistId: String,
        episode: Int = 1,
        audio: String,
        forceRefresh: Boolean = false,
    ): StreamSource? = resolveAnimeWithReason(anilistId, episode, audio, forceRefresh).source

    suspend fun resolveAnimeWithReason(
        anilistId: String,
        episode: Int = 1,
        audio: String,
        forceRefresh: Boolean = false,
    ): AnimeResolution = withContext(Dispatchers.IO) {
        if (nativeResolutionPaused()) {
            return@withContext AnimeResolution(
                failureReason = "The shared playback route is temporarily paused while providers recover. Retry in a moment.",
            )
        }
        if (!anilistId.matches(Regex("\\d+")) || episode < 1) {
            return@withContext AnimeResolution(
                failureReason = "The anime or episode id is invalid, so no playback route can be opened.",
            )
        }
        val normalizedAudio = audio.trim().lowercase().takeIf { it == "dub" || it == "sub" }
            ?: return@withContext AnimeResolution(
                failureReason = "The requested audio mode is invalid. Choose English Dub or Japanese / Subtitles.",
            )
        val deadline = System.currentTimeMillis() + PROVIDER_BUDGET_MS
        val failures = mutableListOf<String>()
        for (provider in ANIME_PROVIDERS) {
            if (nativeResolutionPaused()) {
                failures += "the shared playback route is temporarily paused while providers recover"
                break
            }
            if (System.currentTimeMillis() >= deadline) {
                failures += "the provider lookup exceeded its 15 second budget"
                break
            }
            val result = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                resolveAnimeProvider(anilistId, episode, normalizedAudio, provider, forceRefresh)
            } ?: AnimeResolution(failureReason = "the provider timed out after 8 seconds")
            if (result.source != null) {
                Log.i(TAG, "admitted native anime/$anilistId/$episode via $provider")
                return@withContext result
            }
            result.failureReason?.let { failures += "$provider: $it" }
            Log.w(TAG, "native anime provider rejected id=$anilistId episode=$episode provider=$provider")
        }
        AnimeResolution(
            failureReason = failures.distinct().joinToString("; ").ifBlank {
                "approved anime providers returned no verified playable source for this episode"
            },
        )
    }

    suspend fun resolveAnimeDub(anilistId: String, episode: Int = 1): StreamSource? =
        resolveAnime(anilistId, episode, "dub")

    private fun resolveAnimeProvider(
        anilistId: String,
        episode: Int,
        audio: String,
        provider: String,
        forceRefresh: Boolean,
    ): AnimeResolution {
        val endpoint = Uri.parse("$API_BASE/anime/$anilistId/$episode/$audio")
            .buildUpon()
            .appendQueryParameter("server", provider)
            .apply {
                if (forceRefresh) appendQueryParameter("refresh", "1")
            }
            .build()
            .toString()
        val response = getJsonWithReason(endpoint)
        val payload = response.payload ?: return AnimeResolution(
            failureReason = response.reason ?: "provider returned no playback data",
        )
        val candidateList = candidates(payload)
        if (candidateList.isEmpty()) {
            return AnimeResolution(
                failureReason = "provider returned no candidate source for this episode (it may not be released in this audio mode)",
            )
        }
        var probeFailed = false
        val admittedSources = mutableListOf<StreamSource>()
        for (candidate in candidateList) {
            if (!isAllowedSource(candidate.url)) continue
            if (!isHls(candidate)) continue
            val relayUrl = relayUrl(candidate.url, candidate.headers)
            if (!probeHls(relayUrl)) {
                probeFailed = true
                continue
            }
            val isDub = audio == "dub"
            val intro = introChapter(payload)
            Log.i(
                TAG,
                "native route ${audio} len=${relayUrl.length} hash=${relayUrl.hashCode()} host=${Uri.parse(relayUrl).host}",
            )
            val baseLabel = if (isDub) {
                "MegaVid · English Dub"
            } else {
                "MegaVid · Japanese / Subtitles"
            }
            val edgeNumber = admittedSources.size + 1
            admittedSources += StreamSource(
                url = relayUrl,
                kind = StreamKind.Hls,
                quality = candidate.quality ?: "1080p",
                headers = emptyMap(),
                subtitles = subtitleTracks(payload, candidate.headers),
                captionsDefaultOn = !isDub,
                serverLabel = if (edgeNumber == 1) {
                    baseLabel
                } else {
                    "$baseLabel · Backup edge $edgeNumber"
                },
                preferredAudioLanguage = if (isDub) "en" else "ja",
                introStartMs = intro?.first,
                introEndMs = intro?.second,
            )
            // Keep the list bounded. The backend already performs a playlist
            // and segment probe, so these are safe same-language candidates
            // for instant recovery when a signed edge later returns 404/429.
            if (admittedSources.size >= 3) break
        }
        if (admittedSources.isNotEmpty()) {
            return AnimeResolution(
                source = admittedSources.first(),
                fallbackSources = admittedSources.drop(1),
            )
        }
        return AnimeResolution(
            failureReason = if (probeFailed) {
                "provider returned a source, but its HLS playlist or media segment failed the playback probe"
            } else {
                "provider returned no allowed HLS source for this episode"
            },
        )
    }

    private suspend fun resolveWithReason(
        kind: String,
        tmdbId: String,
        season: String?,
        episode: String?,
    ): MovieTvResolution = withContext(Dispatchers.IO) {
        if (nativeResolutionPaused()) {
            return@withContext MovieTvResolution(
                failureReason = nativePauseReason(),
                suppressUnverifiedFallback = true,
            )
        }
        if (!tmdbId.matches(Regex("\\d+"))) {
            return@withContext MovieTvResolution(
                failureReason = "The title's verified playback id is invalid.",
            )
        }
        val deadline = System.currentTimeMillis() + PROVIDER_BUDGET_MS
        val failures = mutableListOf<String>()
        for (provider in PROVIDERS) {
            if (nativeResolutionPaused()) {
                return@withContext MovieTvResolution(
                    failureReason = nativePauseReason(),
                    suppressUnverifiedFallback = true,
                )
            }
            if (System.currentTimeMillis() >= deadline) {
                failures += "the provider lookup exceeded its 15 second budget"
                break
            }
            val result = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                resolveProvider(kind, tmdbId, season, episode, provider)
            } ?: ProviderResolution(failureReason = "provider timed out after 8 seconds")
            if (result.source != null) {
                Log.i(TAG, "admitted native $kind/$tmdbId via $provider")
                return@withContext MovieTvResolution(source = result.source)
            }
            if (result.sharedIncident || nativeResolutionPaused()) {
                return@withContext MovieTvResolution(
                    failureReason = nativePauseReason() ?: result.failureReason,
                    suppressUnverifiedFallback = true,
                )
            }
            result.failureReason?.let { failures += "$provider: $it" }
            Log.w(TAG, "native provider rejected kind=$kind id=$tmdbId provider=$provider")
        }
        MovieTvResolution(
            failureReason = failures.distinct().joinToString("; ").ifBlank {
                "approved movie/TV providers returned no verified playable source"
            },
        )
    }

    private fun nativeResolutionPaused(): Boolean =
        System.currentTimeMillis() < nativePausedUntilMs

    @Volatile
    private var nativePauseMessage: String? = null

    private fun nativePauseReason(): String =
        nativePauseMessage
            ?: "The shared movie/TV playback route is temporarily unavailable while providers recover. Retry in a moment."

    private data class ProviderResolution(
        val source: StreamSource? = null,
        val failureReason: String? = null,
        val sharedIncident: Boolean = false,
    )

    private fun resolveProvider(
        kind: String,
        tmdbId: String,
        season: String?,
        episode: String?,
        provider: String,
    ): ProviderResolution {
        val path = if (kind == "movie") {
            "movie/$tmdbId"
        } else {
            val safeSeason = season?.takeIf { it.matches(Regex("\\d+")) }
                ?: return ProviderResolution(failureReason = "the season number is invalid")
            val safeEpisode = episode?.takeIf { it.matches(Regex("\\d+")) }
                ?: return ProviderResolution(failureReason = "the episode number is invalid")
            "tv/$tmdbId/$safeSeason/$safeEpisode"
        }
        val endpoint = "$API_BASE/$path?server=$provider"
        val response = getJsonWithReason(endpoint)
        val payload = response.payload ?: return ProviderResolution(
            failureReason = response.reason,
            sharedIncident = response.sharedIncident,
        )
        val candidates = candidates(payload)
        for (candidate in candidates) {
            if (!isAllowedLanguage(candidate.language)) continue
            if (!isAllowedSource(candidate.url)) continue
            if (!isHls(candidate)) continue
            val relayUrl = relayUrl(candidate.url, candidate.headers)
            if (!probeHls(relayUrl)) continue
            return ProviderResolution(
                source = StreamSource(
                    url = relayUrl,
                    kind = StreamKind.Hls,
                    quality = candidate.quality ?: "Native HLS",
                    // Provider headers belong in the relay query. Keeping them out
                    // of Media3 prevents an upstream Referer from leaking to a
                    // different host after the playlist is rewritten.
                    headers = emptyMap(),
                    captionsDefaultOn = true,
                    serverLabel = "VidNest Native · ${provider.capitalizeForLabel()}",
                ),
            )
        }
        return ProviderResolution(
            failureReason = "provider returned no verified HLS source",
        )
    }

    private data class Candidate(
        val url: String,
        val headers: Map<String, String>,
        val language: String,
        val quality: String?,
        val type: String,
    )

    private data class SubtitleCandidate(
        val url: String,
        val label: String,
    )

    private fun candidates(root: JsonObject): List<Candidate> {
        val rootHeaders = root["headers"].headersOrEmpty()
        val out = mutableListOf<Candidate>()
        val sources = root["sources"] as? JsonArray
        sources.orEmpty().forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            candidateFrom(obj, rootHeaders)?.let(out::add)
        }
        val streams = root["streams"] as? JsonArray
        streams.orEmpty().forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            candidateFrom(obj, rootHeaders)?.let(out::add)
        }
        when (val urls = root["url"]) {
            is JsonArray -> urls.forEach { element ->
                val obj = element as? JsonObject ?: return@forEach
                candidateFrom(obj, rootHeaders)?.let(out::add)
            }
            else -> {
                val rootUrl = urls.textOrNull()
                if (rootUrl != null) {
                    out += Candidate(
                        url = rootUrl,
                        headers = rootHeaders,
                        language = "",
                        quality = root["quality"].textOrNull(),
                        type = root["type"].textOrNull() ?: "hls",
                    )
                }
            }
        }
        val allUrls = root["all_urls"] as? JsonArray
        allUrls.orEmpty().forEach { element ->
            val url = element.textOrNull() ?: return@forEach
            out += Candidate(url, rootHeaders, "", null, "hls")
        }
        return out.distinctBy { it.url }
    }

    private fun candidateFrom(obj: JsonObject, rootHeaders: Map<String, String>): Candidate? {
        val url = obj["url"].textOrNull()
            ?: obj["file"].textOrNull()
            ?: obj["link"].textOrNull()
            ?: return null
        val headers = rootHeaders + obj["headers"].headersOrEmpty()
        val language = obj["language"].textOrNull()
            ?: obj["lang"].textOrNull()
            ?: ""
        return Candidate(
            url = url,
            headers = headers,
            language = language,
            quality = obj["quality"].textOrNull()
                ?: obj["label"].textOrNull()
                ?: obj["resolution"].textOrNull(),
            type = obj["type"].textOrNull() ?: "hls",
        )
    }

    private data class JsonResponse(
        val payload: JsonObject?,
        val reason: String? = null,
        val sharedIncident: Boolean = false,
    )

    private fun getJson(url: String): JsonObject? = getJsonWithReason(url).payload

    private fun getJsonWithReason(url: String): JsonResponse = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", Http.DESKTOP_UA)
            .build()
        resolverClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val reason = when (response.code) {
                    404 -> "provider returned 404: no verified source exists for this episode"
                    403, 429 -> "provider is rate-limited right now (HTTP ${response.code})"
                    else -> "provider returned HTTP ${response.code} while resolving this episode"
                }
                val incident = runCatching {
                    Http.json.parseToJsonElement(body) as? JsonObject
                }.getOrNull()
                val incidentCode = incident?.get("code").textOrNull()
                if (incidentCode in setOf(
                        "provider_playback_paused",
                        "provider_circuit_open",
                        "provider_rate_limited",
                    )
                ) {
                    val retrySeconds = incident?.get("retryAfterSeconds")
                        .textOrNull()
                        ?.toLongOrNull()
                        ?.coerceIn(5L, 120L)
                        ?: 20L
                    val pauseMessage = when (incidentCode) {
                        "provider_playback_paused" ->
                            "The approved movie/TV playback routes are temporarily paused while providers recover. Retry in a moment."
                        "provider_circuit_open" ->
                            "The shared movie/TV playback route is cooling down after provider rate limits. Retry in a moment."
                        else ->
                            "The movie/TV provider is temporarily rate-limited. Retry in a moment."
                    }
                    nativePauseMessage = pauseMessage
                    nativePausedUntilMs = maxOf(
                        nativePausedUntilMs,
                        System.currentTimeMillis() + retrySeconds * 1_000L,
                    )
                    Log.w(
                        TAG,
                        "native resolver paused by shared incident code=$incidentCode http=${response.code} for ${retrySeconds}s",
                    )
                    return@use JsonResponse(
                        payload = null,
                        reason = pauseMessage,
                        sharedIncident = true,
                    )
                }
                Log.w(TAG, "resolver HTTP ${response.code}")
                return@use JsonResponse(payload = null, reason = reason)
            }
            val payload = runCatching {
                Http.json.parseToJsonElement(body) as? JsonObject
            }.getOrNull()
            if (payload == null) {
                JsonResponse(payload = null, reason = "provider returned invalid playback data")
            } else {
                JsonResponse(payload = payload)
            }
        }
    }.onFailure { Log.w(TAG, "resolver request failed", it) }
        .getOrElse { error ->
            JsonResponse(
                payload = null,
                reason = "provider request failed: ${error.message?.takeIf { it.isNotBlank() } ?: "network error"}",
            )
        }

    private fun relayUrl(source: String, headers: Map<String, String>): String =
        Uri.parse(RELAY_ENDPOINT).buildUpon()
            .appendQueryParameter("source", source)
            .appendQueryParameter("headers", headers.toJson())
            .build()
            .toString()

    /**
     * The resolver API returns subtitle tracks beside the HLS source. Keep one
     * useful caption track on the native route, preferring English, and send
     * it through the first-party relay just like the video. MegaCloud serves
     * video through /proxy but subtitle bytes through /ts-proxy; leaving a
     * track on /proxy returns a nested URL string instead of WEBVTT.
     */
    private fun subtitleTracks(
        root: JsonObject,
        headers: Map<String, String>,
    ): List<SubtitleTrack> {
        val tracks = (root["tracks"] as? JsonArray)
            .orEmpty()
            .mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val kind = obj["kind"].textOrNull().orEmpty()
                if (kind.isNotBlank()
                    && !kind.contains("caption", ignoreCase = true)
                    && !kind.contains("subtitle", ignoreCase = true)
                ) {
                    return@mapNotNull null
                }
                val rawUrl = obj["file"].textOrNull()
                    ?: obj["url"].textOrNull()
                    ?: obj["src"].textOrNull()
                    ?: return@mapNotNull null
                val url = normalizeSubtitleSource(rawUrl)
                if (!isAllowedSubtitleSource(url)) return@mapNotNull null
                SubtitleCandidate(
                    url = url,
                    label = obj["label"].textOrNull()?.trim().orEmpty()
                        .ifBlank { "Subtitle" },
                )
            }
            .distinctBy { it.url to it.label }

        val selected = tracks.firstOrNull { it.label.equals("English", ignoreCase = true) }
            ?: tracks.firstOrNull { it.label.contains("English", ignoreCase = true) }
            ?: tracks.firstOrNull()
            ?: return emptyList()
        val english = selected.label.contains("English", ignoreCase = true)
        return listOf(
            SubtitleTrack(
                url = relayUrl(selected.url, headers),
                language = if (english) "en" else "und",
                label = selected.label,
                mimeOverride = MimeTypes.TEXT_VTT,
            ),
        )
    }

    /** Return the first verified opening/intro chapter, converted to millis. */
    private fun introChapter(root: JsonObject): Pair<Long, Long>? {
        val chapters = root["chapters"] as? JsonArray ?: return null
        return chapters.firstNotNullOfOrNull { element ->
            val obj = element as? JsonObject ?: return@firstNotNullOfOrNull null
            val title = obj["title"].textOrNull()?.trim().orEmpty()
            if (title.isBlank() || !Regex("intro|opening|recap", RegexOption.IGNORE_CASE).containsMatchIn(title)) {
                return@firstNotNullOfOrNull null
            }
            val start = obj["start"].secondsToMs() ?: return@firstNotNullOfOrNull null
            val end = obj["end"].secondsToMs() ?: return@firstNotNullOfOrNull null
            if (end <= start) return@firstNotNullOfOrNull null
            start to end
        }
    }

    private fun JsonElement?.secondsToMs(): Long? = textOrNull()
        ?.toDoubleOrNull()
        ?.takeIf { it.isFinite() && it >= 0.0 }
        ?.let { (it * 1_000.0).toLong() }

    private fun normalizeSubtitleSource(url: String): String = runCatching {
        val parsed = Uri.parse(url)
        if (parsed.host.equals("megacloud.animanga.fun", ignoreCase = true)
            && parsed.path.equals("/proxy", ignoreCase = true)
        ) {
            parsed.buildUpon().path("/ts-proxy").build().toString()
        } else {
            url
        }
    }.getOrDefault(url)

    private fun isAllowedSubtitleSource(url: String): Boolean {
        val source = runCatching { URI(url) }.getOrNull() ?: return false
        if (source.scheme != "https") return false
        val host = source.host?.lowercase() ?: return false
        val path = source.path?.lowercase().orEmpty()
        val hostAllowed = host in EXACT_MEDIA_HOSTS
            || host.endsWith(".site")
            || host.endsWith(".individualbranding.cyou")
            || host.endsWith(".tiktokcdn.com")
            || host.endsWith(".qixno442run.com")
            || host.endsWith(".rasta428jem.com")
            || host.endsWith(".dragonbyte.cc")
            || host.endsWith(".workers.dev")
        if (!hostAllowed) return false
        return host == "megacloud.animanga.fun"
            || host == "upcloud.animanga.fun"
            || path.startsWith("/sub/")
            || path.startsWith("/subtitles/")
            || path.endsWith(".vtt")
            || path.endsWith(".srt")
            || path.endsWith(".ass")
            || path.endsWith("/asset.txt")
    }

    private fun probeHls(relayUrl: String): Boolean {
        var playlistUrl = relayUrl
        repeat(MAX_PLAYLIST_DEPTH) {
            val playlist = fetchText(playlistUrl) ?: return false
            if (!playlist.trimStart().startsWith("#EXTM3U")) return false
            val next = firstPlaylistReference(playlist) ?: return false
            val nextUrl = resolveUrl(playlistUrl, next) ?: return false
            if (playlist.contains("#EXT-X-STREAM-INF")) {
                playlistUrl = nextUrl
            } else {
                return probeSegment(nextUrl)
            }
        }
        return false
    }

    private fun fetchText(url: String): String? = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.apple.mpegurl,application/x-mpegURL,*/*")
            .header("User-Agent", Http.DESKTOP_UA)
            .build()
        resolverClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val bytes = response.body?.bytes() ?: return@use null
            String(bytes, StandardCharsets.UTF_8)
        }
    }.getOrNull()

    private fun probeSegment(url: String): Boolean = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "*/*")
            .header("Range", SEGMENT_RANGE)
            .header("User-Agent", Http.DESKTOP_UA)
            .build()
        resolverClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use false
            val bytes = response.body?.bytes() ?: byteArrayOf()
            if (bytes.size < 8) return@use false
            val ts = (bytes[0].toInt() and 0xff) == 0x47 && bytes.size >= 188
            val marker = String(bytes.copyOfRange(4, 8), StandardCharsets.US_ASCII)
            ts || marker == "ftyp" || marker == "styp" || marker == "moof" || marker == "sidx"
        }
    }.getOrDefault(false)

    private fun firstPlaylistReference(playlist: String): String? {
        val lineReference = playlist.lineSequence()
            .map(String::trim)
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
        if (lineReference != null) return lineReference
        return Regex("URI=\"([^\"]+)\"")
            .find(playlist)
            ?.groupValues
            ?.getOrNull(1)
    }

    private fun resolveUrl(base: String, reference: String): String? =
        runCatching { URI(base).resolve(reference).toString() }.getOrNull()

    private fun isHls(candidate: Candidate): Boolean {
        val lowerUrl = candidate.url.lowercase()
        return candidate.type.equals("hls", ignoreCase = true)
            || lowerUrl.contains(".m3u8")
            || lowerUrl.contains("/hls/")
    }

    private fun isAllowedSource(url: String): Boolean {
        val source = runCatching { URI(url) }.getOrNull() ?: return false
        if (source.scheme != "https") return false
        val host = source.host?.lowercase() ?: return false
        val path = source.path?.lowercase().orEmpty()
        val hostAllowed = host in EXACT_MEDIA_HOSTS
            || host.endsWith(".site")
            || host.endsWith(".individualbranding.cyou")
            || host.endsWith(".tiktokcdn.com")
            || host.endsWith(".qixno442run.com")
            || host.endsWith(".rasta428jem.com")
            || host.endsWith(".dragonbyte.cc")
            || host.endsWith(".workers.dev")
        if (!hostAllowed) return false
        val normalizedUrl = url.lowercase()
        return normalizedUrl.contains(".m3u8")
            || path.contains("/hls/")
            || host == "megacloud.animanga.fun"
            || host == "upcloud.animanga.fun"
    }

    private fun isAllowedLanguage(language: String): Boolean {
        val normalized = language.trim().lowercase()
        return normalized.isBlank()
            || normalized == "english"
            || normalized == "original"
            || normalized == "main"
            || normalized.contains("english")
            || normalized.contains("original")
    }

    private fun JsonElement?.textOrNull(): String? = runCatching {
        this?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
    }.getOrNull()

    private fun JsonElement?.headersOrEmpty(): Map<String, String> {
        val obj = this as? JsonObject ?: return emptyMap()
        return obj.mapNotNull { (key, value) ->
            value.textOrNull()?.let { key to it }
        }.toMap()
    }

    private fun Map<String, String>.toJson(): String = buildJsonObject {
        forEach { (key, value) -> put(key, JsonPrimitive(value)) }
    }.toString()

    private fun String.capitalizeForLabel(): String =
        replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
}
