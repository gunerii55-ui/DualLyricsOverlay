package com.duallyrics.overlay

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log
import androidx.core.content.ContextCompat

class MusicNotificationListener : NotificationListenerService() {

    companion object {
        private const val TAG = "DualLyricsListener"
        private const val REBIND_THROTTLE_MS = 5_000L

        @Volatile
        private var instance: MusicNotificationListener? = null

        @Volatile
        private var lastRebindAttemptElapsedMs: Long = 0L

        internal fun isConnected(): Boolean = instance != null

        fun requestSync(context: Context) {
            val current = instance
            if (current != null) {
                current.refreshActiveSessions()
            } else {
                requestRebindThrottled(context)
            }
        }

        fun pollActiveSession(context: Context) {
            val current = instance
            if (current != null) {
                current.refreshActiveSessions()
            } else {
                requestRebindThrottled(context)
            }
        }

        private fun requestRebindThrottled(context: Context) {
            val now = SystemClock.elapsedRealtime()
            if (lastRebindAttemptElapsedMs > 0L && now - lastRebindAttemptElapsedMs < REBIND_THROTTLE_MS) {
                return
            }
            lastRebindAttemptElapsedMs = now
            try {
                requestRebind(ComponentName(context, MusicNotificationListener::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "requestRebind failed", e)
            }
        }
    }

    private data class PublishedSessionStamp(
        val trackCacheKey: String,
        val pbState: Int,
        val pos: Long,
        val speed: Float,
        val rawUpdatedAt: Long
    )

    private var sessionManager: MediaSessionManager? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val trackedControllers = LinkedHashMap<MediaSession.Token, MediaController>()
    @Volatile
    private var lastPublishedStamp: PublishedSessionStamp? = null

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publishBestSession()
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publishBestSession()
        }

        override fun onSessionDestroyed() {
            refreshActiveSessions()
        }
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        syncControllers(controllers)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        OverlaySettingsStore.init(this)
        instance = this
        val component = ComponentName(this, MusicNotificationListener::class.java)
        try {
            sessionManager = getSystemService(MediaSessionManager::class.java)?.also { mgr ->
                mgr.addOnActiveSessionsChangedListener(sessionsListener, component, mainHandler)
                syncControllers(mgr.getActiveSessions(component))
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Missing notification listener permission", e)
        }
    }

    override fun onListenerDisconnected() {
        detachAll()
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        detachAll()
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun refreshActiveSessions() {
        val mgr = sessionManager ?: getSystemService(MediaSessionManager::class.java) ?: return
        val component = ComponentName(this, MusicNotificationListener::class.java)
        try {
            syncControllers(mgr.getActiveSessions(component))
        } catch (e: SecurityException) {
            Log.w(TAG, "Cannot query active media sessions", e)
        }
    }

    private fun detachAll() {
        try {
            sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener)
        } catch (e: Exception) {
            Log.w(TAG, "removeOnActiveSessionsChangedListener failed", e)
        }
        trackedControllers.values.forEach { ctrl ->
            try {
                ctrl.unregisterCallback(controllerCallback)
            } catch (e: Exception) {
                Log.w(TAG, "unregisterCallback failed", e)
            }
        }
        trackedControllers.clear()
        lastPublishedStamp = null
    }

    private fun syncControllers(controllers: List<MediaController>?) {
        val activeList = controllers.orEmpty()
        val activeTokens = activeList.map { it.sessionToken }.toSet()

        val iterator = trackedControllers.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in activeTokens) {
                try {
                    entry.value.unregisterCallback(controllerCallback)
                } catch (e: Exception) {
                    Log.w(TAG, "unregisterCallback stale controller failed", e)
                }
                iterator.remove()
            }
        }

        for (ctrl in activeList) {
            val token = ctrl.sessionToken
            if (token !in trackedControllers) {
                try {
                    ctrl.registerCallback(controllerCallback, mainHandler)
                    trackedControllers[token] = ctrl
                } catch (e: Exception) {
                    Log.w(TAG, "registerCallback failed for ${ctrl.packageName}", e)
                }
            }
        }

        publishBestSession()
    }

    private fun pickBestController(
        controllers: Collection<MediaController>,
        onlyYouTubeMusic: Boolean
    ): MediaController? {
        if (controllers.isEmpty()) return null

        val candidates = if (onlyYouTubeMusic) {
            controllers.filter { AutoSessionController.isYouTubeMusicPackage(it.packageName) }
        } else {
            controllers.toList()
        }
        if (candidates.isEmpty()) return null

        fun isPlaying(c: MediaController): Boolean =
            c.playbackState?.state == PlaybackState.STATE_PLAYING

        fun isBuffering(c: MediaController): Boolean {
            val st = c.playbackState?.state
            return st == PlaybackState.STATE_BUFFERING || st == PlaybackState.STATE_CONNECTING
        }

        fun hasTitle(c: MediaController): Boolean =
            extractRawTitle(c.metadata).isNotBlank()

        return candidates.firstOrNull { AutoSessionController.isYouTubeMusicPackage(it.packageName) && isPlaying(it) }
            ?: candidates.firstOrNull { isPlaying(it) && hasTitle(it) }
            ?: candidates.firstOrNull { AutoSessionController.isYouTubeMusicPackage(it.packageName) && isBuffering(it) }
            ?: candidates.firstOrNull { isBuffering(it) && hasTitle(it) }
            ?: candidates.firstOrNull { AutoSessionController.isYouTubeMusicPackage(it.packageName) && hasTitle(it) }
            ?: candidates.firstOrNull { AutoSessionController.isYouTubeMusicPackage(it.packageName) }
            ?: candidates.firstOrNull { hasTitle(it) }
    }

    private fun extractRawTitle(meta: MediaMetadata?): String {
        if (meta == null) return ""
        return meta.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.takeIf { it.isNotBlank() }
            ?: ""
    }

    private fun extractRawArtist(meta: MediaMetadata?): String {
        if (meta == null) return ""
        return meta.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
            ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.takeIf { it.isNotBlank() }
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.takeIf { it.isNotBlank() }
            ?: ""
    }

    private fun publishBestSession() {
        val config = OverlaySettingsStore.get(this)
        val nowElapsed = SystemClock.elapsedRealtime()
        val chosen = pickBestController(trackedControllers.values, config.onlyYouTubeMusic)

        if (chosen == null) {
            lastPublishedStamp = null
            MusicPlaybackBus.updatePlayback(PlaybackSnapshot())
            MusicPlaybackBus.sessionController.shouldAutoStart(
                nowElapsedMs = nowElapsed,
                isPlaying = false,
                isTargetApp = false,
                hasTrack = false,
                isServiceRunning = MusicPlaybackBus.isServiceRunning.value,
                autoStartEnabled = config.autoStartOnYouTubeMusic,
                hasOverlayPermission = Settings.canDrawOverlays(this)
            )
            return
        }

        val meta = chosen.metadata
        val pb = chosen.playbackState
        val rawTitle = extractRawTitle(meta)
        val rawArtist = extractRawArtist(meta)
        val isTarget = if (config.onlyYouTubeMusic) {
            AutoSessionController.isYouTubeMusicPackage(chosen.packageName)
        } else {
            true
        }

        if (rawTitle.isBlank()) {
            lastPublishedStamp = null
            MusicPlaybackBus.updatePlayback(PlaybackSnapshot(sourcePackage = chosen.packageName))
            MusicPlaybackBus.sessionController.shouldAutoStart(
                nowElapsedMs = nowElapsed,
                isPlaying = false,
                isTargetApp = isTarget,
                hasTrack = false,
                isServiceRunning = MusicPlaybackBus.isServiceRunning.value,
                autoStartEnabled = config.autoStartOnYouTubeMusic,
                hasOverlayPermission = Settings.canDrawOverlays(this)
            )
            return
        }

        val (cleanArtist, cleanTitle) = TrackMetadataCleaner.extractArtistTitle(rawTitle, rawArtist)
        val duration = (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)
        val mediaId = TrackMetadataCleaner.extractYouTubeVideoId(
            meta?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
        )
        val track = TrackInfo(
            title = cleanTitle,
            artist = cleanArtist,
            durationMs = duration,
            mediaId = mediaId
        )

        val pbState = pb?.state ?: PlaybackState.STATE_NONE
        val playing = pbState == PlaybackState.STATE_PLAYING
        val buffering = pbState == PlaybackState.STATE_BUFFERING || pbState == PlaybackState.STATE_CONNECTING
        val pos = (pb?.position ?: 0L).coerceAtLeast(0L)
        val speed = (pb?.playbackSpeed ?: 1.0f).takeIf { it > 0.05f && it <= 4.0f } ?: 1.0f
        val rawUpdatedAt = pb?.lastPositionUpdateTime ?: 0L
        val stamp = PublishedSessionStamp(
            trackCacheKey = track.cacheKey,
            pbState = pbState,
            pos = pos,
            speed = speed,
            rawUpdatedAt = rawUpdatedAt
        )
        val prevUpdatedAt = MusicPlaybackBus.state.value.updatedAtElapsedMs
        val updatedAt = if (rawUpdatedAt in 1L..nowElapsed) {
            rawUpdatedAt
        } else if (stamp == lastPublishedStamp && prevUpdatedAt in 1L..nowElapsed) {
            prevUpdatedAt
        } else {
            nowElapsed
        }
        lastPublishedStamp = stamp

        MusicPlaybackBus.updatePlayback(
            PlaybackSnapshot(
                track = track,
                isPlaying = playing,
                isBuffering = buffering,
                positionMs = pos,
                playbackSpeed = speed,
                updatedAtElapsedMs = updatedAt,
                sourcePackage = chosen.packageName
            )
        )

        val shouldStart = MusicPlaybackBus.sessionController.shouldAutoStart(
            nowElapsedMs = nowElapsed,
            isPlaying = playing,
            isTargetApp = isTarget,
            hasTrack = true,
            isServiceRunning = MusicPlaybackBus.isServiceRunning.value,
            autoStartEnabled = config.autoStartOnYouTubeMusic,
            hasOverlayPermission = Settings.canDrawOverlays(this)
        )
        if (shouldStart) {
            try {
                val startIntent = Intent(this, FloatingLyricsService::class.java).apply {
                    action = FloatingLyricsService.ACTION_AUTO_START
                }
                ContextCompat.startForegroundService(this, startIntent)
            } catch (e: Exception) {
                Log.w(TAG, "Auto-start FloatingLyricsService failed", e)
            }
        }
    }
}
