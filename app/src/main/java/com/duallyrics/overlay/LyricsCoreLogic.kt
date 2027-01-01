package com.duallyrics.overlay

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

object TrackMetadataCleaner {

    private val albumSeparatorRegex = Regex("""\s*[•·]\s*.*$""")
    private val titleBracketNoiseRegex = Regex(
        """\s*[\(\[]\s*(?:official\s*(?:music\s*)?(?:video|audio|lyric\s*video|lyrics|hd\s*video|4k\s*video|mv)|lyric\s*video|lyrics|audio|hd|4k|hq|remaster(?:ed)?(?:\s*\d{4})?|music\s*video)\s*[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val titleDashNoiseRegex = Regex(
        """\s*[-–—]\s*(?:remaster(?:ed)?(?:\s*\d{4})?|official\s*(?:music\s*)?(?:video|audio|lyric\s*video))\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val bracketedFeatRegex = Regex(
        """\s*[\(\[]\s*(?:(?:feat|ft|prod)\.|\b(?:feat|ft|featuring|with|prod)\b)[^\)\]]*[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val bracketedEditionRegex = Regex(
        """\s*[\(\[]\s*(?:slowed(?:\s*[^\)\]]*)?|sped\s*up(?:\s*[^\)\]]*)?|speed\s*up(?:\s*[^\)\]]*)?|nightcore|explicit|clean|radio\s*edit|bonus\s*track|live(?:\s+[^\)\]]*)?|deluxe(?:\s+[^\)\]]*)?|extended(?:\s+(?:mix|version|edit))?|acoustic(?:\s+version)?|instrumental|album\s*version|single\s*version|original\s*mix|remaster(?:ed)?(?:\s*\d{4})?|\d{4}\s*remaster(?:ed)?)\s*[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val trailingFeatRegex = Regex(
        """\s+(?:feat\.?|ft\.?|featuring)\s+.*$""",
        RegexOption.IGNORE_CASE
    )
    private val artistSplitRegex = Regex(
        """\s*[,&/]\s*|\s+(?:feat\.?|ft\.?|featuring|with|x)\s+""",
        RegexOption.IGNORE_CASE
    )
    private val youtubeVideoIdRegex = Regex("""^[a-zA-Z0-9_-]{11}$""")
    private val combiningMarksRegex = Regex("""\p{M}+""")
    private val nonAlnumSpaceRegex = Regex("""[^a-z0-9\s]+""")
    private val nonAlnumRegex = Regex("""[^a-z0-9]+""")
    private val ignoredArtistTokens = setOf(
        "the", "and", "feat", "ft", "featuring", "with", "prod", "music", "official", "vevo", "topic"
    )
    private val topicSuffixRegex = Regex("""\s*-\s*Topic\s*$""", RegexOption.IGNORE_CASE)
    private val vevoSuffixRegex = Regex("""(?<=[a-zA-Z0-9])\s*VEVO\s*$""")
    private val multiSpaceRegex = Regex("""\s+""")
    private val wordSplitRegex = Regex("""[^\p{L}]+""")

    private val turkishSpecificChars = setOf('ğ', 'Ğ', 'ş', 'Ş', 'ı', 'İ')
    private val turkishLocale = Locale("tr", "TR")
    private val turkishDistinctWords = setOf(
        "bir", "ben", "sen", "gibi", "için", "değil", "ama", "çok",
        "var", "yok", "beni", "seni", "aşk", "gece", "kalbim",
        "olur", "oldu", "değilim", "senden", "benden", "sana", "bana",
        "nasıl", "neden", "artık", "hiç", "hep", "yine", "kadar"
    )

    fun cleanArtist(raw: String): String {
        var cleaned = raw.trim()
        cleaned = albumSeparatorRegex.replace(cleaned, "")
        cleaned = topicSuffixRegex.replace(cleaned, "")
        cleaned = vevoSuffixRegex.replace(cleaned, "")
        cleaned = multiSpaceRegex.replace(cleaned, " ").trim()
        return cleaned
    }

    fun primaryArtist(artist: String): String {
        val cleaned = cleanArtist(artist)
        if (cleaned.isEmpty()) return ""
        val match = artistSplitRegex.find(cleaned)
        return if (match != null && match.range.first > 0) {
            cleaned.substring(0, match.range.first).trim()
        } else {
            cleaned
        }
    }

    fun cleanTitle(raw: String): String {
        var cleaned = raw.trim()
        cleaned = titleBracketNoiseRegex.replace(cleaned, "")
        cleaned = titleDashNoiseRegex.replace(cleaned, "")
        cleaned = multiSpaceRegex.replace(cleaned, " ").trim()
        return cleaned
    }

    fun stripFeaturingAndEditions(title: String): String {
        val base = cleanTitle(title)
        var cleaned = bracketedFeatRegex.replace(base, "")
        cleaned = bracketedEditionRegex.replace(cleaned, "")
        cleaned = trailingFeatRegex.replace(cleaned, "")
        cleaned = multiSpaceRegex.replace(cleaned, " ").trim()
        return cleaned.ifBlank { base }
    }

    fun isValidYouTubeVideoId(raw: String?): Boolean {
        return raw != null && youtubeVideoIdRegex.matches(raw)
    }

    private fun foldAscii(raw: String): String {
        val pre = raw.replace('ı', 'i').replace('İ', 'i')
        val decomposed = Normalizer.normalize(pre, Normalizer.Form.NFD)
        return combiningMarksRegex.replace(decomposed, "").lowercase(Locale.ROOT)
    }

    fun artistMatches(expectedArtist: String, candidateArtist: String): Boolean {
        val expClean = cleanArtist(expectedArtist)
        val candClean = cleanArtist(candidateArtist)
        if (expClean.isBlank() || candClean.isBlank()) return false

        val expFolded = foldAscii(expClean)
        val candFolded = foldAscii(candClean)
        val expCompact = nonAlnumRegex.replace(expFolded, "")
        val candCompact = nonAlnumRegex.replace(candFolded, "")
        if (expCompact.isEmpty() || candCompact.isEmpty()) return false
        if (expCompact == candCompact) return true

        val expPrimaryCompact = nonAlnumRegex.replace(foldAscii(primaryArtist(expClean)), "")
        val candSegments = artistSplitRegex.split(candClean)
            .map { nonAlnumRegex.replace(foldAscii(it), "") }
            .filter { it.isNotEmpty() }

        if (expCompact.length >= 2 && candSegments.any { it == expCompact }) return true
        if (expPrimaryCompact.length >= 2 && candSegments.any { it == expPrimaryCompact }) return true

        val expTokens = nonAlnumSpaceRegex.replace(expFolded, " ")
            .trim()
            .split(multiSpaceRegex)
            .filter { it.isNotEmpty() && it !in ignoredArtistTokens }
            .toSet()
        val candTokens = nonAlnumSpaceRegex.replace(candFolded, " ")
            .trim()
            .split(multiSpaceRegex)
            .filter { it.isNotEmpty() && it !in ignoredArtistTokens }
            .toSet()

        if (expTokens.isNotEmpty() && candTokens.isNotEmpty()) {
            if (expTokens.all { it in candTokens } && expTokens.sumOf { it.length } >= 4) {
                return true
            }
        }
        return false
    }

    fun extractArtistTitle(rawTitle: String, rawArtist: String): Pair<String, String> {
        var artist = cleanArtist(rawArtist)
        var title = cleanTitle(rawTitle)

        if (artist.isBlank()) {
            val sepIdx = title.indexOf(" - ")
            if (sepIdx > 0 && sepIdx + 3 < title.length) {
                artist = cleanArtist(title.substring(0, sepIdx))
                title = cleanTitle(title.substring(sepIdx + 3))
            }
        }
        return artist to title
    }

    fun cacheKey(artist: String, title: String): String {
        val normArtist = cleanArtist(artist).lowercase(Locale.ROOT)
        val normTitle = cleanTitle(title).lowercase(Locale.ROOT)
        return "$normArtist|$normTitle"
    }

    fun isLikelyTurkish(lines: List<LyricLine>): Boolean {
        val nonEmpty = lines.map { it.original.trim() }.filter { it.isNotEmpty() }
        if (nonEmpty.isEmpty()) return false

        var trCharCount = 0
        var trWordLines = 0
        val sample = nonEmpty.take(60)

        for (line in sample) {
            var lineHasTrIndicator = false
            for (ch in line) {
                if (ch in turkishSpecificChars) {
                    trCharCount++
                    lineHasTrIndicator = true
                }
            }
            if (!lineHasTrIndicator) {
                val words = wordSplitRegex.split(line.lowercase(turkishLocale))
                if (words.any { it in turkishDistinctWords }) {
                    lineHasTrIndicator = true
                }
            }
            if (lineHasTrIndicator) trWordLines++
        }

        if (trCharCount >= 3) return true
        return trWordLines * 4 >= sample.size
    }
}

object LrcParser {

    private val offsetRegex = Regex("""^\[offset:\s*([+-]?\d+)\s*]$""", RegexOption.IGNORE_CASE)
    private val timestampRegex = Regex("""\[(\d{1,3}):(\d{2})(?:\.(\d{1,3}))?]""")
    private val metadataTagRegex = Regex("""^\[[a-zA-Z]+:.*]$""")
    private val inlineWordTagRegex = Regex("""<\d{1,3}:\d{2}(?:\.\d{1,3})?>""")
    private val multiSpaceRegex = Regex("""\s+""")

    fun parse(lrc: String): List<LyricLine> {
        if (lrc.isBlank()) return emptyList()

        var offsetMs = 0L
        val entries = mutableListOf<LyricLine>()

        for (rawLine in lrc.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            val offsetMatch = offsetRegex.matchEntire(trimmed)
            if (offsetMatch != null) {
                offsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
                continue
            }

            // Collect all consecutive leading timestamps (supports [00:12.00][01:45.20]Chorus)
            val timestamps = mutableListOf<Long>()
            var pos = 0
            while (pos < trimmed.length) {
                val match = timestampRegex.matchAt(trimmed, pos) ?: break
                val min = match.groupValues[1].toLongOrNull() ?: break
                val sec = match.groupValues[2].toLongOrNull() ?: break
                val fracStr = match.groupValues[3]
                val ms = when (fracStr.length) {
                    0 -> 0L
                    1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                    else -> fracStr.take(3).toLongOrNull() ?: 0L
                }
                timestamps.add(min * 60_000L + sec * 1000L + ms)
                pos = match.range.last + 1
            }

            if (timestamps.isEmpty()) {
                if (metadataTagRegex.matches(trimmed)) continue
                continue
            }

            val rawText = trimmed.substring(pos)
            val cleanedText = multiSpaceRegex
                .replace(inlineWordTagRegex.replace(rawText, ""), " ")
                .trim()

            // Note: LRC positive offset shifts lyrics earlier (subtracted), matching standard LRC spec
            for (t in timestamps) {
                val adjusted = (t - offsetMs).coerceAtLeast(0L)
                entries.add(LyricLine(timeMs = adjusted, original = cleanedText))
            }
        }

        return entries.sortedBy { it.timeMs }
    }
}

object LyricSyncEngine {

    data class DisplayState(
        val showOriginal: Boolean,
        val originalText: String,
        val showTurkish: Boolean,
        val turkishText: String
    ) {
        val isEmpty: Boolean
            get() = !showOriginal && !showTurkish
    }

    val EMPTY = DisplayState(
        showOriginal = false,
        originalText = "",
        showTurkish = false,
        turkishText = ""
    )

    fun findActiveLineIndex(
        lines: List<LyricLine>,
        positionMs: Long,
        leadMs: Long = 150L
    ): Int {
        if (lines.isEmpty()) return -1
        val target = positionMs + leadMs
        var low = 0
        var high = lines.size - 1
        var result = -1

        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timeMs <= target) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    fun computeDisplayState(
        line: LyricLine?,
        scaleFactor: Float,
        displayMode: DisplayMode = DisplayMode.AUTO,
        compactThreshold: Float = 0.85f
    ): DisplayState {
        if (line == null || line.original.isBlank()) return EMPTY

        val orig = line.original.trim()
        val tr = line.turkish?.trim().orEmpty()
        val hasTr = tr.isNotEmpty() && !tr.equals(orig, ignoreCase = true)

        return when (displayMode) {
            DisplayMode.AUTO -> {
                if (scaleFactor < compactThreshold && hasTr) {
                    DisplayState(
                        showOriginal = false,
                        originalText = "",
                        showTurkish = true,
                        turkishText = tr
                    )
                } else {
                    DisplayState(
                        showOriginal = true,
                        originalText = orig,
                        showTurkish = hasTr,
                        turkishText = if (hasTr) tr else ""
                    )
                }
            }
            DisplayMode.DUAL_ONLY -> DisplayState(
                showOriginal = true,
                originalText = orig,
                showTurkish = hasTr,
                turkishText = if (hasTr) tr else ""
            )
            DisplayMode.TURKISH_ONLY -> {
                if (hasTr) {
                    DisplayState(
                        showOriginal = false,
                        originalText = "",
                        showTurkish = true,
                        turkishText = tr
                    )
                } else {
                    DisplayState(
                        showOriginal = true,
                        originalText = orig,
                        showTurkish = false,
                        turkishText = ""
                    )
                }
            }
        }
    }
}

object PlainLyricsPacer {

    private val sectionHeaderRegex = Regex("""^\[[^\]]+]$""")
    private const val DEFAULT_DURATION_MS = 210_000L
    private const val MIN_VALID_DURATION_MS = 15_000L

    fun pacePlainLyrics(plainText: String, durationMs: Long): List<LyricLine> {
        if (plainText.isBlank()) return emptyList()

        val cleanedLines = plainText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !sectionHeaderRegex.matches(it) }
            .toList()

        if (cleanedLines.isEmpty()) return emptyList()

        val effectiveDurationMs = durationMs.takeIf { it > MIN_VALID_DURATION_MS } ?: DEFAULT_DURATION_MS
        val startMs = (effectiveDurationMs * 0.05).toLong()
        val endMs = (effectiveDurationMs * 0.92).toLong()

        if (cleanedLines.size == 1) {
            return listOf(LyricLine(timeMs = startMs, original = cleanedLines[0]))
        }

        val spanMs = (endMs - startMs).coerceAtLeast(1L)
        val denominator = (cleanedLines.size - 1).toDouble()
        return cleanedLines.mapIndexed { idx, text ->
            val timeMs = startMs + ((idx / denominator) * spanMs).toLong()
            LyricLine(timeMs = timeMs, original = text)
        }
    }
}

object YouTubeTimedLyricsParser {

    private val videoIdRegex = Regex(""""videoId"\s*:\s*"([a-zA-Z0-9_-]{11})"""")
    private val browseIdRegex = Regex(""""browseId"\s*:\s*"(MPLYt_[^"]+)"""")
    private val timedDataStartRegex = Regex(""""timedLyricsData"\s*:\s*\[""")
    private val descShelfStartRegex = Regex(""""musicDescriptionShelfRenderer"\s*:\s*\{""")
    private const val INSTRUMENTAL_GAP_MS = 3500L

    fun extractVideoId(searchJson: String): String? {
        return videoIdRegex.find(searchJson)?.groupValues?.get(1)
    }

    fun extractLyricsBrowseId(nextJson: String): String? {
        return browseIdRegex.find(nextJson)?.groupValues?.get(1)
    }

    fun parseTimedLyrics(browseJson: String): List<LyricLine> {
        val match = timedDataStartRegex.find(browseJson) ?: return emptyList()
        val arrayJson = extractBalancedJson(browseJson, match.range.last, '[', ']') ?: return emptyList()

        val rawEntries = mutableListOf<Triple<Long, Long, String>>()
        try {
            val arr = JSONArray(arrayJson)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val cue = obj.optJSONObject("cueRange") ?: continue
                val startMs = cue.optString("startTimeMilliseconds", "").toLongOrNull()?.coerceAtLeast(0L)
                    ?: continue
                val endMs = cue.optString("endTimeMilliseconds", "").toLongOrNull()?.coerceAtLeast(startMs)
                    ?: startMs
                val rawLine = obj.optString("lyricLine", "").trim()
                val text = if (rawLine.isEmpty() || rawLine.all { it == '♪' || it == '♫' || it.isWhitespace() }) {
                    ""
                } else {
                    rawLine
                }
                rawEntries.add(Triple(startMs, endMs, text))
            }
        } catch (_: JSONException) {
            return emptyList()
        }

        if (rawEntries.isEmpty()) return emptyList()
        rawEntries.sortBy { it.first }

        val result = ArrayList<LyricLine>(rawEntries.size + 4)
        for (i in rawEntries.indices) {
            val (startMs, endMs, text) = rawEntries[i]
            result.add(LyricLine(timeMs = startMs, original = text))
            if (text.isNotEmpty() && i + 1 < rawEntries.size) {
                val nextStartMs = rawEntries[i + 1].first
                if (endMs > startMs && endMs < nextStartMs && (nextStartMs - endMs) > INSTRUMENTAL_GAP_MS) {
                    result.add(LyricLine(timeMs = endMs, original = ""))
                }
            }
        }
        return result.sortedBy { it.timeMs }
    }

    fun parsePlainLyrics(browseJson: String): String? {
        val match = descShelfStartRegex.find(browseJson) ?: return null
        val objJson = extractBalancedJson(browseJson, match.range.last, '{', '}') ?: return null

        return try {
            val shelf = JSONObject(objJson)
            val runs = shelf.optJSONObject("description")?.optJSONArray("runs") ?: return null
            if (runs.length() == 0) return null
            val sb = StringBuilder()
            for (i in 0 until runs.length()) {
                val runText = runs.optJSONObject(i)?.optString("text", "").orEmpty()
                sb.append(runText)
            }
            sb.toString().trim().takeIf { it.isNotEmpty() }
        } catch (_: JSONException) {
            null
        }
    }

    private fun extractBalancedJson(
        input: String,
        openIndex: Int,
        openChar: Char,
        closeChar: Char
    ): String? {
        if (openIndex !in input.indices || input[openIndex] != openChar) return null
        var depth = 0
        var inString = false
        var escaped = false

        for (i in openIndex until input.length) {
            val ch = input[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    openChar -> depth++
                    closeChar -> {
                        depth--
                        if (depth == 0) {
                            return input.substring(openIndex, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }
}

object GeminiResponseParser {

    private val fenceStartRegex = Regex("""^\s*```(?:json)?\s*""", RegexOption.IGNORE_CASE)
    private val fenceEndRegex = Regex("""\s*```\s*$""")

    fun parseTranslations(rawModelText: String): Map<Int, String> {
        var cleaned = rawModelText.trim()
        cleaned = fenceStartRegex.replace(cleaned, "")
        cleaned = fenceEndRegex.replace(cleaned, "").trim()
        if (cleaned.isEmpty()) return emptyMap()

        val jsonArray: JSONArray = when {
            cleaned.startsWith("[") -> JSONArray(cleaned)
            cleaned.startsWith("{") -> {
                val obj = JSONObject(cleaned)
                obj.optJSONArray("translations") ?: return emptyMap()
            }
            else -> return emptyMap()
        }

        val result = LinkedHashMap<Int, String>(jsonArray.length())
        for (idx in 0 until jsonArray.length()) {
            val item = jsonArray.optJSONObject(idx) ?: continue
            if (!item.has("i")) continue
            val lineIndex = item.optInt("i", -1)
            val tr = item.optString("tr", "").trim()
            if (lineIndex >= 0 && tr.isNotEmpty()) {
                result[lineIndex] = tr
            }
        }
        return result
    }
}
