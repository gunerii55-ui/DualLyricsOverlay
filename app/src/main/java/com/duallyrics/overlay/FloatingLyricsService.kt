package com.duallyrics.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

class FloatingLyricsService : Service() {

    companion object {
        private const val TAG = "DualLyricsService"
        const val ACTION_TOGGLE_LOCK = "com.duallyrics.overlay.TOGGLE_LOCK"
        const val ACTION_LOCK = "com.duallyrics.overlay.LOCK"
        const val ACTION_UNLOCK = "com.duallyrics.overlay.UNLOCK"
        const val ACTION_SCALE_UP = "com.duallyrics.overlay.SCALE_UP"
        const val ACTION_SCALE_DOWN = "com.duallyrics.overlay.SCALE_DOWN"
        const val ACTION_STOP = "com.duallyrics.overlay.STOP"

        private const val CHANNEL_ID = "duallyrics_overlay_channel"
        private const val NOTIF_ID = 1001
        private const val MIN_SCALE = 0.60f
        private const val MAX_SCALE = 1.80f
        private const val SCALE_STEP = 0.10f
        private const val COMPACT_THRESHOLD = 0.85f
        private const val PAUSE_HIDE_DELAY_MS = 4000L

        private const val SAMPLE_EN = "I can't feel my face when I'm with you"
        private const val SAMPLE_TR = "Seninleyken kendimden geçiyorum"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var prefs: SharedPreferences
    private lateinit var windowManager: WindowManager
    private lateinit var layoutParams: WindowManager.LayoutParams
    private lateinit var container: LinearLayout
    private lateinit var tvOriginal: HaloTextView
    private lateinit var tvTurkish: HaloTextView
    private lateinit var controlsBar: LinearLayout
    private lateinit var repository: LyricsRepository

    private var currentTrackKey: String? = null
    private var currentLines: List<LyricLine> = emptyList()
    private var trackLyricsNotFound = false
    private var fetchJob: Job? = null

    private var isLocked = false
    private var scaleFactor = 1.0f

    private var lastDisplayKey: String? = null
    private var pausedSinceElapsedMs: Long? = null
    private var overlayHiddenForPause = false

    private val density: Float
        get() = resources.displayMetrics.density

    override fun onCreate() {
        super.onCreate()
        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        repository = LyricsRepository(this)
        windowManager = getSystemService(WindowManager::class.java)

        isLocked = prefs.getBoolean(KEY_OVERLAY_LOCKED, false)
        scaleFactor = prefs.getFloat(KEY_OVERLAY_SCALE, 1.0f).coerceIn(MIN_SCALE, MAX_SCALE)

        createNotificationChannel()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), fgsType)

        setupFloatingOverlay()
        MusicPlaybackBus.setServiceRunning(true)
        MusicPlaybackBus.setOverlayLocked(isLocked)

        observePlayback()
        startSyncTicker()
        MusicNotificationListener.requestSync(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_LOCK -> setLocked(!isLocked)
            ACTION_LOCK -> setLocked(true)
            ACTION_UNLOCK -> setLocked(false)
            ACTION_SCALE_UP -> adjustScale(SCALE_STEP)
            ACTION_SCALE_DOWN -> adjustScale(-SCALE_STEP)
            ACTION_STOP -> stopSelf()
        }
        return START_STICKY
    }

    private fun setupFloatingOverlay() {
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val padH = (12 * density).toInt()
            val padV = (8 * density).toInt()
            setPadding(padH, padV, padH, padV)
        }

        tvOriginal = HaloTextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        tvTurkish = HaloTextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FFE082"))
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (2 * density).toInt()
            }
        }

        controlsBar = buildControlsBar()

        container.addView(tvOriginal)
        container.addView(tvTurkish)
        container.addView(controlsBar)

        val maxOverlayWidth = (resources.displayMetrics.widthPixels * 0.90f).toInt()
        val defaultY = (140 * density).toInt()
        val savedX = prefs.getInt(KEY_OVERLAY_X, 0)
        val savedY = prefs.getInt(KEY_OVERLAY_Y, defaultY)

        layoutParams = WindowManager.LayoutParams(
            maxOverlayWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            computeWindowFlags(isLocked),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = savedX
            y = savedY
        }

        clampOverlayPosition()
        applyScaleTypography()
        applyLockVisuals()
        attachTouchAndPinchResize()

        try {
            windowManager.addView(container, layoutParams)
        } catch (e: Exception) {
            Log.e(TAG, "Failed adding overlay view", e)
            stopSelf()
        }
    }

    private fun buildControlsBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (8 * density).toInt()
            }
        }

        fun pillButton(label: String, highlight: Boolean = false, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(if (highlight) Color.parseColor("#121218") else Color.WHITE)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                val padH = (12 * density).toInt()
                val padV = (5 * density).toInt()
                setPadding(padH, padV, padH, padV)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f
                    setColor(
                        if (highlight) Color.parseColor("#FFE082")
                        else Color.parseColor("#88000000")
                    )
                    if (!highlight) {
                        setStroke((1 * density).toInt(), Color.parseColor("#66FFFFFF"))
                    }
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    val margin = (4 * density).toInt()
                    setMargins(margin, 0, margin, 0)
                }
                setOnClickListener { onClick() }
            }
        }

        bar.addView(pillButton("−") { adjustScale(-SCALE_STEP) })
        bar.addView(pillButton("＋") { adjustScale(SCALE_STEP) })
        bar.addView(pillButton("Sabitle", highlight = true) { setLocked(true) })
        return bar
    }

    private fun computeWindowFlags(locked: Boolean): Int {
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        return if (locked) base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else base
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTouchAndPinchResize() {
        val scaleDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    scaleFactor = (scaleFactor * detector.scaleFactor).coerceIn(MIN_SCALE, MAX_SCALE)
                    applyScaleTypography()
                    refreshRenderedState(force = true)
                    return true
                }

                override fun onScaleEnd(detector: ScaleGestureDetector) {
                    prefs.edit().putFloat(KEY_OVERLAY_SCALE, scaleFactor).apply()
                }
            }
        )

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f

        container.setOnTouchListener { _, event ->
            if (isLocked) return@setOnTouchListener false
            scaleDetector.onTouchEvent(event)
            if (scaleDetector.isInProgress) return@setOnTouchListener true

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    layoutParams.x = initialX + dx
                    layoutParams.y = initialY - dy
                    clampOverlayPosition()
                    safeUpdateViewLayout()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    prefs.edit()
                        .putInt(KEY_OVERLAY_X, layoutParams.x)
                        .putInt(KEY_OVERLAY_Y, layoutParams.y)
                        .apply()
                    true
                }
                else -> false
            }
        }
    }

    private fun clampOverlayPosition() {
        val dm = resources.displayMetrics
        val maxOffsetX = (dm.widthPixels * 0.25f).toInt()
        val maxOffsetY = (dm.heightPixels * 0.85f).toInt()
        layoutParams.x = layoutParams.x.coerceIn(-maxOffsetX, maxOffsetX)
        layoutParams.y = layoutParams.y.coerceIn((16 * density).toInt(), maxOffsetY)
    }

    private fun adjustScale(delta: Float) {
        scaleFactor = (scaleFactor + delta).coerceIn(MIN_SCALE, MAX_SCALE)
        prefs.edit().putFloat(KEY_OVERLAY_SCALE, scaleFactor).apply()
        applyScaleTypography()
        refreshRenderedState(force = true)
    }

    private fun applyScaleTypography() {
        tvOriginal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f * scaleFactor)
        tvTurkish.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f * scaleFactor)
    }

    private fun setLocked(locked: Boolean) {
        isLocked = locked
        prefs.edit().putBoolean(KEY_OVERLAY_LOCKED, locked).apply()
        MusicPlaybackBus.setOverlayLocked(locked)

        if (!locked) {
            overlayHiddenForPause = false
            pausedSinceElapsedMs = null
            container.animate().cancel()
            container.alpha = 1f
        }

        applyLockVisuals()
        layoutParams.flags = computeWindowFlags(locked)
        safeUpdateViewLayout()
        refreshRenderedState(force = true)

        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIF_ID, buildNotification())
    }

    private fun applyLockVisuals() {
        if (isLocked) {
            container.setBackgroundColor(Color.TRANSPARENT)
            controlsBar.visibility = View.GONE
        } else {
            container.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16 * density
                setColor(Color.parseColor("#38000000"))
                setStroke((1 * density).toInt(), Color.parseColor("#66FFFFFF"))
            }
            controlsBar.visibility = View.VISIBLE
        }
    }

    private fun safeUpdateViewLayout() {
        if (!::container.isInitialized || !container.isAttachedToWindow) return
        try {
            windowManager.updateViewLayout(container, layoutParams)
        } catch (e: Exception) {
            Log.w(TAG, "updateViewLayout failed", e)
        }
    }

    private fun observePlayback() {
        scope.launch {
            MusicPlaybackBus.state.collect { snap ->
                val track = snap.track
                if (track == null) {
                    if (currentTrackKey != null) {
                        fetchJob?.cancel()
                        currentTrackKey = null
                        currentLines = emptyList()
                        trackLyricsNotFound = false
                        refreshRenderedState(force = true)
                    }
                    return@collect
                }

                if (track.cacheKey != currentTrackKey) {
                    currentTrackKey = track.cacheKey
                    currentLines = emptyList()
                    trackLyricsNotFound = false
                    pausedSinceElapsedMs = null
                    overlayHiddenForPause = false
                    container.animate().cancel()
                    container.alpha = 1f

                    fetchJob?.cancel()
                    fetchJob = scope.launch {
                        repository.loadTrackLyrics(
                            track = track,
                            onOriginalReady = { lines ->
                                launch(Dispatchers.Main) {
                                    if (currentTrackKey == track.cacheKey) {
                                        currentLines = lines
                                        trackLyricsNotFound = false
                                        refreshRenderedState(force = true)
                                    }
                                }
                            },
                            onTranslationReady = { translatedLines ->
                                launch(Dispatchers.Main) {
                                    if (currentTrackKey == track.cacheKey) {
                                        currentLines = translatedLines
                                        refreshRenderedState(force = true)
                                    }
                                }
                            },
                            onNotFound = {
                                launch(Dispatchers.Main) {
                                    if (currentTrackKey == track.cacheKey) {
                                        trackLyricsNotFound = true
                                        refreshRenderedState(force = true)
                                    }
                                }
                            }
                        )
                    }
                    refreshRenderedState(force = true)
                }
            }
        }
    }

    private fun startSyncTicker() {
        scope.launch {
            while (isActive) {
                refreshRenderedState(force = false)
                delay(100L)
            }
        }
    }

    private fun refreshRenderedState(force: Boolean) {
        val snap = MusicPlaybackBus.state.value
        val nowElapsed = SystemClock.elapsedRealtime()

        // Smooth pause/stop auto-hide when locked in ghost mode
        if (isLocked) {
            if (snap.isPlaying) {
                pausedSinceElapsedMs = null
                if (overlayHiddenForPause) {
                    overlayHiddenForPause = false
                    container.animate().alpha(1f).setDuration(180L).start()
                }
            } else {
                val startPause = pausedSinceElapsedMs ?: nowElapsed.also { pausedSinceElapsedMs = it }
                if (!overlayHiddenForPause && nowElapsed - startPause >= PAUSE_HIDE_DELAY_MS) {
                    overlayHiddenForPause = true
                    container.animate().alpha(0f).setDuration(250L).start()
                }
            }
        } else {
            pausedSinceElapsedMs = null
            if (overlayHiddenForPause || container.alpha < 1f) {
                overlayHiddenForPause = false
                container.animate().cancel()
                container.alpha = 1f
            }
        }

        val track = snap.track
        val displayState = when {
            track == null || currentLines.isEmpty() -> {
                if (!isLocked) {
                    // Live bilingual sample so user can immediately preview position & compact vs dual sizing
                    val previewLine = if (trackLyricsNotFound && track != null) {
                        LyricLine(0L, "${track.title} — söz bulunamadı", null)
                    } else {
                        LyricLine(0L, SAMPLE_EN, SAMPLE_TR)
                    }
                    LyricSyncEngine.computeDisplayState(previewLine, scaleFactor, COMPACT_THRESHOLD)
                } else {
                    LyricSyncEngine.EMPTY
                }
            }
            else -> {
                val livePos = if (snap.isPlaying) {
                    snap.positionMs + ((nowElapsed - snap.updatedAtElapsedMs) * snap.playbackSpeed).toLong()
                } else {
                    snap.positionMs
                }
                val idx = LyricSyncEngine.findActiveLineIndex(currentLines, livePos)
                val activeLine = if (idx >= 0) currentLines[idx] else null
                LyricSyncEngine.computeDisplayState(activeLine, scaleFactor, COMPACT_THRESHOLD)
            }
        }

        val displayKey = "${displayState.showOriginal}|${displayState.originalText}|" +
            "${displayState.showTurkish}|${displayState.turkishText}"
        if (!force && displayKey == lastDisplayKey) return

        val changedText = displayKey != lastDisplayKey
        lastDisplayKey = displayKey

        applyDisplayState(displayState, animate = changedText && !displayState.isEmpty && !overlayHiddenForPause)
    }

    private fun applyDisplayState(state: LyricSyncEngine.DisplayState, animate: Boolean) {
        if (state.showOriginal) {
            tvOriginal.text = state.originalText
            tvOriginal.visibility = View.VISIBLE
        } else {
            tvOriginal.visibility = View.GONE
        }

        if (state.showTurkish) {
            tvTurkish.text = state.turkishText
            tvTurkish.visibility = View.VISIBLE
        } else {
            tvTurkish.visibility = View.GONE
        }

        if (animate) {
            if (state.showOriginal) {
                tvOriginal.animate().cancel()
                tvOriginal.alpha = 0.25f
                tvOriginal.animate().alpha(1f).setDuration(140L).start()
            }
            if (state.showTurkish) {
                tvTurkish.animate().cancel()
                tvTurkish.alpha = 0.25f
                tvTurkish.animate().alpha(1f).setDuration(140L).start()
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "DualLyrics Kontrol",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPi = PendingIntent.getActivity(
            this, 0, openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val lockIntent = Intent(this, FloatingLyricsService::class.java).apply {
            action = ACTION_TOGGLE_LOCK
        }
        val lockPi = PendingIntent.getService(
            this, 1, lockIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, FloatingLyricsService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this, 2, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val lockLabel = if (isLocked) "Kilidi Aç" else "Sabitle"
        val statusText = if (isLocked) {
            "Sabit • Dokunmalar arkaya geçiyor"
        } else {
            "Taşı veya boyutlandır • Hazır olunca Sabitle"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("DualLyrics Aktif")
            .setContentText(statusText)
            .setContentIntent(openAppPi)
            .addAction(0, lockLabel, lockPi)
            .addAction(0, "Kapat", stopPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    override fun onDestroy() {
        MusicPlaybackBus.setServiceRunning(false)
        scope.cancel()
        if (::container.isInitialized) {
            try {
                windowManager.removeView(container)
            } catch (e: Exception) {
                Log.w(TAG, "removeView failed", e)
            }
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
