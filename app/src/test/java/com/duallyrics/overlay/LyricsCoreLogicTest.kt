package com.duallyrics.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

        // Compact scale (< 0.85f) never hides original line anymore — stays dual
        val compactDual = LyricSyncEngine.computeDisplayState(lines[0], scaleFactor = 0.75f)
        assertTrue(compactDual.showOriginal)
        assertTrue(compactDual.showTurkish)
        assertEquals("First line", compactDual.originalText)
        assertEquals("İlk satır", compactDual.turkishText)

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

    @Test
    fun metadataCleaner_stripsAlbumSeparatorsAndExtractsPrimaryArtist() {
        assertEquals("The Weeknd", TrackMetadataCleaner.cleanArtist("The Weeknd • After Hours"))
        assertEquals("Duman", TrackMetadataCleaner.cleanArtist("Duman · Belki Alışman Lazım"))
        assertEquals("The Weeknd", TrackMetadataCleaner.cleanArtist("The Weeknd - Topic • Single"))

        assertEquals("The Weeknd", TrackMetadataCleaner.primaryArtist("The Weeknd & Playboi Carti"))
        assertEquals("Semicenk", TrackMetadataCleaner.primaryArtist("Semicenk, Reynmen"))
        assertEquals("Travis Scott", TrackMetadataCleaner.primaryArtist("Travis Scott feat. Drake"))
        assertEquals("Travis Scott", TrackMetadataCleaner.primaryArtist("Travis Scott ft. Drake"))
        assertEquals("Semicenk", TrackMetadataCleaner.primaryArtist("Semicenk x Reynmen"))
        assertEquals("Drake", TrackMetadataCleaner.primaryArtist("Drake with 21 Savage"))
        assertEquals("Artist", TrackMetadataCleaner.primaryArtist("Artist / Other"))
        assertEquals("Lil Nas X", TrackMetadataCleaner.primaryArtist("Lil Nas X"))
    }

    @Test
    fun metadataCleaner_stripsFeaturingAndEditions() {
        assertEquals("Timeless", TrackMetadataCleaner.stripFeaturingAndEditions("Timeless (feat. Playboi Carti)"))
        assertEquals("Timeless", TrackMetadataCleaner.stripFeaturingAndEditions("Timeless (ft. Playboi Carti) (Explicit)"))
        assertEquals("Timeless", TrackMetadataCleaner.stripFeaturingAndEditions("Timeless (with Guest) (Slowed + Reverb)"))
        assertEquals("Timeless", TrackMetadataCleaner.stripFeaturingAndEditions("Timeless [feat. Guest] (Sped Up)"))
        assertEquals("Timeless", TrackMetadataCleaner.stripFeaturingAndEditions("Timeless feat. Playboi Carti"))
        assertEquals("Timeless", TrackMetadataCleaner.stripFeaturingAndEditions("Timeless (Clean) (Radio Edit)"))
        assertEquals("Timeless", TrackMetadataCleaner.stripFeaturingAndEditions("Timeless (Bonus Track)"))
        assertEquals("Timeless", TrackMetadataCleaner.stripFeaturingAndEditions("Timeless (Live at Wembley)"))
        assertEquals("Timeless", TrackMetadataCleaner.stripFeaturingAndEditions("Timeless (Deluxe Edition)"))
        assertEquals("Batık Gemi", TrackMetadataCleaner.stripFeaturingAndEditions("Batık Gemi [Prod. Metro]"))
    }

    @Test
    fun metadataCleaner_validatesYouTubeVideoId() {
        assertTrue(TrackMetadataCleaner.isValidYouTubeVideoId("E7T5p2H_U_k"))
        assertTrue(TrackMetadataCleaner.isValidYouTubeVideoId("a4O-abCXsfA"))
        assertTrue(TrackMetadataCleaner.isValidYouTubeVideoId("MDWUyOcmN3c"))
        assertFalse(TrackMetadataCleaner.isValidYouTubeVideoId(null))
        assertFalse(TrackMetadataCleaner.isValidYouTubeVideoId(""))
        assertFalse(TrackMetadataCleaner.isValidYouTubeVideoId("short"))
        assertFalse(TrackMetadataCleaner.isValidYouTubeVideoId("tooLong12345"))
        assertFalse(TrackMetadataCleaner.isValidYouTubeVideoId("bad!chars12"))
        assertFalse(TrackMetadataCleaner.isValidYouTubeVideoId("E7T5p2H U_k"))
    }

    @Test
    fun metadataCleaner_artistMatchesHandlesSpacingDiacriticsAndRejectsFalsePositives() {
        assertTrue(TrackMetadataCleaner.artistMatches("LVBEL C5", "LVBELC5"))
        assertTrue(TrackMetadataCleaner.artistMatches("LVBEL C5", "LVBELC5 & Cakal"))
        assertTrue(TrackMetadataCleaner.artistMatches("The Weeknd", "The Weeknd & Playboi Carti"))
        assertTrue(TrackMetadataCleaner.artistMatches("Şebnem Ferah", "Sebnem Ferah"))
        assertTrue(TrackMetadataCleaner.artistMatches("Gülşen", "Gulsen"))
        assertTrue(TrackMetadataCleaner.artistMatches("Semicenk", "Semicenk • Batık Gemi"))
        assertTrue(TrackMetadataCleaner.artistMatches("Semicenk & Reynmen", "Semicenk"))
        assertTrue(TrackMetadataCleaner.artistMatches("NF", "NF"))

        assertFalse(TrackMetadataCleaner.artistMatches("Drake", "Mandrake"))
        assertFalse(TrackMetadataCleaner.artistMatches("The Weeknd", "The Doors"))
        assertFalse(TrackMetadataCleaner.artistMatches("Al", "Alan Walker"))
        assertFalse(TrackMetadataCleaner.artistMatches("Duman", "Dumanlı"))
        assertFalse(TrackMetadataCleaner.artistMatches("Lil Baby", "Lil Wayne"))
        assertFalse(TrackMetadataCleaner.artistMatches("", "The Weeknd"))
    }

    @Test
    fun youtubeTimedLyricsParser_extractsIdsAndParsesTimedAndPlainLyrics() {
        val searchJson = """{"contents":{"videoId":"E7T5p2H_U_k","other":"x"}}"""
        assertEquals("E7T5p2H_U_k", YouTubeTimedLyricsParser.extractVideoId(searchJson))

        val nextJson = """{"endpoint":{"browseEndpoint":{"browseId":"MPLYt_NFW7US9FjAt-1"}}}"""
        assertEquals("MPLYt_NFW7US9FjAt-1", YouTubeTimedLyricsParser.extractLyricsBrowseId(nextJson))

        val timedJson = """
            {
              "frameworkUpdates": {
                "entityBatchUpdate": {
                  "timedLyricsData": [
                    {
                      "lyricLine": "Second \"line\" with ] bracket \\ slash",
                      "cueRange": {
                        "startTimeMilliseconds": "12000",
                        "endTimeMilliseconds": "14000"
                      }
                    },
                    {
                      "lyricLine": "First line",
                      "cueRange": {
                        "startTimeMilliseconds": "2000",
                        "endTimeMilliseconds": "5000"
                      }
                    },
                    {
                      "lyricLine": "♪",
                      "cueRange": {
                        "startTimeMilliseconds": "15000",
                        "endTimeMilliseconds": "17000"
                      }
                    },
                    {
                      "lyricLine": "Final line",
                      "cueRange": {
                        "startTimeMilliseconds": "18000",
                        "endTimeMilliseconds": "20000"
                      }
                    }
                  ],
                  "sourceMessage": "Source: LyricFind"
                }
              }
            }
        """.trimIndent()

        val timed = YouTubeTimedLyricsParser.parseTimedLyrics(timedJson)
        assertEquals(5, timed.size)
        assertEquals(LyricLine(2_000L, "First line"), timed[0])
        assertEquals(LyricLine(5_000L, ""), timed[1]) // gap 12000 - 5000 = 7000 > 3500
        assertEquals(LyricLine(12_000L, "Second \"line\" with ] bracket \\ slash"), timed[2])
        assertEquals(LyricLine(15_000L, ""), timed[3]) // ♪ mapped to instrumental clear
        assertEquals(LyricLine(18_000L, "Final line"), timed[4])

        val plainJson = """
            {
              "contents": {
                "musicDescriptionShelfRenderer": {
                  "header": {"runs": [{"text": "Lyrics"}]},
                  "description": {
                    "runs": [{"text": "Line 1 with } brace\n\"Line 2\""}]
                  }
                }
              }
            }
        """.trimIndent()
        assertEquals("Line 1 with } brace\n\"Line 2\"", YouTubeTimedLyricsParser.parsePlainLyrics(plainJson))
        assertNull(YouTubeTimedLyricsParser.parsePlainLyrics("""{"contents":{}}"""))
    }

    @Test
    fun plainLyricsPacer_filtersHeadersAndDistributesAcrossWindow() {
        val raw = """
            [Intro]

            Short
            This is a much longer lyric line spanning more vocal time

            [Chorus]
            Final line here
        """.trimIndent()

        val paced = PlainLyricsPacer.pacePlainLyrics(raw, durationMs = 200_000L)
        val lyricOnly = paced.filter { it.original.isNotBlank() }
        val breakLines = paced.filter { it.original.isEmpty() }
        assertEquals(3, lyricOnly.size)
        assertEquals("Short", lyricOnly[0].original)
        assertEquals("This is a much longer lyric line spanning more vocal time", lyricOnly[1].original)
        assertEquals("Final line here", lyricOnly[2].original)

        // Intro starts at 8% clamped to [4s, 18s], ends at 93%
        assertEquals(16_000L, lyricOnly[0].timeMs)
        assertEquals(186_000L, lyricOnly[2].timeMs)

        // Longer line receives strictly more display time than shorter line
        val shortDur = lyricOnly[1].timeMs - lyricOnly[0].timeMs
        val longToBreakOrNext = (breakLines.firstOrNull()?.timeMs ?: lyricOnly[2].timeMs) - lyricOnly[1].timeMs
        assertTrue(longToBreakOrNext > shortDur)

        // Blank stanza gap >= 2.5s emits a blank break line ""
        assertEquals(1, breakLines.size)
        assertTrue(lyricOnly[2].timeMs - breakLines[0].timeMs >= 2_500L)

        // Monotonic non-decreasing timestamps
        for (i in 1 until paced.size) {
            assertTrue(paced[i].timeMs >= paced[i - 1].timeMs)
        }

        // Intro clamping checks: short track -> 4s, long track -> 18s
        assertEquals(4_000L, PlainLyricsPacer.pacePlainLyrics("Only line", durationMs = 20_000L)[0].timeMs)
        assertEquals(18_000L, PlainLyricsPacer.pacePlainLyrics("Only line", durationMs = 300_000L)[0].timeMs)

        // Default duration fallback (210s * 0.08 = 16_800ms)
        val fallback = PlainLyricsPacer.pacePlainLyrics("Only line", durationMs = 0L)
        assertEquals(1, fallback.size)
        assertEquals(16_800L, fallback[0].timeMs)

        assertTrue(PlainLyricsPacer.pacePlainLyrics("[Verse 1]\n\n[Outro]", 180_000L).isEmpty())
    }

    @Test
    fun syncEngine_supportsDisplayModes() {
        val dualLine = LyricLine(1_000L, "Hello world", "Merhaba dünya")
        val untranslated = LyricLine(2_000L, "No translation", null)

        // AUTO stays dual even below compact threshold (never hides original based on scaleFactor)
        val autoCompact = LyricSyncEngine.computeDisplayState(dualLine, 0.75f, DisplayMode.AUTO)
        assertTrue(autoCompact.showOriginal)
        assertTrue(autoCompact.showTurkish)
        val autoNormal = LyricSyncEngine.computeDisplayState(dualLine, 1.0f, DisplayMode.AUTO)
        assertTrue(autoNormal.showOriginal)
        assertTrue(autoNormal.showTurkish)

        // DUAL_ONLY forces both lines even below compact threshold
        val dualForced = LyricSyncEngine.computeDisplayState(dualLine, 0.70f, DisplayMode.DUAL_ONLY)
        assertTrue(dualForced.showOriginal)
        assertTrue(dualForced.showTurkish)

        // TURKISH_ONLY hides original even at large scale when translation exists
        val trForced = LyricSyncEngine.computeDisplayState(dualLine, 1.25f, DisplayMode.TURKISH_ONLY)
        assertFalse(trForced.showOriginal)
        assertTrue(trForced.showTurkish)
        assertEquals("Merhaba dünya", trForced.turkishText)

        // TURKISH_ONLY falls back to original when no translation exists yet
        val trFallback = LyricSyncEngine.computeDisplayState(untranslated, 1.0f, DisplayMode.TURKISH_ONLY)
        assertTrue(trFallback.showOriginal)
        assertFalse(trFallback.showTurkish)
    }

    @Test
    fun metadataCleaner_extractSearchCandidatesSplitsChannelUploads() {
        val sefo = TrackMetadataCleaner.extractSearchCandidates("Sefo - Bilmem Mi? (Official Video)", "netd müzik")
        assertEquals("Sefo" to "Bilmem Mi?", sefo.first())
        assertTrue(sefo.contains("netd müzik" to "Sefo - Bilmem Mi?"))

        val zeynep = TrackMetadataCleaner.extractSearchCandidates("Zeynep Bastık - Lan", "DMC")
        assertEquals("Zeynep Bastık" to "Lan", zeynep.first())

        val simge = TrackMetadataCleaner.extractSearchCandidates("Simge - Aşkın Olayım", "Poll Production")
        assertEquals("Simge" to "Aşkın Olayım", simge.first())

        val eminem = TrackMetadataCleaner.extractSearchCandidates("Eminem - Mockingbird [Official Music Video]", "EminemMusic")
        assertEquals("Eminem" to "Mockingbird", eminem.first())

        val kaan = TrackMetadataCleaner.extractSearchCandidates("Kaan Boşnak - Bırakma Kendini (Official Video)", "SonyMusicTürkiye")
        assertEquals("Kaan Boşnak" to "Bırakma Kendini", kaan.first())

        // Also supports en-dash and em-dash separators and blank artist
        val enDash = TrackMetadataCleaner.extractSearchCandidates("Sefo – Bilmem Mi? | Official Video", "")
        assertEquals("Sefo" to "Bilmem Mi?", enDash.first())

        val emDash = TrackMetadataCleaner.extractSearchCandidates("Tarkan — Kuzu Kuzu (Akustik Versiyon)", "netd müzik")
        assertEquals("Tarkan" to "Kuzu Kuzu", emDash.first())

        // Same artist on both rawArtist and Left still keeps split candidate as fallback
        val sameArtist = TrackMetadataCleaner.extractSearchCandidates(
            "Arctic Monkeys - Do I Wanna Know? (Official Video)",
            "Arctic Monkeys"
        )
        assertTrue(sameArtist.contains("Arctic Monkeys" to "Do I Wanna Know?"))

        // Clean standard Spotify/YTM metadata deduplicates to single candidate
        assertEquals(
            listOf("Sefo" to "Bilmem Mi?"),
            TrackMetadataCleaner.extractSearchCandidates("Bilmem Mi?", "Sefo")
        )

        // Real titles containing keywords like "Live" / "Cover" / "Up" / "1999" must still split
        val oasis = TrackMetadataCleaner.extractSearchCandidates(
            "Oasis - Live Forever (Official HD Remastered Video)",
            "Oasis"
        )
        assertTrue(oasis.contains("Oasis" to "Live Forever"))

        val bruce = TrackMetadataCleaner.extractSearchCandidates(
            "Bruce Springsteen - Cover Me (Official Audio)",
            "Bruce Springsteen"
        )
        assertTrue(bruce.contains("Bruce Springsteen" to "Cover Me"))

        assertEquals(
            "Lin Pesto" to "Maazallah",
            TrackMetadataCleaner.extractSearchCandidates(
                "Lin Pesto - Maazallah (YGA) (Official Audio) #SON",
                "Lin Pesto Channel"
            ).first()
        )
        assertTrue(
            TrackMetadataCleaner.extractSearchCandidates("Prince - 1999", "Label")
                .first() == ("Prince" to "1999")
        )
        assertTrue(
            TrackMetadataCleaner.extractSearchCandidates("Cardi B - Up", "Label")
                .first() == ("Cardi B" to "Up")
        )
    }

    @Test
    fun metadataCleaner_doesNotSplitEditionSuffixesAsArtistTitle() {
        val stromae = TrackMetadataCleaner.extractSearchCandidates("Alors on danse - Radio Edit", "Stromae")
        assertEquals(listOf("Stromae" to "Alors on danse"), stromae)
        assertFalse(stromae.any { it.first == "Alors on danse" })

        val duman = TrackMetadataCleaner.extractSearchCandidates("Senden Daha Güzel - Akustik", "Duman")
        assertEquals(listOf("Duman" to "Senden Daha Güzel"), duman)

        val tarkan = TrackMetadataCleaner.extractSearchCandidates("Kuzu Kuzu - Remix", "Tarkan")
        assertEquals(listOf("Tarkan" to "Kuzu Kuzu"), tarkan)

        val live = TrackMetadataCleaner.extractSearchCandidates("Song - Canlı", "Artist")
        assertEquals(listOf("Artist" to "Song"), live)
    }

    @Test
    fun metadataCleaner_stripsPipeTurkishIntlTagsAndAllParentheticals() {
        assertEquals("Song", TrackMetadataCleaner.cleanTitle("Song | Official Video"))
        assertEquals("Artist - Song", TrackMetadataCleaner.cleanTitle("Artist - Song (Official Video) | netd müzik"))
        assertEquals(
            "Lin Pesto - Maazallah (YGA)",
            TrackMetadataCleaner.cleanTitle("Lin Pesto - Maazallah (YGA) (Official Audio) #SON")
        )
        assertEquals(
            "Song",
            TrackMetadataCleaner.cleanTitle("Song (Official Video Remastered) #tag1 #tag2")
        )
        assertEquals(
            "Oasis - Live Forever",
            TrackMetadataCleaner.cleanTitle("Oasis - Live Forever (Official HD Remastered Video)")
        )
        assertEquals("Bilmem Mi?", TrackMetadataCleaner.cleanTitle("Bilmem Mi? - Radio Edit"))
        assertEquals("Bilmem Mi?", TrackMetadataCleaner.cleanTitle("Bilmem Mi? - Akustik"))
        assertEquals("Bilmem Mi?", TrackMetadataCleaner.cleanTitle("Bilmem Mi? - Canlı"))
        assertEquals("Live Forever", TrackMetadataCleaner.cleanTitle("Live Forever"))
        assertEquals("Oasis - Live Forever", TrackMetadataCleaner.cleanTitle("Oasis - Live Forever"))

        assertEquals("Bilmem Mi?", TrackMetadataCleaner.stripFeaturingAndEditions("Bilmem Mi? (Akustik)"))
        assertEquals("Bilmem Mi?", TrackMetadataCleaner.stripFeaturingAndEditions("Bilmem Mi? (Canlı)"))
        assertEquals("Bilmem Mi?", TrackMetadataCleaner.stripFeaturingAndEditions("Bilmem Mi? (Canli)"))
        assertEquals("Bilmem Mi?", TrackMetadataCleaner.stripFeaturingAndEditions("Bilmem Mi? (Konser Kaydı)"))
        assertEquals("Song", TrackMetadataCleaner.stripFeaturingAndEditions("Song (Türkçe Versiyon)"))
        assertEquals("Papaoutai", TrackMetadataCleaner.stripFeaturingAndEditions("Papaoutai (Clip Officiel)"))
        assertEquals("Despacito", TrackMetadataCleaner.stripFeaturingAndEditions("Despacito (Video Oficial)"))
        assertEquals(
            "Lose Yourself",
            TrackMetadataCleaner.stripFeaturingAndEditions("Lose Yourself (From \"8 Mile\" Soundtrack)")
        )
        assertEquals("Song", TrackMetadataCleaner.stripFeaturingAndEditions("Song (OST)"))
        assertEquals("Song", TrackMetadataCleaner.stripFeaturingAndEditions("Song (Club Remix)"))
        assertEquals("Song", TrackMetadataCleaner.stripFeaturingAndEditions("Song (Original Mix)"))
        assertEquals("Song", TrackMetadataCleaner.stripFeaturingAndEditions("Song (Radio Edit)"))
        assertEquals("Song", TrackMetadataCleaner.stripFeaturingAndEditions("Song (Unplugged)"))
        assertEquals("Song", TrackMetadataCleaner.stripFeaturingAndEditions("Song (Live Sessions)"))
        assertEquals("Song", TrackMetadataCleaner.stripFeaturingAndEditions("Song (Cover)"))

        assertEquals(
            "Lose Yourself",
            TrackMetadataCleaner.stripAllParentheticals("Lose Yourself (From \"8 Mile\" Soundtrack)")
        )
        assertEquals("Судно", TrackMetadataCleaner.stripAllParentheticals("Судно (Борис Рыжий)"))
        assertEquals("アイドル", TrackMetadataCleaner.stripAllParentheticals("アイドル (Idol)"))
        assertEquals("(Only Parens)", TrackMetadataCleaner.stripAllParentheticals("(Only Parens)"))

        val molchat = TrackMetadataCleaner.extractSearchCandidates("Судно (Борис Рыжий)", "Molchat Doma")
        assertEquals("Molchat Doma" to "Судно (Борис Рыжий)", molchat[0])
        assertEquals("Molchat Doma" to "Судно", molchat[1])

        val yoasobi = TrackMetadataCleaner.extractSearchCandidates("アイドル (Idol)", "YOASOBI")
        assertEquals("YOASOBI" to "アイドル (Idol)", yoasobi[0])
        assertEquals("YOASOBI" to "アイドル", yoasobi[1])
    }

    @Test
    fun youtubeTimedLyricsParser_extractVideoIdsDeduplicatesAndEnforcesLimit() {
        val searchJson = """
            {
              "items": [
                {"videoId": "bad"},
                {"videoId": "E7T5p2H_U_k"},
                {"videoId": "E7T5p2H_U_k"},
                {"videoId": "a4O-abCXsfA"},
                {"videoId": "MDWUyOcmN3c"},
                {"videoId": "z99_00AAbb1"}
              ]
            }
        """.trimIndent()

        assertEquals(
            listOf("E7T5p2H_U_k", "a4O-abCXsfA", "MDWUyOcmN3c"),
            YouTubeTimedLyricsParser.extractVideoIds(searchJson, limit = 3)
        )
        assertEquals(
            listOf("E7T5p2H_U_k"),
            YouTubeTimedLyricsParser.extractVideoIds(searchJson, limit = 1)
        )
        assertTrue(YouTubeTimedLyricsParser.extractVideoIds(searchJson, limit = 0).isEmpty())
        assertEquals("E7T5p2H_U_k", YouTubeTimedLyricsParser.extractVideoId(searchJson))
    }

    @Test
    fun metadataCleaner_extractYouTubeVideoIdHandlesRawAndUrls() {
        assertEquals("TVgnjs_ttDg", TrackMetadataCleaner.extractYouTubeVideoId("TVgnjs_ttDg"))
        assertEquals("TVgnjs_ttDg", TrackMetadataCleaner.extractYouTubeVideoId("  TVgnjs_ttDg  "))
        assertEquals(
            "TVgnjs_ttDg",
            TrackMetadataCleaner.extractYouTubeVideoId("https://music.youtube.com/watch?v=TVgnjs_ttDg&list=RD")
        )
        assertEquals(
            "esKJ8BbauGk",
            TrackMetadataCleaner.extractYouTubeVideoId("https://youtu.be/esKJ8BbauGk?t=12")
        )
        assertEquals(
            "bkNeUwXy3Qw",
            TrackMetadataCleaner.extractYouTubeVideoId("youtube:video:bkNeUwXy3Qw")
        )
        assertNull(TrackMetadataCleaner.extractYouTubeVideoId("not-a-valid-id"))
        assertNull(TrackMetadataCleaner.extractYouTubeVideoId(""))
        assertNull(TrackMetadataCleaner.extractYouTubeVideoId(null))
    }

    @Test
    fun metadataCleaner_titleMatchesChecksNormalizedEqualityAndRejectsMismatches() {
        assertTrue(TrackMetadataCleaner.titleMatches("No Rush", "No Rush"))
        assertTrue(TrackMetadataCleaner.titleMatches("No Rush", "no rush (feat. Gunna)"))
        assertTrue(TrackMetadataCleaner.titleMatches("Senden Daha Güzel", "Senden Daha Guzel (Akustik)"))
        assertTrue(TrackMetadataCleaner.titleMatches("Do I Wanna Know?", "Do I Wanna Know"))
        assertFalse(TrackMetadataCleaner.titleMatches("No Rush", "Blinding Lights"))
        assertFalse(TrackMetadataCleaner.titleMatches("No Rush", ""))
    }

    @Test
    fun youtubeTimedLyricsParser_extractSearchCandidatesScoresArtistAndTitle() {
        val searchJson = """
            {
              "contents": {
                "items": [
                  {
                    "musicResponsiveListItemRenderer": {
                      "playlistItemData": {"videoId": "U2R9XhmpPn0"},
                      "flexColumns": [
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "No Rush"}]}}},
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Song • Mzade • 2:16"}]}}}
                      ]
                    }
                  },
                  {
                    "musicResponsiveListItemRenderer": {
                      "playlistItemData": {"videoId": "wrongSongId"},
                      "flexColumns": [
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "No Guidance (feat. Drake)"}]}}},
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Chris Brown • Indigo • 4:21"}]}}}
                      ]
                    }
                  },
                  {
                    "musicResponsiveListItemRenderer": {
                      "playlistItemData": {"videoId": "TVgnjs_ttDg"},
                      "flexColumns": [
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "No Rush"}]}}},
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Song • Chris Brown • 3:40"}]}}}
                      ]
                    }
                  },
                  {
                    "musicResponsiveListItemRenderer": {
                      "playlistItemData": {"videoId": "xxxxxxxxxxx"},
                      "flexColumns": [
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Random Song"}]}}},
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Other Artist • 3:00"}]}}}
                      ]
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val ranked = YouTubeTimedLyricsParser.extractSearchCandidates(
            searchJson = searchJson,
            expectedTitle = "No Rush",
            expectedArtist = "Chris Brown",
            limit = 5
        )
        assertEquals(listOf("TVgnjs_ttDg"), ranked)
    }

    @Test
    fun youtubeTimedLyricsParser_extractSearchCandidatesSupportsDashSplitVideoTitlesAndRejectsAllMismatches() {
        val dashJson = """
            {
              "contents": {
                "items": [
                  {
                    "musicResponsiveListItemRenderer": {
                      "playlistItemData": {"videoId": "M2-Hv02DnEM"},
                      "flexColumns": [
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Wiz Khalifa - No Rush (AUDIO)"}]}}},
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Video • DatPiff • 366K views"}]}}}
                      ]
                    }
                  },
                  {
                    "musicResponsiveListItemRenderer": {
                      "playlistItemData": {"videoId": "U2R9XhmpPn0"},
                      "flexColumns": [
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "No Rush"}]}}},
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Song • Mzade • 2:16"}]}}}
                      ]
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        assertEquals(
            listOf("M2-Hv02DnEM"),
            YouTubeTimedLyricsParser.extractSearchCandidates(
                searchJson = dashJson,
                expectedTitle = "No Rush",
                expectedArtist = "Wiz Khalifa",
                limit = 5
            )
        )

        // All items mismatch -> MUST return emptyList (no blind regex fallback)
        assertTrue(
            YouTubeTimedLyricsParser.extractSearchCandidates(
                searchJson = dashJson,
                expectedTitle = "No Rush",
                expectedArtist = "Ella Mai",
                limit = 5
            ).isEmpty()
        )
    }

    @Test
    fun youtubeTimedLyricsParser_extractSearchCandidatesFallsBackToRegexWhenSchemaDiffers() {
        val fallbackJson = """{"items":[{"videoId":"TVgnjs_ttDg"},{"videoId":"esKJ8BbauGk"}]}"""
        val ranked = YouTubeTimedLyricsParser.extractSearchCandidates(
            searchJson = fallbackJson,
            expectedTitle = "No Rush",
            expectedArtist = "Chris Brown",
            limit = 3
        )
        assertEquals(listOf("TVgnjs_ttDg", "esKJ8BbauGk"), ranked)
    }

    @Test
    fun youtubeTimedLyricsParser_parsePlainLyricsFromWebRemixShelf() {
        val webRemixBrowseJson = """
            {
              "contents": {
                "sectionListRenderer": {
                  "contents": [
                    {
                      "musicDescriptionShelfRenderer": {
                        "description": {
                          "runs": [
                            {"text": "First lyric line\nSecond lyric line\n\nThird lyric line"}
                          ]
                        }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        assertEquals(
            "First lyric line\nSecond lyric line\n\nThird lyric line",
            YouTubeTimedLyricsParser.parsePlainLyrics(webRemixBrowseJson)
        )
    }

    @Test
    fun syncEngine_booleanTogglesHandleAllFourCombosAndFallbacks() {
        val dualLine = LyricLine(1_000L, "Hello world", "Merhaba dünya")
        val untranslated = LyricLine(2_000L, "No translation yet", null)
        val sameLine = LyricLine(3_000L, "Yeah yeah", "yeah yeah")

        // 1. (true, true) -> dual
        val bothOn = LyricSyncEngine.computeDisplayState(dualLine, showOriginal = true, showTranslation = true)
        assertTrue(bothOn.showOriginal)
        assertEquals("Hello world", bothOn.originalText)
        assertTrue(bothOn.showTurkish)
        assertEquals("Merhaba dünya", bothOn.turkishText)

        // (true, true) without translation or identical translation -> original only
        val bothOnNoTr = LyricSyncEngine.computeDisplayState(untranslated, showOriginal = true, showTranslation = true)
        assertTrue(bothOnNoTr.showOriginal)
        assertEquals("No translation yet", bothOnNoTr.originalText)
        assertFalse(bothOnNoTr.showTurkish)
        assertEquals("", bothOnNoTr.turkishText)

        val bothOnSame = LyricSyncEngine.computeDisplayState(sameLine, showOriginal = true, showTranslation = true)
        assertTrue(bothOnSame.showOriginal)
        assertFalse(bothOnSame.showTurkish)

        // 2. (true, false) -> original only
        val origOnly = LyricSyncEngine.computeDisplayState(dualLine, showOriginal = true, showTranslation = false)
        assertTrue(origOnly.showOriginal)
        assertEquals("Hello world", origOnly.originalText)
        assertFalse(origOnly.showTurkish)
        assertEquals("", origOnly.turkishText)

        // 3. (false, true) -> Turkish only when translation exists
        val trOnly = LyricSyncEngine.computeDisplayState(dualLine, showOriginal = false, showTranslation = true)
        assertFalse(trOnly.showOriginal)
        assertEquals("", trOnly.originalText)
        assertTrue(trOnly.showTurkish)
        assertEquals("Merhaba dünya", trOnly.turkishText)

        // (false, true) graceful fallback to original when no distinct translation exists
        val trOnlyFallback = LyricSyncEngine.computeDisplayState(untranslated, showOriginal = false, showTranslation = true)
        assertTrue(trOnlyFallback.showOriginal)
        assertEquals("No translation yet", trOnlyFallback.originalText)
        assertFalse(trOnlyFallback.showTurkish)

        // 4. (false, false) -> safety fallback treated as both true
        val bothOff = LyricSyncEngine.computeDisplayState(dualLine, showOriginal = false, showTranslation = false)
        assertTrue(bothOff.showOriginal)
        assertEquals("Hello world", bothOff.originalText)
        assertTrue(bothOff.showTurkish)
        assertEquals("Merhaba dünya", bothOff.turkishText)

        // Blank / null -> EMPTY regardless of toggles
        assertTrue(LyricSyncEngine.computeDisplayState(null, true, true).isEmpty)
        assertTrue(LyricSyncEngine.computeDisplayState(LyricLine(0L, "   ", "tr"), false, true).isEmpty)
    }

    @Test
    fun gtxTranslateParser_parsesSegmentsAndHandlesMalformedBodies() {
        val sample = """[[["Merhaba dünya\n","Hello world\n",null,null,10],["Nasılsın\n","How are you",null,null,10]],null,"en"]"""
        assertEquals("Merhaba dünya\nNasılsın", GtxTranslateParser.parseTranslatedText(sample))

        val withNullSeg = """[[["İlk satır\n","First\n"],[null,"x"],["İkinci","Second"]],null,"en"]"""
        assertEquals("İlk satır\nİkinci", GtxTranslateParser.parseTranslatedText(withNullSeg))

        assertNull(GtxTranslateParser.parseTranslatedText(""))
        assertNull(GtxTranslateParser.parseTranslatedText("not json"))
        assertNull(GtxTranslateParser.parseTranslatedText("[]"))
        assertNull(GtxTranslateParser.parseTranslatedText("""[[[null,"x"]],null,"en"]"""))
    }

    @Test
    fun gtxTranslateParser_chunksUniqueNonBlankLinesWithLimits() {
        val lines = listOf(
            "  Hello  ",
            "",
            "World",
            "Hello",
            "   ",
            "Third line",
            "Fourth line",
            "Fifth line"
        )
        val chunks = GtxTranslateParser.chunkUniqueLines(lines, maxLinesPerChunk = 2, maxCharsPerChunk = 1200)
        assertEquals(
            listOf(
                listOf("Hello", "World"),
                listOf("Third line", "Fourth line"),
                listOf("Fifth line")
            ),
            chunks
        )

        val charLimited = GtxTranslateParser.chunkUniqueLines(
            listOf("123456", "789012", "abcd", "efgh"),
            maxLinesPerChunk = 20,
            maxCharsPerChunk = 12
        )
        assertEquals(
            listOf(
                listOf("123456"),
                listOf("789012", "abcd"),
                listOf("efgh")
            ),
            charLimited
        )

        val oversized = GtxTranslateParser.chunkUniqueLines(
            listOf("super-long-line", "ok"),
            maxLinesPerChunk = 20,
            maxCharsPerChunk = 5
        )
        assertEquals(listOf(listOf("super-long-line"), listOf("ok")), oversized)
        assertTrue(GtxTranslateParser.chunkUniqueLines(listOf("", "   ")).isEmpty())
    }

    @Test
    fun metadataCleaner_isLikelyTurkishRejectsForeignFalsePositives() {
        // English song repeating the name "Ben" (classic false positive)
        val benSong = listOf(
            LyricLine(0L, "Ben, the two of us need look no more"),
            LyricLine(3000L, "Ben, we don't need to hide"),
            LyricLine(6000L, "Ben's the one who understands"),
            LyricLine(9000L, "With a friend to call my own")
        )
        assertFalse(TrackMetadataCleaner.isLikelyTurkish(benSong))

        // Spanish words matching ambiguous Turkish words ("ama", "sana")
        val spanishSong = listOf(
            LyricLine(0L, "Ella te ama todo el día"),
            LyricLine(3000L, "Y su alma es sana"),
            LyricLine(6000L, "Ama la vida siempre"),
            LyricLine(9000L, "Mi corazón sana hoy")
        )
        assertFalse(TrackMetadataCleaner.isLikelyTurkish(spanishSong))

        // German song containing "senden" and Scandinavian "var"
        val germanNordic = listOf(
            LyricLine(0L, "Wir senden dir ein Licht"),
            LyricLine(3000L, "Wir senden dir Liebe"),
            LyricLine(6000L, "Var är du min vän"),
            LyricLine(9000L, "Det var en gång")
        )
        assertFalse(TrackMetadataCleaner.isLikelyTurkish(germanNordic))

        // Romanian ş-only lines (no ğ/ı/İ and no Turkish words)
        val romanian = listOf(
            LyricLine(0L, "Şi nu mai pot"),
            LyricLine(3000L, "Şi te iubesc"),
            LyricLine(6000L, "Aşa e viaţa")
        )
        assertFalse(TrackMetadataCleaner.isLikelyTurkish(romanian))

        // Single Turkish ad-lib line inside a longer English song
        val mostlyEnglish = listOf(LyricLine(0L, "Çok güzel aşkım")) +
            (1..14).map { LyricLine(it * 2000L, "I am singing in English tonight line $it") }
        assertFalse(TrackMetadataCleaner.isLikelyTurkish(mostlyEnglish))

        // ASCII-folded Turkish song still detected
        val asciiTurkish = listOf(
            LyricLine(0L, "Ben seni cok seviyorum"),
            LyricLine(3000L, "Sen benim her seyimsin"),
            LyricLine(6000L, "Ama gitme kal burada"),
            LyricLine(9000L, "Yok senden baskasi")
        )
        assertTrue(TrackMetadataCleaner.isLikelyTurkish(asciiTurkish))
    }

    @Test
    fun youtubeTimedLyricsParser_durationScoringPrefersExactAudio() {
        val searchJson = """
            {
              "contents": {
                "items": [
                  {
                    "musicResponsiveListItemRenderer": {
                      "playlistItemData": {"videoId": "longVid405s"},
                      "flexColumns": [
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Slow Breath Slow Blinking"}]}}},
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Song • Kira West • 4:05"}]}}}
                      ]
                    }
                  },
                  {
                    "musicResponsiveListItemRenderer": {
                      "playlistItemData": {"videoId": "TsimYqIBwPc"},
                      "flexColumns": [
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Slow Breath Slow Blinking"}]}}},
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Song • Kira West • 3:18"}]}}}
                      ]
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val ranked = YouTubeTimedLyricsParser.extractSearchCandidates(
            searchJson = searchJson,
            expectedTitle = "Slow Breath Slow Blinking",
            expectedArtist = "Kira West",
            limit = 5,
            expectedDurationMs = 198_000L
        )
        assertEquals("TsimYqIBwPc", ranked.first())
        assertEquals(listOf("TsimYqIBwPc", "longVid405s"), ranked)
    }

    @Test
    fun lrclibCandidatePicker_enforcesStrict10sSyncedDurationGuard() {
        // Exact <=3s beats <=10s
        val closeAndMid = """
            [
              {"artistName":"The Weeknd","trackName":"Blinding Lights","duration":206,"syncedLyrics":"[00:01.00]Mid"},
              {"artistName":"The Weeknd","trackName":"Blinding Lights","duration":202,"syncedLyrics":"[00:01.00]Exact"}
            ]
        """.trimIndent()
        val pickedExact = LyricsRepository.pickBestLrclibCandidate(closeAndMid, 200L, "The Weeknd", "Blinding Lights")
        assertEquals("[00:01.00]Exact", pickedExact.syncedLrc)

        // <=10s accepted when no <=3s match exists
        val midOnly = """
            [
              {"artistName":"The Weeknd","trackName":"Blinding Lights","duration":209,"syncedLyrics":"[00:01.00]Within10s"}
            ]
        """.trimIndent()
        val pickedMid = LyricsRepository.pickBestLrclibCandidate(midOnly, 200L, "The Weeknd", "Blinding Lights")
        assertEquals("[00:01.00]Within10s", pickedMid.syncedLrc)

        // >10s synced MUST be rejected; plain fallback remains allowed
        val farMismatch = """
            [
              {"artistName":"The Weeknd","trackName":"Blinding Lights","duration":245,"syncedLyrics":"[00:01.00]Wrong","plainLyrics":"Fallback plain"}
            ]
        """.trimIndent()
        val pickedFar = LyricsRepository.pickBestLrclibCandidate(farMismatch, 200L, "The Weeknd", "Blinding Lights")
        assertNull(pickedFar.syncedLrc)
        assertEquals("Fallback plain", pickedFar.plainLyrics)
    }

    @Test
    fun ttmlLyricsParser_parsesAppleMusicWordSpansEntitiesAndBreaks() {
        val ttmlXml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
              <head><metadata><iTunesMetadata><songwriters><songwriter>Artist</songwriter></songwriters></iTunesMetadata></metadata></head>
              <body dur="03:21.570">
                <div>
                  <p begin="27.395" end="28.960"><span begin="27.395" end="27.549">I&apos;ve</span> <span begin="27.549" end="27.740">been</span> <span begin="27.740" end="28.077">tryna</span> <span begin="28.077" end="28.960">call &amp; wait</span></p>
                  <p begin="35.000" end="38.200"><span>♪</span></p>
                  <p begin="01:11.980" end="01:14.500"><span>Don&#39;t</span> <span>let</span> <span>&quot;it&quot;</span> <span>fade</span></p>
                  <p begin="01:16:15" end="01:18.000"><span>Won</span><span>der</span> <span>&#x27;bout</span> <span>you</span></p>
                  <p begin="01:02:03.450" end="01:02:06.000"><span>Final</span> <span>&lt;line&gt;</span></p>
                </div>
              </body>
            </tt>
        """.trimIndent()
        val jsonBody = org.json.JSONObject().put("ttml", ttmlXml).toString()

        val parsed = TtmlLyricsParser.parse(jsonBody)
        assertEquals(6, parsed.size)
        assertEquals(LyricLine(27_395L, "I've been tryna call & wait"), parsed[0])
        assertEquals(LyricLine(28_960L, ""), parsed[1]) // 71980 - 28960 > 3500ms break
        assertEquals(LyricLine(71_980L, "Don't let \"it\" fade"), parsed[2])
        assertEquals(LyricLine(76_500L, "Wonder 'bout you"), parsed[3]) // 01:16:15 @ 30fps = 76_500ms
        assertEquals(LyricLine(78_000L, ""), parsed[4]) // 3723450 - 78000 > 3500ms break
        assertEquals(LyricLine(3_723_450L, "Final <line>"), parsed[5])
    }

    @Test
    fun ttmlLyricsParser_handlesMalformedAndEmptyPayloads() {
        assertTrue(TtmlLyricsParser.parse("").isEmpty())
        assertTrue(TtmlLyricsParser.parse("not json").isEmpty())
        assertTrue(TtmlLyricsParser.parse("""{"ttml":""}""").isEmpty())
        assertTrue(TtmlLyricsParser.parse("""{"other":"value"}""").isEmpty())
        assertTrue(TtmlLyricsParser.parse("""{"ttml":"<tt><body><p begin='bad'>x</p></body></tt>"}""").isEmpty())
    }

    @Test
    fun youtubeTimedLyricsParser_parsePlainLyricsFallsBackToUntimedTimedLyricsData() {
        val untimedBrowse = """
            {
              "frameworkUpdates": {
                "entityBatchUpdate": {
                  "timedLyricsData": [
                    {"lyricLine": "Bare feet on cold stone"},
                    {"lyricLine": "♪"},
                    {"lyricLine": "City hum so far below"}
                  ]
                }
              }
            }
        """.trimIndent()
        assertTrue(YouTubeTimedLyricsParser.parseTimedLyrics(untimedBrowse).isEmpty())
        assertEquals(
            "Bare feet on cold stone\n\nCity hum so far below",
            YouTubeTimedLyricsParser.parsePlainLyrics(untimedBrowse)
        )
    }
}
