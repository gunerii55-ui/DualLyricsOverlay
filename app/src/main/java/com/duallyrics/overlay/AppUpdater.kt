package com.duallyrics.overlay

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val versionName: String,
    val downloadUrl: String,
    val releaseNotes: String,
    val sizeBytes: Long
)

object VersionComparator {

    fun isNewer(remoteTag: String, currentVersion: String): Boolean {
        val remoteParts = parseVersionParts(remoteTag) ?: return false
        val currentParts = parseVersionParts(currentVersion) ?: return false
        val maxLen = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val remote = remoteParts.getOrElse(i) { 0 }
            val current = currentParts.getOrElse(i) { 0 }
            if (remote != current) return remote > current
        }
        return false
    }

    fun parseReleaseJson(jsonBody: String, currentVersion: String): UpdateInfo? {
        if (jsonBody.isBlank()) return null
        return try {
            val root = JSONObject(jsonBody)
            if (root.optBoolean("draft", false)) return null

            val tagName = root.optString("tag_name", "").trim()
            if (tagName.isEmpty() || !isNewer(tagName, currentVersion)) return null

            val assets = root.optJSONArray("assets") ?: return null
            var matchedUrl = ""
            var matchedSize = 0L

            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "")
                if (name == AppUpdater.APK_ASSET_NAME) {
                    val url = asset.optString("browser_download_url", "").trim()
                    if (url.startsWith("https://")) {
                        matchedUrl = url
                        matchedSize = asset.optLong("size", 0L).coerceAtLeast(0L)
                        break
                    }
                }
            }

            if (matchedUrl.isEmpty()) return null

            val cleanVersion = tagName.trimStart { it == 'v' || it == 'V' }.trim()
            val releaseNotes = root.optString("body", "").trim()

            UpdateInfo(
                versionName = cleanVersion,
                downloadUrl = matchedUrl,
                releaseNotes = releaseNotes,
                sizeBytes = matchedSize
            )
        } catch (e: JSONException) {
            null
        }
    }

    private fun parseVersionParts(raw: String): List<Int>? {
        val core = raw.trim()
            .trimStart { it == 'v' || it == 'V' }
            .substringBefore('-')
            .substringBefore('+')
            .trim()
        if (core.isEmpty()) return null

        val tokens = core.split('.')
        val parts = ArrayList<Int>(tokens.size)
        for (token in tokens) {
            val parsed = token.trim().toIntOrNull() ?: return null
            if (parsed < 0) return null
            parts.add(parsed)
        }
        return parts
    }
}

object AppUpdater {
    const val GITHUB_OWNER = "gunerii55-ui"
    const val GITHUB_REPO = "DualLyricsOverlay"
    const val APK_ASSET_NAME = "DualLyrics.apk"

    private const val TAG = "DualLyricsUpdater"
    private const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
    private const val USER_AGENT = "DualLyricsOverlay/2.0"
    private const val PROGRESS_THROTTLE_MS = 80L

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    suspend fun checkForUpdate(currentVersion: String): UpdateInfo? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(LATEST_RELEASE_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", USER_AGENT)
                .build()

            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "Update check returned HTTP ${response.code}")
                    null
                } else {
                    val body = response.body?.string().orEmpty()
                    if (body.isBlank()) null else VersionComparator.parseReleaseJson(body, currentVersion)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Update check failed", e)
            null
        }
    }

    suspend fun downloadApk(
        context: Context,
        url: String,
        onProgress: (Int) -> Unit
    ): File? = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://")) {
            Log.w(TAG, "Rejected non-HTTPS APK URL")
            return@withContext null
        }

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apkFile = File(updatesDir, APK_ASSET_NAME)
        if (apkFile.exists() && !apkFile.delete()) {
            Log.w(TAG, "Could not delete previous APK file before download")
        }

        try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .build()

            withContext(Dispatchers.Main) {
                onProgress(0)
            }

            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "APK download returned HTTP ${response.code}")
                    return@withContext null
                }

                val body = response.body ?: run {
                    Log.w(TAG, "APK download returned empty body")
                    return@withContext null
                }

                val totalBytes = body.contentLength()
                var downloadedBytes = 0L
                var lastReportedPercent = 0
                var lastReportTimeMs = System.currentTimeMillis()
                val buffer = ByteArray(16 * 1024)

                body.byteStream().use { input ->
                    FileOutputStream(apkFile).use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read

                            if (totalBytes > 0L) {
                                val percent = ((downloadedBytes * 100L) / totalBytes)
                                    .toInt()
                                    .coerceIn(0, 100)
                                val now = System.currentTimeMillis()
                                if (percent > lastReportedPercent &&
                                    (percent == 100 || now - lastReportTimeMs >= PROGRESS_THROTTLE_MS)
                                ) {
                                    lastReportedPercent = percent
                                    lastReportTimeMs = now
                                    withContext(Dispatchers.Main) {
                                        onProgress(percent)
                                    }
                                }
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (!apkFile.exists() || apkFile.length() <= 0L) {
                apkFile.delete()
                return@withContext null
            }

            withContext(Dispatchers.Main) {
                onProgress(100)
            }
            apkFile
        } catch (e: CancellationException) {
            apkFile.delete()
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "APK download failed", e)
            apkFile.delete()
            null
        }
    }

    fun buildInstallIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
