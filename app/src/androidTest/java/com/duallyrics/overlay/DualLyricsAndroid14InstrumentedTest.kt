package com.duallyrics.overlay

import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.WindowManager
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
import java.io.InputStreamReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
                ghostTouchThroughByDefault = false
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
                ghostTouchThroughByDefault = false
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
        assertTrue("Dock tab should become visible", waitUntil(2_000L) {
            service.isDockedForTest() && service.isDockTabVisibleForTest()
        })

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
        assertTrue("Dock tab should hide on pause", waitUntil(2_500L) {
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
        assertTrue("Dock tab should return on resume", waitUntil(2_000L) {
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

        for (track in targets) {
            val latch = CountDownLatch(1)
            val linesRef = AtomicReference<List<LyricLine>>(emptyList())
            val notFoundRef = AtomicReference(false)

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
                }
            )

            assertTrue("Timeout fetching ${track.artist} - ${track.title}", latch.await(20, TimeUnit.SECONDS))
            assertFalse("Not found for ${track.artist} - ${track.title}", notFoundRef.get())
            val nonBlankCount = linesRef.get().count { it.original.isNotBlank() }
            assertTrue(
                "Expected >= 10 lines for ${track.artist} - ${track.title}, got $nonBlankCount",
                nonBlankCount >= 10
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
