package com.duallyrics.overlay

import android.util.Log
import kotlinx.coroutines.CancellationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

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

        private const val WEB_REMIX_VERSION = "1.20250101.01.00"
        private const val ANDROID_MUSIC_VERSION = "7.29.52"
        private const val ANDROID_SDK_VERSION = 34
        private const val SONGS_FILTER_PARAMS = "EgWKAQIIAWoKEAMQBBAJEAoQBQ%3D%3D"

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val WEB_REMIX_HEADERS = mapOf(
            "Origin" to "https://music.youtube.com",
            "Referer" to "https://music.youtube.com/",
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        )

        private val ANDROID_MUSIC_HEADERS = mapOf(
            "X-YouTube-Client-Name" to "21",
            "X-YouTube-Client-Version" to ANDROID_MUSIC_VERSION,
            "User-Agent" to "com.google.android.apps.youtube.music/$ANDROID_MUSIC_VERSION (Linux; U; Android 14)"
        )
    }

    fun fetchLyrics(track: TrackInfo): YtmLyricsResult? {
        val directVideoId = track.mediaId?.takeIf { TrackMetadataCleaner.isValidYouTubeVideoId(it) }
        var browseId: String? = null

        if (directVideoId != null) {
            browseId = fetchLyricsBrowseId(directVideoId)
        }

        if (browseId == null) {
            val searchedVideoId = searchVideoId(track)
            if (searchedVideoId != null && searchedVideoId != directVideoId) {
                browseId = fetchLyricsBrowseId(searchedVideoId)
            }
        }

        if (browseId == null) {
            return null
        }

        return fetchBrowseLyrics(browseId)
    }

    private fun searchVideoId(track: TrackInfo): String? {
        val query = "${track.artist} ${track.title}".trim()
        if (query.isEmpty()) return null

        val filteredId = executeSearch(query, useSongsFilter = true)
        if (filteredId != null) return filteredId

        return executeSearch(query, useSongsFilter = false)
    }

    private fun executeSearch(query: String, useSongsFilter: Boolean): String? {
        val payload = JSONObject().apply {
            put("context", buildWebRemixContext())
            put("query", query)
            if (useSongsFilter) {
                put("params", SONGS_FILTER_PARAMS)
            }
        }
        val body = executePost(SEARCH_URL, payload.toString(), WEB_REMIX_HEADERS) ?: return null
        return YouTubeTimedLyricsParser.extractVideoId(body)
    }

    private fun fetchLyricsBrowseId(videoId: String): String? {
        val payload = JSONObject().apply {
            put("context", buildAndroidMusicContext())
            put("videoId", videoId)
        }
        val body = executePost(NEXT_URL, payload.toString(), ANDROID_MUSIC_HEADERS) ?: return null
        return YouTubeTimedLyricsParser.extractLyricsBrowseId(body)
    }

    private fun fetchBrowseLyrics(browseId: String): YtmLyricsResult? {
        val payload = JSONObject().apply {
            put("context", buildAndroidMusicContext())
            put("browseId", browseId)
        }
        val body = executePost(BROWSE_URL, payload.toString(), ANDROID_MUSIC_HEADERS) ?: return null

        val timedLines = YouTubeTimedLyricsParser.parseTimedLyrics(body)
        if (timedLines.any { it.original.isNotBlank() }) {
            return YtmLyricsResult(syncedLines = timedLines, plainText = null)
        }

        val plainText = YouTubeTimedLyricsParser.parsePlainLyrics(body)
        if (!plainText.isNullOrBlank()) {
            return YtmLyricsResult(syncedLines = null, plainText = plainText)
        }

        return null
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

    private fun executePost(
        url: String,
        bodyJson: String,
        headers: Map<String, String>
    ): String? {
        return try {
            val builder = Request.Builder()
                .url(url)
                .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            for ((name, value) in headers) {
                builder.header(name, value)
            }
            http.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "InnerTube POST returned HTTP ${resp.code}: $url")
                    null
                } else {
                    resp.body?.string()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "InnerTube POST failed: $url", e)
            null
        }
    }
}
