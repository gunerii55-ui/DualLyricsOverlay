package com.duallyrics.overlay

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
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
    private val lyricsHttp = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()
    private val geminiHttp = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val ytmClient = YouTubeMusicLyricsClient(lyricsHttp)

    suspend fun loadTrackLyrics(
        track: TrackInfo,
        onOriginalReady: (List<LyricLine>) -> Unit,
        onTranslationReady: (List<LyricLine>) -> Unit,
        onNotFound: () -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        val candidates = TrackMetadataCleaner.extractSearchCandidates(track.title, track.artist)
        val primaryCandidate = candidates.first()
        val cleanTrack = track.copy(artist = primaryCandidate.first, title = primaryCandidate.second)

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

        // 2. True first-synced-wins parallel race: LRCLIB vs YTM InnerTube
        val fetchOutcome = supervisorScope {
            val lrcDeferred = async {
                try {
                    fetchFromLrclib(candidates, cleanTrack.durationMs)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "LRCLIB lookup failed", e)
                    LrclibResult(null, null)
                }
            }
            val ytmDeferred = async {
                try {
                    ytmClient.fetchLyrics(track)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "YTM lookup failed", e)
                    null
                }
            }

            var winnerSynced: List<LyricLine>? = null
            var lrcPlain: String? = null
            var ytmPlain: String? = null

            val remaining = mutableSetOf("lrc", "ytm")
            while (remaining.isNotEmpty() && winnerSynced == null) {
                val (source, synced, plain) = select<Triple<String, List<LyricLine>?, String?>> {
                    if ("lrc" in remaining) {
                        lrcDeferred.onAwait { res ->
                            val parsed = res.syncedLrc?.takeIf { it.isNotBlank() }
                                ?.let { LrcParser.parse(it) }
                                ?.takeIf { lines -> lines.any { it.original.isNotBlank() } }
                            Triple("lrc", parsed, res.plainLyrics?.takeIf { it.isNotBlank() })
                        }
                    }
                    if ("ytm" in remaining) {
                        ytmDeferred.onAwait { res ->
                            val parsed = res?.syncedLines?.takeIf { lines -> lines.any { it.original.isNotBlank() } }
                            Triple("ytm", parsed, res?.plainText?.takeIf { it.isNotBlank() })
                        }
                    }
                }
                remaining.remove(source)
                if (source == "lrc") lrcPlain = plain else ytmPlain = plain
                if (synced != null) {
                    winnerSynced = synced
                }
            }

            if (winnerSynced != null) {
                lrcDeferred.cancel()
                ytmDeferred.cancel()
            }
            FetchOutcome(winnerSynced, lrcPlain, ytmPlain)
        }

        // 3. Tier 3: Graceful plain-lyrics paced fallback (prefer YTM plain, else LRCLIB plain)
        var resolvedLines: List<LyricLine>? = fetchOutcome.syncedLines
        if (resolvedLines == null) {
            val plainFallback = fetchOutcome.ytmPlain ?: fetchOutcome.lrcPlain
            if (!plainFallback.isNullOrBlank()) {
                val paced = PlainLyricsPacer.pacePlainLyrics(plainFallback, cleanTrack.durationMs)
                if (paced.any { it.original.isNotBlank() }) {
                    resolvedLines = paced
                }
            }
        }

        if (resolvedLines == null) {
            onNotFound()
            return@withContext
        }

        val isTurkishSong = TrackMetadataCleaner.isLikelyTurkish(resolvedLines)
        try {
            db.saveLyrics(cleanTrack.cacheKey, resolvedLines, hasTranslation = isTurkishSong)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Cache write failed for ${cleanTrack.cacheKey}", e)
        }

        // Show original lines immediately even on slow connections
        onOriginalReady(resolvedLines)

        // Skip redundant AI translation when the song is already Turkish
        if (isTurkishSong) return@withContext

        // 5. Whole-song contextual idiomatic AI translation
        translateAndCache(cleanTrack, resolvedLines, onTranslationReady)
    }

    private data class LrclibResult(
        val syncedLrc: String?,
        val plainLyrics: String?
    )

    private data class FetchOutcome(
        val syncedLines: List<LyricLine>?,
        val lrcPlain: String?,
        val ytmPlain: String?
    )

    private suspend fun fetchFromLrclib(
        candidates: List<Pair<String, String>>,
        durationMs: Long
    ): LrclibResult {
        val durSec = (durationMs / 1000L).coerceAtLeast(0L)
        val seenGetKeys = HashSet<String>(8)
        val seenSearchUrls = HashSet<String>(12)

        var backupPlain: String? = null
        var backupPlainDiff = Long.MAX_VALUE

        fun recordPlain(plain: String?, diff: Long) {
            if (plain.isNullOrBlank()) return
            if (backupPlain == null || diff < backupPlainDiff) {
                backupPlain = plain
                backupPlainDiff = diff
            }
        }

        // Pass 1: fast /api/get checks across top 2 candidates only
        for ((idx, candidate) in candidates.take(2).withIndex()) {
            val candArtist = candidate.first.trim()
            val candTitle = candidate.second.trim()
            if (candArtist.isEmpty() || candTitle.isEmpty()) continue

            val exactKey = "${candArtist.lowercase(Locale.ROOT)}|${candTitle.lowercase(Locale.ROOT)}"
            if (seenGetKeys.add(exactKey)) {
                val get1 = fetchLrclibGet(candArtist, candTitle, durSec)
                if (!get1.syncedLrc.isNullOrBlank()) {
                    return LrclibResult(get1.syncedLrc, backupPlain)
                }
                recordPlain(get1.plainLyrics, idx.toLong())
            }
        }

        // Pass 2: /api/search fallbacks with strict artist & title verification
        for ((idx, candidate) in candidates.take(2).withIndex()) {
            val candArtist = candidate.first.trim()
            val candTitle = candidate.second.trim()
            val primaryArtist = TrackMetadataCleaner.primaryArtist(candArtist)
            val strippedTitle = TrackMetadataCleaner.stripFeaturingAndEditions(candTitle)
            val queryArtist = primaryArtist.ifEmpty { candArtist }
            val queryTitle = strippedTitle.ifEmpty { candTitle }
            val baseRank = 20L + idx * 10L
            val filterArtist = primaryArtist.takeIf { it.isNotBlank() }
            val filterTitle = queryTitle.takeIf { it.isNotBlank() }

            if (candArtist.isNotEmpty() && candTitle.isNotEmpty()) {
                val artistEnc = URLEncoder.encode(candArtist, "UTF-8")
                val titleEnc = URLEncoder.encode(candTitle, "UTF-8")
                val url = "https://lrclib.net/api/search?track_name=$titleEnc&artist_name=$artistEnc"
                if (seenSearchUrls.add(url)) {
                    val body = executeGet(url)
                    if (body != null) {
                        val cand = pickBestLrclibCandidate(body, durSec, filterArtist = filterArtist, filterTitle = filterTitle)
                        if (!cand.syncedLrc.isNullOrBlank()) {
                            return LrclibResult(cand.syncedLrc, backupPlain)
                        }
                        recordPlain(cand.plainLyrics, baseRank)
                    }
                }
            }

            val freeQueryText = "$queryArtist $queryTitle".trim()
            if (freeQueryText.isNotEmpty()) {
                val freeQueryEnc = URLEncoder.encode(freeQueryText, "UTF-8")
                val url = "https://lrclib.net/api/search?q=$freeQueryEnc"
                if (seenSearchUrls.add(url)) {
                    val body = executeGet(url)
                    if (body != null) {
                        val cand = pickBestLrclibCandidate(body, durSec, filterArtist = filterArtist, filterTitle = filterTitle)
                        if (!cand.syncedLrc.isNullOrBlank()) {
                            return LrclibResult(cand.syncedLrc, backupPlain)
                        }
                        recordPlain(cand.plainLyrics, baseRank + 1L)
                    }
                }
            }

            if (queryTitle.isNotEmpty() && primaryArtist.isNotEmpty()) {
                val titleQueryEnc = URLEncoder.encode(queryTitle, "UTF-8")
                val url = "https://lrclib.net/api/search?q=$titleQueryEnc"
                if (seenSearchUrls.add(url)) {
                    val body = executeGet(url)
                    if (body != null) {
                        val cand = pickBestLrclibCandidate(body, durSec, filterArtist = primaryArtist, filterTitle = filterTitle)
                        if (!cand.syncedLrc.isNullOrBlank()) {
                            return LrclibResult(cand.syncedLrc, backupPlain)
                        }
                        recordPlain(cand.plainLyrics, baseRank + 2L)
                    }
                }
            }
        }

        return LrclibResult(syncedLrc = null, plainLyrics = backupPlain)
    }

    private suspend fun fetchLrclibGet(artist: String, title: String, durSec: Long): LrclibResult {
        val artistEnc = URLEncoder.encode(artist, "UTF-8")
        val titleEnc = URLEncoder.encode(title, "UTF-8")
        val getUrl = if (durSec > 0L) {
            "https://lrclib.net/api/get?artist_name=$artistEnc&track_name=$titleEnc&duration=$durSec"
        } else {
            "https://lrclib.net/api/get?artist_name=$artistEnc&track_name=$titleEnc"
        }
        val getBody = executeGet(getUrl) ?: return LrclibResult(null, null)
        return try {
            val obj = JSONObject(getBody)
            val synced = obj.optString("syncedLyrics", "").takeIf { it.isNotBlank() }
            val plain = obj.optString("plainLyrics", "").takeIf { it.isNotBlank() }
            LrclibResult(syncedLrc = synced, plainLyrics = plain)
        } catch (e: Exception) {
            Log.w(TAG, "Failed parsing /api/get response", e)
            LrclibResult(null, null)
        }
    }

    private fun pickBestLrclibCandidate(
        jsonBody: String,
        targetDurSec: Long,
        filterArtist: String?,
        filterTitle: String? = null
    ): LrclibResult {
        return try {
            val arr = JSONArray(jsonBody)
            var bestSyncedWithinWindow: Pair<Long, String>? = null
            var bestSyncedOverall: Pair<Long, String>? = null
            var bestPlainWithinWindow: Pair<Long, String>? = null
            var bestPlainOverall: Pair<Long, String>? = null
            var firstSyncedNoDur: String? = null
            var firstPlainNoDur: String? = null

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (!filterArtist.isNullOrBlank()) {
                    val candArtist = obj.optString("artistName", "")
                    if (!TrackMetadataCleaner.artistMatches(filterArtist, candArtist)) {
                        continue
                    }
                }
                if (!filterTitle.isNullOrBlank()) {
                    val candTitle = obj.optString("trackName", "")
                    if (!TrackMetadataCleaner.titleMatches(filterTitle, candTitle)) {
                        continue
                    }
                }

                val synced = obj.optString("syncedLyrics", "").takeIf { it.isNotBlank() }
                val plain = obj.optString("plainLyrics", "").takeIf { it.isNotBlank() }
                if (synced == null && plain == null) continue

                if (targetDurSec <= 0L) {
                    if (synced != null && firstSyncedNoDur == null) {
                        firstSyncedNoDur = synced
                    }
                    if (plain != null && firstPlainNoDur == null) {
                        firstPlainNoDur = plain
                    }
                    continue
                }

                val candDur = obj.optDouble("duration", -1.0).toLong()
                val diff = if (candDur > 0L) abs(candDur - targetDurSec) else Long.MAX_VALUE / 2

                if (synced != null) {
                    if (bestSyncedOverall == null || diff < bestSyncedOverall.first) {
                        bestSyncedOverall = diff to synced
                    }
                    if (diff <= 8L && (bestSyncedWithinWindow == null || diff < bestSyncedWithinWindow.first)) {
                        bestSyncedWithinWindow = diff to synced
                    }
                }
                if (plain != null) {
                    if (bestPlainOverall == null || diff < bestPlainOverall.first) {
                        bestPlainOverall = diff to plain
                    }
                    if (diff <= 8L && (bestPlainWithinWindow == null || diff < bestPlainWithinWindow.first)) {
                        bestPlainWithinWindow = diff to plain
                    }
                }
            }

            if (targetDurSec <= 0L) {
                LrclibResult(syncedLrc = firstSyncedNoDur, plainLyrics = firstPlainNoDur)
            } else {
                LrclibResult(
                    syncedLrc = bestSyncedWithinWindow?.second ?: bestSyncedOverall?.second,
                    plainLyrics = bestPlainWithinWindow?.second ?: bestPlainOverall?.second
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed parsing /api/search response", e)
            LrclibResult(null, null)
        }
    }

    private suspend fun executeGet(url: String): String? = suspendCancellableCoroutine { cont ->
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "DualLyricsOverlay/2.3 (Android)")
            .build()
        val call = lyricsHttp.newCall(req)
        cont.invokeOnCancellation {
            call.cancel()
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    if (!call.isCanceled()) {
                        Log.w(TAG, "HTTP GET failed: $url", e)
                    }
                    cont.resume(null)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val body = response.use { resp ->
                        if (resp.isSuccessful) resp.body?.string() else null
                    }
                    if (cont.isActive) {
                        cont.resume(body)
                    }
                } catch (e: CancellationException) {
                    if (cont.isActive) {
                        cont.cancel(e)
                    }
                } catch (e: Exception) {
                    if (cont.isActive) {
                        if (!call.isCanceled()) {
                            Log.w(TAG, "HTTP GET response read failed: $url", e)
                        }
                        cont.resume(null)
                    }
                }
            }
        })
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
            3. Altyazı olarak rahat okunması için her satırı özlü ve temiz tut (orijinal satırın yaklaşık 1.2 katını geçme).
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

            geminiHttp.newCall(req).execute().use { resp ->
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
