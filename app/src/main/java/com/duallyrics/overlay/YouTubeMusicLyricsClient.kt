package com.duallyrics.overlay

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.resume

data class YtmLyricsResult(
    val syncedLines: List<LyricLine>?,
    val plainText: String?
)

class YouTubeMusicLyricsClient(private val http: OkHttpClient) {

    companion object {
        private const val TAG = "DualLyricsYtm"
        private const val SEARCH_URL = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false"
        private const val NEXT_URL = "https://music.youtube.com/youtubei/v1/next?prettyPrint=false"
        private const val BROWSE_URL = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false"

        private const val WEB_REMIX_VERSION = "1.20260401.01.00"
        private const val ANDROID_MUSIC_VERSION = "7.29.52"
        private const val ANDROID_SDK_VERSION = 34
        private const val SONGS_FILTER_PARAMS = "EgWKAQIIAWoKEAMQBBAJEAoQBQ%3D%3D"
        private const val MAX_VIDEO_ID_CANDIDATES = 5

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val WEB_REMIX_HEADERS = mapOf(
            "Origin" to "https://music.youtube.com",
            "Referer" to "https://music.youtube.com/",
            "Cookie" to "SOCS=CAI",
            "Accept-Language" to "en-US,en;q=0.9,tr;q=0.8",
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        )

        private val ANDROID_MUSIC_HEADERS = mapOf(
            "X-YouTube-Client-Name" to "21",
            "X-YouTube-Client-Version" to ANDROID_MUSIC_VERSION,
            "User-Agent" to "com.google.android.apps.youtube.music/$ANDROID_MUSIC_VERSION (Linux; U; Android 14)"
        )
    }

    suspend fun fetchLyrics(track: TrackInfo): YtmLyricsResult? {
        val directVideoId = TrackMetadataCleaner.extractYouTubeVideoId(track.mediaId)
        val checkedVideoIds = LinkedHashSet<String>(MAX_VIDEO_ID_CANDIDATES)
        var backupPlain: String? = null

        if (directVideoId != null) {
            checkedVideoIds.add(directVideoId)
            val directResult = fetchLyricsForVideoId(directVideoId)
            if (directResult?.syncedLines != null && directResult.syncedLines.any { it.original.isNotBlank() }) {
                return directResult
            }
            if (!directResult?.plainText.isNullOrBlank()) {
                // Exact playing track on YTM already provided official plain lyrics;
                // return immediately instead of wasting seconds downloading extra candidates.
                return directResult
            }
            Log.w(TAG, "directVideoId=$directVideoId yielded no lyrics; falling back to search")
        }

        if (checkedVideoIds.size < MAX_VIDEO_ID_CANDIDATES) {
            val candidates = TrackMetadataCleaner.extractSearchCandidates(track.title, track.artist)
            val searchedIds = searchVideoIds(
                candidates = candidates,
                limit = MAX_VIDEO_ID_CANDIDATES,
                expectedDurationMs = track.durationMs
            )
            var extraChecksAfterPlain = 0
            for (videoId in searchedIds) {
                if (checkedVideoIds.size >= MAX_VIDEO_ID_CANDIDATES) break
                if (!checkedVideoIds.add(videoId)) continue

                val result = fetchLyricsForVideoId(videoId)
                if (result?.syncedLines != null && result.syncedLines.any { it.original.isNotBlank() }) {
                    return result
                }
                if (backupPlain == null && !result?.plainText.isNullOrBlank()) {
                    backupPlain = result?.plainText
                    continue
                }
                if (backupPlain != null) {
                    extraChecksAfterPlain++
                    if (extraChecksAfterPlain >= 1) break
                }
            }
        }

        return backupPlain?.let { YtmLyricsResult(syncedLines = null, plainText = it) }
    }

    private suspend fun fetchLyricsForVideoId(videoId: String): YtmLyricsResult? {
        val browseId = fetchLyricsBrowseId(videoId) ?: return null
        return fetchBrowseLyrics(browseId)
    }

    private suspend fun searchVideoIds(
        candidates: List<Pair<String, String>>,
        limit: Int = MAX_VIDEO_ID_CANDIDATES,
        expectedDurationMs: Long = 0L
    ): List<String> {
        val collected = LinkedHashSet<String>(limit)
        for (candidate in candidates.take(2)) {
            val candArtist = candidate.first.trim()
            val candTitle = candidate.second.trim()
            val query = "$candArtist $candTitle".trim()
            if (query.isEmpty()) continue

            val filteredIds = executeSearch(
                query = query,
                expectedTitle = candTitle,
                expectedArtist = candArtist,
                useSongsFilter = true,
                limit = limit,
                expectedDurationMs = expectedDurationMs
            )
            for (id in filteredIds) {
                collected.add(id)
                if (collected.size >= limit) return collected.toList()
            }

            if (collected.size < limit) {
                val unfilteredIds = executeSearch(
                    query = query,
                    expectedTitle = candTitle,
                    expectedArtist = candArtist,
                    useSongsFilter = false,
                    limit = limit,
                    expectedDurationMs = expectedDurationMs
                )
                for (id in unfilteredIds) {
                    collected.add(id)
                    if (collected.size >= limit) return collected.toList()
                }
            }
        }
        return collected.toList()
    }

    private suspend fun executeSearch(
        query: String,
        expectedTitle: String,
        expectedArtist: String,
        useSongsFilter: Boolean,
        limit: Int,
        expectedDurationMs: Long = 0L
    ): List<String> {
        val payload = JSONObject().apply {
            put("context", buildWebRemixContext())
            put("query", query)
            if (useSongsFilter) {
                put("params", SONGS_FILTER_PARAMS)
            }
        }
        val body = executePost(SEARCH_URL, payload.toString(), WEB_REMIX_HEADERS) ?: return emptyList()
        val ids = YouTubeTimedLyricsParser.extractSearchCandidates(
            searchJson = body,
            expectedTitle = expectedTitle,
            expectedArtist = expectedArtist,
            limit = limit,
            expectedDurationMs = expectedDurationMs
        )
        if (ids.isEmpty()) {
            val hasVid = body.contains("videoId")
            Log.w(TAG, "No search match for query='$query' songsFilter=$useSongsFilter len=${body.length} hasVid=$hasVid")
        }
        return ids
    }

    private suspend fun fetchLyricsBrowseId(videoId: String): String? {
        // WEB_REMIX /next is ~20KB (~0.4s) vs ANDROID_MUSIC /next at ~3.1MB (slow/timeout-prone on emulators).
        val webPayload = JSONObject().apply {
            put("context", buildWebRemixContext())
            put("videoId", videoId)
        }
        val webBody = executePost(NEXT_URL, webPayload.toString(), WEB_REMIX_HEADERS)
        if (webBody != null) {
            val webBrowseId = YouTubeTimedLyricsParser.extractLyricsBrowseId(webBody)
            if (webBrowseId != null) return webBrowseId
        }

        val amPayload = JSONObject().apply {
            put("context", buildAndroidMusicContext())
            put("videoId", videoId)
        }
        val amBody = executePost(NEXT_URL, amPayload.toString(), ANDROID_MUSIC_HEADERS)
        val amBrowseId = amBody?.let { YouTubeTimedLyricsParser.extractLyricsBrowseId(it) }
        if (amBrowseId == null) {
            Log.w(
                TAG,
                "No MPLYt browseId for videoId=$videoId (webLen=${webBody?.length ?: -1}, amLen=${amBody?.length ?: -1})"
            )
        }
        return amBrowseId
    }

    private suspend fun fetchBrowseLyrics(browseId: String): YtmLyricsResult? {
        val amPayload = JSONObject().apply {
            put("context", buildAndroidMusicContext())
            put("browseId", browseId)
        }
        var amPlainBackup: String? = null
        val amBody = executePost(BROWSE_URL, amPayload.toString(), ANDROID_MUSIC_HEADERS)
        if (amBody != null) {
            val timedLines = YouTubeTimedLyricsParser.parseTimedLyrics(amBody)
            if (timedLines.any { it.original.isNotBlank() }) {
                return YtmLyricsResult(syncedLines = timedLines, plainText = null)
            }
            amPlainBackup = YouTubeTimedLyricsParser.parsePlainLyrics(amBody)
        }

        // Prefer WEB_REMIX /browse musicDescriptionShelfRenderer (preserves stanza breaks);
        // fall back to ANDROID_MUSIC untimed timedLyricsData if WEB_REMIX is gated or empty.
        val webPayload = JSONObject().apply {
            put("context", buildWebRemixContext())
            put("browseId", browseId)
        }
        val webBody = executePost(BROWSE_URL, webPayload.toString(), WEB_REMIX_HEADERS)
        val webPlain = webBody?.let { YouTubeTimedLyricsParser.parsePlainLyrics(it) }
        if (!webPlain.isNullOrBlank()) {
            return YtmLyricsResult(syncedLines = null, plainText = webPlain)
        }

        val fallback = amPlainBackup?.takeIf { it.isNotBlank() }?.let {
            YtmLyricsResult(syncedLines = null, plainText = it)
        }
        if (fallback == null) {
            val amHasTimed = amBody?.contains("timedLyricsData") == true
            Log.w(
                TAG,
                "No lyrics parsed for browseId=$browseId (amLen=${amBody?.length ?: -1}, amHasTimed=$amHasTimed, webLen=${webBody?.length ?: -1})"
            )
        }
        return fallback
    }

    private fun buildWebRemixContext(): JSONObject {
        return JSONObject().put(
            "client",
            JSONObject()
                .put("clientName", "WEB_REMIX")
                .put("clientVersion", WEB_REMIX_VERSION)
                .put("hl", "en")
                .put("gl", "TR")
        )
    }

    private fun buildAndroidMusicContext(): JSONObject {
        return JSONObject().put(
            "client",
            JSONObject()
                .put("clientName", "ANDROID_MUSIC")
                .put("clientVersion", ANDROID_MUSIC_VERSION)
                .put("androidSdkVersion", ANDROID_SDK_VERSION)
                .put("hl", "en")
                .put("gl", "TR")
        )
    }

    private suspend fun executePost(
        url: String,
        bodyJson: String,
        headers: Map<String, String>
    ): String? = suspendCancellableCoroutine { cont ->
        val builder = Request.Builder()
            .url(url)
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
        for ((name, value) in headers) {
            builder.header(name, value)
        }
        val call = http.newCall(builder.build())
        cont.invokeOnCancellation {
            call.cancel()
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    if (!call.isCanceled()) {
                        Log.w(TAG, "InnerTube POST failed: $url", e)
                    }
                    cont.resume(null)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val body = response.use { resp ->
                        if (!resp.isSuccessful) {
                            val errSnippet = resp.body?.string()?.take(160)?.replace('\n', ' ').orEmpty()
                            Log.w(TAG, "InnerTube POST returned HTTP ${resp.code}: $url body=$errSnippet")
                            null
                        } else {
                            resp.body?.string()
                        }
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
                            Log.w(TAG, "InnerTube POST response read failed: $url", e)
                        }
                        cont.resume(null)
                    }
                }
            }
        })
    }
}
