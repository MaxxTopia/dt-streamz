package com.dt.streamz.twitch

import android.util.Log
import com.dt.streamz.scraper.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Resolves Twitch channels and archives to native HLS.
 *
 * The app deliberately does not use Twitch's web player iframe: the native
 * Media3 route gives the TV remote real seeking, resume, and controller focus.
 * That avoids a second web-player ad layer, but Twitch still controls what is
 * present in the HLS stream itself and can change or stitch server-side ads.
 *
 * Twitch's public web catalog currently uses persisted GraphQL queries here.
 * Every network operation therefore returns a typed failure as well as a
 * value. An empty list means "Twitch returned no items"; it never means that
 * a timeout or provider error was silently converted into an empty screen.
 */
class TwitchStreamResolver(
    private val json: Json = Http.json,
) {

    /** Compatibility wrapper for callers that only need a URL. */
    suspend fun resolveHls(channel: String): String? =
        when (val result = resolveHlsResult(channel)) {
            is TwitchResult.Success -> result.value
            is TwitchResult.Failure -> {
                Log.w(TAG, "resolveHls($channel): ${result.reason}")
                null
            }
        }

    /** Resolve one live channel and preserve the exact upstream failure. */
    suspend fun resolveHlsResult(channel: String): TwitchResult<String> =
        withContext(Dispatchers.IO) {
            val normalized = channel.trim().lowercase()
            if (normalized.isBlank()) {
                return@withContext TwitchResult.Failure(
                    reason = "Enter a Twitch channel name.",
                    retryable = false,
                )
            }

            when (val tokenResult = fetchPlaybackToken(normalized, isLive = true, vodId = "")) {
                is TwitchResult.Failure -> tokenResult
                is TwitchResult.Success -> TwitchResult.Success(
                    "${TwitchConfig.USHER_BASE}/$normalized.m3u8".toHttpUrl().newBuilder()
                        .addQueryParameter("client_id", TwitchConfig.CLIENT_ID)
                        .addQueryParameter("token", tokenResult.value.value)
                        .addQueryParameter("sig", tokenResult.value.signature)
                        .addQueryParameter("allow_source", "true")
                        .addQueryParameter("allow_audio_only", "true")
                        .addQueryParameter("allow_spectre", "false")
                        .addQueryParameter("fast_bread", "true")
                        .addQueryParameter("player_backend", "mediaplayer")
                        .addQueryParameter("playlist_include_framerate", "true")
                        .addQueryParameter("supported_codecs", "avc1")
                        .addQueryParameter("p", cacheBuster())
                        .build()
                        .toString()
                        .also { Log.i(TAG, "resolved $normalized -> usher manifest") },
                )
            }
        }

    /** Compatibility wrapper for callers that only need a VOD URL. */
    suspend fun resolveVodHls(channel: String, vodId: String): String? =
        when (val result = resolveVodHlsResult(channel, vodId)) {
            is TwitchResult.Success -> result.value
            is TwitchResult.Failure -> {
                Log.w(TAG, "resolveVodHls($channel, $vodId): ${result.reason}")
                null
            }
        }

    /** Resolve an archived broadcast to the same native HLS player as live TV. */
    suspend fun resolveVodHlsResult(channel: String, vodId: String): TwitchResult<String> =
        withContext(Dispatchers.IO) {
            val normalized = channel.trim().lowercase()
            val normalizedVodId = vodId.trim()
            if (normalized.isBlank() || normalizedVodId.isBlank()) {
                return@withContext TwitchResult.Failure(
                    reason = "That Twitch broadcast is missing its channel or VOD id.",
                    retryable = false,
                )
            }

            when (val tokenResult = fetchPlaybackToken(normalized, isLive = false, vodId = normalizedVodId)) {
                is TwitchResult.Failure -> tokenResult
                is TwitchResult.Success -> TwitchResult.Success(
                    "${TwitchConfig.USHER_VOD_BASE}/$normalizedVodId.m3u8".toHttpUrl().newBuilder()
                        .addQueryParameter("nauth", tokenResult.value.value)
                        .addQueryParameter("nauthsig", tokenResult.value.signature)
                        .addQueryParameter("allow_source", "true")
                        .addQueryParameter("allow_audio_only", "true")
                        .addQueryParameter("fast_bread", "true")
                        .addQueryParameter("player_backend", "mediaplayer")
                        .addQueryParameter("playlist_include_framerate", "true")
                        .addQueryParameter("p", cacheBuster())
                        .build()
                        .toString()
                        .also { Log.i(TAG, "resolved VOD $normalizedVodId for $normalized") },
                )
            }
        }

    /** Compatibility wrapper for the original list-returning API. */
    suspend fun searchChannels(query: String, limit: Int = 10): List<TwitchChannel> =
        when (val result = searchChannelsResult(query, limit)) {
            is TwitchResult.Success -> result.value
            is TwitchResult.Failure -> {
                Log.w(TAG, "searchChannels(len=${query.trim().length}): ${result.reason}")
                emptyList()
            }
        }

    /** Search public Twitch channels by login/display name. */
    suspend fun searchChannelsResult(
        query: String,
        limit: Int = 10,
    ): TwitchResult<List<TwitchChannel>> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isBlank()) {
            return@withContext TwitchResult.Failure(
                reason = "Enter a channel name or search term.",
                retryable = false,
            )
        }

        when (val response = postGraphQl(
            query = SEARCH_QUERY,
            variables = buildJsonObject {
                put("userQuery", JsonPrimitive(clean))
                put("platform", JsonPrimitive("web"))
            },
        )) {
            is TwitchResult.Failure -> directChannelFallback(clean, limit, response)
            is TwitchResult.Success -> {
                val items = response.value["data"]?.jsonObject
                    ?.get("searchFor")?.jsonObject
                    ?.get("channels")?.jsonObject
                    ?.get("items") as? JsonArray
                if (items == null) {
                    return@withContext directChannelFallback(
                        clean,
                        limit,
                        unexpectedResponse("channel search"),
                    )
                }
                TwitchResult.Success(
                    items.mapNotNull { element ->
                        val user = element as? JsonObject ?: return@mapNotNull null
                        val login = user.string("login") ?: return@mapNotNull null
                        TwitchChannel(
                            login = login,
                            displayName = user.string("displayName") ?: login,
                            profileImageUrl = user.string("profileImageURL"),
                        )
                    }.distinctBy { it.login.lowercase() }.take(limit.coerceIn(1, 25)),
                )
            }
        }
    }

    private fun directChannelFallback(
        query: String,
        limit: Int,
        original: TwitchResult.Failure,
    ): TwitchResult<List<TwitchChannel>> {
        // Twitch's public searchFor field can reject a native client with an
        // integrity challenge even while the ordinary user and videos fields
        // remain available. An exact channel login or URL still resolves
        // directly, without pretending a failed directory search was empty.
        return when (val direct = lookupChannelByLogin(query)) {
            is TwitchResult.Success -> direct.value?.let {
                TwitchResult.Success(listOf(it).take(limit.coerceIn(1, 25)))
            } ?: if (original.reason.contains("integrity", ignoreCase = true)) {
                TwitchResult.Failure(
                    "Twitch directory search is temporarily unavailable. Enter the exact channel login (for example, twitch.tv/name).",
                    retryable = true,
                )
            } else {
                original
            }
            is TwitchResult.Failure -> original
        }
    }

    private fun lookupChannelByLogin(query: String): TwitchResult<TwitchChannel?> {
        val login = query.trim().lowercase()
            .substringAfterLast("twitch.tv/")
            .trim('/', ' ')
        if (login.isBlank() || !login.matches(Regex("[a-z0-9_]{3,25}"))) {
            return TwitchResult.Success(null)
        }
        return when (val response = postGraphQl(
            query = CHANNEL_BY_LOGIN_QUERY,
            variables = buildJsonObject { put("login", JsonPrimitive(login)) },
        )) {
            is TwitchResult.Failure -> response
            is TwitchResult.Success -> {
                val user = response.value["data"]?.jsonObject?.get("user")
                if (user == null || user is JsonNull) {
                    TwitchResult.Success(null)
                } else {
                    val userObject = user as? JsonObject
                        ?: return TwitchResult.Success(null)
                    TwitchResult.Success(
                        TwitchChannel(
                            login = userObject.string("login") ?: login,
                            displayName = userObject.string("displayName") ?: login,
                            profileImageUrl = userObject.string("profileImageURL"),
                        ),
                    )
                }
            }
        }
    }

    /** Compatibility wrapper for the original archive-returning API. */
    suspend fun pastBroadcasts(
        channel: String,
        limit: Int = 12,
        cursor: String? = null,
    ): TwitchVodPage =
        when (val result = pastBroadcastsResult(channel, limit, cursor)) {
            is TwitchResult.Success -> result.value
            is TwitchResult.Failure -> {
                Log.w(TAG, "pastBroadcasts($channel): ${result.reason}")
                TwitchVodPage(emptyList())
            }
        }

    /** Fetch one page of saved broadcasts for a public channel. */
    suspend fun pastBroadcastsResult(
        channel: String,
        limit: Int = 12,
        cursor: String? = null,
    ): TwitchResult<TwitchVodPage> = withContext(Dispatchers.IO) {
        val login = channel.trim().lowercase()
        if (login.isBlank()) {
            return@withContext TwitchResult.Failure(
                reason = "Select a Twitch channel before loading its archive.",
                retryable = false,
            )
        }

        when (val response = postGraphQl(
            query = PAST_BROADCASTS_QUERY,
            variables = buildJsonObject {
                put("login", JsonPrimitive(login))
                put("first", JsonPrimitive(limit.coerceIn(1, 20)))
                put("after", cursor?.let(::JsonPrimitive) ?: JsonNull)
            },
        )) {
            is TwitchResult.Failure -> response
            is TwitchResult.Success -> {
                val videos = response.value["data"]?.jsonObject
                    ?.get("user")?.jsonObject
                    ?.get("videos")?.jsonObject
                    ?: return@withContext TwitchResult.Failure(
                        reason = "Twitch returned no archive data for @$login.",
                        retryable = false,
                    )
                val edges = videos["edges"] as? JsonArray
                    ?: return@withContext unexpectedResponse("the @$login archive")
                // The public Twitch schema currently returns empty pageInfo
                // cursors for this field, but each edge still carries a usable
                // cursor. Fall back to the last edge so the TV can genuinely
                // page through older broadcasts instead of showing a dead-end
                // "more pages" response.
                val edgeCursor = (edges.lastOrNull() as? JsonObject)?.string("cursor")
                val vods = edges.mapNotNull { element ->
                    val node = (element as? JsonObject)?.get("node") as? JsonObject
                        ?: return@mapNotNull null
                    val id = node.string("id") ?: return@mapNotNull null
                    val thumbs = node["thumbnailURLs"] as? JsonArray
                    val thumbnail = thumbs?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                        ?.firstOrNull()
                        ?.replace("{width}", "320")
                        ?.replace("{height}", "180")
                    TwitchVod(
                        id = id,
                        title = node.string("title") ?: "Past broadcast",
                        createdAt = node.string("createdAt").orEmpty(),
                        lengthSeconds = node["lengthSeconds"]?.jsonPrimitive?.intOrNull ?: 0,
                        thumbnailUrl = thumbnail,
                    )
                }
                val pageInfo = videos["pageInfo"] as? JsonObject
                TwitchResult.Success(
                    TwitchVodPage(
                        vods = vods,
                        endCursor = pageInfo?.string("endCursor") ?: edgeCursor,
                        hasNextPage = pageInfo?.get("hasNextPage")?.jsonPrimitive?.contentOrNull == "true",
                    ),
                )
            }
        }
    }

    /**
     * Direct live-status probe. The playback-token endpoint issues tokens for
     * offline channels too, so token success is not a liveness signal.
     */
    suspend fun isLive(channel: String): Boolean? = withContext(Dispatchers.IO) {
        val login = channel.trim().lowercase().ifEmpty { return@withContext null }
        when (val response = postGraphQl(
            query = IS_LIVE_QUERY,
            variables = buildJsonObject { put("login", JsonPrimitive(login)) },
        )) {
            is TwitchResult.Failure -> {
                Log.w(TAG, "isLive($login): ${response.reason}")
                null
            }
            is TwitchResult.Success -> {
                val user = response.value["data"]?.jsonObject?.get("user")
                    ?: return@withContext null
                if (user is JsonNull) return@withContext null
                (user as? JsonObject)?.get("stream")?.let { it !is JsonNull } ?: false
            }
        }
    }

    private fun fetchPlaybackToken(
        login: String,
        isLive: Boolean,
        vodId: String,
    ): TwitchResult<PlaybackToken> {
        val body = buildJsonObject {
            put("operationName", JsonPrimitive("PlaybackAccessToken"))
            put("variables", buildJsonObject {
                put("isLive", JsonPrimitive(isLive))
                put("login", JsonPrimitive(login))
                put("isVod", JsonPrimitive(!isLive))
                put("vodID", JsonPrimitive(vodId))
                put("playerType", JsonPrimitive("embed"))
            })
            put("extensions", buildJsonObject {
                put("persistedQuery", buildJsonObject {
                    put("version", JsonPrimitive(1))
                    put("sha256Hash", JsonPrimitive(TwitchConfig.PLAYBACK_ACCESS_TOKEN_HASH))
                })
            })
        }.toString()
        val request = Request.Builder()
            .url(TwitchConfig.GQL_URL)
            .header("Client-ID", TwitchConfig.CLIENT_ID)
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON_MEDIA))
            .build()

        return when (val response = executeJson(request, "Twitch playback token request")) {
            is TwitchResult.Failure -> response
            is TwitchResult.Success -> {
                val field = if (isLive) "streamPlaybackAccessToken" else "videoPlaybackAccessToken"
                val pat = response.value["data"]?.jsonObject?.get(field) as? JsonObject
                    ?: return TwitchResult.Failure(
                        reason = "Twitch did not return a playback token for ${if (isLive) "@$login" else "that VOD"}.",
                    )
                val value = pat["value"]?.jsonPrimitive?.contentOrNull
                val signature = pat["signature"]?.jsonPrimitive?.contentOrNull
                if (value.isNullOrBlank() || signature.isNullOrBlank()) {
                    TwitchResult.Failure("Twitch returned an incomplete playback token; try again.")
                } else {
                    TwitchResult.Success(PlaybackToken(value, signature))
                }
            }
        }
    }

    private fun postGraphQl(query: String, variables: JsonObject): TwitchResult<JsonObject> {
        val body = buildJsonObject {
            put("query", JsonPrimitive(query))
            put("variables", variables)
        }.toString()
        val request = Request.Builder()
            .url(TwitchConfig.GQL_URL)
            .header("Client-ID", TwitchConfig.CLIENT_ID)
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON_MEDIA))
            .build()
        return executeJson(request, "Twitch catalog request")
    }

    /** Execute and parse one response, preserving HTTP, network, and schema errors. */
    private fun executeJson(request: Request, operation: String): TwitchResult<JsonObject> = try {
        Http.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val failure = httpFailure(operation, response.code)
                Log.w(TAG, "$operation -> HTTP ${response.code}")
                return@use failure
            }
            val raw = response.body?.string()
                ?: return@use TwitchResult.Failure("$operation returned an empty response.")
            runCatching { json.parseToJsonElement(raw).jsonObject }
                .fold(
                    onSuccess = { root ->
                        val graphQlMessage = root.graphQlError()
                        if (graphQlMessage != null) {
                            Log.w(TAG, "$operation -> GraphQL: $graphQlMessage")
                            TwitchResult.Failure("Twitch rejected the request: $graphQlMessage")
                        } else {
                            TwitchResult.Success(root)
                        }
                    },
                    onFailure = { error ->
                        Log.w(TAG, "$operation response parse failed", error)
                        TwitchResult.Failure(
                            "Twitch returned an unexpected response; the provider adapter may need an update.",
                            retryable = false,
                        )
                    },
                )
        }
    } catch (error: java.net.SocketTimeoutException) {
        Log.w(TAG, "$operation timed out", error)
        TwitchResult.Failure("Twitch request timed out. Check the network and try again.")
    } catch (error: java.io.IOException) {
        Log.w(TAG, "$operation network failure", error)
        TwitchResult.Failure("Network connection to Twitch failed.")
    } catch (error: Throwable) {
        Log.w(TAG, "$operation failed", error)
        TwitchResult.Failure("Twitch request failed; try again.")
    }

    private fun httpFailure(operation: String, code: Int): TwitchResult.Failure {
        val reason = when (code) {
            401, 403 -> "$operation was denied by Twitch (HTTP $code)."
            404 -> "$operation was not found (HTTP 404). The Twitch route may have changed."
            429 -> "Twitch rate-limited the request. Wait a moment and retry."
            in 500..599 -> "Twitch is temporarily unavailable (HTTP $code)."
            else -> "$operation failed (HTTP $code)."
        }
        val retryable = code == 408 || code == 425 || code == 429 || code >= 500
        return TwitchResult.Failure(reason, retryable)
    }

    private fun JsonObject.graphQlError(): String? {
        val errors = this["errors"] as? JsonArray ?: return null
        return errors.mapNotNull { element ->
            ((element as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull
        }.joinToString("; ")
            .take(180)
            .takeIf { it.isNotBlank() }
    }

    private fun unexpectedResponse(surface: String): TwitchResult.Failure =
        TwitchResult.Failure(
            "Twitch returned an unexpected response for $surface; the provider adapter may need an update.",
            retryable = false,
        )

    private fun JsonObject.string(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun cacheBuster(): String = (Math.random() * 9_999_999).toInt().toString()

    private data class PlaybackToken(val value: String, val signature: String)

    companion object {
        private const val TAG = "TwitchResolver"
        private val JSON_MEDIA = "application/json".toMediaTypeOrNull()
        private const val IS_LIVE_QUERY =
            "query IsLive(\$login: String!) { user(login: \$login) { stream { id } } }"
        private const val SEARCH_QUERY =
            "query SearchChannels(\$userQuery: String!, \$platform: String!) { " +
                "searchFor(userQuery: \$userQuery, platform: \$platform) { " +
                "channels { items { id login displayName profileImageURL(width: 300) } } } }"
        private const val CHANNEL_BY_LOGIN_QUERY =
            "query ChannelByLogin(\$login: String!) { " +
                "user(login: \$login) { login displayName profileImageURL(width: 300) } }"
        private const val PAST_BROADCASTS_QUERY =
            "query PastBroadcasts(\$login: String!, \$first: Int!, \$after: Cursor) { " +
                "user(login: \$login) { videos(first: \$first, after: \$after, sort: TIME) { " +
                "pageInfo { hasNextPage endCursor } " +
                "edges { cursor node { id title createdAt lengthSeconds thumbnailURLs } } } } }"
    }
}
