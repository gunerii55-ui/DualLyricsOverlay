package com.duallyrics.overlay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSessionControllerTest {

    @Test
    fun isYouTubeMusicPackage_matchesOnlyYouTubeMusicVariants() {
        assertTrue(AutoSessionController.isYouTubeMusicPackage("com.google.android.apps.youtube.music"))
        assertTrue(AutoSessionController.isYouTubeMusicPackage("app.revanced.android.apps.youtube.music"))
        assertTrue(AutoSessionController.isYouTubeMusicPackage("app.rvx.android.apps.youtube.music"))

        assertFalse(AutoSessionController.isYouTubeMusicPackage("com.google.android.youtube"))
        assertFalse(AutoSessionController.isYouTubeMusicPackage("com.instagram.android"))
        assertFalse(AutoSessionController.isYouTubeMusicPackage("com.spotify.music"))
        assertFalse(AutoSessionController.isYouTubeMusicPackage("com.android.chrome"))
        assertFalse(AutoSessionController.isYouTubeMusicPackage(""))
        assertFalse(AutoSessionController.isYouTubeMusicPackage(null))
    }

    @Test
    fun shouldAutoStart_respectsPlayingTargetPermissionAndRunningFlags() {
        val ctrl = AutoSessionController(rearmPauseMs = 15_000L)

        // Playing YouTube Music with track & permission -> auto start
        assertTrue(
            ctrl.shouldAutoStart(
                nowElapsedMs = 1_000L,
                isPlaying = true,
                isTargetApp = true,
                hasTrack = true,
                isServiceRunning = false,
                autoStartEnabled = true,
                hasOverlayPermission = true
            )
        )

        // Disabled auto-start -> never auto start
        assertFalse(
            ctrl.shouldAutoStart(
                nowElapsedMs = 1_500L,
                isPlaying = true,
                isTargetApp = true,
                hasTrack = true,
                isServiceRunning = false,
                autoStartEnabled = false,
                hasOverlayPermission = true
            )
        )

        // Missing overlay permission -> never auto start
        assertFalse(
            ctrl.shouldAutoStart(
                nowElapsedMs = 1_600L,
                isPlaying = true,
                isTargetApp = true,
                hasTrack = true,
                isServiceRunning = false,
                autoStartEnabled = true,
                hasOverlayPermission = false
            )
        )

        // Already running -> do not re-trigger
        assertFalse(
            ctrl.shouldAutoStart(
                nowElapsedMs = 1_700L,
                isPlaying = true,
                isTargetApp = true,
                hasTrack = true,
                isServiceRunning = true,
                autoStartEnabled = true,
                hasOverlayPermission = true
            )
        )

        // Non-target app playing -> do not auto start
        assertFalse(
            ctrl.shouldAutoStart(
                nowElapsedMs = 1_800L,
                isPlaying = true,
                isTargetApp = false,
                hasTrack = true,
                isServiceRunning = false,
                autoStartEnabled = true,
                hasOverlayPermission = true
            )
        )

        // Paused YouTube Music -> do not auto start
        assertFalse(
            ctrl.shouldAutoStart(
                nowElapsedMs = 1_900L,
                isPlaying = false,
                isTargetApp = true,
                hasTrack = true,
                isServiceRunning = false,
                autoStartEnabled = true,
                hasOverlayPermission = true
            )
        )
    }

    @Test
    fun userDismissed_suppressesReopenUntilLongPauseOrAppCloseOrClear() {
        val ctrl = AutoSessionController(rearmPauseMs = 15_000L)
        ctrl.markUserDismissed(1_000L)
        assertTrue(ctrl.isUserDismissed())

        // Still playing right after user dragged to X -> stay closed
        assertFalse(
            ctrl.shouldAutoStart(2_000L, true, true, true, false, true, true)
        )

        // Brief pause (< 15s) -> still dismissed
        assertFalse(ctrl.shouldAutoStart(5_000L, false, true, true, false, true, true))
        assertFalse(ctrl.shouldAutoStart(12_000L, false, true, true, false, true, true))
        assertFalse(ctrl.shouldAutoStart(13_000L, true, true, true, false, true, true))
        assertTrue(ctrl.isUserDismissed())

        // Long pause (>= 15s) -> re-arms for next playback
        assertFalse(ctrl.shouldAutoStart(20_000L, false, true, true, false, true, true))
        assertFalse(ctrl.shouldAutoStart(35_000L, false, true, true, false, true, true))
        assertFalse(ctrl.isUserDismissed())
        assertTrue(ctrl.shouldAutoStart(36_000L, true, true, true, false, true, true))

        // Dismiss again, then close YouTube Music (isTargetApp = false) -> re-arms immediately
        ctrl.markUserDismissed(40_000L)
        assertTrue(ctrl.isUserDismissed())
        assertFalse(ctrl.shouldAutoStart(41_000L, false, false, false, false, true, true))
        assertFalse(ctrl.isUserDismissed())
        assertTrue(ctrl.shouldAutoStart(42_000L, true, true, true, false, true, true))

        // Explicit manual clear re-arms immediately
        ctrl.markUserDismissed(50_000L)
        ctrl.clearUserDismissed()
        assertFalse(ctrl.isUserDismissed())
        assertTrue(ctrl.shouldAutoStart(50_100L, true, true, true, false, true, true))
    }
}
