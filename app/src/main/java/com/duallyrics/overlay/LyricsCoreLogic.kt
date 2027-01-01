package com.duallyrics.overlay

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

object TrackMetadataCleaner {

    private val titleBracketNoiseRegex = Regex(
        """\s*[\(\[]\s*(?:official\s*(?:music\s*)?(?:video|audio|lyric\s*video|lyrics|hd\s*video|4k\s*video|mv)|lyric\s*video|lyrics|audio|hd|4k|hq|remaster(?:ed)?(?:\s*\d{4})?|music\s*video)\s*[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val titleDashNoiseRegex = Regex(
        """\s*[-–—]\s*(?:remaster(?:ed)?(?:\s*\d{4})?|official\s*(?:music\s*)?(?:video|audio|lyric\s*video))\s*$""",
        RegexOption.IGNORE_CASE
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
        cleaned = topicSuffixRegex.replace(cleaned, "")
        cleaned = vevoSuffixRegex.replace(cleaned, "")
        cleaned = multiSpaceRegex.replace(cleaned, " ").trim()
        return cleaned
    }

    fun cleanTitle(raw: String): String {
        var cleaned = raw.trim()
        cleaned = titleBracketNoiseRegex.replace(cleaned, "")
        cleaned = titleDashNoiseRegex.replace(cleaned, "")
        cleaned = multiSpaceRegex.replace(cleaned, " ").trim()
        return cleaned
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
        compactThreshold: Float = 0.85f
    ): DisplayState {
        if (line == null || line.original.isBlank()) return EMPTY

        val tr = line.turkish?.trim().orEmpty()
        val hasTr = tr.isNotEmpty() && !tr.equals(line.original.trim(), ignoreCase = true)

        return if (scaleFactor < compactThreshold && hasTr) {
            DisplayState(
                showOriginal = false,
                originalText = "",
                showTurkish = true,
                turkishText = tr
            )
        } else {
            DisplayState(
                showOriginal = true,
                originalText = line.original.trim(),
                showTurkish = hasTr,
                turkishText = if (hasTr) tr else ""
            )
        }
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
