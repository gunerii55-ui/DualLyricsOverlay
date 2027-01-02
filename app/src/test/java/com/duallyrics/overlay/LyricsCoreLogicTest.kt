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

            First line
            [Chorus]
            Second line
            [Nakarat]
            Third line
        """.trimIndent()

        val paced = PlainLyricsPacer.pacePlainLyrics(raw, durationMs = 200_000L)
        assertEquals(3, paced.size)
        assertEquals(10_000L, paced[0].timeMs) // 5% of 200_000
        assertEquals("First line", paced[0].original)
        assertEquals(97_000L, paced[1].timeMs) // midpoint between 10_000 and 184_000
        assertEquals("Second line", paced[1].original)
        assertEquals(184_000L, paced[2].timeMs) // 92% of 200_000
        assertEquals("Third line", paced[2].original)

        val fallback = PlainLyricsPacer.pacePlainLyrics("Only line", durationMs = 0L)
        assertEquals(1, fallback.size)
        assertEquals(10_500L, fallback[0].timeMs) // 5% of default 210_000

        assertTrue(PlainLyricsPacer.pacePlainLyrics("[Verse 1]\n\n[Outro]", 180_000L).isEmpty())
    }

    @Test
    fun syncEngine_supportsDisplayModes() {
        val dualLine = LyricLine(1_000L, "Hello world", "Merhaba dünya")
        val untranslated = LyricLine(2_000L, "No translation", null)

        // AUTO behaves compact < 0.85f and dual >= 0.85f
        val autoCompact = LyricSyncEngine.computeDisplayState(dualLine, 0.75f, DisplayMode.AUTO)
        assertFalse(autoCompact.showOriginal)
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
}
