package com.duallyrics.overlay

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

const val PREFS_NAME = "duallyrics_prefs"
const val KEY_GEMINI_API_KEY = "gemini_api_key"
const val KEY_OVERLAY_X = "overlay_x"
const val KEY_OVERLAY_Y = "overlay_y"
const val KEY_OVERLAY_SCALE = "overlay_scale"
const val KEY_OVERLAY_LOCKED = "overlay_locked"

class AutoSessionController(private val rearmPauseMs: Long = 15_000L) {

    companion object {
        const val OFFICIAL_YT_MUSIC_PACKAGE = "com.google.android.apps.youtube.music"

        fun isYouTubeMusicPackage(packageName: String?): Boolean {
            if (packageName.isNullOrBlank()) return false
            val pkg = packageName.trim()
            return pkg == OFFICIAL_YT_MUSIC_PACKAGE || pkg.endsWith(".youtube.music")
        }
    }

    @Volatile
    private var userDismissed: Boolean = false

    @Volatile
    private var inactiveSinceElapsedMs: Long? = null

    fun markUserDismissed(nowElapsedMs: Long = 0L) {
        userDismissed = true
        inactiveSinceElapsedMs = null
    }

    fun clearUserDismissed() {
        userDismissed = false
        inactiveSinceElapsedMs = null
    }

    fun isUserDismissed(): Boolean = userDismissed

    fun shouldAutoStart(
        nowElapsedMs: Long,
        isPlaying: Boolean,
        isTargetApp: Boolean,
        hasTrack: Boolean,
        isServiceRunning: Boolean,
        autoStartEnabled: Boolean,
        hasOverlayPermission: Boolean
    ): Boolean {
        if (!isTargetApp || !hasTrack) {
            if (!isTargetApp) {
                // Target app session closed — immediately re-arm for the next launch.
                userDismissed = false
            }
            if (inactiveSinceElapsedMs == null) {
                inactiveSinceElapsedMs = nowElapsedMs
            }
            return false
        }

        if (!isPlaying) {
            val pausedAt = inactiveSinceElapsedMs ?: nowElapsedMs.also { inactiveSinceElapsedMs = it }
            if (nowElapsedMs - pausedAt >= rearmPauseMs) {
                userDismissed = false
            }
            return false
        }

        inactiveSinceElapsedMs = null
        return autoStartEnabled && hasOverlayPermission && !isServiceRunning && !userDismissed
    }
}

object MusicPlaybackBus {
    private val _state = MutableStateFlow(PlaybackSnapshot())
    val state: StateFlow<PlaybackSnapshot> = _state

    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning

    private val _isOverlayLocked = MutableStateFlow(false)
    val isOverlayLocked: StateFlow<Boolean> = _isOverlayLocked

    private val _isOverlayDocked = MutableStateFlow(false)
    val isOverlayDocked: StateFlow<Boolean> = _isOverlayDocked

    val sessionController = AutoSessionController()

    fun updatePlayback(snapshot: PlaybackSnapshot) {
        _state.value = snapshot
    }

    fun setServiceRunning(running: Boolean) {
        _isServiceRunning.value = running
    }

    fun setOverlayLocked(locked: Boolean) {
        _isOverlayLocked.value = locked
    }

    fun setOverlayDocked(docked: Boolean) {
        _isOverlayDocked.value = docked
    }

    fun markUserDismissed() {
        sessionController.markUserDismissed(SystemClock.elapsedRealtime())
    }

    fun clearUserDismissed() {
        sessionController.clearUserDismissed()
    }
}
