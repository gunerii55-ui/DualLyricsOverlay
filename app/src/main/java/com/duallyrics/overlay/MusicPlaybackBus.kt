package com.duallyrics.overlay

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

const val PREFS_NAME = "duallyrics_prefs"
const val KEY_GEMINI_API_KEY = "gemini_api_key"
const val KEY_OVERLAY_X = "overlay_x"
const val KEY_OVERLAY_Y = "overlay_y"
const val KEY_OVERLAY_SCALE = "overlay_scale"
const val KEY_OVERLAY_LOCKED = "overlay_locked"

object MusicPlaybackBus {
    private val _state = MutableStateFlow(PlaybackSnapshot())
    val state: StateFlow<PlaybackSnapshot> = _state

    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning

    private val _isOverlayLocked = MutableStateFlow(false)
    val isOverlayLocked: StateFlow<Boolean> = _isOverlayLocked

    private val _isOverlayDocked = MutableStateFlow(false)
    val isOverlayDocked: StateFlow<Boolean> = _isOverlayDocked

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
}
