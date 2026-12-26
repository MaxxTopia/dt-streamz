package com.dt.streamz.scraper.vidsrc

import android.util.Log
import com.dt.streamz.data.CatalogVisibility
import com.dt.streamz.data.Episode
import com.dt.streamz.data.KnownTitleAvailability
import com.dt.streamz.data.MediaKind
import com.dt.streamz.data.SearchResult
import com.dt.streamz.data.StreamKind
import com.dt.streamz.data.StreamSource
import com.dt.streamz.data.TitleDetails
import com.dt.streamz.scraper.Http
import com.dt.streamz.scraper.Provider
import com.dt.streamz.scraper.vidnest.VidNestNativeResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request

/**
 * Movie/TV provider backed by two public, unauthenticated endpoints:
 *
 *   1. IMDB's realtime suggestion API for search + metadata
 *      (v3.sg.media-imdb.com/suggestion/x/<query>.json)
 *   2. vidsrc.to as the universal embed aggregator for playback
 *      (+ 2embed.cc as a secondary embed for multi-source)
 *
 * fmovies — the plan's original Phase 4 target — is parked / dead; vidsrc
 * is a better fit because one provider covers all movies AND TV shows
 * without needing a per-site scraper. Episode lists for TV are
 * synthesized (50 episodes, season 1) because IMDB's suggestion API
 * doesn't give episode counts; we accept that the user may occasionally
 * pick an episode that doesn't exist on the embed — the WebView shows
 * an error rather than crashing the app.
 */
class VidSrcProvider(
    private val json: Json = Http.json,
) : Provider {

    override val id = "vidsrc"
    override val displayName = "VidSrc (movies + TV)"
    override val supportsMovies = true
    override val supportsAnime = false

    private val cache = mutableMapOf<String, CachedResult>()

    /** IMDB id -> resolved (mediaType, tmdbId), or null for a cached miss. */
    private val tmdbCache = mutableMapOf<String, Pair<String, String>?>(
        "tt27419420" to ("movie" to "1153576"),
        "tt0114563" to ("movie" to "12613"),
    )

    override suspend fun browse(): List<SearchResult> = withContext(Dispatchers.IO) {
        // Curated list of IMDB IDs for the Movies tab home row. No network —
        // IMDB poster URLs are built from the ID so the tab can paint
        // instantly. search()/details() will cache-populate when the user
        // opens one, so nothing breaks if these IDs later change kind.
        CURATED.map { entry ->
            val result = SearchResult(
                providerId = id,
                id = entry.imdbId,
                title = entry.title,
                poster = entry.poster,
                year = entry.year,
                kind = entry.kind,
            )
            cache[entry.imdbId] = CachedResult(result)
            result
        }
    }

    /** Genre tags for the Genres tab — keyed by IMDB id. */
    fun genresFor(imdbId: String): List<String> =
        CURATED.firstOrNull { it.imdbId == imdbId }?.genres.orEmpty()

    override suspend fun search(query: String): List<SearchResult> = withContext(Dispatchers.IO) {
        val q = query.trim().replace(Regex("[^A-Za-z0-9 ]"), "").replace(' ', '_')
        if (q.isBlank()) return@withContext emptyList()
        val url = "$IMDB_SUGGEST/${q.first().lowercaseChar()}/${q}.json?includeVideos=0"
        val body = fetch(url) ?: return@withContext emptyList()
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return@withContext emptyList()
        val items = root["d"] as? JsonArray ?: return@withContext emptyList()

        val results = mutableListOf<SearchResult>()
        for (el in items) {
            val obj = el as? JsonObject ?: continue
            val imdbId = obj["id"]?.jsonPrimitive?.contentOrNull ?: continue
            val qType = obj["q"]?.jsonPrimitive?.contentOrNull
            val kind = when (qType) {
                "feature", "video", "TV movie" -> MediaKind.Movie
                "TV series", "TV mini-series", "TV short", "TV episode" -> MediaKind.Series
                else -> continue
            }
            val title = obj["l"]?.jsonPrimitive?.contentOrNull ?: continue
            // IMDb's movie/video/TV movie buckets also contain short
            // promo/clip records and entries that do not resolve to a
            // canonical TMDb movie. Keep ordinary records out of search so
            // the user is not sent to an unplayable one-minute preview or the
            // wrong media-type route. Deliberate private-session titles may
            // remain searchable when IMDb is the only identity available; the
            // actual stream admission still happens in streams() before
            // playback.
            if (kind == MediaKind.Movie) {
                val tmdb = findTmdb(imdbId)
                if (tmdb == null) {
                    // Some older/private catalog records have a valid IMDb
                    // identity but no TMDb row. Keep them searchable only when
                    // the title has already passed the deliberate-search
                    // visibility policy; streams() can still try the guarded
                    // IMDb embed fallback using the cached result.
                    if (!CatalogVisibility.isSearchOnlyTitle(title)) continue
                } else {
                    if (tmdb.first != "movie") continue
                    val metadata = fetchTmdbMetadata(tmdb.first, tmdb.second) ?: continue
                    if (!isAdmissibleMovieRuntime(metadata.runtimeSeconds)) continue
                }
            }
            val year = (obj["y"] as? kotlinx.serialization.json.JsonPrimitive)
                ?.contentOrNull?.toIntOrNull()
            val poster = (obj["i"] as? JsonObject)?.get("imageUrl")?.jsonPrimitive?.contentOrNull
            val result = SearchResult(
                providerId = id,
                id = imdbId,
                title = title,
                poster = poster,
                year = year,
                kind = kind,
                availabilityNote = KnownTitleAvailability.noteFor(title),
            )
            cache[imdbId] = CachedResult(result)
            results += result
        }
        results
    }

    /**
     * Type-ahead title suggestions for the unified Search bar — powered by
     * IMDB's suggestion API (same source as [search]), so the dropdown shows
     * real movie/show/anime titles as you type, the way YouTube's search bar
     * does. Movies + series only (drops people/companies). Best-effort: any
     * failure yields an empty list.
     */
    override suspend fun suggest(query: String): List<String> = withContext(Dispatchers.IO) {
        val q = query.trim().replace(Regex("[^A-Za-z0-9 ]"), "").replace(' ', '_')
        if (q.length < 2) return@withContext emptyList()
        val url = "$IMDB_SUGGEST/${q.first().lowercaseChar()}/${q}.json?includeVideos=0"
        val body = fetch(url) ?: return@withContext emptyList()
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return@withContext emptyList()
        val items = root["d"] as? JsonArray ?: return@withContext emptyList()
        items.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val qType = obj["q"]?.jsonPrimitive?.contentOrNull
            if (qType !in TITLE_TYPES) return@mapNotNull null
            obj["l"]?.jsonPrimitive?.contentOrNull
        }.distinct().take(8)
    }

    override suspend fun details(titleId: String): TitleDetails = withContext(Dispatchers.IO) {
        val cached = cache[titleId]?.result
        val tmdb = findTmdb(titleId)
        val resolvedKind = mediaKindFor(tmdb?.first)
        if (cached != null && resolvedKind != null && cached.kind != resolvedKind) {
            error("Catalog identity mismatch for $titleId: cached=${cached.kind} resolved=$resolvedKind")
        }
        // Search results live only in memory. Continue Watching survives an
        // app restart, so a cold process must re-derive the media type from
        // the canonical IMDb -> TMDb identity before it can build episodes or
        // a playback URL. Never guess Movie here: a TV id is also a valid
        // numeric TMDb id, and the wrong path can resolve to unrelated adult
        // material on an embed host.
        val kind = cached?.kind ?: resolvedKind
            ?: error("Unable to verify media type for $titleId")
        val metadata = tmdb?.let { fetchTmdbMetadata(it.first, it.second) }
        val title = cached?.title ?: metadata?.title ?: titleId
        val poster = cached?.poster ?: metadata?.poster
        val year = cached?.year ?: metadata?.year

        val episodes = when (kind) {
            MediaKind.Movie -> listOf(
                Episode(
                    id = "movie",
                    number = 1,
                    title = "Watch",
                    runtimeSeconds = metadata?.runtimeSeconds,
                ),
            )
            MediaKind.Series, MediaKind.Anime -> fetchTvEpisodes(title, titleId)
                ?: (1..SYNTHETIC_EPISODE_COUNT).map { n ->
                    Episode(id = "s1e$n", number = n, title = null)
                }
        }

        val syntheticFallback = kind != MediaKind.Movie &&
            episodes.size == SYNTHETIC_EPISODE_COUNT &&
            episodes.first().id == "s1e1" &&
            episodes.first().title == null

        val qualityNote = if (kind == MediaKind.Movie) camWarningFor(titleId, year) else null
        val availabilityNote = KnownTitleAvailability.noteFor(title)

        val result = TitleDetails(
            providerId = id,
            id = titleId,
            title = title,
            poster = poster,
            backdrop = poster,
            synopsis = when {
                kind == MediaKind.Movie -> null
                syntheticFallback ->
                    "TVMaze had no episode data — picking any episode and VidSrc/2embed will try to resolve it."
                else -> null
            },
            year = year,
            kind = kind,
            episodes = episodes,
            qualityNote = qualityNote,
            availabilityNote = availabilityNote,
        )
        // Hydrate the in-memory cache for the next resume/episode action, but
        // only after the canonical type check above has passed.
        cache[titleId] = CachedResult(
            SearchResult(
                providerId = id,
                id = titleId,
                title = title,
                poster = poster,
                year = year,
                kind = kind,
                availabilityNote = availabilityNote,
            ),
        )
        result
    }

    /**
     * Best-effort CAM/TS warning. Ideally we'd fetch IMDB's title page
     * and parse JSON-LD `datePublished` for 15-day precision, but IMDB
     * fronts AWS WAF that blocks OkHttp requests. Fall back to a coarse
     * year-based heuristic: movies released in the current calendar year
     * are likely to have CAM rips only until HD/digital releases later.
     * Wire TMDb later for real 15-day precision.
     */
    private fun camWarningFor(imdbId: String, year: Int?): String? {
        if (year == null) return null
        val currentYear = java.time.LocalDate.now().year
        if (year < currentYear) return null
        return "⚠ recent release (${year}) — embed may be CAM/TS quality"
    }

    /**
     * Look up real seasons + episode counts from TVMaze by title name,
     * filtered to the show whose externals.imdb matches our IMDB titleId.
     * Returns null on any miss so the caller falls back to the synthetic
     * 50-episode grid (same behavior as before this method existed).
     */
    private suspend fun fetchTvEpisodes(title: String, imdbId: String): List<Episode>? {
        val searchUrl = "$TVMAZE/search/shows?q=${title.urlEncoded()}"
        val searchBody = fetch(searchUrl) ?: return null
        val hits = runCatching { json.parseToJsonElement(searchBody) as JsonArray }.getOrNull()
            ?: return null

        val showId = hits
            .asSequence()
            .mapNotNull { it as? JsonObject }
            .mapNotNull { it["show"] as? JsonObject }
            .firstOrNull { show ->
                val ext = show["externals"] as? JsonObject ?: return@firstOrNull false
                ext["imdb"]?.jsonPrimitive?.contentOrNull == imdbId
            }
            ?.get("id")
            ?.jsonPrimitive
            ?.contentOrNull
            ?: return null

        val epsBody = fetch("$TVMAZE/shows/$showId/episodes") ?: return null
        val epArr = runCatching { json.parseToJsonElement(epsBody) as JsonArray }.getOrNull()
            ?: return null

        return epArr
            .mapNotNull { it as? JsonObject }
            .mapNotNull { ep ->
                val season = ep["season"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                    ?: return@mapNotNull null
                val number = ep["number"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                    ?: return@mapNotNull null
                val epTitle = ep["name"]?.jsonPrimitive?.contentOrNull
                val runtime = ep["runtime"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                Episode(
                    id = "s${season}e$number",
                    number = absoluteEpisodeNumber(season, number, epArr),
                    title = epTitle,
                    runtimeSeconds = runtime?.times(60),
                    season = season,
                    episodeNumber = number,
                )
            }
            .sortedBy { it.number }
            .takeIf { it.isNotEmpty() }
    }

    /**
     * Episode.number on our side is a flat 1..N index — VidSrc's `streams()`
     * reconstructs season/ep from the `s<S>e<N>` id string, so the number
     * field just needs to sort stably. Use sequential position in the
     * season-ordered list.
     */
    private fun absoluteEpisodeNumber(
        season: Int,
        number: Int,
        all: JsonArray,
    ): Int {
        var idx = 0
        for (el in all) {
            val ep = el as? JsonObject ?: continue
            val s = ep["season"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: continue
            val n = ep["number"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: continue
            idx++
            if (s == season && n == number) return idx
        }
        return number
    }

    private fun String.urlEncoded(): String =
        java.net.URLEncoder.encode(this, "UTF-8").replace("+", "%20")

    override suspend fun streams(titleId: String, episode: Episode): List<StreamSource> = withContext(Dispatchers.IO) {
        val cachedKind = cache[titleId]?.result?.kind
        val tmdb = findTmdb(titleId)
        val resolvedKind = mediaKindFor(tmdb?.first)
        if (cachedKind != null && resolvedKind != null && cachedKind != resolvedKind) {
            Log.e(TAG, "refusing identity mismatch imdb=$titleId cached=$cachedKind resolved=$resolvedKind")
            return@withContext emptyList()
        }
        // This used to default to Movie when the process had restarted and
        // the search cache was empty. That is the exact TV->movie confusion
        // that made Continue Watching for Rick and Morty build /movie/60625.
        // Unknown identity is now a hard stop: no guessed playback URL.
        val kind = cachedKind ?: resolvedKind ?: run {
            Log.e(TAG, "refusing unverified title identity imdb=$titleId")
            return@withContext emptyList()
        }
        val isTv = kind != MediaKind.Movie
        val imdb = titleId
        val (season, number) = if (isTv) {
            val ep = episode.id.takeIf { it.matches(Regex("s\\d+e\\d+")) } ?: "s1e${episode.number}"
            val rawSeason = ep.substringAfter('s').substringBefore('e').toIntOrNull() ?: 1
            // Guard: a release-year that leaked into the season slot (e.g. 2007)
            // would 404 the embed (tv/<id>/2007/1). Fall back to S1.
            val s = if (rawSeason in 1..99) rawSeason else 1
            s to (ep.substringAfter('e').toIntOrNull() ?: episode.number)
        } else 1 to 1

        // The native APKBox/VidNest resolver is the first movie/TV route. The
        // remaining modern embeds want a TMDb id, not IMDB, while vidsrc.to is
        // dead post-injunction. Resolve IMDB -> TMDb once and keep the
        // IMDB-accepting mirror as a guarded final fallback when lookup or the
        // native route misses.
        //
        // 2026-08-19: the uploaded box log caught vidfast.pro redirecting to
        // vidfast.vc, then failing with ERR_SSL_PROTOCOL_ERROR. A source that
        // is live on a desktop but fails transport on the target box must not
        // remain in the automatic chain; keep the known current VidLink route
        // and the guarded IMDB fallback instead of burning the user's first
        // retry on a dead redirect.
        Log.i(TAG, "streams imdb=$imdb tv=$isTv s=$season e=$number tmdb=$tmdb")

        if (tmdb != null && ((tmdb.first == "tv") != isTv)) {
            Log.e(TAG, "refusing URL type mismatch imdb=$imdb kind=$kind tmdbType=${tmdb.first}")
            return@withContext emptyList()
        }

        val expectedDurationMs = episode.runtimeSeconds?.times(1000L)

        fun src(label: String, url: String) = StreamSource(
            url = url, kind = StreamKind.DirectEmbed, serverLabel = label,
            headers = mapOf("Referer" to "https://${runCatching { java.net.URI(url).host }.getOrNull().orEmpty()}/"),
            expectedDurationMs = expectedDurationMs,
        )

        val out = mutableListOf<StreamSource>()
        val isAnime = kind == MediaKind.Anime || imdb.lowercase().contains("anime") || imdb.lowercase().contains("naruto")
        var nativeIncident = false

        if (tmdb != null) {
            val tid = tmdb.second
            if (!isAnime) {
                val nativeResolution = if (isTv) {
                    VidNestNativeResolver.resolveTvWithReason(tid, season.toString(), number.toString())
                } else {
                    VidNestNativeResolver.resolveMovieWithReason(tid)
                }
                nativeResolution.source?.let {
                    out += it.copy(expectedDurationMs = expectedDurationMs)
                }
                if (nativeResolution.suppressUnverifiedFallback) {
                    nativeIncident = true
                    val reason = nativeResolution.failureReason
                        ?: "The shared movie/TV playback route is temporarily unavailable. Retry in a moment."
                    // Keep the incident reason in diagnostics, but do not
                    // strand the user on a dead-end error screen. The two
                    // browser routes below still pass through WebPlayer's
                    // HTTPS/host/redirect/media-probe policy and can recover
                    // while the native provider circuit is cooling down.
                    Log.w(TAG, "native movie/TV route paused; trying guarded browser fallbacks imdb=$imdb: $reason")
                }
            }
            if (isAnime) {
                out += src(browserLabel("vidlink", nativeIncident), "https://vidlink.pro/tv/$tid/$season/$number")
            } else if (isTv) {
                out += src(browserLabel("vidlink", nativeIncident), "https://vidlink.pro/tv/$tid/$season/$number")
            } else {
                out += src(browserLabel("vidlink", nativeIncident), "https://vidlink.pro/movie/$tid")
            }
        }
        // IMDB-accepting live mirrors
        if (isTv) {
            out += src(browserLabel("vidsrc.mov", nativeIncident), "https://vidsrc.mov/embed/tv/$imdb/$season/$number")
        } else {
            out += src(browserLabel("vidsrc.mov", nativeIncident), "https://vidsrc.mov/embed/movie/$imdb")
        }
        out
    }

    private fun browserLabel(base: String, nativeIncident: Boolean): String =
        if (nativeIncident) "$base · guarded fallback" else base

    private fun mediaKindFor(mediaType: String?): MediaKind? = when (mediaType) {
        "movie" -> MediaKind.Movie
        "tv" -> MediaKind.Series
        else -> null
    }

    private data class TmdbMetadata(
        val title: String?,
        val poster: String?,
        val year: Int?,
        val runtimeSeconds: Int?,
    )

    /** Best-effort display metadata for a cold-start Continue Watching entry. */
    private suspend fun fetchTmdbMetadata(mediaType: String, tmdbId: String): TmdbMetadata? {
        val body = fetch("$TMDB_FIND/$mediaType/$tmdbId?language=en-US") ?: return null
        val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val isMovie = mediaType == "movie"
        val title = obj[if (isMovie) "title" else "name"]?.jsonPrimitive?.contentOrNull
        val posterPath = obj["poster_path"]?.jsonPrimitive?.contentOrNull
        val date = obj[if (isMovie) "release_date" else "first_air_date"]
            ?.jsonPrimitive?.contentOrNull
        val runtimeSeconds = if (isMovie) {
            obj["runtime"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()?.times(60)
        } else {
            null
        }
        return TmdbMetadata(
            title = title,
            poster = posterPath?.let { "https://image.tmdb.org/t/p/w500$it" },
            year = date?.take(4)?.toIntOrNull(),
            runtimeSeconds = runtimeSeconds,
        )
    }

    /**
     * IMDB id -> (mediaType, tmdbId) via the TMDb "find" endpoint (through our
     * Worker proxy so no key ships). Cached per id (including misses). Null if
     * the lookup fails or returns neither a movie nor a tv match.
     */
    private suspend fun findTmdb(imdbId: String): Pair<String, String>? {
        if (!imdbId.startsWith("tt")) return null
        if (tmdbCache.containsKey(imdbId)) return tmdbCache[imdbId]
        val body = fetch("$TMDB_FIND/find/$imdbId?external_source=imdb_id&language=en-US")
        val result = body?.let {
            val obj = runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull()
            val movie = (obj?.get("movie_results") as? JsonArray)?.firstOrNull() as? JsonObject
            val tv = (obj?.get("tv_results") as? JsonArray)?.firstOrNull() as? JsonObject
            when {
                movie != null && !isAdult(movie) -> movie["id"]?.jsonPrimitive?.contentOrNull?.let { id -> "movie" to id }
                tv != null && !isAdult(tv) -> tv["id"]?.jsonPrimitive?.contentOrNull?.let { id -> "tv" to id }
                else -> null
            }
        }
        tmdbCache[imdbId] = result
        return result
    }

    /** TMDb marks adult catalog records explicitly; never turn one into a playable source. */
    private fun isAdult(obj: JsonObject): Boolean =
        obj["adult"]?.jsonPrimitive?.contentOrNull?.equals("true", ignoreCase = true) == true

    private fun fetch(url: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", Http.DESKTOP_UA)
            .header("Accept", "application/json, text/plain, */*")
            .build()
        Http.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                Log.w(TAG, "GET ${urlHost(url)} -> HTTP ${resp.code}")
                return@use null
            }
            resp.body?.string()
        }
    }.onFailure { Log.w(TAG, "GET ${urlHost(url)} failed", it) }.getOrNull()

    private fun urlHost(url: String): String =
        runCatching { java.net.URI(url).host }.getOrNull()?.lowercase() ?: "unknown"

    private fun isAdmissibleMovieRuntime(runtimeSeconds: Int?): Boolean =
        runtimeSeconds != null && runtimeSeconds >= MIN_PLAYABLE_MOVIE_SECONDS

    private data class CachedResult(val result: SearchResult)

    companion object {
        private const val TAG = "VidSrcProvider"
        private const val IMDB_SUGGEST = "https://v3.sg.media-imdb.com/suggestion/x"
        private const val TVMAZE = "https://api.tvmaze.com"
        // TMDb reached through our Worker proxy (holds the key server-side).
        private const val TMDB_FIND = "https://dt-streamz-tmdb.maxxtopia.workers.dev/3"
        private const val SYNTHETIC_EPISODE_COUNT = 50
        private const val MIN_PLAYABLE_MOVIE_SECONDS = 5 * 60
        // IMDB suggestion `q` values that are watchable titles (vs people /
        // companies) — used to filter type-ahead suggestions.
        private val TITLE_TYPES = setOf(
            "feature", "video", "TV series", "TV mini-series", "TV short", "TV movie",
        )

        // Hand-curated for the Movies tab home row. Kind + poster URL are
        // static so browse() stays network-free; IMDB's CDN serves these
        // straight from the m.media-amazon.com slug. Swap entries here when
        // popular picks change.
        private val CURATED: List<CuratedEntry> = listOf(
            CuratedEntry("tt27419420", "Street Fighter", 2026, MediaKind.Movie,
                "https://image.tmdb.org/t/p/w500/dJPT2Uf12X6aFg8i5N67NTpIZ9t.jpg",
                listOf("Action", "Fantasy", "Adventure")),
            CuratedEntry("tt0114563", "Street Fighter II: The Animated Movie", 1994, MediaKind.Movie,
                "https://image.tmdb.org/t/p/w500/dZ1rqmE4eIhPbUCr7sn2Pw2wwGW.jpg",
                listOf("Action", "Animation", "Anime", "English Dub")),
            CuratedEntry("tt15398776", "Oppenheimer", 2023, MediaKind.Movie,
                "https://m.media-amazon.com/images/M/MV5BMDBmYTZjNjUtN2M1MS00MTQ2LTk2ODgtNzc2M2QyZGE5NTVjXkEyXkFqcGc@._V1_.jpg",
                listOf("Drama", "Thriller")),
            CuratedEntry("tt6710474", "Everything Everywhere All at Once", 2022, MediaKind.Movie,
                "https://m.media-amazon.com/images/M/MV5BYTdiOTIyZTQtNmQ1OS00NjZlLWIyMTgtYzk5Y2M3ZDVmMDk1XkEyXkFqcGc@._V1_.jpg",
                listOf("Action", "Comedy", "Sci-Fi")),
            CuratedEntry("tt1517268", "Barbie", 2023, MediaKind.Movie,
                "https://m.media-amazon.com/images/M/MV5BNjU3N2QxNzYtMjk1NC00MTc4LTk1NTQtMmUxNTljM2I0NDA5XkEyXkFqcGc@._V1_.jpg",
                listOf("Comedy", "Drama")),
            CuratedEntry("tt9114286", "Black Panther: Wakanda Forever", 2022, MediaKind.Movie,
                "https://m.media-amazon.com/images/M/MV5BNTM4NjIxNmEtYWE5NS00NDczLTkyNWQtYThhNmQyZGQzMjM0XkEyXkFqcGc@._V1_.jpg",
                listOf("Action", "Sci-Fi")),
            CuratedEntry("tt10366206", "John Wick: Chapter 4", 2023, MediaKind.Movie,
                "https://m.media-amazon.com/images/M/MV5BMDExZGMyOTMtMDgyYi00NGIwLWJhMTEtOTdkZGFjNmZiMTEwXkEyXkFqcGc@._V1_.jpg",
                listOf("Action", "Thriller")),
            CuratedEntry("tt15239678", "Dune: Part Two", 2024, MediaKind.Movie,
                "https://m.media-amazon.com/images/M/MV5BNjkyMjAyY2QtMzY0Ny00ZWUzLWI3YmQtNmIyMmU2OTc3NjYyXkEyXkFqcGc@._V1_.jpg",
                listOf("Action", "Sci-Fi")),
            CuratedEntry("tt9362722", "Spider-Man: Across the Spider-Verse", 2023, MediaKind.Movie,
                "https://m.media-amazon.com/images/M/MV5BMzI0NmVkMjEtYmY4MS00ZDMxLTlkZmEtMzU4MDQxYTMzMjU2XkEyXkFqcGc@._V1_.jpg",
                listOf("Action", "Sci-Fi")),
            CuratedEntry("tt1160419", "Dune", 2021, MediaKind.Movie,
                "https://m.media-amazon.com/images/M/MV5BN2FjNmEyNWMtYzM0ZS00NjIyLTg5YzYtYThlMGVjNzE1OGViXkEyXkFqcGc@._V1_.jpg",
                listOf("Action", "Sci-Fi")),
            CuratedEntry("tt0468569", "The Dark Knight", 2008, MediaKind.Movie,
                "https://m.media-amazon.com/images/M/MV5BMTMxNTMwODM0NF5BMl5BanBnXkFtZTcwODAyMTk2Mw@@._V1_.jpg",
                listOf("Action", "Thriller", "Drama")),
            CuratedEntry("tt0111161", "The Shawshank Redemption", 1994, MediaKind.Movie,
                "https://m.media-amazon.com/images/M/MV5BMDAyY2FhYjctNDc5OS00MDNlLThiMGUtY2UxYWVkNGY2ZjljXkEyXkFqcGc@._V1_.jpg",
                listOf("Drama")),
            CuratedEntry("tt0109830", "Forrest Gump", 1994, MediaKind.Movie,
                "https://m.media-amazon.com/images/M/MV5BNDYwNzVjMTItZmU5YS00YjQ5LTljYjgtMjY2NDVmYWMyNWFmXkEyXkFqcGc@._V1_.jpg",
                listOf("Drama", "Comedy")),
            CuratedEntry("tt0816692", "Interstellar", 2014, MediaKind.Movie,
                "https://m.media-amazon.com/images/M/MV5BYzdjMDAxZGItMjI2My00ODA1LTlkNzItOWFjMDU5ZDJlYWY3XkEyXkFqcGc@._V1_.jpg",
                listOf("Sci-Fi", "Drama")),
            CuratedEntry("tt0903747", "Breaking Bad", 2008, MediaKind.Series,
                "https://m.media-amazon.com/images/M/MV5BMzU5ZGYzNmQtMTdhYy00OGRiLTg0NmQtYjVjNzliZTg1ZGE4XkEyXkFqcGc@._V1_.jpg",
                listOf("Drama", "Thriller")),
            CuratedEntry("tt6439752", "Snowfall", 2017, MediaKind.Series,
                "https://m.media-amazon.com/images/M/MV5BNmM2YTgzOWUtNjZmNy00NjA3LThkZjMtMWMxMmUyMTVkNjFkXkEyXkFqcGc@._V1_.jpg",
                listOf("Drama", "Thriller")),
            CuratedEntry("tt36210894", "The Drop: A Snowfall Saga", 2026, MediaKind.Series,
                "https://image.tmdb.org/t/p/w500/naCJhAWRtxBWBfMYdFpM5sPwczI.jpg",
                listOf("Drama", "Crime", "Music")),
            CuratedEntry("tt4574334", "Stranger Things", 2016, MediaKind.Series,
                "https://m.media-amazon.com/images/M/MV5BMjg2NmM0MTEtYWY2Yy00NmFlLTllNTMtMjVkZjEwMGVlNzdjXkEyXkFqcGc@._V1_.jpg",
                listOf("Sci-Fi", "Horror", "Drama")),
            CuratedEntry("tt0944947", "Game of Thrones", 2011, MediaKind.Series,
                "https://m.media-amazon.com/images/M/MV5BMTNhMDJmNmYtNDQ5OS00ODdlLWE0ZDAtZTgyYTIwNDY3OTU3XkEyXkFqcGc@._V1_.jpg",
                listOf("Drama", "Action", "Sci-Fi")),
            CuratedEntry("tt5180504", "The Witcher", 2019, MediaKind.Series,
                "https://m.media-amazon.com/images/M/MV5BN2FiOWU4YzYtMzZiOS00MzcyLTlkOGEtOTgwZmEwMzAxMzA3XkEyXkFqcGc@._V1_.jpg",
                listOf("Action", "Sci-Fi")),
            CuratedEntry("tt7366338", "Chernobyl", 2019, MediaKind.Series,
                "https://m.media-amazon.com/images/M/MV5BZGQ2YmMxZmEtYjI5OS00NzlkLTlkNTEtYWMyMzkyMzc1ZmRlXkEyXkFqcGc@._V1_.jpg",
                listOf("Drama", "Thriller")),
            CuratedEntry("tt11198330", "House of the Dragon", 2022, MediaKind.Series,
                "https://m.media-amazon.com/images/M/MV5BOTc5ZWFjMTYtMGQyYS00NzFiLWE4NTctYzY5NjdjNjVmMzZkXkEyXkFqcGc@._V1_.jpg",
                listOf("Drama", "Action")),
            CuratedEntry("tt14452776", "The Last of Us", 2023, MediaKind.Series,
                "https://m.media-amazon.com/images/M/MV5BZGQ2YzY3YzctZWY1Ni00ZTgwLTk3MjMtMWI2MWQyYTM5YmZhXkEyXkFqcGc@._V1_.jpg",
                listOf("Drama", "Horror", "Sci-Fi")),
        )
    }

    private data class CuratedEntry(
        val imdbId: String,
        val title: String,
        val year: Int,
        val kind: MediaKind,
        val poster: String,
        val genres: List<String>,
    )
}
