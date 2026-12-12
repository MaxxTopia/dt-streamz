package com.dt.streamz.scraper.anilist

import com.dt.streamz.diag.DebugLog
import com.dt.streamz.scraper.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/** A verified opening range supplied by a chapter/skip-time service. */
internal data class OpeningMarker(
    val startMs: Long,
    val endMs: Long,
)

/**
 * Optional opening metadata for native HLS playback.
 *
 * This is deliberately outside the playback-critical route: if the service is
 * unavailable, slow, or has no match, the source still plays and manual D-pad
 * seeking remains available. Provider chapters continue to take precedence in
 * [AniListProvider].
 */
internal object AniSkipResolver {
    private const val TAG = "AniSkip"
    private const val API = "https://api.aniskip.com/v2/skip-times"
    private const val DEFAULT_EPISODE_LENGTH_SECONDS = 1_440
    private const val CALL_TIMEOUT_MS = 1_200L

    private val client = Http.client.newBuilder()
        .callTimeout(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    suspend fun opening(
        malId: Int,
        episode: Int,
        episodeLengthSeconds: Int?,
    ): OpeningMarker? = withContext(Dispatchers.IO) {
        val length = (episodeLengthSeconds ?: DEFAULT_EPISODE_LENGTH_SECONDS)
            .coerceIn(300, 7_200)
        val request = Request.Builder()
            .url("$API/$malId/$episode?types=op&episodeLength=$length")
            .header("Accept", "application/json")
            .header("User-Agent", Http.DESKTOP_UA)
            .build()

        val marker = withTimeoutOrNull(CALL_TIMEOUT_MS + 250L) {
            runCatching {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    parse(response.body?.string().orEmpty())
                }
            }.getOrNull()
        }
        if (marker == null) {
            DebugLog.d(TAG, "opening marker unavailable for episode=$episode")
        } else {
            DebugLog.i(TAG, "opening marker found for episode=$episode")
        }
        marker
    }

    private fun parse(payload: String): OpeningMarker? = runCatching {
        val root = Http.json.parseToJsonElement(payload) as? JsonObject ?: return null
        val results = root["results"] as? JsonArray ?: return null
        results.asSequence().mapNotNull { raw ->
            val result = raw as? JsonObject ?: return@mapNotNull null
            val type = result["skipType"]?.jsonPrimitive?.contentOrNull
            if (type != "op") return@mapNotNull null
            val interval = result["interval"] as? JsonObject ?: return@mapNotNull null
            val startSeconds = interval["startTime"]?.jsonPrimitive?.doubleOrNull
                ?: return@mapNotNull null
            val endSeconds = interval["endTime"]?.jsonPrimitive?.doubleOrNull
                ?: return@mapNotNull null
            if (!startSeconds.isFinite() || !endSeconds.isFinite() ||
                startSeconds < 0.0 || endSeconds <= startSeconds
            ) {
                return@mapNotNull null
            }
            OpeningMarker(
                startMs = (startSeconds * 1_000.0).roundToLong(),
                endMs = (endSeconds * 1_000.0).roundToLong(),
            )
        }.firstOrNull()
    }.getOrNull()
}
