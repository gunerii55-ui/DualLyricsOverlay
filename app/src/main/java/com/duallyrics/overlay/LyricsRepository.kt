package com.duallyrics.overlay

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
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
        private const val GTX_TRANSLATE_URL =
            "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=tr&dt=t"
        private const val GTX_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        private const val BETTER_LYRICS_BASE_URL = "https://lyrics-api.boidu.dev/getLyrics"
        private const val YTM_PRIORITY_TIMEOUT_MS = 4_000L
        private const val BETTER_LYRICS_TIMEOUT_MS = 2_500L
        private const val YTM_LATE_FALLBACK_TIMEOUT_MS = 8_000L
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

        internal fun pickBestLrclibCandidate(
            jsonBody: String,
            targetDurSec: Long,
            filterArtist: String?,
            filterTitle: String? = null
        ): LrclibResult {
            return try {
                val arr = JSONArray(jsonBody)
                var bestSynced3s: Pair<Long, String>? = null
                var bestSynced10s: Pair<Long, String>? = null
                var bestPlain10s: Pair<Long, String>? = null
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

                    // Strict synced duration guard: reject synced LRC candidates with diff > 10s
                    if (synced != null) {
                        if (diff <= 3L && (bestSynced3s == null || diff < bestSynced3s.first)) {
                            bestSynced3s = diff to synced
                        } else if (diff <= 10L && (bestSynced10s == null || diff < bestSynced10s.first)) {
                            bestSynced10s = diff to synced
                        }
                    }
                    if (plain != null) {
                        if (bestPlainOverall == null || diff < bestPlainOverall.first) {
                            bestPlainOverall = diff to plain
                        }
                        if (diff <= 10L && (bestPlain10s == null || diff < bestPlain10s.first)) {
                            bestPlain10s = diff to plain
                        }
                    }
                }

                if (targetDurSec <= 0L) {
                    LrclibResult(syncedLrc = firstSyncedNoDur, plainLyrics = firstPlainNoDur)
                } else {
                    LrclibResult(
                        syncedLrc = bestSynced3s?.second ?: bestSynced10s?.second,
                        plainLyrics = bestPlain10s?.second ?: bestPlainOverall?.second
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed parsing /api/search response", e)
                LrclibResult(null, null)
            }
        }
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
    private val gtxHttp = geminiHttp.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()
    private val ytmClient = YouTubeMusicLyricsClient(lyricsHttp)

    suspend fun loadTrackLyrics(
        track: TrackInfo,
        onOriginalReady: (List<LyricLine>) -> Unit,
        onTranslationReady: (List<LyricLine>) -> Unit,
        onNotFound: () -> Unit = {},
        needTranslation: Boolean = true,
        onSyncStatus: (Boolean) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        val candidates = TrackMetadataCleaner.extractSearchCandidates(track.title, track.artist)
        val primaryCandidate = candidates.first()
        val cleanTrack = track.copy(artist = primaryCandidate.first, title = primaryCandidate.second)

        // 1. Offline SQLite cache (0ms)
        val cached = try {
            db.getLyrics(cleanTrack.cacheKey)?.takeIf { c -> c.lines.any { it.original.isNotBlank() } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Cache read failed for ${cleanTrack.cacheKey}", e)
            null
        }

        if (cached != null) {
            val lines = cached.lines
            val level = cached.translationLevel
            val isSynced = cached.isSynced
            val isTurkish = TrackMetadataCleaner.isLikelyTurkish(lines)
            onSyncStatus(isSynced)
            if (level >= LyricsCacheDb.LEVEL_AUTO_FREE) {
                onOriginalReady(lines)
                onTranslationReady(lines)
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val apiKey = prefs.getString(KEY_GEMINI_API_KEY, "")?.trim().orEmpty()
                if (needTranslation && !isTurkish && level == LyricsCacheDb.LEVEL_AUTO_FREE && apiKey.isNotBlank()) {
                    translateAndCache(
                        track = cleanTrack,
                        lines = lines,
                        onTranslationReady = onTranslationReady,
                        needTranslation = true,
                        geminiOnlyUpgrade = true,
                        isSynced = isSynced
                    )
                }
                return@withContext
            }

            onOriginalReady(lines)
            if (needTranslation && !isTurkish) {
                translateAndCache(
                    track = cleanTrack,
                    lines = lines,
                    onTranslationReady = onTranslationReady,
                    needTranslation = true,
                    isSynced = isSynced
                )
            }
            return@withContext
        }

        // 2. 3-way parallel synced waterfall: YTM -> Better Lyrics (Apple TTML) -> LRCLIB (<=10s)
        val fetchOutcome = supervisorScope {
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
            val betterLyricsDeferred = async {
                try {
                    fetchFromBetterLyrics(candidates, cleanTrack.durationMs)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Better Lyrics lookup failed", e)
                    null
                }
            }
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

            // Tier 1 (Primary): YouTube Music timedLyricsData (exact audio master sync)
            val ytmRes = withTimeoutOrNull(YTM_PRIORITY_TIMEOUT_MS) {
                ytmDeferred.await()
            }
            val ytmSynced = ytmRes?.syncedLines?.takeIf { lines -> lines.any { it.original.isNotBlank() } }
            val ytmPlain = ytmRes?.plainText?.takeIf { it.isNotBlank() }

            if (ytmSynced != null) {
                betterLyricsDeferred.cancel()
                lrcDeferred.cancel()
                return@supervisorScope FetchOutcome(
                    syncedLines = ytmSynced,
                    lrcPlain = null,
                    ytmPlain = null
                )
            }

            // Tier 2 (Studio Fallback): Better Lyrics Apple Music TTML
            val betterSynced = withTimeoutOrNull(BETTER_LYRICS_TIMEOUT_MS) {
                betterLyricsDeferred.await()
            }?.takeIf { lines -> lines.any { it.original.isNotBlank() } }

            if (betterSynced != null) {
                lrcDeferred.cancel()
                ytmDeferred.cancel()
                return@supervisorScope FetchOutcome(
                    syncedLines = betterSynced,
                    lrcPlain = null,
                    ytmPlain = ytmPlain
                )
            }

            // Tier 3 (Community Fallback): LRCLIB with strict <=10s duration guard
            val lrcRes = try {
                lrcDeferred.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "LRCLIB await failed", e)
                LrclibResult(null, null)
            }
            val lrcSynced = lrcRes.syncedLrc?.takeIf { it.isNotBlank() }
                ?.let { LrcParser.parse(it) }
                ?.takeIf { lines -> lines.any { it.original.isNotBlank() } }
            val lrcPlain = lrcRes.plainLyrics?.takeIf { it.isNotBlank() }

            if (lrcSynced != null) {
                betterLyricsDeferred.cancel()
                ytmDeferred.cancel()
                return@supervisorScope FetchOutcome(
                    syncedLines = lrcSynced,
                    lrcPlain = lrcPlain,
                    ytmPlain = ytmPlain
                )
            }

            // Late YTM fallback only if YTM timed out at 4s and no other synced source hit
            val lateYtmRes = if (ytmRes == null && ytmDeferred.isActive) {
                Log.w(TAG, "YTM timed out at ${YTM_PRIORITY_TIMEOUT_MS}ms for ${cleanTrack.cacheKey}; awaiting late fallback")
                withTimeoutOrNull(YTM_LATE_FALLBACK_TIMEOUT_MS) {
                    ytmDeferred.await()
                }
            } else {
                null
            }
            betterLyricsDeferred.cancel()
            ytmDeferred.cancel()
            val lateYtmSynced = lateYtmRes?.syncedLines?.takeIf { lines -> lines.any { it.original.isNotBlank() } }
            val finalYtmPlain = ytmPlain ?: lateYtmRes?.plainText?.takeIf { it.isNotBlank() }
            if (lateYtmSynced == null && finalYtmPlain == null && lrcPlain == null) {
                Log.w(
                    TAG,
                    "All tiers empty for ${cleanTrack.cacheKey}: ytmResNull=${ytmRes == null} lateYtmNull=${lateYtmRes == null} betterNull=${betterSynced == null} lrcSyncedNull=${lrcSynced == null}"
                )
            }

            FetchOutcome(
                syncedLines = lateYtmSynced,
                lrcPlain = lrcPlain,
                ytmPlain = finalYtmPlain
            )
        }

        // 3. Tier 3: Graceful plain-lyrics weighted pacing fallback (prefer YTM plain, else LRCLIB plain)
        var resolvedLines: List<LyricLine>? = fetchOutcome.syncedLines
        val isSynced = resolvedLines != null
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
            Log.w(
                TAG,
                "Lyrics not found for ${cleanTrack.cacheKey} (mediaId=${track.mediaId}, ytmPlain=${fetchOutcome.ytmPlain != null}, lrcPlain=${fetchOutcome.lrcPlain != null})"
            )
            onNotFound()
            return@withContext
        }

        val isTurkishSong = TrackMetadataCleaner.isLikelyTurkish(resolvedLines)
        try {
            db.saveLyrics(
                trackKey = cleanTrack.cacheKey,
                lines = resolvedLines,
                translationLevel = if (isTurkishSong) {
                    LyricsCacheDb.LEVEL_AI_OR_TURKISH
                } else {
                    LyricsCacheDb.LEVEL_NONE
                },
                isSynced = isSynced
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Cache write failed for ${cleanTrack.cacheKey}", e)
        }

        // Report sync precision and show original lines immediately even on slow connections
        onSyncStatus(isSynced)
        onOriginalReady(resolvedLines)

        // Skip redundant translation when the song is already Turkish or disabled
        if (isTurkishSong || !needTranslation) return@withContext

        // 5. Whole-song translation (Gemini AI if key set, automatic free GTX fallback)
        translateAndCache(
            track = cleanTrack,
            lines = resolvedLines,
            onTranslationReady = onTranslationReady,
            needTranslation = true,
            isSynced = isSynced
        )
    }

    internal data class LrclibResult(
        val syncedLrc: String?,
        val plainLyrics: String?
    )

    private data class FetchOutcome(
        val syncedLines: List<LyricLine>?,
        val lrcPlain: String?,
        val ytmPlain: String?
    )

    private suspend fun fetchFromBetterLyrics(
        candidates: List<Pair<String, String>>,
        durationMs: Long
    ): List<LyricLine>? {
        val durSec = (durationMs / 1000L).coerceAtLeast(0L)
        val seenKeys = HashSet<String>(4)
        for (candidate in candidates.take(2)) {
            val candArtist = candidate.first.trim()
            val candTitle = candidate.second.trim()
            if (candArtist.isEmpty() || candTitle.isEmpty()) continue
            val key = "${candArtist.lowercase(Locale.ROOT)}|${candTitle.lowercase(Locale.ROOT)}"
            if (!seenKeys.add(key)) continue

            val titleEnc = URLEncoder.encode(candTitle, "UTF-8").replace("+", "%20")
            val artistEnc = URLEncoder.encode(candArtist, "UTF-8").replace("+", "%20")
            val url = if (durSec > 0L) {
                "$BETTER_LYRICS_BASE_URL?s=$titleEnc&a=$artistEnc&d=$durSec"
            } else {
                "$BETTER_LYRICS_BASE_URL?s=$titleEnc&a=$artistEnc"
            }
            val body = executeGet(url) ?: continue
            val parsed = TtmlLyricsParser.parse(body)
            if (parsed.any { it.original.isNotBlank() }) {
                return parsed
            }
        }
        return null
    }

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
            val candDur = obj.optDouble("duration", -1.0).toLong()
            val validSynced = if (durSec > 0L && candDur > 0L && abs(candDur - durSec) > 10L) {
                null
            } else {
                synced
            }
            LrclibResult(syncedLrc = validSynced, plainLyrics = plain)
        } catch (e: Exception) {
            Log.w(TAG, "Failed parsing /api/get response", e)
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

    private data class HttpPostResponse(
        val code: Int,
        val body: String,
        val isSuccessful: Boolean
    )

    private suspend fun executePost(
        client: OkHttpClient,
        url: String,
        body: RequestBody,
        userAgent: String? = null
    ): HttpPostResponse? = suspendCancellableCoroutine { cont ->
        val builder = Request.Builder()
            .url(url)
            .post(body)
        if (!userAgent.isNullOrBlank()) {
            builder.header("User-Agent", userAgent)
        }
        val call = client.newCall(builder.build())
        cont.invokeOnCancellation {
            call.cancel()
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    if (!call.isCanceled()) {
                        Log.w(TAG, "HTTP POST failed: $url", e)
                    }
                    cont.resume(null)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use { resp ->
                        HttpPostResponse(
                            code = resp.code,
                            body = resp.body?.string().orEmpty(),
                            isSuccessful = resp.isSuccessful
                        )
                    }
                    if (cont.isActive) {
                        cont.resume(result)
                    }
                } catch (e: CancellationException) {
                    if (cont.isActive) {
                        cont.cancel(e)
                    }
                } catch (e: Exception) {
                    if (cont.isActive) {
                        if (!call.isCanceled()) {
                            Log.w(TAG, "HTTP POST response read failed: $url", e)
                        }
                        cont.resume(null)
                    }
                }
            }
        })
    }

    private suspend fun translateAndCache(
        track: TrackInfo,
        lines: List<LyricLine>,
        onTranslationReady: (List<LyricLine>) -> Unit,
        needTranslation: Boolean = true,
        geminiOnlyUpgrade: Boolean = false,
        isSynced: Boolean = true
    ) {
        if (!needTranslation) return
        if (lines.none { it.original.isNotBlank() }) return

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val apiKey = prefs.getString(KEY_GEMINI_API_KEY, "")?.trim().orEmpty()

        if (apiKey.isNotBlank()) {
            val geminiMerged = translateWithGemini(track, lines, apiKey)
            if (geminiMerged != null) {
                try {
                    db.saveLyrics(
                        trackKey = track.cacheKey,
                        lines = geminiMerged,
                        translationLevel = LyricsCacheDb.LEVEL_AI_OR_TURKISH,
                        isSynced = isSynced
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed saving Gemini translations to cache", e)
                }
                onTranslationReady(geminiMerged)
                return
            }
        }

        if (geminiOnlyUpgrade) return

        val gtxMerged = translateWithFreeGtx(lines)
        if (gtxMerged != null) {
            try {
                db.saveLyrics(
                    trackKey = track.cacheKey,
                    lines = gtxMerged,
                    translationLevel = LyricsCacheDb.LEVEL_AUTO_FREE,
                    isSynced = isSynced
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed saving GTX translations to cache", e)
            }
            onTranslationReady(gtxMerged)
        } else {
            Log.w(TAG, "Auto GTX translation produced no translations for ${track.cacheKey}")
        }
    }

    private suspend fun translateWithFreeGtx(lines: List<LyricLine>): List<LyricLine>? {
        val rawOriginals = lines.map { it.original.trim() }.filter { it.isNotEmpty() }
        if (rawOriginals.isEmpty()) return null

        val chunks = GtxTranslateParser.chunkUniqueLines(rawOriginals)
        if (chunks.isEmpty()) return null

        val translations = HashMap<String, String>(rawOriginals.size)
        for (chunk in chunks) {
            translateGtxChunkRecursive(chunk, translations)
        }
        if (translations.isEmpty()) return null

        val merged = lines.map { line ->
            val key = line.original.trim()
            val tr = if (key.isEmpty()) {
                null
            } else {
                translations[key]?.takeIf {
                    it.isNotEmpty() && !it.equals(key, ignoreCase = true)
                }
            }
            line.copy(turkish = tr)
        }

        return merged.takeIf { list -> list.any { !it.turkish.isNullOrBlank() } }
    }

    private suspend fun translateGtxChunkRecursive(
        chunk: List<String>,
        outMap: MutableMap<String, String>
    ) {
        if (chunk.isEmpty()) return
        val translatedText = requestGtxTranslation(chunk.joinToString("\n")) ?: return
        val outLines = translatedText
            .replace("\r\n", "\n")
            .trim('\r', '\n')
            .split('\n')
            .map { it.trim() }

        if (outLines.size == chunk.size) {
            for (i in chunk.indices) {
                val src = chunk[i]
                val dst = outLines[i]
                if (dst.isNotEmpty() && !dst.equals(src, ignoreCase = true)) {
                    outMap[src] = dst
                }
            }
            return
        }

        if (chunk.size == 1) {
            val joined = outLines.filter { it.isNotEmpty() }.joinToString(" ").trim()
            val src = chunk[0]
            if (joined.isNotEmpty() && !joined.equals(src, ignoreCase = true)) {
                outMap[src] = joined
            }
            return
        }

        Log.w(TAG, "GTX line count mismatch (${outLines.size} != ${chunk.size}); splitting chunk")
        val mid = chunk.size / 2
        translateGtxChunkRecursive(chunk.subList(0, mid), outMap)
        translateGtxChunkRecursive(chunk.subList(mid, chunk.size), outMap)
    }

    private suspend fun requestGtxTranslation(text: String): String? {
        if (text.isBlank()) return null
        val formBody = FormBody.Builder()
            .add("q", text)
            .build()
        val resp = executePost(
            client = gtxHttp,
            url = GTX_TRANSLATE_URL,
            body = formBody,
            userAgent = GTX_USER_AGENT
        ) ?: return null

        if (!resp.isSuccessful) {
            Log.w(TAG, "GTX HTTP ${resp.code}")
            return null
        }

        val parsed = GtxTranslateParser.parseTranslatedText(resp.body)
        if (parsed == null) {
            Log.w(TAG, "Failed parsing GTX translation payload")
        }
        return parsed
    }

    private suspend fun translateWithGemini(
        track: TrackInfo,
        lines: List<LyricLine>,
        apiKey: String
    ): List<LyricLine>? {
        val numberedInput = JSONArray()
        lines.forEachIndexed { idx, line ->
            if (line.original.isNotBlank()) {
                numberedInput.put(JSONObject().put("i", idx).put("text", line.original))
            }
        }
        if (numberedInput.length() == 0) return null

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

        val inputJson = numberedInput.toString()

        for ((model, supportsThinkingConfig) in MODEL_WATERFALL) {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val payload = buildGeminiPayload(
                systemText = systemText,
                inputJson = inputJson,
                responseSchema = responseSchema,
                safetySettings = safetySettings,
                includeThinkingConfig = supportsThinkingConfig
            )

            var result = callGeminiOnce(url, payload, lines)
            if (supportsThinkingConfig && result is GeminiCallResult.RetryNextModel && result.code == 400) {
                Log.w(TAG, "Model $model returned HTTP 400 with thinkingConfig; retrying without thinkingConfig")
                val fallbackPayload = buildGeminiPayload(
                    systemText = systemText,
                    inputJson = inputJson,
                    responseSchema = responseSchema,
                    safetySettings = safetySettings,
                    includeThinkingConfig = false
                )
                result = callGeminiOnce(url, fallbackPayload, lines)
            }

            when (result) {
                is GeminiCallResult.Success -> return result.merged
                is GeminiCallResult.RetryNextModel -> {
                    Log.w(TAG, "Model $model returned HTTP ${result.code}, trying next model")
                    continue
                }
                is GeminiCallResult.AuthFailure -> {
                    Log.w(TAG, "Model $model returned HTTP ${result.code} (auth error), falling back to free GTX")
                    return null
                }
                is GeminiCallResult.Failed -> {
                    Log.w(TAG, "Model $model failed (${result.reason}), trying next model")
                    continue
                }
            }
        }
        return null
    }

    private fun buildGeminiPayload(
        systemText: String,
        inputJson: String,
        responseSchema: JSONObject,
        safetySettings: JSONArray,
        includeThinkingConfig: Boolean
    ): String {
        val generationConfig = JSONObject().apply {
            put("responseMimeType", "application/json")
            put("responseSchema", responseSchema)
            put("temperature", 0.25)
            if (includeThinkingConfig) {
                put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
            }
        }

        return JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", systemText))
                )
            )
            put(
                "contents",
                JSONObject().put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put("text", inputJson)
                    )
                ).let { JSONArray().put(it) }
            )
            put("generationConfig", generationConfig)
            put("safetySettings", safetySettings)
        }.toString()
    }

    private sealed class GeminiCallResult {
        data class Success(val merged: List<LyricLine>) : GeminiCallResult()
        data class RetryNextModel(val code: Int) : GeminiCallResult()
        data class AuthFailure(val code: Int) : GeminiCallResult()
        data class Failed(val reason: String) : GeminiCallResult()
    }

    private suspend fun callGeminiOnce(
        url: String,
        bodyJson: String,
        originalLines: List<LyricLine>
    ): GeminiCallResult {
        return try {
            val resp = executePost(
                client = geminiHttp,
                url = url,
                body = bodyJson.toRequestBody(JSON_MEDIA_TYPE)
            ) ?: return GeminiCallResult.Failed("Network error")

            if (!resp.isSuccessful) {
                return when (resp.code) {
                    400, 404, 429, 503 -> GeminiCallResult.RetryNextModel(resp.code)
                    401, 403 -> GeminiCallResult.AuthFailure(resp.code)
                    else -> GeminiCallResult.Failed("HTTP ${resp.code}")
                }
            }

            val bodyStr = resp.body
            if (bodyStr.isBlank()) return GeminiCallResult.Failed("Empty body")

            val root = JSONObject(bodyStr)
            val candidates = root.optJSONArray("candidates")
            if (candidates == null || candidates.length() == 0) {
                return GeminiCallResult.Failed("No candidates returned")
            }

            val parts = candidates.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
            if (parts == null || parts.length() == 0) {
                return GeminiCallResult.Failed("No content parts")
            }

            val textOut = parts.optJSONObject(0)?.optString("text", "").orEmpty()
            val trMap = GeminiResponseParser.parseTranslations(textOut)
            if (trMap.isEmpty()) {
                return GeminiCallResult.Failed("Parsed empty translation map")
            }

            val merged = originalLines.mapIndexed { idx, line ->
                val candidateTr = trMap[idx]?.trim()
                val usefulTr = candidateTr?.takeIf {
                    it.isNotEmpty() && !it.equals(line.original.trim(), ignoreCase = true)
                }
                line.copy(turkish = usefulTr)
            }

            if (merged.none { !it.turkish.isNullOrBlank() }) {
                return GeminiCallResult.Failed("No distinct Turkish lines produced")
            }

            GeminiCallResult.Success(merged)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Gemini call failed", e)
            GeminiCallResult.Failed(e.message ?: "Parse or network error")
        }
    }

    fun getTrackSyncOffset(trackKey: String): Long = try {
        db.getTrackSyncOffset(trackKey)
    } catch (e: Exception) {
        Log.w(TAG, "Failed reading track sync offset for $trackKey", e)
        0L
    }

    fun saveTrackSyncOffset(trackKey: String, offsetMs: Long) {
        try {
            db.saveTrackSyncOffset(trackKey, offsetMs)
        } catch (e: Exception) {
            Log.w(TAG, "Failed saving track sync offset for $trackKey", e)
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
