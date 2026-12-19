package com.dt.streamz.updater

import android.util.Log
import com.dt.streamz.BuildConfig
import com.dt.streamz.scraper.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request

/**
 * Polls GitHub Releases for the `dt-streamz` repo and exposes the
 * newest tag vs the currently running build. Anonymous (unauth'd)
 * API calls are rate-limited to 60/hour/IP which is plenty for a
 * once-per-launch check.
 */
class UpdateChecker(
    private val repoOwner: String = DEFAULT_OWNER,
    private val repoName: String = DEFAULT_REPO,
) {

    data class Update(
        val tagName: String,
        val apkUrl: String,
        val expectedSha256: String,
        val releaseNotes: String?,
    )

    suspend fun checkForUpdate(): Update? = withContext(Dispatchers.IO) {
        val url = "https://api.github.com/repos/$repoOwner/$repoName/releases/latest"
        val body = runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "dt-streamz/${BuildConfig.VERSION_NAME}")
                .header("Accept", "application/vnd.github+json")
                .build()
            Http.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "releases/latest -> HTTP ${resp.code}")
                    return@use null
                }
                resp.body?.string()
            }
        }.onFailure { Log.w(TAG, "releases check failed", it) }.getOrNull()
            ?: return@withContext null

        val obj = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return@withContext null
        val tag = obj["tag_name"]?.jsonPrimitive?.contentOrNull ?: return@withContext null
        val notes = obj["body"]?.jsonPrimitive?.contentOrNull
        val assets = obj["assets"] as? JsonArray ?: return@withContext null
        val apkAsset = assets.firstOrNull {
            (it.jsonObject["name"]?.jsonPrimitive?.contentOrNull ?: "")
                .endsWith(".apk", ignoreCase = true)
        } ?: return@withContext null
        val apkUrl = apkAsset.jsonObject["browser_download_url"]?.jsonPrimitive?.contentOrNull
            ?: return@withContext null
        if (!isTrustedReleaseUrl(apkUrl)) {
            Log.w(TAG, "releases/latest returned an untrusted APK URL")
            return@withContext null
        }
        val expectedSha256 = apkAsset.jsonObject["digest"]?.jsonPrimitive?.contentOrNull
            ?.removePrefix("sha256:")
            ?.takeIf { it.matches(SHA256_PATTERN) }
            ?.lowercase()
        if (expectedSha256 == null) {
            // A release without a digest must not reach the installer. This
            // keeps a compromised asset or a truncated download from becoming
            // an installable APK.
            Log.w(TAG, "APK asset has no valid SHA-256 digest; refusing update")
            return@withContext null
        }

        val latest = normalize(tag)
        val current = normalize(BuildConfig.VERSION_NAME)
        if (compare(latest, current) > 0) {
            Log.i(TAG, "update available: $tag (current ${BuildConfig.VERSION_NAME})")
            Update(
                tagName = tag,
                apkUrl = apkUrl,
                expectedSha256 = expectedSha256,
                releaseNotes = notes,
            )
        } else {
            Log.i(TAG, "up to date ($tag vs ${BuildConfig.VERSION_NAME})")
            null
        }
    }

    private fun normalize(v: String): List<Int> =
        v.trim().removePrefix("v").substringBefore('-').split('.')
            .mapNotNull { it.toIntOrNull() }

    private fun compare(a: List<Int>, b: List<Int>): Int {
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val ai = a.getOrElse(i) { 0 }
            val bi = b.getOrElse(i) { 0 }
            if (ai != bi) return ai.compareTo(bi)
        }
        return 0
    }

    private fun isTrustedReleaseUrl(value: String): Boolean {
        val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        val path = uri.path.orEmpty()
        return uri.scheme.equals("https", ignoreCase = true) &&
            host == "github.com" &&
            path.contains("/releases/download/")
    }

    companion object {
        private const val TAG = "UpdateChecker"
        private const val DEFAULT_OWNER = "dtman-gif"
        private const val DEFAULT_REPO = "dt-streamz"
        private val SHA256_PATTERN = Regex("[0-9a-fA-F]{64}")
    }
}
