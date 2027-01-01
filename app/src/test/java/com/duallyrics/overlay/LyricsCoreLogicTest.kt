package com.duallyrics.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsCoreLogicTest {

    @Test
    fun lrcParser_handlesMultiTimestampAndOffsetAndInstrumentalBreaks() {
        val raw = """
            [ti:Test Song]
            [ar:Test Artist]
            [offset:500]
            [00:05.00][01:20.50]Chorus line <00:05.40>here
            [00:10.5]
            [0:12.345]Second line
        """.trimIndent()

        val parsed = LrcParser.parse(raw)
        assertEquals(4, parsed.size)
        // Sorted ascending by adjusted timeMs (time - 500ms offset)
        assertEquals(4_500L, parsed[0].timeMs)
        assertEquals("Chorus line here", parsed[0].original)

        assertEquals(10_000L, parsed[1].timeMs)
        assertEquals("", parsed[1].original)

        assertEquals(11_845L, parsed[2].timeMs)
        assertEquals("Second line", parsed[2].original)

        assertEquals(80_000L, parsed[3].timeMs)
        assertEquals("Chorus line here", parsed[3].original)
    }

    @Test
    fun metadataCleaner_cleansTopicVevoAndOfficialTags() {
        assertEquals("The Weeknd", TrackMetadataCleaner.cleanArtist("The Weeknd - Topic"))
        assertEquals("Rihanna", TrackMetadataCleaner.cleanArtist("RihannaVEVO"))
        assertEquals(
            "Blinding Lights",
            TrackMetadataCleaner.cleanTitle("Blinding Lights (Official Audio)")
        )
        assertEquals(
            "Numb",
            TrackMetadataCleaner.cleanTitle("Numb [Official HD Video]")
        )
        assertEquals(
            "Bohemian Rhapsody",
            TrackMetadataCleaner.cleanTitle("Bohemian Rhapsody - Remastered 2011")
        )

        val (artist, title) = TrackMetadataCleaner.extractArtistTitle(
            "Arctic Monkeys - Do I Wanna Know? (Official Video)",
            ""
        )
        assertEquals("Arctic Monkeys", artist)
        assertEquals("Do I Wanna Know?", title)
    }

    @Test
    fun metadataCleaner_detectsTurkishVsEnglishLyrics() {
        val turkishLines = listOf(
            LyricLine(0L, "Gece olunca kalbim seni arıyor"),
            LyricLine(3000L, "Aşkın için her şeyden vazgeçtim")
        )
        val englishLines = listOf(
            LyricLine(0L, "I said ooh I am blinded by the lights"),
            LyricLine(3000L, "No I cannot sleep until I feel your touch")
        )
        assertTrue(TrackMetadataCleaner.isLikelyTurkish(turkishLines))
        assertFalse(TrackMetadataCleaner.isLikelyTurkish(englishLines))
    }

    @Test
    fun syncEngine_binarySearchAndCompactModeBehavior() {
        val lines = listOf(
            LyricLine(1_000L, "First line", "İlk satır"),
            LyricLine(5_000L, ""),
            LyricLine(8_000L, "No translation yet", null),
            LyricLine(12_000L, "Same line", "Same line")
        )

        assertEquals(-1, LyricSyncEngine.findActiveLineIndex(lines, 500L))
        assertEquals(0, LyricSyncEngine.findActiveLineIndex(lines, 900L)) // +150ms lead
        assertEquals(0, LyricSyncEngine.findActiveLineIndex(lines, 4_500L))
        assertEquals(1, LyricSyncEngine.findActiveLineIndex(lines, 6_000L))
        assertEquals(3, LyricSyncEngine.findActiveLineIndex(lines, 20_000L))

        // Compact mode (< 0.85f) with translation -> Turkish only
        val compactTr = LyricSyncEngine.computeDisplayState(lines[0], scaleFactor = 0.75f)
        assertFalse(compactTr.showOriginal)
        assertTrue(compactTr.showTurkish)
        assertEquals("İlk satır", compactTr.turkishText)

        // Normal/large mode -> Dual lines
        val dual = LyricSyncEngine.computeDisplayState(lines[0], scaleFactor = 1.0f)
        assertTrue(dual.showOriginal)
        assertTrue(dual.showTurkish)
        assertEquals("First line", dual.originalText)
        assertEquals("İlk satır", dual.turkishText)

        // Instrumental blank line -> both hidden
        val blank = LyricSyncEngine.computeDisplayState(lines[1], scaleFactor = 1.0f)
        assertTrue(blank.isEmpty)

        // Compact mode without translation -> falls back to original line
        val fallbackOriginal = LyricSyncEngine.computeDisplayState(lines[2], scaleFactor = 0.75f)
        assertTrue(fallbackOriginal.showOriginal)
        assertFalse(fallbackOriginal.showTurkish)

        // Identical translation suppressed (no duplicate line)
        val noDup = LyricSyncEngine.computeDisplayState(lines[3], scaleFactor = 1.0f)
        assertTrue(noDup.showOriginal)
        assertFalse(noDup.showTurkish)
    }

    @Test
    fun geminiResponseParser_handlesPlainFencedAndWrappedJson() {
        val plain = """[{"i": 0, "tr": "İlk satır"}, {"i": 2, "tr": "Üçüncü satır"}]"""
        assertEquals(mapOf(0 to "İlk satır", 2 to "Üçüncü satır"), GeminiResponseParser.parseTranslations(plain))

        val fenced = "```json\n[{\"i\": 1, \"tr\": \"Kalbim yanıyor\"}]\n```"
        assertEquals(mapOf(1 to "Kalbim yanıyor"), GeminiResponseParser.parseTranslations(fenced))

        val wrapped = """{"translations": [{"i": 4, "tr": "Gece bitmiyor"}]}"""
        assertEquals(mapOf(4 to "Gece bitmiyor"), GeminiResponseParser.parseTranslations(wrapped))
    }
}
