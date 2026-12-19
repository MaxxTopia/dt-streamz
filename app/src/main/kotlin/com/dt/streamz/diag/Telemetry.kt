package com.dt.streamz.diag

import android.content.Context
import com.dt.streamz.scraper.Http
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Fire-and-forget auto error reporting. When playback or stream resolution
 * fails, the app POSTs a small failure event to the telemetry Worker so dead
 * embed mirrors / scraper drift surface without the user screenshotting the
 * in-app debug log. Failures only — no viewing habits.
 *
 * Opt-in via Settings (default off). The automatic payload is deliberately
 * limited to provider/transport diagnostics; it never carries a title,
 * episode, search term, URL, or content label. Never throws into the caller.
 */
object Telemetry {

    private const val URL = "https://dt-streamz-telemetry.maxxtopia.workers.dev/report"
    private const val PREFS = "telemetry"
    private const val KEY_ENABLED = "enabled"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jsonMedia = "application/json".toMediaType()

    @Volatile private var enabledFlag = false
    @Volatile private var appVersion = "?"

    fun init(context: Context, version: String) {
        appVersion = version
        enabledFlag = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
    }

    fun isEnabled(): Boolean = enabledFlag

    fun setEnabled(context: Context, enabled: Boolean) {
        enabledFlag = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** Report a failure event. Keys with null values are dropped. */
    fun report(kind: String, fields: Map<String, Any?>) {
        if (!enabledFlag) return
        scope.launch {
            runCatching {
                val obj = JSONObject()
                obj.put("kind", kind)
                obj.put("app", appVersion)
                for ((k, v) in fields) {
                    if (v == null || k !in SAFE_AUTO_KEYS) continue
                    obj.put(k, when (k) {
                        "reason" -> redactReason(v.toString())
                        "blocked" -> v.toString().take(200)
                        else -> v
                    })
                }
                val req = Request.Builder()
                    .url(URL)
                    .post(obj.toString().toRequestBody(jsonMedia))
                    .build()
                Http.client.newCall(req).execute().use { /* fire and forget */ }
            }.onFailure { DebugLog.d(TAG, "telemetry post failed: ${it.message}") }
        }
    }

    /**
     * Manually upload the full in-app debug log for remote diagnosis.
     * Triggered by a Settings button — NOT gated on [enabledFlag], because
     * the user explicitly asked to send it (the auto-report opt-out only
     * governs the silent failure pings). Stored as a single `debug_dump`
     * event the triage endpoint can return. Returns true on a 2xx.
     */
    suspend fun sendDebugLog(lines: List<String>): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            // The telemetry endpoint deliberately keeps POSTs small. A full
            // 400-line ring snapshot can exceed that limit and used to make
            // the Settings button look broken even though the network was
            // fine. Keep the newest, most diagnostic lines and fit the final
            // JSON below the endpoint's conservative request ceiling.
            val compact = lines
                .takeLast(MAX_DEBUG_UPLOAD_LINES)
                .map { redactDebugLine(it).takeLast(MAX_DEBUG_LINE_CHARS) }
                .toMutableList()
            val obj = JSONObject()
            obj.put("kind", "debug_dump")
            obj.put("app", appVersion)
            obj.put("count", lines.size)
            val arr = JSONArray()
            compact.forEach { arr.put(it) }
            obj.put("lines", arr)
            while (obj.toString().toByteArray(StandardCharsets.UTF_8).size > MAX_DEBUG_UPLOAD_BYTES && compact.size > 1) {
                compact.removeAt(0)
                arr.remove(0)
            }
            obj.put("sent", compact.size)
            val payload = obj.toString()
            val req = Request.Builder()
                .url(URL)
                .header("Accept", "application/json")
                .post(payload.toRequestBody(jsonMedia))
                .build()
            Http.client.newCall(req).execute().use {
                if (!it.isSuccessful) {
                    DebugLog.w(TAG, "debug log upload HTTP ${it.code}")
                }
                it.isSuccessful
            }
        }.onFailure { DebugLog.w(TAG, "debug log upload failed: ${it.message}") }
            .getOrDefault(false)
    }

    private const val TAG = "Telemetry"

    private const val MAX_DEBUG_UPLOAD_LINES = 36
    private const val MAX_DEBUG_LINE_CHARS = 140
    private const val MAX_DEBUG_UPLOAD_BYTES = 3_000

    // Keep this allow-list small. A new caller cannot accidentally turn auto
    // telemetry into a viewing/search history channel.
    private val SAFE_AUTO_KEYS = setOf(
        "provider", "embed", "mirrors", "code", "reason", "blocked",
    )

    /**
     * Automatic reports must never carry free-form failure text. Classify it
     * into a small vocabulary so a provider can return a title, URL, or query
     * in an exception without turning telemetry into viewing history.
     */
    private fun redactReason(value: String): String = classifyEvent(value)

    /**
     * Manual diagnostics are reduced to a structured summary as well. The
     * original line is intentionally not uploaded: future log statements may
     * contain content identity even if today's redaction patterns do not.
     */
    private fun redactDebugLine(value: String): String {
        val prefix = DEBUG_PREFIX.find(value)?.let {
            "${it.groupValues[1]}/${it.groupValues[2]}"
        } ?: "debug"
        val parts = mutableListOf("$prefix event=${classifyEvent(value)}")
        URL_PATTERN.find(value)?.let { match ->
            runCatching { java.net.URI(match.value).host?.lowercase(Locale.US) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { parts += "host=$it" }
        }
        HTTP_STATUS.find(value)?.groupValues?.getOrNull(1)?.let { parts += "http=$it" }
        ERROR_CODE.find(value)?.groupValues?.getOrNull(1)?.let { parts += "code=$it" }
        MIRROR.find(value)?.groupValues?.getOrNull(1)?.let { parts += "mirror=$it" }
        DURATION.find(value)?.groupValues?.getOrNull(1)?.let { parts += "durationMs=$it" }
        return parts.joinToString(" ")
    }

    private fun classifyEvent(value: String): String {
        val lower = value.lowercase(Locale.US)
        return when {
            Regex("\\b404\\b").containsMatchIn(lower) -> "http_404"
            Regex("\\b403\\b").containsMatchIn(lower) -> "http_403"
            Regex("\\b429\\b").containsMatchIn(lower) -> "http_429"
            "short preview" in lower || "preview duration" in lower -> "short_preview"
            "timeout" in lower || "timed out" in lower -> "timeout"
            "buffer" in lower || "rebuffer" in lower -> "buffering"
            "blocked" in lower || "unsafe" in lower -> "blocked"
            "retry" in lower -> "retry"
            "play confirmed" in lower -> "play_confirmed"
            "no playable" in lower || "no_source" in lower -> "no_playable_source"
            "source error" in lower || "playback" in lower -> "playback_failure"
            "failed" in lower || "error" in lower -> "request_failure"
            else -> "diagnostic"
        }
    }

    private val DEBUG_PREFIX = Regex("^\\S+\\s+([IEWD])/([A-Za-z0-9_.-]+):")
    private val URL_PATTERN = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE)
    private val HTTP_STATUS = Regex("\\bHTTP\\s+(\\d{3})\\b", RegexOption.IGNORE_CASE)
    private val ERROR_CODE = Regex("\\bcode[=:](-?\\d+)\\b", RegexOption.IGNORE_CASE)
    private val MIRROR = Regex("\\bmirror=(\\d+(?:/\\d+)?)\\b", RegexOption.IGNORE_CASE)
    private val DURATION = Regex("\\bduration=(\\d+)ms\\b", RegexOption.IGNORE_CASE)
}
