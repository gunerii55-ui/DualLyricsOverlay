package com.duallyrics.overlay

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class LyricsRepository(private val context: Context) {

    companion object {
        private const val TAG = "DualLyricsRepo"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val MODEL_WATERFALL = listOf(
            "gemini-2.5-flash" to true,
            "gemini-2.5-flash-lite" to true,
            "gemini-2.0-flash" to false
        )
        private val SAFETY_CATEGORIES = listOf(
            "HARM_CATEGORY_HARASSMENT",
            "HARM_CATEGORY_HATE_SPEECH",
            "HARM_CATEGORY_SEXUALLY_EXPLICIT",
            "HARM_CATEGORY_DANGEROUS_CONTENT"
        )
    }

    private val db = LyricsCacheDb(context)
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun loadTrackLyrics(
        track: TrackInfo,
        onOriginalReady: (List<LyricLine>) -> Unit,
        onTranslationReady: (List<LyricLine>) -> Unit,
        onNotFound: () -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        val cleanedPair = TrackMetadataCleaner.extractArtistTitle(track.title, track.artist)
        val cleanTrack = track.copy(artist = cleanedPair.first, title = cleanedPair.second)

        // 1. Offline SQLite cache (0ms)
        val cached = try {
            db.getLyrics(cleanTrack.cacheKey)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Cache read failed for ${cleanTrack.cacheKey}", e)
            null
        }

        if (cached != null) {
            val (lines, hasTranslation) = cached
            val isTurkish = TrackMetadataCleaner.isLikelyTurkish(lines)
            onOriginalReady(lines)
            if (hasTranslation || isTurkish) {
                onTranslationReady(lines)
                return@withContext
            }
            translateAndCache(cleanTrack, lines, onTranslationReady)
            return@withContext
        }

        // 2. Fetch synced LRC from LRCLIB (3-step waterfall)
        val syncedLrc = fetchSyncedLrc(cleanTrack)
        if (syncedLrc.isNullOrBlank()) {
            onNotFound()
            return@withContext
        }

        val parsedLines = LrcParser.parse(syncedLrc)
        if (parsedLines.none { it.original.isNotBlank() }) {
            onNotFound()
            return@withContext
        }

        val isTurkishSong = TrackMetadataCleaner.isLikelyTurkish(parsedLines)
        try {
            db.saveLyrics(cleanTrack.cacheKey, parsedLines, hasTranslation = isTurkishSong)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Cache write failed for ${cleanTrack.cacheKey}", e)
        }

        // Show original lines immediately even on slow connections
        onOriginalReady(parsedLines)

        // Skip redundant AI translation when the song is already Turkish
        if (isTurkishSong) return@withContext

        // 3. Whole-song contextual idiomatic AI translation
        translateAndCache(cleanTrack, parsedLines, onTranslationReady)
    }

    private fun fetchSyncedLrc(track: TrackInfo): String? {
        val artistEnc = URLEncoder.encode(track.artist, "UTF-8")
        val titleEnc = URLEncoder.encode(track.title, "UTF-8")
        val durSec = (track.durationMs / 1000L).coerceAtLeast(0L)

        // Step A: Exact lookup
        val getUrl = if (durSec > 0L) {
            "https://lrclib.net/api/get?artist_name=$artistEnc&track_name=$titleEnc&duration=$durSec"
        } else {
            "https://lrclib.net/api/get?artist_name=$artistEnc&track_name=$titleEnc"
        }
        val getBody = executeGet(getUrl)
        if (getBody != null) {
            try {
                val synced = JSONObject(getBody).optString("syncedLyrics", "")
                if (synced.isNotBlank()) return synced
            } catch (e: Exception) {
                Log.w(TAG, "Failed parsing /api/get response", e)
            }
        }

        // Step B: Structured search
        val structuredUrl = "https://lrclib.net/api/search?track_name=$titleEnc&artist_name=$artistEnc"
        executeGet(structuredUrl)?.let { body ->
            pickBestSyncedCandidate(body, durSec)?.let { return it }
        }

        // Step C: Free-text fallback query
        val freeQuery = URLEncoder.encode("${track.artist} ${track.title}".trim(), "UTF-8")
        val queryUrl = "https://lrclib.net/api/search?q=$freeQuery"
        executeGet(queryUrl)?.let { body ->
            pickBestSyncedCandidate(body, durSec)?.let { return it }
        }

        return null
    }

    private fun pickBestSyncedCandidate(jsonBody: String, targetDurSec: Long): String? {
        return try {
            val arr = JSONArray(jsonBody)
            var bestWithinWindow: Pair<Long, String>? = null
            var bestOverall: Pair<Long, String>? = null

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val synced = obj.optString("syncedLyrics", "")
                if (synced.isBlank()) continue

                if (targetDurSec <= 0L) return synced

                val candDur = obj.optDouble("duration", -1.0).toLong()
                val diff = if (candDur > 0L) abs(candDur - targetDurSec) else Long.MAX_VALUE / 2

                if (bestOverall == null || diff < bestOverall.first) {
                    bestOverall = diff to synced
                }
                if (diff <= 8L && (bestWithinWindow == null || diff < bestWithinWindow.first)) {
                    bestWithinWindow = diff to synced
                }
            }
            bestWithinWindow?.second ?: bestOverall?.second
        } catch (e: Exception) {
            Log.w(TAG, "Failed parsing /api/search response", e)
            null
        }
    }

    private fun executeGet(url: String): String? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "DualLyricsOverlay/1.0 (Android)")
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "HTTP GET failed: $url", e)
            null
        }
    }

    private fun translateAndCache(
        track: TrackInfo,
        lines: List<LyricLine>,
        onTranslationReady: (List<LyricLine>) -> Unit
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val apiKey = prefs.getString(KEY_GEMINI_API_KEY, "")?.trim().orEmpty()
        if (apiKey.isBlank()) return

        val numberedInput = JSONArray()
        lines.forEachIndexed { idx, line ->
            if (line.original.isNotBlank()) {
                numberedInput.put(JSONObject().put("i", idx).put("text", line.original))
            }
        }
        if (numberedInput.length() == 0) return

        val systemText = """
            Sen usta bir şarkı sözü çevirmenisin.
            Şarkı: "${track.title}" — Sanatçı: "${track.artist}".
            Önce tüm satırları birlikte okuyup şarkının hikayesini, duygusunu, mecazlarını ve sokak dilini (slang/deyim) anla.
            Kurallar:
            1. ASLA kelime kelime (motomot) robot çevirisi yapma.
            2. Bir Türk'ün kulağına doğal, akıcı ve duygulu gelen, şarkının gerçek anlamını veren çeviriler üret.
            3. Altyazı olarak rahat okunması için her satırı özlü ve temiz tut.
            4. Zaten Türkçe olan satırları veya sadece müzik/vokal nidalarını olduğu gibi bırak.
            5. Sadece verilen indeksler için JSON dizisi döndür: [{"i": 0, "tr": "..."}, ...]
        """.trimIndent()

        val safetySettings = JSONArray().apply {
            for (cat in SAFETY_CATEGORIES) {
                put(
                    JSONObject()
                        .put("category", cat)
                        .put("threshold", "BLOCK_ONLY_HIGH")
                )
            }
        }

        val responseSchema = JSONObject().apply {
            put("type", "ARRAY")
            put(
                "items",
                JSONObject().apply {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        JSONObject()
                            .put("i", JSONObject().put("type", "INTEGER"))
                            .put("tr", JSONObject().put("type", "STRING"))
                    )
                    put("required", JSONArray().put("i").put("tr"))
                }
            )
        }

        for ((model, supportsThinkingConfig) in MODEL_WATERFALL) {
            val generationConfig = JSONObject().apply {
                put("responseMimeType", "application/json")
                put("responseSchema", responseSchema)
                put("temperature", 0.25)
                if (supportsThinkingConfig) {
                    put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                }
            }

            val payload = JSONObject().apply {
                put(
                    "systemInstruction",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", systemText))
                    )
                )
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(
                                JSONObject().put("text", numberedInput.toString())
                            )
                        )
                    )
                )
                put("generationConfig", generationConfig)
                put("safetySettings", safetySettings)
            }

            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val result = callGeminiOnce(url, payload.toString(), lines, track.cacheKey)
            when (result) {
                is GeminiCallResult.Success -> {
                    onTranslationReady(result.merged)
                    return
                }
                is GeminiCallResult.RetryNextModel -> {
                    Log.w(TAG, "Model $model returned HTTP ${result.code}, falling back")
                    continue
                }
                is GeminiCallResult.Abort -> {
                    Log.w(TAG, "Aborting translation on $model: ${result.reason}")
                    return
                }
            }
        }
    }

    private sealed class GeminiCallResult {
        data class Success(val merged: List<LyricLine>) : GeminiCallResult()
        data class RetryNextModel(val code: Int) : GeminiCallResult()
        data class Abort(val reason: String) : GeminiCallResult()
    }

    private fun callGeminiOnce(
        url: String,
        bodyJson: String,
        originalLines: List<LyricLine>,
        cacheKey: String
    ): GeminiCallResult {
        return try {
            val req = Request.Builder()
                .url(url)
                .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return if (resp.code == 404 || resp.code == 429 || resp.code == 503) {
                        GeminiCallResult.RetryNextModel(resp.code)
                    } else {
                        GeminiCallResult.Abort("HTTP ${resp.code}")
                    }
                }

                val bodyStr = resp.body?.string().orEmpty()
                if (bodyStr.isBlank()) return GeminiCallResult.Abort("Empty body")

                val root = JSONObject(bodyStr)
                val candidates = root.optJSONArray("candidates")
                if (candidates == null || candidates.length() == 0) {
                    return GeminiCallResult.Abort("No candidates returned")
                }

                val parts = candidates.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                if (parts == null || parts.length() == 0) {
                    return GeminiCallResult.Abort("No content parts")
                }

                val textOut = parts.optJSONObject(0)?.optString("text", "").orEmpty()
                val trMap = GeminiResponseParser.parseTranslations(textOut)
                if (trMap.isEmpty()) {
                    return GeminiCallResult.Abort("Parsed empty translation map")
                }

                val merged = originalLines.mapIndexed { idx, line ->
                    val candidateTr = trMap[idx]?.trim()
                    val usefulTr = candidateTr?.takeIf {
                        it.isNotEmpty() && !it.equals(line.original.trim(), ignoreCase = true)
                    }
                    line.copy(turkish = usefulTr)
                }

                if (merged.none { !it.turkish.isNullOrBlank() }) {
                    return GeminiCallResult.Abort("No distinct Turkish lines produced")
                }

                try {
                    db.saveLyrics(cacheKey, merged, hasTranslation = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed saving translated lyrics to cache", e)
                }

                GeminiCallResult.Success(merged)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Gemini call failed", e)
            GeminiCallResult.Abort(e.message ?: "Network error")
        }
    }

    fun getCachedTrackCount(): Int = try {
        db.getCachedTrackCount()
    } catch (e: Exception) {
        Log.w(TAG, "Failed counting cached tracks", e)
        0
    }

    fun clearCache() {
        try {
            db.clearAll()
        } catch (e: Exception) {
            Log.w(TAG, "Failed clearing lyrics cache", e)
        }
    }
}
