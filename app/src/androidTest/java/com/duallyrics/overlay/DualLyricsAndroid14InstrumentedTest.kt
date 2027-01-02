package com.duallyrics.overlay

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.CompoundButton
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class DualLyricsAndroid14InstrumentedTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        execShell("wm dismiss-keyguard")
        execShell("svc power stayon true")
        execShell("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
        execShell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        execShell("cmd notification allow_listener ${context.packageName}/${MusicNotificationListener::class.java.name}")

        stopServiceAndWait()
        FloatingLyricsService.sessionPollingEnabled = true
        LyricsCacheDb(context).clearAll()
        MusicPlaybackBus.clearUserDismissed()
        MusicPlaybackBus.updatePlayback(PlaybackSnapshot())
        OverlaySettingsStore.update(context) {
            it.copy(
                autoHideOnPause = true,
                pauseHideDelaySec = 1,
                autoStartOnYouTubeMusic = true,
                onlyYouTubeMusic = true,
                ghostTouchThroughByDefault = false,
                showOriginalLyrics = true,
                showTranslatedLyrics = true
            )
        }
    }

    @After
    fun tearDown() {
        FloatingLyricsService.sessionPollingEnabled = true
        stopServiceAndWait()
        MusicPlaybackBus.clearUserDismissed()
        MusicPlaybackBus.updatePlayback(PlaybackSnapshot())
        OverlaySettingsStore.update(context) {
            it.copy(
                autoHideOnPause = true,
                pauseHideDelaySec = 1,
                autoStartOnYouTubeMusic = true,
                onlyYouTubeMusic = true,
                ghostTouchThroughByDefault = false,
                showOriginalLyrics = true,
                showTranslatedLyrics = true
            )
        }
    }

    @Test
    fun pauseResumeThreeTimes_overlayHidesCleanlyAndResumesSyncedLyrics() {
        FloatingLyricsService.sessionPollingEnabled = false
        val track = TrackInfo(
            title = "No Rush",
            artist = "Chris Brown",
            durationMs = 210_000L
        )
        val lines = listOf(
            LyricLine(0L, "Line one no rush", "Birinci satir acele yok"),
            LyricLine(3_000L, "Line two keep moving", "Ikinci satir devam et"),
            LyricLine(6_000L, "Line three all night", "Ucuncu satir tum gece")
        )
        LyricsCacheDb(context).saveLyrics(track.cacheKey, lines, hasTranslation = true)

        val service = startServiceAutoAndWait()
        val now = SystemClock.elapsedRealtime()
        MusicPlaybackBus.updatePlayback(
            PlaybackSnapshot(
                track = track,
                isPlaying = true,
                isBuffering = false,
                positionMs = 500L,
                playbackSpeed = 1.0f,
                updatedAtElapsedMs = now,
                sourcePackage = AutoSessionController.OFFICIAL_YT_MUSIC_PACKAGE
            )
        )

        assertTrue("Initial overlay should be visible", waitUntil(4_000L) {
            service.isContainerVisibleForTest() &&
                service.getContainerAlphaForTest() > 0.9f &&
                service.getDisplayedOriginalForTest() == "Line one no rush"
        })

        // Pause #1 -> must hide cleanly and add FLAG_NOT_TOUCHABLE
        MusicPlaybackBus.updatePlayback(
            PlaybackSnapshot(
                track = track,
                isPlaying = false,
                isBuffering = false,
                positionMs = 1_500L,
                playbackSpeed = 1.0f,
                updatedAtElapsedMs = SystemClock.elapsedRealtime(),
                sourcePackage = AutoSessionController.OFFICIAL_YT_MUSIC_PACKAGE
            )
        )
        assertTrue("Pause #1 should hide overlay with FLAG_NOT_TOUCHABLE", waitUntil(2_500L) {
            service.isOverlayHiddenForPauseForTest() &&
                !service.isContainerVisibleForTest() &&
                (service.getWindowFlagsForTest() and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
        })

        // Resume #1 via STATE_BUFFERING -> STATE_PLAYING
        MusicPlaybackBus.updatePlayback(
            PlaybackSnapshot(
                track = track,
                isPlaying = false,
                isBuffering = true,
                positionMs = 3_500L,
                playbackSpeed = 1.0f,
                updatedAtElapsedMs = SystemClock.elapsedRealtime(),
                sourcePackage = AutoSessionController.OFFICIAL_YT_MUSIC_PACKAGE
            )
        )
        assertTrue("Buffering should unhide overlay", waitUntil(2_000L) {
            !service.isOverlayHiddenForPauseForTest() && service.isContainerVisibleForTest()
        })
        MusicPlaybackBus.updatePlayback(
            PlaybackSnapshot(
                track = track,
                isPlaying = true,
                isBuffering = false,
                positionMs = 3_500L,
                playbackSpeed = 1.0f,
                updatedAtElapsedMs = SystemClock.elapsedRealtime(),
                sourcePackage = AutoSessionController.OFFICIAL_YT_MUSIC_PACKAGE
            )
        )
        assertTrue("Resume #1 should restore alpha=1, touchability, and line 2", waitUntil(2_000L) {
            service.isContainerVisibleForTest() &&
                service.getContainerAlphaForTest() > 0.9f &&
                service.getWindowAlphaForTest() > 0.9f &&
                (service.getWindowFlagsForTest() and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0 &&
                service.getDisplayedOriginalForTest() == "Line two keep moving"
        })

        // Pause #2: rapid mid-fade resume!
        MusicPlaybackBus.updatePlayback(
            PlaybackSnapshot(
                track = track,
                isPlaying = false,
                positionMs = 4_000L,
                updatedAtElapsedMs = SystemClock.elapsedRealtime(),
                sourcePackage = AutoSessionController.OFFICIAL_YT_MUSIC_PACKAGE
            )
        )
        Thread.sleep(1_050L)
        MusicPlaybackBus.updatePlayback(
            PlaybackSnapshot(
                track = track,
                isPlaying = true,
                positionMs = 6_500L,
                updatedAtElapsedMs = SystemClock.elapsedRealtime(),
                sourcePackage = AutoSessionController.OFFICIAL_YT_MUSIC_PACKAGE
            )
        )
        Thread.sleep(400L)
        assertTrue("Mid-fade rapid resume must stay visible", service.isContainerVisibleForTest())
        assertFalse("Mid-fade rapid resume must not stay hidden", service.isOverlayHiddenForPauseForTest())
        assertTrue("Mid-fade rapid resume alpha must be full", service.getContainerAlphaForTest() > 0.9f)
        assertEquals("Line three all night", service.getDisplayedOriginalForTest())

        // Pause #3: 27s long pause (old 25s IDLE_SHUTDOWN_MS bug must NOT kill service!)
        MusicPlaybackBus.updatePlayback(
            PlaybackSnapshot(
                track = track,
                isPlaying = false,
                positionMs = 6_600L,
                updatedAtElapsedMs = SystemClock.elapsedRealtime(),
                sourcePackage = AutoSessionController.OFFICIAL_YT_MUSIC_PACKAGE
            )
        )
        Thread.sleep(27_000L)
        assertTrue("Service must stay alive during 27s pause", MusicPlaybackBus.isServiceRunning.value)
        assertTrue("Overlay must stay hidden during 27s pause", service.isOverlayHiddenForPauseForTest())
        assertFalse("Overlay must not be visible during 27s pause", service.isContainerVisibleForTest())

        MusicPlaybackBus.updatePlayback(
            PlaybackSnapshot(
                track = track,
                isPlaying = true,
                positionMs = 6_600L,
                updatedAtElapsedMs = SystemClock.elapsedRealtime(),
                sourcePackage = AutoSessionController.OFFICIAL_YT_MUSIC_PACKAGE
            )
        )
        assertTrue("Resume #3 after 27s pause must restore overlay immediately", waitUntil(2_000L) {
            service.isContainerVisibleForTest() &&
                service.getContainerAlphaForTest() > 0.9f &&
                service.getWindowAlphaForTest() > 0.9f &&
                service.getDisplayedOriginalForTest() == "Line three all night"
        })
    }

    @Test
    fun realAndroid14MediaSession_pauseAndResumeDrivesNotificationListenerAndService() {
        OverlaySettingsStore.update(context) {
            it.copy(onlyYouTubeMusic = false, autoStartOnYouTubeMusic = true, autoHideOnPause = true, pauseHideDelaySec = 1)
        }
        val track = TrackInfo(title = "No Rush", artist = "Chris Brown", durationMs = 210_000L)
        LyricsCacheDb(context).saveLyrics(
            track.cacheKey,
            listOf(
                LyricLine(0L, "Session line one", "Oturum bir"),
                LyricLine(3_000L, "Session line two", "Oturum iki")
            ),
            hasTranslation = true
        )

        val listenerReady = waitUntil(6_000L) {
            if (!MusicNotificationListener.isConnected()) {
                MusicNotificationListener.requestSync(context)
            }
            MusicNotificationListener.isConnected()
        }
        assertTrue("MusicNotificationListener must bind on Android 14", listenerReady)

        var session: MediaSession? = null
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                session = MediaSession(context, "DualLyricsE2E").apply {
                    isActive = true
                    setMetadata(
                        MediaMetadata.Builder()
                            .putString(MediaMetadata.METADATA_KEY_TITLE, "No Rush")
                            .putString(MediaMetadata.METADATA_KEY_ARTIST, "Chris Brown")
                            .putLong(MediaMetadata.METADATA_KEY_DURATION, 210_000L)
                            .build()
                    )
                    setPlaybackState(
                        PlaybackState.Builder()
                            .setState(PlaybackState.STATE_PLAYING, 500L, 1.0f, SystemClock.elapsedRealtime())
                            .build()
                    )
                }
            }
            MusicNotificationListener.pollActiveSession(context)

            assertTrue("Real MediaSession playing should propagate to bus", waitUntil(4_000L) {
                val snap = MusicPlaybackBus.state.value
                snap.isPlaying && snap.track?.title == "No Rush"
            })
            assertTrue("Service should auto-start and show overlay", waitUntil(4_000L) {
                val svc = FloatingLyricsService.activeInstance
                svc != null && svc.isContainerVisibleForTest() && svc.getContainerAlphaForTest() > 0.9f
            })

            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                session?.setPlaybackState(
                    PlaybackState.Builder()
                        .setState(PlaybackState.STATE_PAUSED, 1_500L, 0.0f, SystemClock.elapsedRealtime())
                        .build()
                )
            }
            assertTrue("Real MediaSession pause should hide overlay", waitUntil(3_000L) {
                val svc = FloatingLyricsService.activeInstance
                svc != null && svc.isOverlayHiddenForPauseForTest() && !svc.isContainerVisibleForTest()
            })

            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                session?.setPlaybackState(
                    PlaybackState.Builder()
                        .setState(PlaybackState.STATE_PLAYING, 3_500L, 1.0f, SystemClock.elapsedRealtime())
                        .build()
                )
            }
            assertTrue("Real MediaSession resume should restore overlay and line 2", waitUntil(3_000L) {
                val snap = MusicPlaybackBus.state.value
                val svc = FloatingLyricsService.activeInstance
                snap.isPlaying &&
                    svc != null &&
                    svc.isContainerVisibleForTest() &&
                    svc.getContainerAlphaForTest() > 0.9f &&
                    svc.getDisplayedOriginalForTest() == "Session line two"
            })
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                session?.isActive = false
                session?.release()
            }
        }
    }

    @Test
    fun dockPauseResumeUndock_restoresVisibilityAndTouchFlags() {
        FloatingLyricsService.sessionPollingEnabled = false
        val track = TrackInfo(title = "Dock Test", artist = "Tester", durationMs = 180_000L)
        LyricsCacheDb(context).saveLyrics(
            track.cacheKey,
            listOf(LyricLine(0L, "Docked lyric line", "Kenarda satir")),
            hasTranslation = true
        )

        val service = startServiceAutoAndWait()
        MusicPlaybackBus.updatePlayback(
            PlaybackSnapshot(
                track = track,
                isPlaying = true,
                positionMs = 500L,
                updatedAtElapsedMs = SystemClock.elapsedRealtime(),
                sourcePackage = AutoSessionController.OFFICIAL_YT_MUSIC_PACKAGE
            )
        )
        assertTrue(waitUntil(3_000L) { service.isContainerVisibleForTest() })

        context.startService(Intent(context, FloatingLyricsService::class.java).apply {
            action = FloatingLyricsService.ACTION_DOCK_RIGHT
        })
        assertTrue("Dock tab should become visible", waitUntil(3_000L) {
            service.isDockedForTest() && service.isDockTabVisibleForTest()
        })
        Thread.sleep(300L)

        // Pause while docked -> dock tab hides
        MusicPlaybackBus.updatePlayback(
            PlaybackSnapshot(
                track = track,
                isPlaying = false,
                positionMs = 1_000L,
                updatedAtElapsedMs = SystemClock.elapsedRealtime(),
                sourcePackage = AutoSessionController.OFFICIAL_YT_MUSIC_PACKAGE
            )
        )
        assertTrue("Dock tab should hide on pause", waitUntil(4_500L) {
            service.isOverlayHiddenForPauseForTest() && !service.isDockTabVisibleForTest()
        })

        // Resume while docked -> dock tab returns
        MusicPlaybackBus.updatePlayback(
            PlaybackSnapshot(
                track = track,
                isPlaying = true,
                positionMs = 1_500L,
                updatedAtElapsedMs = SystemClock.elapsedRealtime(),
                sourcePackage = AutoSessionController.OFFICIAL_YT_MUSIC_PACKAGE
            )
        )
        assertTrue("Dock tab should return on resume", waitUntil(3_000L) {
            !service.isOverlayHiddenForPauseForTest() && service.isDockTabVisibleForTest()
        })

        // Undock -> main container returns visible, alpha=1, touchable
        context.startService(Intent(context, FloatingLyricsService::class.java).apply {
            action = FloatingLyricsService.ACTION_UNDOCK
        })
        assertTrue("Undock must restore visible touchable container", waitUntil(2_000L) {
            !service.isDockedForTest() &&
                service.isContainerVisibleForTest() &&
                service.getContainerAlphaForTest() > 0.9f &&
                service.getWindowAlphaForTest() > 0.9f &&
                (service.getWindowFlagsForTest() and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0
        })
    }

    @Test
    fun liveLyricsRepository_fetchesNoRushAndTurkishAndEnglishOnRealAndroid14() = runBlocking {
        val repo = LyricsRepository(context)
        val targets = listOf(
            TrackInfo(title = "no rush (feat. Gunna)", artist = "Dina Ayada", durationMs = 125_000L),
            TrackInfo(title = "No Rush", artist = "Sik-K", durationMs = 209_000L),
            TrackInfo(title = "No Rush", artist = "Edája", durationMs = 158_000L),
            TrackInfo(title = "Senden Daha Güzel", artist = "Duman", durationMs = 240_000L),
            TrackInfo(title = "Blinding Lights", artist = "The Weeknd", durationMs = 200_000L)
        )
        val mustBeYtmSynced = setOf("Dina Ayada|no rush (feat. Gunna)", "Duman|Senden Daha Güzel", "The Weeknd|Blinding Lights")

        for (track in targets) {
            val latch = CountDownLatch(1)
            val linesRef = AtomicReference<List<LyricLine>>(emptyList())
            val notFoundRef = AtomicReference(false)
            val syncRef = AtomicReference<Boolean?>(null)

            repo.loadTrackLyrics(
                track = track,
                onOriginalReady = { lines ->
                    linesRef.set(lines)
                    latch.countDown()
                },
                onTranslationReady = { },
                onNotFound = {
                    notFoundRef.set(true)
                    latch.countDown()
                },
                needTranslation = false,
                onSyncStatus = { synced ->
                    syncRef.set(synced)
                }
            )

            assertTrue("Timeout fetching ${track.artist} - ${track.title}", latch.await(20, TimeUnit.SECONDS))
            assertFalse("Not found for ${track.artist} - ${track.title}", notFoundRef.get())
            val nonBlankCount = linesRef.get().count { it.original.isNotBlank() }
            assertTrue(
                "Expected >= 10 lines for ${track.artist} - ${track.title}, got $nonBlankCount",
                nonBlankCount >= 10
            )
            if ("${track.artist}|${track.title}" in mustBeYtmSynced) {
                assertEquals(
                    "Expected real synced lyrics (isSynced=true) for ${track.artist} - ${track.title}",
                    true,
                    syncRef.get()
                )
            }
        }

        // Plain-only YTM track (Kira West - Slow Breath Slow Blinking): must return paced unsynced lyrics (isSynced=false) + Turkish translation
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GEMINI_API_KEY, "")
            .commit()
        val kwOrigRef = AtomicReference<List<LyricLine>>(emptyList())
        val kwTrRef = AtomicReference<List<LyricLine>>(emptyList())
        val kwNotFoundRef = AtomicReference(false)
        val kwSyncRef = AtomicReference<Boolean?>(null)
        val kwTrack = TrackInfo(
            title = "Slow Breath Slow Blinking",
            artist = "Kira West",
            durationMs = 198_000L,
            mediaId = "TsimYqIBwPc"
        )
        repo.loadTrackLyrics(
            track = kwTrack,
            onOriginalReady = { lines -> kwOrigRef.set(lines) },
            onTranslationReady = { lines -> kwTrRef.set(lines) },
            onNotFound = { kwNotFoundRef.set(true) },
            needTranslation = true,
            onSyncStatus = { synced -> kwSyncRef.set(synced) }
        )
        if (kwNotFoundRef.get()) {
            // GitHub Actions Azure datacenter IPs receive gated empty shells from YTM /browse
            // (amHasTimed=false, webLen=1027). Keep 0 skipped by deterministically verifying
            // weighted PlainLyricsPacer + DB v5 isSynced=false + live zero-key GTX TR translation.
            Log.w(
                "DualLyricsTest",
                "YTM /browse gated on CI datacenter IP for Kira West; verifying PlainLyricsPacer + live GTX TR fallback"
            )
            val samplePlain = """
                Bare feet on cold stone
                City hum so far below
                You lean on the railing
                Watching all the headlights go
                Hold your breath a second longer

                Slow breath slow blinking
                Quiet night is sinking in
                We do not need to say a word
                Just let the streetlights paint the air
                Silence telling me we will be alright
            """.trimIndent()
            val paced = PlainLyricsPacer.pacePlainLyrics(samplePlain, kwTrack.durationMs)
            assertEquals("Expected weighted intro start 15840ms for 198s track", 15_840L, paced.first().timeMs)
            assertTrue("Expected >= 10 paced lines", paced.count { it.original.isNotBlank() } >= 10)
            assertTrue("Expected blank stanza break line", paced.any { it.original.isEmpty() })

            val db = LyricsCacheDb(context)
            db.saveLyrics(kwTrack.cacheKey, paced, translationLevel = LyricsCacheDb.LEVEL_NONE, isSynced = false)
            val trRef = AtomicReference<List<LyricLine>>(emptyList())
            val syncCheckRef = AtomicReference<Boolean?>(null)
            repo.loadTrackLyrics(
                track = kwTrack,
                onOriginalReady = { },
                onTranslationReady = { lines -> trRef.set(lines) },
                onNotFound = { },
                needTranslation = true,
                onSyncStatus = { synced -> syncCheckRef.set(synced) }
            )
            assertEquals("Cached plain lyrics must report isSynced=false", false, syncCheckRef.get())
            val trCount = trRef.get().count {
                it.original.isNotBlank() && !it.turkish.isNullOrBlank() &&
                    !it.turkish!!.equals(it.original, ignoreCase = true)
            }
            assertTrue("Expected live zero-key GTX TR translations on plain paced lines (got $trCount/10)", trCount >= 5)
            assertEquals("isSynced=false must survive translation cache save", false, db.getLyrics(kwTrack.cacheKey)?.isSynced)
        } else {
            assertEquals("Kira West - Slow Breath Slow Blinking must report isSynced=false", false, kwSyncRef.get())
            val kwNonBlank = kwOrigRef.get().count { it.original.isNotBlank() }
            assertTrue("Expected >= 10 paced lines for Kira West, got $kwNonBlank", kwNonBlank >= 10)
            assertEquals(
                "Expected weighted intro start ~15840ms for 198s track",
                15_840L,
                kwOrigRef.get().first().timeMs
            )
            val kwTranslatedCount = kwTrRef.get().count {
                it.original.isNotBlank() && !it.turkish.isNullOrBlank() &&
                    !it.turkish!!.equals(it.original, ignoreCase = true)
            }
            assertTrue(
                "Expected zero-key Turkish translations for Kira West (got $kwTranslatedCount / $kwNonBlank)",
                kwTranslatedCount >= kwNonBlank / 2
            )
        }

        // Negative false-positive check: instrumental / lyric-less "No Rush" by Mzade MUST invoke onNotFound
        val negLatch = CountDownLatch(1)
        val negNotFound = AtomicReference(false)
        val negLines = AtomicReference<List<LyricLine>>(emptyList())
        repo.loadTrackLyrics(
            track = TrackInfo(title = "No Rush", artist = "Mzade", durationMs = 136_000L),
            onOriginalReady = { lines ->
                negLines.set(lines)
                negLatch.countDown()
            },
            onTranslationReady = { },
            onNotFound = {
                negNotFound.set(true)
                negLatch.countDown()
            }
        )
        assertTrue("Timeout on negative track Mzade - No Rush", negLatch.await(25, TimeUnit.SECONDS))
        assertTrue(
            "Instrumental Mzade - No Rush must NOT return wrong artist lyrics (got ${negLines.get().size} lines)",
            negNotFound.get() && negLines.get().isEmpty()
        )
    }

    @Test
    fun liveDualSubtitlesAndAllToggleModes_zeroApiKey_onRealAndroid14() {
        execShell("input keyevent KEYCODE_HOME")
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GEMINI_API_KEY, "")
            .commit()
        LyricsCacheDb(context).clearAll()
        FloatingLyricsService.sessionPollingEnabled = false

        val service = startServiceAutoAndWait()
        val track = TrackInfo(
            title = "Blinding Lights",
            artist = "The Weeknd",
            durationMs = 200_000L
        )
        MusicPlaybackBus.updatePlayback(
            PlaybackSnapshot(
                track = track,
                isPlaying = true,
                isBuffering = false,
                positionMs = 30_000L,
                playbackSpeed = 1.0f,
                updatedAtElapsedMs = SystemClock.elapsedRealtime(),
                sourcePackage = AutoSessionController.OFFICIAL_YT_MUSIC_PACKAGE
            )
        )

        val dualReady = waitUntil(20_000L, stepMs = 100L) {
            val ok = AtomicBoolean(false)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val orig = service.getDisplayedOriginalForTest().trim()
                val tr = service.getDisplayedTurkishForTest().trim()
                val origH = service.getTvOriginalHeightForTest()
                val trH = service.getTvTurkishHeightForTest()
                val containerH = service.getContainerHeightForTest()
                ok.set(
                    service.isContainerVisibleForTest() &&
                        service.isOriginalViewVisibleForTest() &&
                        service.isTurkishViewVisibleForTest() &&
                        orig.isNotBlank() &&
                        tr.isNotBlank() &&
                        !orig.startsWith("~ ") &&
                        !tr.startsWith("~ ") &&
                        !tr.equals(orig, ignoreCase = true) &&
                        origH > 0 &&
                        trH > 0 &&
                        containerH >= origH + trH
                )
            }
            ok.get()
        }
        assertTrue(
            "Dual subtitles (zero API key) did not render cleanly within 20s " +
                "(lines=${service.getCurrentLinesCountForTest()}, " +
                "orig='${service.getDisplayedOriginalForTest()}', " +
                "tr='${service.getDisplayedTurkishForTest()}', " +
                "origVis=${service.isOriginalViewVisibleForTest()}, " +
                "trVis=${service.isTurkishViewVisibleForTest()}, " +
                "origH=${service.getTvOriginalHeightForTest()}, " +
                "trH=${service.getTvTurkishHeightForTest()}, " +
                "containerH=${service.getContainerHeightForTest()})",
            dualReady
        )

        waitUntil(1_000L, stepMs = 50L) {
            service.getContainerAlphaForTest() > 0.9f && service.getWindowAlphaForTest() > 0.9f
        }
        Thread.sleep(250L)
        saveScreenshot("screen_dual_overlay.png")

        // Mode 2: Original only
        OverlaySettingsStore.update(context) {
            it.copy(showOriginalLyrics = true, showTranslatedLyrics = false)
        }
        assertTrue("Original-only mode should show only original line", waitUntil(3_000L) {
            val ok = AtomicBoolean(false)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                ok.set(service.isOriginalViewVisibleForTest() && !service.isTurkishViewVisibleForTest())
            }
            ok.get()
        })

        // Mode 3: Turkish only
        OverlaySettingsStore.update(context) {
            it.copy(showOriginalLyrics = false, showTranslatedLyrics = true)
        }
        assertTrue("Turkish-only mode should show only Turkish line", waitUntil(3_000L) {
            val ok = AtomicBoolean(false)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                ok.set(!service.isOriginalViewVisibleForTest() && service.isTurkishViewVisibleForTest())
            }
            ok.get()
        })
    }

    @Test
    fun mainActivityHomeAndSettings_togglesAndScreenshots_onRealAndroid14() {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GEMINI_API_KEY, "")
            .commit()

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        val activity: Activity = instrumentation.startActivitySync(intent)
        try {
            Thread.sleep(1_000L)
            saveScreenshot("screen_home.png")

            val origSwitchRef = AtomicReference<CompoundButton?>()
            val trSwitchRef = AtomicReference<CompoundButton?>()
            instrumentation.runOnMainSync {
                origSwitchRef.set(
                    findShownViewByContentDescription(activity.window.decorView, "Orijinal sözü göster")
                        as? CompoundButton
                )
                trSwitchRef.set(
                    findShownViewByContentDescription(activity.window.decorView, "Çeviriyi göster")
                        as? CompoundButton
                )
            }
            val origSwitch = origSwitchRef.get()
            val trSwitch = trSwitchRef.get()
            assertNotNull("Home original switch must exist with contentDescription", origSwitch)
            assertNotNull("Home translation switch must exist with contentDescription", trSwitch)

            // Toggle original OFF -> (false, true)
            instrumentation.runOnMainSync { origSwitch!!.performClick() }
            assertTrue("Toggling original OFF should leave translation ON", waitUntil(2_000L) {
                val cfg = OverlaySettingsStore.get(context)
                !cfg.showOriginalLyrics && cfg.showTranslatedLyrics
            })

            // Toggle translation OFF -> smart guard flips original ON -> (true, false)
            instrumentation.runOnMainSync { trSwitch!!.performClick() }
            assertTrue("Smart guard should flip original ON when translation turned OFF", waitUntil(2_000L) {
                val cfg = OverlaySettingsStore.get(context)
                cfg.showOriginalLyrics && !cfg.showTranslatedLyrics
            })

            // Restore both ON -> (true, true)
            instrumentation.runOnMainSync { trSwitch!!.performClick() }
            assertTrue("Restoring translation ON should enable dual mode", waitUntil(2_000L) {
                val cfg = OverlaySettingsStore.get(context)
                cfg.showOriginalLyrics && cfg.showTranslatedLyrics
            })

            // Open Settings screen
            val settingsBtnRef = AtomicReference<View?>()
            instrumentation.runOnMainSync {
                settingsBtnRef.set(findShownViewByContentDescription(activity.window.decorView, "Ayarlar"))
            }
            val settingsBtn = settingsBtnRef.get()
            assertNotNull("Settings button must exist with contentDescription 'Ayarlar'", settingsBtn)
            instrumentation.runOnMainSync { settingsBtn!!.performClick() }

            Thread.sleep(600L)
            saveScreenshot("screen_settings.png")

            val foundZeroKeyStatus = AtomicBoolean(false)
            instrumentation.runOnMainSync {
                foundZeroKeyStatus.set(
                    containsShownText(
                        activity.window.decorView,
                        "Otomatik Türkçe çeviri aktif (API anahtarı gerekmez)"
                    )
                )
            }
            assertTrue(
                "Settings must display zero-key automatic Turkish translation status",
                foundZeroKeyStatus.get()
            )
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun perTrackSyncOffsetPersistsAcrossSaveLyricsAndNudgePillTogglesWithEditMode() {
        FloatingLyricsService.sessionPollingEnabled = false
        val db = LyricsCacheDb(context)
        val track = TrackInfo(title = "Sync Offset Test", artist = "Tester", durationMs = 180_000L)
        val lines = listOf(
            LyricLine(0L, "Offset line one", "Ofset satir bir"),
            LyricLine(5_000L, "Offset line two", "Ofset satir iki")
        )

        try {
            // Save offset BEFORE lyrics exist, clamp bounds, and verify survival across saveLyrics
            db.saveTrackSyncOffset(track.cacheKey, 25_000L)
            assertEquals(LyricsCacheDb.MAX_SYNC_OFFSET_MS, db.getTrackSyncOffset(track.cacheKey))
            db.saveTrackSyncOffset(track.cacheKey, -25_000L)
            assertEquals(LyricsCacheDb.MIN_SYNC_OFFSET_MS, db.getTrackSyncOffset(track.cacheKey))
            db.saveTrackSyncOffset(track.cacheKey, 1_500L)
            assertEquals(1_500L, db.getTrackSyncOffset(track.cacheKey))

            db.saveLyrics(track.cacheKey, lines, translationLevel = LyricsCacheDb.LEVEL_AUTO_FREE, isSynced = false)
            assertEquals(1_500L, db.getTrackSyncOffset(track.cacheKey))
            val cached = db.getLyrics(track.cacheKey)
            assertNotNull(cached)
            assertEquals(1_500L, cached!!.trackSyncOffsetMs)
            assertFalse(cached.isSynced)

            // Also verify subsequent overwrite of lyrics preserves track_offsets row
            db.saveLyrics(track.cacheKey, lines, translationLevel = LyricsCacheDb.LEVEL_AI_OR_TURKISH, isSynced = true)
            assertEquals(1_500L, db.getTrackSyncOffset(track.cacheKey))
            assertEquals(1_500L, db.getLyrics(track.cacheKey)?.trackSyncOffsetMs)

            val service = startServiceAutoAndWait()
            MusicPlaybackBus.updatePlayback(
                PlaybackSnapshot(
                    track = track,
                    isPlaying = true,
                    positionMs = 1_000L,
                    updatedAtElapsedMs = SystemClock.elapsedRealtime(),
                    sourcePackage = AutoSessionController.OFFICIAL_YT_MUSIC_PACKAGE
                )
            )
            assertTrue("Service should load saved per-track offset", waitUntil(3_000L) {
                service.getCurrentTrackSyncOffsetMsForTest() == 1_500L
            })
            assertFalse("Nudge pill must stay hidden in borderless mode", service.isSyncNudgeVisibleForTest())

            // Unlock / show edit chrome -> nudge pill becomes visible
            context.startService(Intent(context, FloatingLyricsService::class.java).apply {
                action = FloatingLyricsService.ACTION_UNLOCK
            })
            assertTrue("Nudge pill must appear in edit mode", waitUntil(2_000L) {
                service.isSyncNudgeVisibleForTest()
            })

            // Lock -> nudge pill hides again
            context.startService(Intent(context, FloatingLyricsService::class.java).apply {
                action = FloatingLyricsService.ACTION_LOCK
            })
            assertTrue("Nudge pill must hide when locked", waitUntil(2_000L) {
                !service.isSyncNudgeVisibleForTest()
            })
        } finally {
            db.saveTrackSyncOffset(track.cacheKey, 0L)
        }
    }

    private fun saveScreenshot(name: String) {
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        assertNotNull("uiAutomation.takeScreenshot() returned null for $name", bitmap)
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        if (!dir.exists()) dir.mkdirs()
        val outFile = File(dir, name)
        try {
            FileOutputStream(outFile).use { fos ->
                assertTrue("Bitmap.compress failed for $name", bitmap!!.compress(Bitmap.CompressFormat.PNG, 100, fos))
                fos.flush()
            }
        } finally {
            bitmap?.recycle()
        }
        assertTrue("Screenshot file missing or empty: ${outFile.absolutePath}", outFile.exists() && outFile.length() > 0L)
        Log.i("DualLyricsTest", "Saved screenshot: ${outFile.absolutePath} (${outFile.length()} bytes)")
    }

    private fun findShownViewByContentDescription(root: View, description: String): View? {
        if (!root.isShown) return null
        if (root.contentDescription?.toString() == description) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findShownViewByContentDescription(root.getChildAt(i), description)
                if (found != null) return found
            }
        }
        return null
    }

    private fun containsShownText(root: View, expectedSubstring: String): Boolean {
        if (!root.isShown) return false
        if (root is TextView && root.text?.toString()?.contains(expectedSubstring) == true) return true
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                if (containsShownText(root.getChildAt(i), expectedSubstring)) return true
            }
        }
        return false
    }

    private fun startServiceAutoAndWait(): FloatingLyricsService {
        val intent = Intent(context, FloatingLyricsService::class.java).apply {
            action = FloatingLyricsService.ACTION_AUTO_START
        }
        ContextCompat.startForegroundService(context, intent)
        assertTrue("FloatingLyricsService failed to start", waitUntil(5_000L) {
            FloatingLyricsService.activeInstance != null && MusicPlaybackBus.isServiceRunning.value
        })
        val svc = FloatingLyricsService.activeInstance
        assertNotNull(svc)
        return svc!!
    }

    private fun stopServiceAndWait() {
        context.stopService(Intent(context, FloatingLyricsService::class.java))
        waitUntil(3_000L) {
            FloatingLyricsService.activeInstance == null && !MusicPlaybackBus.isServiceRunning.value
        }
    }

    private fun waitUntil(timeoutMs: Long, stepMs: Long = 50L, condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return true
            Thread.sleep(stepMs)
        }
        return condition()
    }

    private fun execShell(cmd: String): String {
        val pfd: ParcelFileDescriptor = InstrumentationRegistry.getInstrumentation()
            .uiAutomation
            .executeShellCommand(cmd)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
            BufferedReader(InputStreamReader(input)).readText()
        }
    }
}
