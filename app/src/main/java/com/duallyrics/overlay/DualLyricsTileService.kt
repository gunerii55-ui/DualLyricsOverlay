package com.duallyrics.overlay

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Quick Settings Tile for 1-tap DualLyrics control:
 * - Stopped -> start overlay service
 * - Locked or docked -> unlock / undock back into editable frame
 * - Unlocked & visible -> stop service
 */
class DualLyricsTileService : TileService() {

    companion object {
        private const val TAG = "DualLyricsTile"
    }

    override fun onStartListening() {
        super.onStartListening()
        syncTileState(
            running = MusicPlaybackBus.isServiceRunning.value,
            locked = MusicPlaybackBus.isOverlayLocked.value,
            docked = MusicPlaybackBus.isOverlayDocked.value
        )
    }

    override fun onClick() {
        super.onClick()
        if (!Settings.canDrawOverlays(this)) {
            openMainActivity()
            return
        }

        val running = MusicPlaybackBus.isServiceRunning.value
        val locked = MusicPlaybackBus.isOverlayLocked.value
        val docked = MusicPlaybackBus.isOverlayDocked.value

        try {
            when {
                !running -> {
                    MusicPlaybackBus.clearUserDismissed()
                    val startIntent = Intent(this, FloatingLyricsService::class.java)
                    ContextCompat.startForegroundService(this, startIntent)
                    syncTileState(running = true, locked = false, docked = false)
                }
                locked -> {
                    val unlockIntent = Intent(this, FloatingLyricsService::class.java).apply {
                        action = FloatingLyricsService.ACTION_UNLOCK
                    }
                    startService(unlockIntent)
                    syncTileState(running = true, locked = false, docked = false)
                }
                docked -> {
                    val undockIntent = Intent(this, FloatingLyricsService::class.java).apply {
                        action = FloatingLyricsService.ACTION_UNDOCK
                    }
                    startService(undockIntent)
                    syncTileState(running = true, locked = false, docked = false)
                }
                else -> {
                    val stopIntent = Intent(this, FloatingLyricsService::class.java).apply {
                        action = FloatingLyricsService.ACTION_STOP
                    }
                    startService(stopIntent)
                    syncTileState(running = false, locked = false, docked = false)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Tile action failed", e)
        }
    }

    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed opening MainActivity from QS tile", e)
        }
    }

    private fun syncTileState(running: Boolean, locked: Boolean, docked: Boolean) {
        val tile = qsTile ?: return
        tile.label = "DualLyrics"
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !running -> "Başlat"
                docked -> "Gizli • Göster"
                locked -> "Sabit • Düzenle"
                else -> "Düzenle • Kapat"
            }
        }
        tile.updateTile()
    }
}
