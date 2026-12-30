package com.dt.streamz.scraper.youtube

import com.dt.streamz.scraper.Http
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A Piped HTTP 200 is only useful when its envelope contains a real media
 * candidate. Keep this check separate from the network client so it can be
 * exercised without contacting public instances.
 */
internal object PipedStreamEnvelopePolicy {
    fun hasUsable(raw: String): Boolean {
        val obj = runCatching { Http.json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return false
        val livestream = obj["livestream"]?.jsonPrimitive?.contentOrNull == "true"
        val hls = obj["hls"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val dash = obj["dash"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if ((livestream && hls.isNotBlank()) || dash.isNotBlank()) return true

        val videos = (obj["videoStreams"] as? JsonArray).orEmpty()
        val audios = (obj["audioStreams"] as? JsonArray).orEmpty()
        val hasVideo = videos.any { element ->
            val track = element as? JsonObject ?: return@any false
            !track["url"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()
        }
        val hasAudio = audios.any { element ->
            val track = element as? JsonObject ?: return@any false
            !track["url"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()
        }
        val hasMuxedVideo = videos.any { element ->
            val track = element as? JsonObject ?: return@any false
            val url = track["url"]?.jsonPrimitive?.contentOrNull
            val videoOnly = track["videoOnly"]?.jsonPrimitive?.contentOrNull == "true"
            !url.isNullOrBlank() && !videoOnly
        }
        return hasMuxedVideo || (hasVideo && hasAudio)
    }
}
