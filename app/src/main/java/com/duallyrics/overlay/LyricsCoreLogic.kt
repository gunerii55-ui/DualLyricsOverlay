package com.duallyrics.overlay

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

object TrackMetadataCleaner {

    private val albumSeparatorRegex = Regex("""\s*[•·]\s*.*$""")
    private val pipeSuffixRegex = Regex("""\s*\|\s*.*$""")
    private val trailingHashtagRegex = Regex("""(?:\s+#[\p{L}\p{N}_]+)+\s*$""")
    private val titleBracketNoiseRegex = Regex(
        """\s*[\(\[]\s*(?:official\b[^\)\]]*|lyric\s*video|lyrics|audio|clip\s*officiel|video\s*oficial|hd|4k|hq|remaster(?:ed)?(?:\s*\d{4})?|music\s*video)\s*[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val titleDashNoiseRegex = Regex(
        """\s*[-–—]\s*(?:""" +
            """remaster(?:ed)?(?:\s*\d{4})?|\d{4}\s*remaster(?:ed)?""" +
            """|official\s*(?:music\s*)?(?:video|audio|lyric\s*video|lyrics|clip|mv|visualizer|hd\s*video|4k\s*video)""" +
            """|lyric\s*video|lyrics|music\s*video|clip\s*officiel|video\s*oficial|audio""" +
            """|radio\s*edit""" +
            """|akustik(?:\s+.*)?|acoustic(?:\s+(?:version|session|sessions|live|cover).*)?""" +
            """|canl[ıiİI](?:\s+.*)?|live(?:\s+(?:at|in|from|on|version|versiyon|sessions?|performans|konser|acoustic|akustik|\d{4}).*)?""" +
            """|konser(?:\s+.*)?""" +
            """|t[üuÜU]rk[çcÇC]e(?:\s+.*)?""" +
            """|from\s+.*soundtrack.*|soundtrack|ost""" +
            """|cover(?:\s+(?:version|versiyon|by\s+.*))?|remix(?:\s+.*)?""" +
            """|(?:(?:original|extended|club|radio)\s+)?mix""" +
            """|(?:(?:radio|extended|club|single|album)\s+)?edit""" +
            """|(?:(?:original|extended|single|album|acoustic|akustik|t[üuÜU]rk[çcÇC]e)\s+)?(?:version|versiyon)""" +
            """|unplugged(?:\s+.*)?""" +
            """|(?:(?:acoustic|live|akustik|canl[ıiİI])\s+)?sessions?""" +
            """|slowed(?:\s+.*)?|sped\s*up(?:\s+.*)?|speed\s*up(?:\s+.*)?|nightcore""" +
            """|instrumental""" +
            """|prod\..*""" +
            """)\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val bracketedFeatRegex = Regex(
        """\s*[\(\[]\s*(?:(?:feat|ft|prod)\.|\b(?:feat|ft|featuring|with|prod)\b)[^\)\]]*[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val bracketedEditionRegex = Regex(
        """\s*[\(\[]\s*(?:""" +
            """slowed(?:\s*[^\)\]]*)?""" +
            """|sped\s*up(?:\s*[^\)\]]*)?""" +
            """|speed\s*up(?:\s*[^\)\]]*)?""" +
            """|nightcore""" +
            """|explicit|clean""" +
            """|radio\s*edit""" +
            """|bonus\s*track""" +
            """|live(?:\s+[^\)\]]*)?""" +
            """|deluxe(?:\s+[^\)\]]*)?""" +
            """|extended(?:\s+(?:mix|version|edit))?""" +
            """|acoustic(?:\s+(?:version|sessions?|live|cover))?""" +
            """|akustik(?:\s+[^\)\]]*)?""" +
            """|canl[ıiİI](?:\s+[^\)\]]*)?""" +
            """|konser(?:\s+[^\)\]]*)?""" +
            """|t[üuÜU]rk[çcÇC]e(?:\s+[^\)\]]*)?""" +
            """|clip\s*officiel(?:\s+[^\)\]]*)?""" +
            """|video\s*oficial(?:\s+[^\)\]]*)?""" +
            """|from\s+[^\)\]]*soundtrack[^\)\]]*""" +
            """|(?:[^\)\]]*\s+)?\bsoundtrack\b(?:\s+[^\)\]]*)?""" +
            """|(?:[^\)\]]*\s+)?\bost\b(?:\s+[^\)\]]*)?""" +
            """|(?:[^\)\]]*\s+)?\bcover\b(?:\s+[^\)\]]*)?""" +
            """|(?:[^\)\]]*\s+)?\bremix\b(?:\s+[^\)\]]*)?""" +
            """|(?:[^\)\]]*\s+)?\bmix\b(?:\s+[^\)\]]*)?""" +
            """|(?:[^\)\]]*\s+)?\bedit\b(?:\s+[^\)\]]*)?""" +
            """|(?:[^\)\]]*\s+)?\b(?:version|versiyon)\b(?:\s+[^\)\]]*)?""" +
            """|(?:[^\)\]]*\s+)?\bunplugged\b(?:\s+[^\)\]]*)?""" +
            """|(?:[^\)\]]*\s+)?\bsessions?\b(?:\s+[^\)\]]*)?""" +
            """|instrumental""" +
            """|original\s*mix""" +
            """|album\s*version|single\s*version""" +
            """|remaster(?:ed)?(?:\s*\d{4})?|\d{4}\s*remaster(?:ed)?""" +
            """|prod\.[^\)\]]*""" +
            """)\s*[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val anyParentheticalRegex = Regex("""\s*(?:\([^()]*\)|\[[^\[\]]*\])""")
    private val titleArtistSplitRegex = Regex("""^(.+?)\s+[-–—]\s+(.+)$""")
    private val editionPhraseRegex = run {
        val kw = """(?:radio|remaster(?:ed)?|official|akustik|acoustic|live|canl[ıiİI]|remix|slowed|reverb|sped\s*up|speed\s*up|instrumental|clip|officiel|oficial|music|video|audio|konser|ost|soundtrack|unplugged|cover|version|versiyon|edit|mix|sessions?|t[üuÜU]rk[çcÇC]e|prod\.?|extended|original|club|single|album|deluxe|special|bonus|track|hd|4k|hq|lyric|lyrics|visualizer|mv)"""
        Regex("""^(?:\d{4}\s+)?$kw(?:(?:\s*\+\s*|\s+)(?:$kw|\d{4}))*$""", RegexOption.IGNORE_CASE)
    }
    private val trailingFeatRegex = Regex(
        """\s+(?:feat\.?|ft\.?|featuring)\s+.*$""",
        RegexOption.IGNORE_CASE
    )
    private val artistSplitRegex = Regex(
        """\s*[,&/]\s*|\s+(?:feat\.?|ft\.?|featuring|with|x)\s+""",
        RegexOption.IGNORE_CASE
    )
    private val youtubeVideoIdRegex = Regex("""^[a-zA-Z0-9_-]{11}$""")
    private val youtubeUrlVideoIdRegex = Regex("""(?:[?&]v=|youtu\.be/|youtube:video:)([a-zA-Z0-9_-]{11})""")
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
    private val turkishUniqueChars = setOf('ğ', 'Ğ', 'ı', 'İ')
    private val turkishLocale = Locale("tr", "TR")
    private val turkishStrongWords = setOf(
        "bir", "gibi", "için", "icin", "değil", "degil", "çok", "cok",
        "yok", "beni", "seni", "aşk", "gece", "kalbim", "olur", "oldu",
        "değilim", "degilim", "benden", "nasıl", "nasil", "neden", "artık", "artik",
        "hiç", "yine", "kadar", "böyle", "boyle", "şöyle", "şey", "sanki",
        "belki", "çünkü", "cunku", "şimdi", "simdi", "benim", "senin", "bizim",
        "sensiz", "yalnız", "yalniz", "seviyorum", "biliyorum", "istiyorum",
        "özledim", "ozledim", "gözlerin", "gozlerin", "kalbime", "kalbini", "dünya"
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
        val withoutPipe = pipeSuffixRegex.replace(cleaned, "").trim()
        if (withoutPipe.isNotEmpty()) {
            cleaned = withoutPipe
        }
        val withoutHashtags = trailingHashtagRegex.replace(cleaned, "").trim()
        if (withoutHashtags.isNotEmpty()) {
            cleaned = withoutHashtags
        }
        cleaned = titleBracketNoiseRegex.replace(cleaned, "")
        cleaned = titleDashNoiseRegex.replace(cleaned, "")
        cleaned = multiSpaceRegex.replace(cleaned, " ").trim()
        return cleaned
    }

    fun stripAllParentheticals(title: String): String {
        val base = title.trim()
        if (base.isEmpty()) return ""
        var cleaned = base
        var prev: String
        do {
            prev = cleaned
            cleaned = anyParentheticalRegex.replace(cleaned, "")
        } while (cleaned != prev)
        cleaned = multiSpaceRegex.replace(cleaned, " ").trim()
        return cleaned.ifBlank { base }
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

    fun extractYouTubeVideoId(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (isValidYouTubeVideoId(trimmed)) return trimmed
        return youtubeUrlVideoIdRegex.find(trimmed)?.groupValues?.get(1)
    }

    fun titleMatches(expectedTitle: String, candidateTitle: String): Boolean {
        val expClean = stripAllParentheticals(stripFeaturingAndEditions(expectedTitle))
        val candClean = stripAllParentheticals(stripFeaturingAndEditions(candidateTitle))
        if (expClean.isBlank() || candClean.isBlank()) return false

        val expFolded = foldAscii(expClean)
        val candFolded = foldAscii(candClean)
        val expCompact = nonAlnumRegex.replace(expFolded, "")
        val candCompact = nonAlnumRegex.replace(candFolded, "")
        if (expCompact.isEmpty() || candCompact.isEmpty()) return false
        if (expCompact == candCompact) return true

        val shorterLen = minOf(expCompact.length, candCompact.length)
        if (shorterLen >= 3 && (expCompact.contains(candCompact) || candCompact.contains(expCompact))) {
            return true
        }

        val expTokens = nonAlnumSpaceRegex.replace(expFolded, " ")
            .trim()
            .split(multiSpaceRegex)
            .filter { it.isNotEmpty() }
            .toSet()
        val candTokens = nonAlnumSpaceRegex.replace(candFolded, " ")
            .trim()
            .split(multiSpaceRegex)
            .filter { it.isNotEmpty() }
            .toSet()

        if (expTokens.isEmpty() || candTokens.isEmpty()) return false
        val overlap = expTokens.count { it in candTokens }
        return overlap >= 1 && (overlap.toDouble() / expTokens.size.toDouble()) >= 0.6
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

    fun extractSearchCandidates(rawTitle: String, rawArtist: String): List<Pair<String, String>> {
        val cleanedArtist = cleanArtist(rawArtist)
        val cleanedTitle = cleanTitle(rawTitle)
        val baseArtist = primaryArtist(cleanedArtist)
        val strippedTitle = stripFeaturingAndEditions(cleanedTitle)
        val noParensTitle = stripAllParentheticals(cleanedTitle)

        var splitPair: Pair<String, String>? = null
        val splitMatch = titleArtistSplitRegex.matchEntire(cleanedTitle)
        if (splitMatch != null) {
            val leftRaw = splitMatch.groupValues[1].trim()
            val rightRaw = splitMatch.groupValues[2].trim()
            val rightNoParens = stripAllParentheticals(rightRaw)
            if (leftRaw.isNotEmpty() && rightNoParens.isNotEmpty() &&
                !editionPhraseRegex.matches(rightNoParens)
            ) {
                splitPair = primaryArtist(leftRaw) to rightNoParens
            }
        }

        val results = ArrayList<Pair<String, String>>(4)
        val seen = HashSet<Pair<String, String>>(4)
        fun addCandidate(artist: String, title: String) {
            val normArtist = artist.trim()
            val normTitle = title.trim()
            if (normTitle.isEmpty()) return
            val dedupKey = normArtist.lowercase(Locale.ROOT) to normTitle.lowercase(Locale.ROOT)
            if (seen.add(dedupKey)) {
                results.add(normArtist to normTitle)
            }
        }

        // 1. Channel/label upload split goes FIRST when rawArtist is blank or differs from Left
        if (splitPair != null && (cleanedArtist.isBlank() || !artistMatches(cleanedArtist, splitPair.first))) {
            addCandidate(splitPair.first, splitPair.second)
        }
        // 2. Primary artist + featuring/edition-stripped title
        addCandidate(baseArtist, strippedTitle)
        // 3. Primary artist + parenthetical-stripped title
        addCandidate(baseArtist, noParensTitle)
        // 4. Split candidate as fallback if it wasn't prioritized first
        if (splitPair != null) {
            addCandidate(splitPair.first, splitPair.second)
        }

        return results.ifEmpty { listOf(cleanedArtist to cleanedTitle) }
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
        var trCharLines = 0
        var hasTurkishUniqueChar = false
        var trStrongWordLines = 0
        var totalStrongWordHits = 0
        val sample = nonEmpty.take(60)

        for (line in sample) {
            var lineHasTrChar = false
            for (ch in line) {
                if (ch in turkishSpecificChars) {
                    trCharCount++
                    lineHasTrChar = true
                    if (ch in turkishUniqueChars) {
                        hasTurkishUniqueChar = true
                    }
                }
            }
            if (lineHasTrChar) trCharLines++

            val words = wordSplitRegex.split(line.lowercase(turkishLocale))
            val strongHitsInLine = words.count { it in turkishStrongWords }
            if (strongHitsInLine > 0) {
                trStrongWordLines++
                totalStrongWordHits += strongHitsInLine
            }
        }

        if (sample.size == 1) {
            return totalStrongWordHits >= 2 || (trCharCount >= 2 && totalStrongWordHits >= 1)
        }

        // Require Turkish-specific chars across multiple lines (and >=10% of sample)
        // plus either a strong Turkish word or a Turkish-unique char (excludes Romanian ş-only).
        if (trCharCount >= 3 &&
            trCharLines >= 2 &&
            trCharLines * 10 >= sample.size &&
            (trStrongWordLines >= 1 || hasTurkishUniqueChar)
        ) {
            return true
        }

        // ASCII-folded Turkish fallback: never triggers on single ambiguous words like "ben"/"ama"/"var".
        return trStrongWordLines >= 2 &&
            totalStrongWordHits >= 2 &&
            trStrongWordLines * 3 >= sample.size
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
        showOriginal: Boolean,
        showTranslation: Boolean
    ): DisplayState {
        if (line == null || line.original.isBlank()) return EMPTY

        val orig = line.original.trim()
        val tr = line.turkish?.trim().orEmpty()
        val hasTr = tr.isNotEmpty() && !tr.equals(orig, ignoreCase = true)

        val effOrig = if (!showOriginal && !showTranslation) true else showOriginal
        val effTr = if (!showOriginal && !showTranslation) true else showTranslation

        return when {
            effOrig && effTr -> DisplayState(
                showOriginal = true,
                originalText = orig,
                showTurkish = hasTr,
                turkishText = if (hasTr) tr else ""
            )
            effOrig && !effTr -> DisplayState(
                showOriginal = true,
                originalText = orig,
                showTurkish = false,
                turkishText = ""
            )
            else -> {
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

    fun computeDisplayState(
        line: LyricLine?,
        scaleFactor: Float,
        displayMode: DisplayMode = DisplayMode.AUTO,
        compactThreshold: Float = 0.85f
    ): DisplayState {
        return when (displayMode) {
            DisplayMode.TURKISH_ONLY -> computeDisplayState(
                line = line,
                showOriginal = false,
                showTranslation = true
            )
            DisplayMode.AUTO, DisplayMode.DUAL_ONLY -> computeDisplayState(
                line = line,
                showOriginal = true,
                showTranslation = true
            )
        }
    }
}

object PlainLyricsPacer {

    private val sectionHeaderRegex = Regex("""^\[[^\]]+]$""")
    private const val DEFAULT_DURATION_MS = 210_000L
    private const val MIN_VALID_DURATION_MS = 15_000L
    private const val MIN_INTRO_MS = 4_000L
    private const val MAX_INTRO_MS = 18_000L
    private const val STANZA_PAUSE_WEIGHT = 1.8
    private const val MIN_STANZA_GAP_FOR_BREAK_MS = 2_500L

    private data class WeightedLyric(
        val text: String,
        val hasStanzaBreakBefore: Boolean
    )

    fun pacePlainLyrics(plainText: String, durationMs: Long): List<LyricLine> {
        if (plainText.isBlank()) return emptyList()

        val items = ArrayList<WeightedLyric>()
        var pendingBreak = false
        for (rawLine in plainText.replace("\r\n", "\n").replace('\r', '\n').lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || sectionHeaderRegex.matches(trimmed)) {
                if (items.isNotEmpty()) {
                    pendingBreak = true
                }
                continue
            }
            items.add(WeightedLyric(text = trimmed, hasStanzaBreakBefore = pendingBreak))
            pendingBreak = false
        }

        if (items.isEmpty()) return emptyList()

        val effectiveDurationMs = durationMs.takeIf { it > MIN_VALID_DURATION_MS } ?: DEFAULT_DURATION_MS
        val introMs = (effectiveDurationMs * 0.08).toLong().coerceIn(MIN_INTRO_MS, MAX_INTRO_MS)
        val endMs = (effectiveDurationMs * 0.93).toLong()

        if (items.size == 1) {
            return listOf(LyricLine(timeMs = introMs, original = items[0].text))
        }

        fun lineWeight(text: String): Double = text.length.coerceIn(10, 65) / 28.0

        var totalWeight = 0.0
        for (i in 0 until items.size - 1) {
            totalWeight += lineWeight(items[i].text)
            if (items[i + 1].hasStanzaBreakBefore) {
                totalWeight += STANZA_PAUSE_WEIGHT
            }
        }
        val safeTotalWeight = totalWeight.coerceAtLeast(0.0001)
        val spanMs = (endMs - introMs).coerceAtLeast(1L)

        val result = ArrayList<LyricLine>(items.size + 6)
        var accumWeight = 0.0
        for (i in items.indices) {
            val timeMs = if (i == items.lastIndex) {
                endMs
            } else {
                introMs + ((accumWeight / safeTotalWeight) * spanMs).toLong()
            }
            result.add(LyricLine(timeMs = timeMs, original = items[i].text))

            if (i < items.lastIndex) {
                accumWeight += lineWeight(items[i].text)
                if (items[i + 1].hasStanzaBreakBefore) {
                    val breakStartMs = introMs + ((accumWeight / safeTotalWeight) * spanMs).toLong()
                    accumWeight += STANZA_PAUSE_WEIGHT
                    val nextLineMs = if (i + 1 == items.lastIndex) {
                        endMs
                    } else {
                        introMs + ((accumWeight / safeTotalWeight) * spanMs).toLong()
                    }
                    if (nextLineMs - breakStartMs >= MIN_STANZA_GAP_FOR_BREAK_MS) {
                        result.add(LyricLine(timeMs = breakStartMs, original = ""))
                    }
                }
            }
        }
        return result
    }
}

object YouTubeTimedLyricsParser {

    data class YtmSearchCandidate(
        val videoId: String,
        val title: String,
        val subtitle: String
    )

    private val videoIdRegex = Regex(""""videoId"\s*:\s*"([a-zA-Z0-9_-]{11})"""")
    private val browseIdRegex = Regex(""""browseId"\s*:\s*"(MPLYt_[^"]+)"""")
    private val timedDataStartRegex = Regex(""""timedLyricsData"\s*:\s*\[""")
    private val descShelfStartRegex = Regex(""""musicDescriptionShelfRenderer"\s*:\s*\{""")
    private val whitespaceSplitRegex = Regex("""\s+""")
    private val subtitleDurationRegex = Regex("""(?<![\d:])(?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?![\d:])""")
    private const val INSTRUMENTAL_GAP_MS = 3500L

    fun extractVideoIds(searchJson: String, limit: Int = 3): List<String> {
        if (limit <= 0 || searchJson.isEmpty()) return emptyList()
        val seen = LinkedHashSet<String>(limit)
        for (match in videoIdRegex.findAll(searchJson)) {
            seen.add(match.groupValues[1])
            if (seen.size >= limit) break
        }
        return seen.toList()
    }

    fun extractSearchCandidates(
        searchJson: String,
        expectedTitle: String,
        expectedArtist: String,
        limit: Int = 5,
        expectedDurationMs: Long = 0L
    ): List<String> {
        if (limit <= 0 || searchJson.isEmpty()) return emptyList()
        val parsedItems = try {
            val root = JSONObject(searchJson)
            val collected = ArrayList<YtmSearchCandidate>(16)
            collectSearchItems(root, collected)
            collected
        } catch (_: JSONException) {
            emptyList()
        }

        if (parsedItems.isEmpty()) {
            return extractVideoIds(searchJson, limit = limit)
        }

        val cleanExpArtist = TrackMetadataCleaner.cleanArtist(expectedArtist)

        val scored = parsedItems.mapIndexed { idx, item ->
            val sc = scoreSearchCandidate(expectedTitle, cleanExpArtist, item, expectedDurationMs)
            Triple(idx, item, sc)
        }.sortedWith(compareByDescending<Triple<Int, YtmSearchCandidate, Int>> { it.third }.thenBy { it.first })

        val seen = LinkedHashSet<String>(limit)
        for ((_, item, score) in scored) {
            if (score <= 0) continue
            if (seen.add(item.videoId) && seen.size >= limit) break
        }
        return seen.toList()
    }

    private fun collectSearchItems(node: Any?, out: MutableList<YtmSearchCandidate>) {
        when (node) {
            is JSONObject -> {
                val listItem = node.optJSONObject("musicResponsiveListItemRenderer")
                if (listItem != null) {
                    val vid = listItem.optJSONObject("playlistItemData")?.optString("videoId", "")
                        ?.takeIf { TrackMetadataCleaner.isValidYouTubeVideoId(it) }
                        ?: videoIdRegex.find(listItem.toString())?.groupValues?.get(1)
                    if (vid != null) {
                        val flex = listItem.optJSONArray("flexColumns")
                        val title = extractFlexColumnText(flex, 0)
                        val subtitle = extractFlexColumnText(flex, 1)
                        out.add(YtmSearchCandidate(vid, title, subtitle))
                    }
                }
                val cardShelf = node.optJSONObject("musicCardShelfRenderer")
                if (cardShelf != null) {
                    val vid = cardShelf.optJSONObject("title")
                        ?.let { videoIdRegex.find(it.toString())?.groupValues?.get(1) }
                        ?: videoIdRegex.find(cardShelf.optJSONObject("onTap")?.toString().orEmpty())?.groupValues?.get(1)
                    if (vid != null) {
                        val title = extractRunsText(cardShelf.optJSONObject("title"))
                        val subtitle = extractRunsText(cardShelf.optJSONObject("subtitle"))
                        out.add(YtmSearchCandidate(vid, title, subtitle))
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (key != "musicResponsiveListItemRenderer" && key != "musicCardShelfRenderer") {
                        collectSearchItems(node.opt(key), out)
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectSearchItems(node.opt(i), out)
                }
            }
        }
    }

    private fun extractFlexColumnText(flexColumns: JSONArray?, index: Int): String {
        if (flexColumns == null || index !in 0 until flexColumns.length()) return ""
        val col = flexColumns.optJSONObject(index)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?: return ""
        return extractRunsText(col.optJSONObject("text"))
    }

    private fun extractRunsText(obj: JSONObject?): String {
        val runs = obj?.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text", "").orEmpty())
        }
        return sb.toString().trim()
    }

    private fun parseSubtitleDurationSeconds(subtitle: String): Long {
        val lastMatch = subtitleDurationRegex.findAll(subtitle).lastOrNull() ?: return 0L
        val hours = lastMatch.groupValues[1].toLongOrNull() ?: 0L
        val minutes = lastMatch.groupValues[2].toLongOrNull() ?: return 0L
        val seconds = lastMatch.groupValues[3].toLongOrNull() ?: return 0L
        if (seconds !in 0L..59L) return 0L
        if (hours > 0L && minutes !in 0L..59L) return 0L
        return hours * 3600L + minutes * 60L + seconds
    }

    private fun scoreSearchCandidate(
        expectedTitle: String,
        expectedArtist: String,
        item: YtmSearchCandidate,
        expectedDurationMs: Long = 0L
    ): Int {
        fun normalize(raw: String): String {
            val pre = raw.replace('ı', 'i').replace('İ', 'i')
            val dec = Normalizer.normalize(pre, Normalizer.Form.NFD)
            return dec.replace(Regex("""\p{M}+"""), "")
                .lowercase(Locale.ROOT)
                .replace(Regex("""[^a-z0-9\s]+"""), " ")
                .trim()
        }

        val et = normalize(TrackMetadataCleaner.stripAllParentheticals(TrackMetadataCleaner.stripFeaturingAndEditions(expectedTitle)))
        val cleanedItemTitle = TrackMetadataCleaner.cleanTitle(item.title)
        val it = normalize(TrackMetadataCleaner.stripAllParentheticals(TrackMetadataCleaner.stripFeaturingAndEditions(cleanedItemTitle)))
        val isub = normalize(item.subtitle)
        val ea = normalize(expectedArtist)

        val titleParts = cleanedItemTitle.split(Regex("""\s+[-–—]\s+"""), limit = 2)
        val hasDashParts = titleParts.size == 2
        val partLeft = if (hasDashParts) titleParts[0].trim() else ""
        val partRight = if (hasDashParts) titleParts[1].trim() else ""
        val partLeftNorm = if (hasDashParts) normalize(TrackMetadataCleaner.stripAllParentheticals(TrackMetadataCleaner.stripFeaturingAndEditions(partLeft))) else ""
        val partRightNorm = if (hasDashParts) normalize(TrackMetadataCleaner.stripAllParentheticals(TrackMetadataCleaner.stripFeaturingAndEditions(partRight))) else ""

        // Gate 1: title MUST match (never let artist or "Song •" bonus rescue a wrong song!)
        val exactTitleMatch = et.isNotEmpty() && (
            it == et ||
                (hasDashParts && (partLeftNorm == et || partRightNorm == et))
            )
        val partialTitleMatch = et.isNotEmpty() && (
            TrackMetadataCleaner.titleMatches(expectedTitle, item.title) ||
                (hasDashParts && (
                    TrackMetadataCleaner.titleMatches(expectedTitle, partLeft) ||
                        TrackMetadataCleaner.titleMatches(expectedTitle, partRight)
                    ))
            )
        val titleOk = et.isEmpty() || exactTitleMatch || partialTitleMatch
        if (!titleOk) return Int.MIN_VALUE

        // Gate 2: when expectedArtist is present, artist MUST match (never let exact title rescue a wrong artist!)
        var artistScore = 0
        if (ea.isNotEmpty()) {
            val primaryExp = TrackMetadataCleaner.primaryArtist(expectedArtist)
            val subtitleArtistSegment = item.subtitle.split('•', '·')
                .map { it.trim() }
                .firstOrNull { seg ->
                    seg.isNotEmpty() &&
                        !seg.equals("Song", ignoreCase = true) &&
                        !seg.equals("Video", ignoreCase = true) &&
                        !seg.equals("EP", ignoreCase = true) &&
                        !seg.equals("Single", ignoreCase = true)
                }.orEmpty()
            val exactArtistMatch = TrackMetadataCleaner.artistMatches(expectedArtist, subtitleArtistSegment) ||
                TrackMetadataCleaner.artistMatches(primaryExp, item.subtitle) ||
                TrackMetadataCleaner.artistMatches(primaryExp, item.title) ||
                (hasDashParts && (
                    TrackMetadataCleaner.artistMatches(primaryExp, partLeft) ||
                        TrackMetadataCleaner.artistMatches(primaryExp, partRight)
                    ))

            if (exactArtistMatch) {
                artistScore = 80
            } else {
                val eaTokens = ea.split(whitespaceSplitRegex).filter { it.length >= 2 }.toSet()
                val hayTokens = (isub.split(whitespaceSplitRegex) + it.split(whitespaceSplitRegex))
                    .filter { it.isNotEmpty() }.toSet()
                val matchedTokens = eaTokens.filter { t -> t in hayTokens }
                val matchedCharLen = matchedTokens.sumOf { it.length }
                val strongTokenMatch = eaTokens.isNotEmpty() &&
                    matchedTokens.size >= maxOf(1, (eaTokens.size + 1) / 2) &&
                    matchedCharLen >= 3
                if (strongTokenMatch) {
                    artistScore = 45
                } else {
                    return Int.MIN_VALUE
                }
            }
        }

        val titleScore = when {
            exactTitleMatch -> 100
            partialTitleMatch -> 60
            else -> 20
        }
        val officialBonus = if (item.subtitle.startsWith("Song", ignoreCase = true) || item.subtitle.contains('•')) 15 else 0
        val expectedDurSec = (expectedDurationMs / 1000L).coerceAtLeast(0L)
        val candidateDurSec = parseSubtitleDurationSeconds(item.subtitle)
        val durationBonus = if (expectedDurSec > 0L && candidateDurSec > 0L) {
            val diff = abs(candidateDurSec - expectedDurSec)
            when {
                diff <= 3L -> 60
                diff <= 8L -> 25
                diff > 15L -> -45
                else -> 0
            }
        } else {
            0
        }
        return titleScore + artistScore + officialBonus + durationBonus
    }

    fun extractVideoId(searchJson: String): String? {
        return extractVideoIds(searchJson, 1).firstOrNull()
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
        val match = descShelfStartRegex.find(browseJson)
        if (match != null) {
            val objJson = extractBalancedJson(browseJson, match.range.last, '{', '}')
            if (objJson != null) {
                try {
                    val shelf = JSONObject(objJson)
                    val runs = shelf.optJSONObject("description")?.optJSONArray("runs")
                    if (runs != null && runs.length() > 0) {
                        val sb = StringBuilder()
                        for (i in 0 until runs.length()) {
                            sb.append(runs.optJSONObject(i)?.optString("text", "").orEmpty())
                        }
                        val descText = sb.toString().trim()
                        if (descText.isNotEmpty()) return descText
                    }
                } catch (_: JSONException) {
                    // Fall through to untimed timedLyricsData extraction
                }
            }
        }

        // Fallback: ANDROID_MUSIC /browse may include untimed timedLyricsData (lyricLine without cueRange)
        val timedMatch = timedDataStartRegex.find(browseJson) ?: return null
        val arrayJson = extractBalancedJson(browseJson, timedMatch.range.last, '[', ']') ?: return null
        return try {
            val arr = JSONArray(arrayJson)
            val lines = ArrayList<String>(arr.length())
            var hasNonBlank = false
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val rawLine = obj.optString("lyricLine", "").trim()
                if (rawLine.isEmpty() || rawLine.all { it == '♪' || it == '♫' || it.isWhitespace() }) {
                    if (hasNonBlank) lines.add("")
                } else {
                    lines.add(rawLine)
                    hasNonBlank = true
                }
            }
            if (!hasNonBlank) null else lines.joinToString("\n").trim().takeIf { it.isNotEmpty() }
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

object GtxTranslateParser {

    fun parseTranslatedText(jsonBody: String): String? {
        if (jsonBody.isBlank()) return null
        return try {
            val root = JSONArray(jsonBody)
            val segments = root.optJSONArray(0) ?: return null
            val sb = StringBuilder()
            for (i in 0 until segments.length()) {
                val seg = segments.optJSONArray(i) ?: continue
                if (!seg.isNull(0)) {
                    val part = seg.optString(0, "")
                    if (part.isNotEmpty()) {
                        sb.append(part)
                    }
                }
            }
            sb.toString()
                .replace("\r\n", "\n")
                .trim('\r', '\n')
                .takeIf { it.isNotBlank() }
        } catch (_: JSONException) {
            null
        }
    }

    fun chunkUniqueLines(
        lines: List<String>,
        maxLinesPerChunk: Int = 20,
        maxCharsPerChunk: Int = 1200
    ): List<List<String>> {
        val safeMaxLines = maxLinesPerChunk.coerceAtLeast(1)
        val safeMaxChars = maxCharsPerChunk.coerceAtLeast(1)
        val unique = LinkedHashSet<String>()
        for (raw in lines) {
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) {
                unique.add(trimmed)
            }
        }
        if (unique.isEmpty()) return emptyList()

        val chunks = ArrayList<List<String>>()
        var current = ArrayList<String>(minOf(safeMaxLines, unique.size))
        var currentChars = 0

        for (line in unique) {
            val addedChars = if (current.isEmpty()) line.length else line.length + 1
            if (current.isNotEmpty() &&
                (current.size >= safeMaxLines || currentChars + addedChars > safeMaxChars)
            ) {
                chunks.add(current)
                current = ArrayList(safeMaxLines)
                currentChars = 0
            }
            current.add(line)
            currentChars += if (current.size == 1) line.length else line.length + 1
        }
        if (current.isNotEmpty()) {
            chunks.add(current)
        }
        return chunks
    }
}

object TtmlLyricsParser {

    private const val INSTRUMENTAL_GAP_MS = 3_500L
    private const val DEFAULT_TTML_FPS = 30L
    private val bodyRegex = Regex("""<body\b[^>]*>([\s\S]*?)</body>""", RegexOption.IGNORE_CASE)
    private val paragraphRegex = Regex("""<p\b([^>]*)>([\s\S]*?)</p>""", RegexOption.IGNORE_CASE)
    private val beginAttrRegex = Regex("""\bbegin\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val endAttrRegex = Regex("""\bend\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val brTagRegex = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val xmlTagRegex = Regex("""<[^>]+>""")
    private val xmlEntityRegex = Regex("""&(amp|lt|gt|quot|apos|#x[0-9a-fA-F]+|#[0-9]+);""")
    private val multiSpaceRegex = Regex("""\s+""")

    private val hmsFracRegex = Regex("""^(\d+):(\d{1,2}):(\d{2})\.(\d{1,6})$""")
    private val msFracRegex = Regex("""^(\d+):(\d{2})\.(\d{1,6})$""")
    private val msFramesRegex = Regex("""^(\d+):(\d{2}):(\d{1,3})$""")
    private val msOnlyRegex = Regex("""^(\d+):(\d{2})$""")
    private val secFracRegex = Regex("""^(\d+)(?:\.(\d{1,6}))?$""")

    fun parse(jsonBody: String): List<LyricLine> {
        val trimmed = jsonBody.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return emptyList()

        val ttml = try {
            JSONObject(trimmed).optString("ttml", "")
        } catch (_: JSONException) {
            return emptyList()
        }
        if (ttml.isBlank()) return emptyList()

        val bodyContent = bodyRegex.find(ttml)?.groupValues?.get(1) ?: ttml
        val rawEntries = ArrayList<Triple<Long, Long, String>>()

        for (match in paragraphRegex.findAll(bodyContent)) {
            val attrs = match.groupValues[1]
            val innerXml = match.groupValues[2]
            val beginStr = beginAttrRegex.find(attrs)?.groupValues?.get(1)?.trim() ?: continue
            val beginMs = parseTimestampMs(beginStr) ?: continue
            val endStr = endAttrRegex.find(attrs)?.groupValues?.get(1)?.trim()
            val endMs = endStr?.let { parseTimestampMs(it) }?.coerceAtLeast(beginMs) ?: beginMs

            val text = cleanInnerText(innerXml)
            if (text.isEmpty() || text.all { it == '♪' || it == '♫' || it.isWhitespace() }) {
                continue
            }
            rawEntries.add(Triple(beginMs, endMs, text))
        }

        if (rawEntries.isEmpty()) return emptyList()
        rawEntries.sortBy { it.first }

        val result = ArrayList<LyricLine>(rawEntries.size + 4)
        for (i in rawEntries.indices) {
            val (beginMs, endMs, text) = rawEntries[i]
            result.add(LyricLine(timeMs = beginMs, original = text))
            if (i + 1 < rawEntries.size) {
                val nextBeginMs = rawEntries[i + 1].first
                if (endMs > beginMs && endMs < nextBeginMs && (nextBeginMs - endMs) > INSTRUMENTAL_GAP_MS) {
                    result.add(LyricLine(timeMs = endMs, original = ""))
                }
            }
        }
        return result
    }

    internal fun parseTimestampMs(raw: String): Long? {
        val s = raw.trim()
        if (s.isEmpty()) return null

        hmsFracRegex.matchEntire(s)?.let { m ->
            val h = m.groupValues[1].toLongOrNull() ?: return null
            val min = m.groupValues[2].toLongOrNull() ?: return null
            val sec = m.groupValues[3].toLongOrNull() ?: return null
            val ms = fracToMs(m.groupValues[4])
            return ((h * 3600L) + (min * 60L) + sec) * 1000L + ms
        }
        msFracRegex.matchEntire(s)?.let { m ->
            val min = m.groupValues[1].toLongOrNull() ?: return null
            val sec = m.groupValues[2].toLongOrNull() ?: return null
            val ms = fracToMs(m.groupValues[3])
            return ((min * 60L) + sec) * 1000L + ms
        }
        msFramesRegex.matchEntire(s)?.let { m ->
            val min = m.groupValues[1].toLongOrNull() ?: return null
            val sec = m.groupValues[2].toLongOrNull() ?: return null
            val frames = m.groupValues[3].toLongOrNull() ?: return null
            return ((min * 60L) + sec) * 1000L + ((frames * 1000L) / DEFAULT_TTML_FPS)
        }
        msOnlyRegex.matchEntire(s)?.let { m ->
            val min = m.groupValues[1].toLongOrNull() ?: return null
            val sec = m.groupValues[2].toLongOrNull() ?: return null
            return ((min * 60L) + sec) * 1000L
        }
        secFracRegex.matchEntire(s)?.let { m ->
            val sec = m.groupValues[1].toLongOrNull() ?: return null
            val ms = fracToMs(m.groupValues[2])
            return sec * 1000L + ms
        }
        return null
    }

    private fun fracToMs(frac: String): Long {
        if (frac.isEmpty()) return 0L
        return when (frac.length) {
            1 -> (frac.toLongOrNull() ?: 0L) * 100L
            2 -> (frac.toLongOrNull() ?: 0L) * 10L
            else -> frac.take(3).toLongOrNull() ?: 0L
        }
    }

    private fun cleanInnerText(innerXml: String): String {
        val withBreaks = brTagRegex.replace(innerXml, " ")
        val stripped = xmlTagRegex.replace(withBreaks, "")
        val decoded = decodeXmlEntities(stripped)
        return multiSpaceRegex.replace(decoded, " ").trim()
    }

    private fun decodeXmlEntities(text: String): String {
        if (!text.contains('&')) return text
        return xmlEntityRegex.replace(text) { m ->
            when (val ent = m.groupValues[1]) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                else -> {
                    val codePoint = if (ent.startsWith("#x", ignoreCase = true)) {
                        ent.substring(2).toIntOrNull(16)
                    } else if (ent.startsWith("#")) {
                        ent.substring(1).toIntOrNull(10)
                    } else {
                        null
                    }
                    if (codePoint != null && Character.isValidCodePoint(codePoint)) {
                        String(Character.toChars(codePoint))
                    } else {
                        m.value
                    }
                }
            }
        }
    }
}
