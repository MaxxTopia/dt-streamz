package com.dt.streamz.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import com.dt.streamz.scraper.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.DigestInputStream
import java.security.MessageDigest

/**
 * Downloads an APK from a signed URL to the app's cache directory and
 * launches the system install prompt via ACTION_INSTALL_PACKAGE. The
 * user grants the one-time REQUEST_INSTALL_PACKAGES permission from
 * system Settings on Android 8+.
 */
object ApkInstaller {

    private const val TAG = "ApkInstaller"

    suspend fun downloadAndInstall(
        context: Context,
        update: UpdateChecker.Update,
    ): Boolean =
        withContext(Dispatchers.IO) {
            if (!isTrustedDownloadUrl(update.apkUrl) ||
                !update.expectedSha256.matches(SHA256_PATTERN)
            ) {
                Log.w(TAG, "refusing untrusted or unsigned update")
                return@withContext false
            }
            val cacheDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val target = File(cacheDir, "dt-streamz-update.apk")
            val partial = File(cacheDir, "dt-streamz-update.apk.part")

            val ok = runCatching {
                partial.delete()
                val req = Request.Builder().url(update.apkUrl).build()
                Http.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        Log.w(TAG, "download failed: HTTP ${resp.code}")
                        return@use false
                    }
                    val finalHost = resp.request.url.host.lowercase()
                    if (finalHost !in TRUSTED_DOWNLOAD_HOSTS) {
                        Log.w(TAG, "download redirected to an untrusted host")
                        return@use false
                    }
                    val body = resp.body ?: return@use false
                    val digest = MessageDigest.getInstance("SHA-256")
                    body.byteStream().use { raw ->
                        DigestInputStream(raw, digest).use { input ->
                            FileOutputStream(partial).use { output ->
                                input.copyTo(output)
                            }
                        }
                    }
                    val actual = digest.digest().toHex()
                    if (!actual.equals(update.expectedSha256, ignoreCase = true)) {
                        Log.w(TAG, "download digest mismatch; refusing install")
                        return@use false
                    }
                    if (target.exists() && !target.delete()) {
                        Log.w(TAG, "could not replace cached update")
                        return@use false
                    }
                    if (!partial.renameTo(target)) {
                        Log.w(TAG, "could not finalize verified update")
                        return@use false
                    }
                    true
                }
            }.onFailure { Log.w(TAG, "download error", it) }.getOrDefault(false)
            if (!ok) {
                partial.delete()
                return@withContext false
            }

            val uri: Uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                target,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
            }
            runCatching { context.startActivity(intent) }
                .onFailure { Log.w(TAG, "startActivity(install) failed", it) }
                .isSuccess
        }

    private fun isTrustedDownloadUrl(value: String): Boolean {
        val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host?.lowercase() == "github.com" &&
            uri.path.orEmpty().contains("/releases/download/")
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private val SHA256_PATTERN = Regex("[0-9a-fA-F]{64}")

    private val TRUSTED_DOWNLOAD_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
    )
}
