package com.duallyrics.overlay

import android.animation.ValueAnimator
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
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

class FloatingLyricsService : Service() {

    companion object {
        private const val TAG = "DualLyricsService"
        const val ACTION_TOGGLE_LOCK = "com.duallyrics.overlay.TOGGLE_LOCK"
        const val ACTION_LOCK = "com.duallyrics.overlay.LOCK"
        const val ACTION_UNLOCK = "com.duallyrics.overlay.UNLOCK"
        const val ACTION_DOCK_RIGHT = "com.duallyrics.overlay.DOCK_RIGHT"
        const val ACTION_UNDOCK = "com.duallyrics.overlay.UNDOCK"
        const val ACTION_RESET_POSITION = "com.duallyrics.overlay.RESET_POSITION"
        const val ACTION_STOP = "com.duallyrics.overlay.STOP"

        private const val KEY_OVERLAY_WIDTH = "overlay_width_px"
        private const val KEY_OVERLAY_HEIGHT = "overlay_height_px"
        private const val KEY_OVERLAY_DOCKED_SIDE = "overlay_docked_side"
        private const val KEY_OVERLAY_DOCKED_Y = "overlay_docked_y"

        private const val CHANNEL_ID = "duallyrics_overlay_channel"
        private const val NOTIF_ID = 1001
        private const val TRACK_FETCH_DEBOUNCE_MS = 150L
        private const val NOT_FOUND_PINNED_VISIBLE_MS = 3500L
        private const val DEFAULT_OFFSET_Y_DP = 140f
        private const val DEFAULT_WIDTH_FRACTION = 0.82f
        private const val CORNER_HIT_ZONE_DP = 34f
        private const val EDGE_HIT_ZONE_DP = 26f
        private const val CENTER_SNAP_THRESHOLD_DP = 14f
        private const val DISMISS_MAGNET_RADIUS_DP = 76f
        private const val DOCK_TAB_WIDTH_DP = 24f
        private const val DOCK_TAB_HEIGHT_DP = 58f
        private const val INWARD_SWIPE_UNDOCK_DP = 24f
        private const val FRAME_STROKE_HEX = "#40FFFFFF"
        private const val FRAME_ACCENT_HEX = "#FFE082"

        private const val SAMPLE_EN = "I can't feel my face when I'm with you"
        private const val SAMPLE_TR = "Seninleyken kendimden geçiyorum"
    }

    private enum class TouchMode { NONE, DRAG, RESIZE, PINCH }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var prefs: SharedPreferences
    private lateinit var windowManager: WindowManager
    private lateinit var repository: LyricsRepository
    private lateinit var dismissTarget: DismissTargetOverlay

    private lateinit var container: FrameLayout
    private lateinit var lyricsColumn: LinearLayout
    private lateinit var tvOriginal: HaloTextView
    private lateinit var tvTurkish: HaloTextView
    private lateinit var pinButton: FrameLayout
    private lateinit var pinIconView: ImageView
    private lateinit var editFrameDrawable: Drawable
    private lateinit var layoutParams: WindowManager.LayoutParams

    private lateinit var dockTabView: FrameLayout
    private lateinit var dockTabBackground: GradientDrawable
    private lateinit var dockChevronView: ImageView
    private lateinit var dockPlayingDot: View
    private lateinit var dockParams: WindowManager.LayoutParams
    private var isDockViewAdded = false
    private var isMainViewAdded = false

    private var borderFadeAnimator: ValueAnimator? = null
    private var velocityTracker: VelocityTracker? = null

    private var currentConfig: OverlayConfig = OverlayConfig()
    private var currentTrackKey: String? = null
    private var lastFetchDurationMs: Long = 0L
    private var lastFetchMediaId: String? = null
    private var currentLines: List<LyricLine> = emptyList()
    private var isFetchingLyrics = false
    private var trackLyricsNotFound = false
    private var trackNotFoundAtElapsedMs: Long? = null
    private var retriedWithEnrichedMetadata = false
    private var pendingFetchJob: Job? = null
    private var fetchJob: Job? = null

    private var isLocked = false
    private var isDocked = false
    private var dockSide: DockSide = DockSide.NONE
    private var activeResizeHandle: ResizeHandle = ResizeHandle.NONE
    private var savedBeforeDockX = 0
    private var savedBeforeDockY = 0
    private var overlayHeightPx = 0
    private var scaleFactor = 1.0f

    private var lastDisplayKey: String? = null
    private var lastAlphaMult = 1.0f
    private var pausedSinceElapsedMs: Long? = null
    private var overlayHiddenForPause = false

    private val density: Float
        get() = resources.displayMetrics.density

    private val cornerHitZonePx: Int
        get() = (CORNER_HIT_ZONE_DP * density).toInt()

    private val edgeHitZonePx: Int
        get() = (EDGE_HIT_ZONE_DP * density).toInt()

    private val centerSnapThresholdPx: Int
        get() = (CENTER_SNAP_THRESHOLD_DP * density).toInt()

    private val dismissMagnetRadiusPx: Int
        get() = (DISMISS_MAGNET_RADIUS_DP * density).toInt()

    private val dockTabWidthPx: Int
        get() = (DOCK_TAB_WIDTH_DP * density).toInt()

    private val dockTabHeightPx: Int
        get() = (DOCK_TAB_HEIGHT_DP * density).toInt()

    override fun onCreate() {
        super.onCreate()
        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        OverlaySettingsStore.init(this)
        currentConfig = OverlaySettingsStore.get(this)

        repository = LyricsRepository(this)
        windowManager = getSystemService(WindowManager::class.java)
        dismissTarget = DismissTargetOverlay(this, windowManager)

        val screenW = getScreenWidthPx()
        isLocked = prefs.getBoolean(KEY_OVERLAY_LOCKED, false)
        scaleFactor = prefs.getFloat(KEY_OVERLAY_SCALE, 1.0f)
            .coerceIn(OverlayGeometry.MIN_SCALE_FACTOR, OverlayGeometry.MAX_SCALE_FACTOR)

        val minW = (screenW * OverlayGeometry.MIN_WIDTH_FRACTION).roundToInt().coerceAtLeast(1)
        val maxW = (screenW * OverlayGeometry.MAX_WIDTH_FRACTION).roundToInt().coerceAtLeast(minW)
        val savedWidth = prefs.getInt(KEY_OVERLAY_WIDTH, 0)
        val initialWidth = if (savedWidth > 0) {
            savedWidth.coerceIn(minW, maxW)
        } else {
            (screenW * DEFAULT_WIDTH_FRACTION).roundToInt().coerceIn(minW, maxW)
        }

        val minH = (OverlayGeometry.MIN_HEIGHT_DP * density).roundToInt().coerceAtLeast(1)
        val maxH = (OverlayGeometry.MAX_HEIGHT_DP * density).roundToInt().coerceAtLeast(minH)
        val savedHeight = prefs.getInt(KEY_OVERLAY_HEIGHT, 0)
        overlayHeightPx = if (savedHeight > 0) savedHeight.coerceIn(minH, maxH) else minH

        val savedDockStr = prefs.getString(KEY_OVERLAY_DOCKED_SIDE, DockSide.NONE.name)
        val restoredDock = DockSide.values().firstOrNull { it.name == savedDockStr } ?: DockSide.NONE

        createNotificationChannel()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), fgsType)

        setupFloatingOverlay(initialWidth)
        setupDockTabOverlay()

        if (restoredDock != DockSide.NONE) {
            dockToEdge(restoredDock, animateFromCurrent = false)
        } else {
            MusicPlaybackBus.setOverlayDocked(false)
        }

        MusicPlaybackBus.setServiceRunning(true)
        MusicPlaybackBus.setOverlayLocked(isLocked)

        applyConfigToViews(currentConfig)
        observeSettings()
        observePlayback()
        startSyncTicker()
        MusicNotificationListener.requestSync(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_LOCK -> setLocked(!isLocked)
            ACTION_LOCK -> setLocked(true)
            ACTION_UNLOCK -> setLocked(false)
            ACTION_DOCK_RIGHT -> {
                if (!isDocked || dockSide != DockSide.RIGHT) {
                    dockToEdge(DockSide.RIGHT, animateFromCurrent = true)
                }
            }
            ACTION_UNDOCK -> {
                if (isDocked) {
                    undockOverlay(autoLockIfConfigured = false)
                }
            }
            ACTION_RESET_POSITION -> resetPosition()
            ACTION_STOP -> stopSelf()
        }
        return START_STICKY
    }

    private fun buildEditFrameDrawable(handle: ResizeHandle): Drawable {
        return OverlayIcons.cornerHandlesDrawable(
            density = density,
            strokeColor = Color.parseColor(FRAME_STROKE_HEX),
            activeHandle = handle,
            accentColor = Color.parseColor(FRAME_ACCENT_HEX)
        )
    }

    private fun setActiveResizeHandle(handle: ResizeHandle) {
        if (activeResizeHandle == handle) return
        activeResizeHandle = handle
        editFrameDrawable = buildEditFrameDrawable(handle)
        if (!isLocked) {
            editFrameDrawable.alpha = 255
            container.background = editFrameDrawable
        }
    }

    private fun setupFloatingOverlay(initialWidthPx: Int) {
        editFrameDrawable = buildEditFrameDrawable(ResizeHandle.NONE)

        container = FrameLayout(this).apply {
            minimumHeight = overlayHeightPx
        }

        lyricsColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val padH = (16 * density).toInt()
            val padTop = (18 * density).toInt()
            val padBottom = (10 * density).toInt()
            setPadding(padH, padTop, padH, padBottom)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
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
            setTextColor(parseColorSafe(currentConfig.translationColorHex, FRAME_ACCENT_HEX))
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

        lyricsColumn.addView(tvOriginal)
        lyricsColumn.addView(tvTurkish)

        // Tiny top-center ✓ pin pill leaves all 4 corners 100% free for diagonal resizing
        val pinBtnSize = (24f * density).toInt()
        val pinIconSize = (13f * density).toInt()
        val pinTopMargin = (2f * density).toInt()
        pinIconView = ImageView(this).apply {
            setImageDrawable(OverlayIcons.pinCheckDrawable(density, iconColor = Color.WHITE))
            layoutParams = FrameLayout.LayoutParams(pinIconSize, pinIconSize, Gravity.CENTER)
        }
        pinButton = FrameLayout(this).apply {
            contentDescription = "Sabitle"
            isClickable = true
            isFocusable = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#7014141F"))
                setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#55FFFFFF"))
            }
            layoutParams = FrameLayout.LayoutParams(
                pinBtnSize,
                pinBtnSize,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = pinTopMargin
            }
            addView(pinIconView)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                setLocked(true, animate = true)
            }
        }

        container.addView(lyricsColumn)
        container.addView(pinButton)

        val defaultY = (DEFAULT_OFFSET_Y_DP * density).toInt()
        val savedX = prefs.getInt(KEY_OVERLAY_X, 0)
        val savedY = prefs.getInt(KEY_OVERLAY_Y, defaultY)
        savedBeforeDockX = savedX
        savedBeforeDockY = savedY

        layoutParams = WindowManager.LayoutParams(
            initialWidthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            computeWindowFlags(isLocked),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = savedX
            y = savedY
        }

        clampOverlayPosition(allowEdgeDrag = false)
        applyScaleTypography()
        applyLockVisuals(animate = false)
        attachContainerTouchHandlers()

        container.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateContainerGestureExclusion()
        }

        try {
            windowManager.addView(container, layoutParams)
            isMainViewAdded = true
            updateContainerGestureExclusion()
        } catch (e: Exception) {
            Log.e(TAG, "Failed adding main overlay view", e)
            stopSelf()
        }
    }

    private fun setupDockTabOverlay() {
        dockTabBackground = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor("#CC12121C"))
            setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#55FFFFFF"))
        }

        dockChevronView = ImageView(this).apply {
            setImageDrawable(OverlayIcons.dockChevronDrawable(density, pointLeft = true, color = Color.WHITE))
            layoutParams = LinearLayout.LayoutParams(
                (12f * density).toInt(),
                (16f * density).toInt()
            )
        }

        dockPlayingDot = View(this).apply {
            background = OverlayIcons.playingDotDrawable(density)
            val dotSize = (5f * density).toInt().coerceAtLeast(4)
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                topMargin = (5f * density).toInt()
            }
            visibility = if (MusicPlaybackBus.state.value.isPlaying) View.VISIBLE else View.GONE
        }

        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            addView(dockChevronView)
            addView(dockPlayingDot)
        }

        dockTabView = FrameLayout(this).apply {
            background = dockTabBackground
            visibility = View.GONE
            addView(inner)
        }

        val defaultDockY = (getScreenHeightPx() * 0.56f).toInt()
        val savedDockY = prefs.getInt(KEY_OVERLAY_DOCKED_Y, defaultDockY)

        dockParams = WindowManager.LayoutParams(
            dockTabWidthPx,
            dockTabHeightPx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.TOP
            x = 0
            y = clampDockY(savedDockY, allowBottomDismiss = false)
        }

        dockTabView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateDockGestureExclusion()
        }

        attachDockTabTouchHandlers()
    }

    private fun configureDockTabAppearance(side: DockSide) {
        val r = 14f * density
        val radii = if (side == DockSide.RIGHT) {
            floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
        } else {
            floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
        }
        dockTabBackground.cornerRadii = radii
        dockChevronView.setImageDrawable(
            OverlayIcons.dockChevronDrawable(
                density = density,
                pointLeft = (side == DockSide.RIGHT),
                color = Color.WHITE
            )
        )
        dockParams.gravity = (if (side == DockSide.RIGHT) Gravity.END else Gravity.START) or Gravity.TOP
        dockParams.x = 0
    }

    private fun computeWindowFlags(locked: Boolean): Int {
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        return if (locked) base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else base
    }

    private fun updateContainerGestureExclusion() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (!::container.isInitialized || !container.isAttachedToWindow) return
        val rects = if (!isLocked && !isDocked && container.width > 0 && container.height > 0) {
            val hitW = edgeHitZonePx.coerceAtMost(container.width / 2)
            listOf(
                Rect(0, 0, hitW, container.height),
                Rect((container.width - hitW).coerceAtLeast(0), 0, container.width, container.height)
            )
        } else {
            emptyList()
        }
        container.systemGestureExclusionRects = rects
    }

    private fun updateDockGestureExclusion() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (!::dockTabView.isInitialized || !dockTabView.isAttachedToWindow) return
        val rects = if (isDocked && dockTabView.width > 0 && dockTabView.height > 0) {
            listOf(Rect(0, 0, dockTabView.width, dockTabView.height))
        } else {
            emptyList()
        }
        dockTabView.systemGestureExclusionRects = rects
    }

    private fun addScreenMovementToVelocityTracker(event: MotionEvent) {
        val tracker = velocityTracker ?: return
        val copy = MotionEvent.obtain(event)
        try {
            copy.offsetLocation(event.rawX - event.x, event.rawY - event.y)
            tracker.addMovement(copy)
        } finally {
            copy.recycle()
        }
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachContainerTouchHandlers() {
        val touchSlopPx = ViewConfiguration.get(this).scaledTouchSlop
        val maxFlingVelocity = ViewConfiguration.get(this).scaledMaximumFlingVelocity.toFloat()

        var touchMode = TouchMode.NONE
        var downRawX = 0f
        var downRawY = 0f
        var startOffsetX = 0
        var startOffsetY = 0
        var startWidthPx = 0
        var startHeightPx = 0
        var startScale = 1.0f
        var dragSlopCrossed = false
        var isInDismissZone = false
        var wasSnappedToCenter = false
        var wasCompactAtLastTick = false

        val scaleDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    if (touchMode == TouchMode.RESIZE) {
                        return false
                    }
                    val screenW = getScreenWidthPx()
                    val minW = (screenW * OverlayGeometry.MIN_WIDTH_FRACTION).roundToInt().coerceAtLeast(1)
                    val maxW = (screenW * OverlayGeometry.MAX_WIDTH_FRACTION).roundToInt().coerceAtLeast(minW)
                    val minH = (OverlayGeometry.MIN_HEIGHT_DP * density).roundToInt().coerceAtLeast(1)
                    val maxH = (OverlayGeometry.MAX_HEIGHT_DP * density).roundToInt().coerceAtLeast(minH)

                    val prevScale = scaleFactor.coerceAtLeast(0.01f)
                    val prevCompact = scaleFactor < OverlayGeometry.COMPACT_SCALE_THRESHOLD
                    val newScale = (scaleFactor * detector.scaleFactor)
                        .coerceIn(OverlayGeometry.MIN_SCALE_FACTOR, OverlayGeometry.MAX_SCALE_FACTOR)
                    val ratio = newScale / prevScale
                    scaleFactor = newScale

                    val nowCompact = scaleFactor < OverlayGeometry.COMPACT_SCALE_THRESHOLD
                    if (nowCompact != prevCompact) {
                        container.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }

                    layoutParams.width = (layoutParams.width * ratio).roundToInt().coerceIn(minW, maxW)
                    overlayHeightPx = (overlayHeightPx * ratio).roundToInt().coerceIn(minH, maxH)
                    container.minimumHeight = overlayHeightPx
                    clampOverlayPosition(allowEdgeDrag = false)
                    applyScaleTypography()
                    safeUpdateContainerLayout()
                    refreshRenderedState(force = true)
                    return true
                }

                override fun onScaleEnd(detector: ScaleGestureDetector) {
                    prefs.edit()
                        .putFloat(KEY_OVERLAY_SCALE, scaleFactor)
                        .putInt(KEY_OVERLAY_WIDTH, layoutParams.width)
                        .putInt(KEY_OVERLAY_HEIGHT, overlayHeightPx)
                        .putInt(KEY_OVERLAY_X, layoutParams.x)
                        .putInt(KEY_OVERLAY_Y, layoutParams.y)
                        .apply()
                }
            }
        )

        container.setOnTouchListener { _, event ->
            if (isLocked || isDocked) return@setOnTouchListener false

            scaleDetector.onTouchEvent(event)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    recycleVelocityTracker()
                    velocityTracker = VelocityTracker.obtain()
                    addScreenMovementToVelocityTracker(event)

                    downRawX = event.rawX
                    downRawY = event.rawY
                    startOffsetX = layoutParams.x
                    startOffsetY = layoutParams.y
                    startWidthPx = container.width.takeIf { it > 0 } ?: layoutParams.width
                    startHeightPx = container.height.takeIf { it > 0 } ?: overlayHeightPx
                    startScale = scaleFactor
                    dragSlopCrossed = false
                    isInDismissZone = false
                    wasSnappedToCenter = (layoutParams.x == 0)
                    wasCompactAtLastTick = (scaleFactor < OverlayGeometry.COMPACT_SCALE_THRESHOLD)

                    val minDim = minOf(container.width, container.height).coerceAtLeast(1)
                    val effectiveCorner = minOf(cornerHitZonePx, (minDim * 0.36f).toInt())
                    val effectiveEdge = minOf(edgeHitZonePx, (minDim * 0.24f).toInt())
                    val handle = OverlayGeometry.hitTestResizeHandle(
                        localX = event.x,
                        localY = event.y,
                        viewWidth = container.width,
                        viewHeight = container.height,
                        cornerZonePx = effectiveCorner,
                        edgeZonePx = effectiveEdge
                    )

                    touchMode = if (handle != ResizeHandle.NONE) {
                        setActiveResizeHandle(handle)
                        TouchMode.RESIZE
                    } else {
                        setActiveResizeHandle(ResizeHandle.NONE)
                        TouchMode.DRAG
                    }
                    true
                }

                MotionEvent.ACTION_POINTER_DOWN -> {
                    setActiveResizeHandle(ResizeHandle.NONE)
                    if (dragSlopCrossed) {
                        dismissTarget.hide()
                        isInDismissZone = false
                        restoreDraggedContainerVisuals()
                    }
                    touchMode = TouchMode.PINCH
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (touchMode == TouchMode.PINCH || scaleDetector.isInProgress) {
                        return@setOnTouchListener true
                    }
                    addScreenMovementToVelocityTracker(event)

                    val deltaX = event.rawX - downRawX
                    val deltaY = event.rawY - downRawY

                    when (touchMode) {
                        TouchMode.RESIZE -> {
                            val res = OverlayGeometry.computeFreeResize(
                                handle = activeResizeHandle,
                                startWidthPx = startWidthPx,
                                startHeightPx = startHeightPx,
                                startOffsetXPx = startOffsetX,
                                startOffsetYPx = startOffsetY,
                                startScale = startScale,
                                deltaX = deltaX,
                                deltaY = deltaY,
                                screenWidthPx = getScreenWidthPx(),
                                screenHeightPx = getScreenHeightPx(),
                                density = density
                            )
                            val adjustsVertical = activeResizeHandle == ResizeHandle.TOP ||
                                activeResizeHandle == ResizeHandle.BOTTOM ||
                                activeResizeHandle == ResizeHandle.TOP_LEFT ||
                                activeResizeHandle == ResizeHandle.TOP_RIGHT ||
                                activeResizeHandle == ResizeHandle.BOTTOM_LEFT ||
                                activeResizeHandle == ResizeHandle.BOTTOM_RIGHT
                            layoutParams.width = res.widthPx
                            if (adjustsVertical) {
                                overlayHeightPx = res.heightPx
                                container.minimumHeight = res.heightPx
                                layoutParams.y = res.offsetYPx
                            }
                            layoutParams.x = res.offsetXPx
                            scaleFactor = res.scaleFactor

                            val nowCompact = scaleFactor < OverlayGeometry.COMPACT_SCALE_THRESHOLD
                            if (nowCompact != wasCompactAtLastTick) {
                                wasCompactAtLastTick = nowCompact
                                container.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            applyScaleTypography()
                            safeUpdateContainerLayout()
                            refreshRenderedState(force = true)
                        }

                        TouchMode.DRAG -> {
                            if (!dragSlopCrossed && (abs(deltaX) > touchSlopPx || abs(deltaY) > touchSlopPx)) {
                                dragSlopCrossed = true
                                dismissTarget.show()
                            }

                            val rawOffsetX = (startOffsetX + deltaX).toInt()
                            val (snappedX, isSnapped) = OverlayGeometry.applyCenterSnap(
                                offsetXPx = rawOffsetX,
                                snapThresholdPx = centerSnapThresholdPx
                            )
                            if (isSnapped && !wasSnappedToCenter) {
                                container.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            wasSnappedToCenter = isSnapped

                            layoutParams.x = snappedX
                            layoutParams.y = (startOffsetY - deltaY).toInt()
                            clampOverlayPosition(allowEdgeDrag = true)
                            safeUpdateContainerLayout()

                            if (dragSlopCrossed) {
                                val (cx, cy) = dismissTarget.getTargetCenterPx()
                                val inside = OverlayGeometry.isInsideDismissZone(
                                    fingerX = event.rawX,
                                    fingerY = event.rawY,
                                    targetCenterX = cx,
                                    targetCenterY = cy,
                                    magnetRadiusPx = dismissMagnetRadiusPx
                                )
                                if (inside != isInDismissZone) {
                                    isInDismissZone = inside
                                    dismissTarget.setMagnetActive(inside)
                                    if (inside) {
                                        container.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                        container.animate().cancel()
                                        container.animate()
                                            .scaleX(0.78f)
                                            .scaleY(0.78f)
                                            .alpha(0.50f)
                                            .setDuration(120L)
                                            .start()
                                    } else {
                                        restoreDraggedContainerVisuals()
                                    }
                                }
                            }
                        }

                        TouchMode.NONE, TouchMode.PINCH -> Unit
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    val activeMode = touchMode
                    setActiveResizeHandle(ResizeHandle.NONE)

                    if (activeMode == TouchMode.DRAG) {
                        addScreenMovementToVelocityTracker(event)
                        velocityTracker?.computeCurrentVelocity(1000, maxFlingVelocity)
                        val vx = velocityTracker?.xVelocity ?: 0f

                        if (isInDismissZone) {
                            dismissTarget.hide()
                            recycleVelocityTracker()
                            touchMode = TouchMode.NONE
                            dragSlopCrossed = false
                            isInDismissZone = false
                            stopSelf()
                            return@setOnTouchListener true
                        }

                        dismissTarget.hide()
                        restoreDraggedContainerVisuals()

                        if (dragSlopCrossed) {
                            val side = OverlayGeometry.detectEdgeDock(event.rawX, vx, getScreenWidthPx())
                            if (side != DockSide.NONE) {
                                val maxSafeX = ((getScreenWidthPx() - layoutParams.width) / 2).coerceAtLeast(0)
                                savedBeforeDockX = startOffsetX.coerceIn(-maxSafeX, maxSafeX)
                                savedBeforeDockY = startOffsetY.coerceIn(
                                    (16 * density).toInt(),
                                    (getScreenHeightPx() * 0.85f).toInt()
                                )
                                prefs.edit()
                                    .putInt(KEY_OVERLAY_X, savedBeforeDockX)
                                    .putInt(KEY_OVERLAY_Y, savedBeforeDockY)
                                    .putFloat(KEY_OVERLAY_SCALE, scaleFactor)
                                    .putInt(KEY_OVERLAY_WIDTH, layoutParams.width)
                                    .putInt(KEY_OVERLAY_HEIGHT, overlayHeightPx)
                                    .apply()
                                dockToEdge(side, animateFromCurrent = true)
                            } else {
                                clampOverlayPosition(allowEdgeDrag = false)
                                safeUpdateContainerLayout()
                                savedBeforeDockX = layoutParams.x
                                savedBeforeDockY = layoutParams.y
                                prefs.edit()
                                    .putInt(KEY_OVERLAY_X, layoutParams.x)
                                    .putInt(KEY_OVERLAY_Y, layoutParams.y)
                                    .putFloat(KEY_OVERLAY_SCALE, scaleFactor)
                                    .putInt(KEY_OVERLAY_WIDTH, layoutParams.width)
                                    .putInt(KEY_OVERLAY_HEIGHT, overlayHeightPx)
                                    .apply()
                            }
                        }
                    } else if (activeMode == TouchMode.RESIZE) {
                        savedBeforeDockX = layoutParams.x
                        savedBeforeDockY = layoutParams.y
                        prefs.edit()
                            .putInt(KEY_OVERLAY_X, layoutParams.x)
                            .putInt(KEY_OVERLAY_Y, layoutParams.y)
                            .putInt(KEY_OVERLAY_WIDTH, layoutParams.width)
                            .putInt(KEY_OVERLAY_HEIGHT, overlayHeightPx)
                            .putFloat(KEY_OVERLAY_SCALE, scaleFactor)
                            .apply()
                    }

                    recycleVelocityTracker()
                    touchMode = TouchMode.NONE
                    dragSlopCrossed = false
                    isInDismissZone = false
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    setActiveResizeHandle(ResizeHandle.NONE)
                    dismissTarget.hide()
                    restoreDraggedContainerVisuals()
                    recycleVelocityTracker()
                    touchMode = TouchMode.NONE
                    dragSlopCrossed = false
                    isInDismissZone = false
                    true
                }

                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDockTabTouchHandlers() {
        val touchSlopPx = ViewConfiguration.get(this).scaledTouchSlop
        val inwardSwipePx = INWARD_SWIPE_UNDOCK_DP * density

        var downRawX = 0f
        var downRawY = 0f
        var startDockY = 0
        var draggingVertical = false
        var gestureHandled = false
        var isInDismissZone = false

        dockTabView.setOnTouchListener { _, event ->
            if (!isDocked) return@setOnTouchListener false

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startDockY = dockParams.y
                    draggingVertical = false
                    gestureHandled = false
                    isInDismissZone = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (gestureHandled) return@setOnTouchListener true
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY

                    val swipedInward = (dockSide == DockSide.RIGHT && dx <= -inwardSwipePx) ||
                        (dockSide == DockSide.LEFT && dx >= inwardSwipePx)
                    if (!draggingVertical && swipedInward) {
                        gestureHandled = true
                        dockTabView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        undockOverlay(autoLockIfConfigured = true)
                        return@setOnTouchListener true
                    }

                    if (!draggingVertical && abs(dy) > touchSlopPx) {
                        draggingVertical = true
                        dismissTarget.show()
                    }

                    if (draggingVertical) {
                        dockParams.y = clampDockY((startDockY + dy).toInt(), allowBottomDismiss = true)
                        safeUpdateDockLayout()

                        val (cx, cy) = dismissTarget.getTargetCenterPx()
                        val inside = OverlayGeometry.isInsideDismissZone(
                            fingerX = event.rawX,
                            fingerY = event.rawY,
                            targetCenterX = cx,
                            targetCenterY = cy,
                            magnetRadiusPx = dismissMagnetRadiusPx
                        )
                        if (inside != isInDismissZone) {
                            isInDismissZone = inside
                            dismissTarget.setMagnetActive(inside)
                            if (inside) {
                                dockTabView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                dockTabView.animate().cancel()
                                dockTabView.animate()
                                    .scaleX(0.80f)
                                    .scaleY(0.80f)
                                    .alpha(0.55f)
                                    .setDuration(120L)
                                    .start()
                            } else {
                                dockTabView.animate().cancel()
                                dockTabView.animate()
                                    .scaleX(1.0f)
                                    .scaleY(1.0f)
                                    .alpha(1.0f)
                                    .setDuration(120L)
                                    .start()
                            }
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (gestureHandled) return@setOnTouchListener true
                    if (isInDismissZone) {
                        dismissTarget.hide()
                        stopSelf()
                        return@setOnTouchListener true
                    }
                    dismissTarget.hide()
                    dockTabView.animate().cancel()
                    dockTabView.scaleX = 1.0f
                    dockTabView.scaleY = 1.0f
                    dockTabView.alpha = 1.0f

                    if (!draggingVertical) {
                        dockTabView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        undockOverlay(autoLockIfConfigured = true)
                    } else {
                        val persistedY = clampDockY(dockParams.y, allowBottomDismiss = false)
                        dockParams.y = persistedY
                        safeUpdateDockLayout()
                        prefs.edit().putInt(KEY_OVERLAY_DOCKED_Y, persistedY).apply()
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    dismissTarget.hide()
                    dockTabView.animate().cancel()
                    dockTabView.scaleX = 1.0f
                    dockTabView.scaleY = 1.0f
                    dockTabView.alpha = 1.0f
                    draggingVertical = false
                    isInDismissZone = false
                    true
                }

                else -> false
            }
        }
    }

    private fun restoreDraggedContainerVisuals() {
        container.animate().cancel()
        container.animate()
            .scaleX(1.0f)
            .scaleY(1.0f)
            .alpha(1.0f)
            .setDuration(130L)
            .start()
    }

    private fun clampOverlayPosition(allowEdgeDrag: Boolean) {
        val screenW = getScreenWidthPx()
        val screenH = getScreenHeightPx()
        val maxOffsetX = if (allowEdgeDrag) {
            (screenW * 0.45f).toInt()
        } else {
            ((screenW - layoutParams.width) / 2).coerceAtLeast(0)
        }
        val minOffsetY = ((if (allowEdgeDrag) 8f else 12f) * density).toInt()
        val maxOffsetY = (screenH * 0.85f).toInt()
        layoutParams.x = layoutParams.x.coerceIn(-maxOffsetX, maxOffsetX)
        layoutParams.y = layoutParams.y.coerceIn(minOffsetY, maxOffsetY)
    }

    private fun clampDockY(rawY: Int, allowBottomDismiss: Boolean): Int {
        val screenH = getScreenHeightPx()
        val minY = (screenH * 0.10f).toInt()
        val maxY = if (allowBottomDismiss) {
            (screenH - dockTabHeightPx - (8f * density).toInt()).coerceAtLeast(minY)
        } else {
            (screenH * 0.82f).toInt().coerceAtLeast(minY)
        }
        return rawY.coerceIn(minY, maxY)
    }

    private fun dockToEdge(side: DockSide, animateFromCurrent: Boolean) {
        if (side == DockSide.NONE) return
        dismissTarget.hide()
        recycleVelocityTracker()
        activeResizeHandle = ResizeHandle.NONE
        val wasDocked = isDocked
        isDocked = true
        dockSide = side
        MusicPlaybackBus.setOverlayDocked(true)
        prefs.edit().putString(KEY_OVERLAY_DOCKED_SIDE, side.name).apply()

        if (!wasDocked && animateFromCurrent) {
            val estimatedScreenY = getScreenHeightPx() - layoutParams.y - container.height.coerceAtLeast(dockTabHeightPx)
            dockParams.y = clampDockY(estimatedScreenY, allowBottomDismiss = false)
            prefs.edit().putInt(KEY_OVERLAY_DOCKED_Y, dockParams.y).apply()
        }

        configureDockTabAppearance(side)
        dockPlayingDot.visibility = if (MusicPlaybackBus.state.value.isPlaying) View.VISIBLE else View.GONE

        if (!isDockViewAdded) {
            try {
                windowManager.addView(dockTabView, dockParams)
                isDockViewAdded = true
            } catch (e: Exception) {
                Log.w(TAG, "Failed adding dock tab view", e)
            }
        } else {
            safeUpdateDockLayout()
        }

        dockTabView.animate().cancel()
        dockTabView.visibility = View.VISIBLE
        dockTabView.scaleX = 1.0f
        dockTabView.scaleY = 1.0f
        dockTabView.alpha = 1.0f

        val slideDir = if (side == DockSide.RIGHT) 1f else -1f
        if (animateFromCurrent) {
            dockTabView.translationX = slideDir * dockTabWidthPx
            dockTabView.animate()
                .translationX(0f)
                .setDuration(210L)
                .setInterpolator(OvershootInterpolator(1.05f))
                .start()

            container.animate().cancel()
            container.animate()
                .translationX(slideDir * getScreenWidthPx() * 0.35f)
                .scaleX(0.25f)
                .scaleY(0.25f)
                .alpha(0f)
                .setDuration(180L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    if (isDocked) {
                        container.visibility = View.GONE
                        container.translationX = 0f
                        container.scaleX = 1f
                        container.scaleY = 1f
                        container.alpha = 1f
                    }
                }
                .start()
        } else {
            dockTabView.translationX = 0f
            container.animate().cancel()
            container.visibility = View.GONE
            container.translationX = 0f
            container.scaleX = 1f
            container.scaleY = 1f
            container.alpha = 1f
        }

        updateContainerGestureExclusion()
        updateDockGestureExclusion()
        updateNotification()
    }

    private fun undockOverlay(autoLockIfConfigured: Boolean, forceLockState: Boolean? = null) {
        if (!isDocked) return
        pausedSinceElapsedMs = null
        overlayHiddenForPause = false
        val exitingSide = dockSide
        isDocked = false
        dockSide = DockSide.NONE
        MusicPlaybackBus.setOverlayDocked(false)
        prefs.edit().putString(KEY_OVERLAY_DOCKED_SIDE, DockSide.NONE.name).apply()

        val slideDir = if (exitingSide == DockSide.LEFT) -1f else 1f
        dockTabView.animate().cancel()
        dockTabView.animate()
            .translationX(slideDir * dockTabWidthPx)
            .alpha(0f)
            .setDuration(140L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                if (!isDocked) {
                    dockTabView.visibility = View.GONE
                    dockTabView.translationX = 0f
                    dockTabView.alpha = 1f
                }
            }
            .start()

        val defaultY = (DEFAULT_OFFSET_Y_DP * density).toInt()
        layoutParams.x = prefs.getInt(KEY_OVERLAY_X, savedBeforeDockX)
        layoutParams.y = prefs.getInt(KEY_OVERLAY_Y, savedBeforeDockY.takeIf { it > 0 } ?: defaultY)
        clampOverlayPosition(allowEdgeDrag = false)

        val targetLocked = forceLockState ?: (autoLockIfConfigured && currentConfig.autoLockOnUndock)
        setLocked(targetLocked, animate = false)

        container.animate().cancel()
        container.visibility = View.VISIBLE
        container.translationX = 0f
        container.scaleX = 0.85f
        container.scaleY = 0.85f
        container.alpha = 0f
        safeUpdateContainerLayout()

        container.animate()
            .scaleX(1.0f)
            .scaleY(1.0f)
            .alpha(1.0f)
            .setDuration(190L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        updateDockGestureExclusion()
        updateContainerGestureExclusion()
        refreshRenderedState(force = true)
        updateNotification()
    }

    private fun resetPosition() {
        val defaultY = (DEFAULT_OFFSET_Y_DP * density).toInt()
        savedBeforeDockX = 0
        savedBeforeDockY = defaultY
        prefs.edit()
            .putInt(KEY_OVERLAY_X, 0)
            .putInt(KEY_OVERLAY_Y, defaultY)
            .putString(KEY_OVERLAY_DOCKED_SIDE, DockSide.NONE.name)
            .apply()

        if (isDocked) {
            undockOverlay(autoLockIfConfigured = false)
        } else {
            layoutParams.x = 0
            layoutParams.y = defaultY
            clampOverlayPosition(allowEdgeDrag = false)
            safeUpdateContainerLayout()
            refreshRenderedState(force = true)
        }
    }

    private fun applyScaleTypography() {
        tvOriginal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f * scaleFactor)
        tvTurkish.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f * scaleFactor)
        val lines = if (scaleFactor >= 1.25f) 3 else 2
        tvOriginal.maxLines = lines
        tvTurkish.maxLines = lines
    }

    private fun applyConfigToViews(config: OverlayConfig) {
        tvTurkish.setTextColor(parseColorSafe(config.translationColorHex, FRAME_ACCENT_HEX))
        tvOriginal.alpha = config.textOpacity * lastAlphaMult
        tvTurkish.alpha = config.textOpacity * lastAlphaMult
        tvOriginal.applyHaloStrength(config.haloStrength)
        tvTurkish.applyHaloStrength(config.haloStrength)
    }

    private fun setLocked(locked: Boolean, animate: Boolean = true) {
        if (isDocked) {
            undockOverlay(autoLockIfConfigured = false, forceLockState = locked)
            return
        }

        dismissTarget.hide()
        recycleVelocityTracker()
        activeResizeHandle = ResizeHandle.NONE

        isLocked = locked
        prefs.edit().putBoolean(KEY_OVERLAY_LOCKED, locked).apply()
        MusicPlaybackBus.setOverlayLocked(locked)

        if (locked) {
            container.animate().cancel()
            container.scaleX = 1f
            container.scaleY = 1f
            container.alpha = 1f
            // Keep "söz bulunamadı" visible briefly on pin instead of vanishing immediately
            if (trackLyricsNotFound) {
                trackNotFoundAtElapsedMs = SystemClock.elapsedRealtime()
            }
        } else {
            overlayHiddenForPause = false
            pausedSinceElapsedMs = null
            container.animate().cancel()
            container.scaleX = 1f
            container.scaleY = 1f
            container.alpha = 1f
        }

        applyLockVisuals(animate = animate)
        layoutParams.flags = computeWindowFlags(locked)
        safeUpdateContainerLayout()
        updateContainerGestureExclusion()
        refreshRenderedState(force = true)
        updateNotification()
    }

    private fun applyLockVisuals(animate: Boolean) {
        borderFadeAnimator?.cancel()
        borderFadeAnimator = null

        activeResizeHandle = ResizeHandle.NONE
        editFrameDrawable = buildEditFrameDrawable(ResizeHandle.NONE)

        if (isLocked) {
            pinButton.isClickable = false
            if (animate) {
                pinButton.animate().cancel()
                pinButton.animate()
                    .alpha(0f)
                    .setDuration(160L)
                    .withEndAction {
                        if (isLocked) pinButton.visibility = View.GONE
                    }
                    .start()

                val currentBg = container.background
                if (currentBg != null && currentBg !is android.graphics.drawable.ColorDrawable) {
                    editFrameDrawable.alpha = currentBg.alpha
                    container.background = editFrameDrawable
                    borderFadeAnimator = ValueAnimator.ofInt(currentBg.alpha, 0).apply {
                        duration = 160L
                        addUpdateListener { anim ->
                            val a = anim.animatedValue as Int
                            editFrameDrawable.alpha = a
                            if (a == 0 && isLocked) {
                                container.setBackgroundColor(Color.TRANSPARENT)
                            }
                        }
                        start()
                    }
                } else {
                    container.setBackgroundColor(Color.TRANSPARENT)
                }
            } else {
                pinButton.animate().cancel()
                pinButton.alpha = 0f
                pinButton.visibility = View.GONE
                container.setBackgroundColor(Color.TRANSPARENT)
            }
        } else {
            container.background = editFrameDrawable
            pinButton.isClickable = true
            if (animate) {
                editFrameDrawable.alpha = 0
                borderFadeAnimator = ValueAnimator.ofInt(0, 255).apply {
                    duration = 160L
                    addUpdateListener { anim ->
                        editFrameDrawable.alpha = anim.animatedValue as Int
                    }
                    start()
                }
                pinButton.animate().cancel()
                pinButton.visibility = View.VISIBLE
                pinButton.alpha = 0f
                pinButton.animate().alpha(1f).setDuration(160L).start()
            } else {
                editFrameDrawable.alpha = 255
                pinButton.animate().cancel()
                pinButton.alpha = 1f
                pinButton.visibility = View.VISIBLE
            }
        }
    }

    private fun safeUpdateContainerLayout() {
        if (!isMainViewAdded || !container.isAttachedToWindow) return
        try {
            windowManager.updateViewLayout(container, layoutParams)
        } catch (e: Exception) {
            Log.w(TAG, "updateViewLayout (container) failed", e)
        }
    }

    private fun safeUpdateDockLayout() {
        if (!isDockViewAdded || !dockTabView.isAttachedToWindow) return
        try {
            windowManager.updateViewLayout(dockTabView, dockParams)
        } catch (e: Exception) {
            Log.w(TAG, "updateViewLayout (dockTab) failed", e)
        }
    }

    private fun observeSettings() {
        scope.launch {
            OverlaySettingsStore.configFlow.collect { cfg ->
                currentConfig = cfg
                applyConfigToViews(cfg)
                refreshRenderedState(force = true)
            }
        }
    }

    private fun observePlayback() {
        scope.launch {
            MusicPlaybackBus.state.collect { snap ->
                if (::dockPlayingDot.isInitialized) {
                    dockPlayingDot.visibility = if (snap.isPlaying) View.VISIBLE else View.GONE
                }

                val track = snap.track
                if (track == null) {
                    if (currentTrackKey != null) {
                        pendingFetchJob?.cancel()
                        fetchJob?.cancel()
                        currentTrackKey = null
                        lastFetchDurationMs = 0L
                        lastFetchMediaId = null
                        currentLines = emptyList()
                        isFetchingLyrics = false
                        trackLyricsNotFound = false
                        trackNotFoundAtElapsedMs = null
                        retriedWithEnrichedMetadata = false
                        refreshRenderedState(force = true)
                    }
                    return@collect
                }

                if (track.cacheKey != currentTrackKey) {
                    currentTrackKey = track.cacheKey
                    lastFetchDurationMs = 0L
                    lastFetchMediaId = null
                    currentLines = emptyList()
                    isFetchingLyrics = true
                    trackLyricsNotFound = false
                    trackNotFoundAtElapsedMs = null
                    retriedWithEnrichedMetadata = false
                    pausedSinceElapsedMs = null
                    val wasHiddenForPause = overlayHiddenForPause
                    overlayHiddenForPause = false
                    if (!isDocked && wasHiddenForPause) {
                        container.animate().cancel()
                        container.scaleX = 1f
                        container.scaleY = 1f
                        container.alpha = 1f
                    }
                    scheduleTrackFetch(track)
                    refreshRenderedState(force = true)
                    return@collect
                }

                val gainedDuration = lastFetchDurationMs <= 0L && track.durationMs > 0L
                val gainedMediaId = lastFetchMediaId.isNullOrBlank() && !track.mediaId.isNullOrBlank()
                if (trackLyricsNotFound && !retriedWithEnrichedMetadata && (gainedDuration || gainedMediaId)) {
                    retriedWithEnrichedMetadata = true
                    isFetchingLyrics = true
                    trackLyricsNotFound = false
                    trackNotFoundAtElapsedMs = null
                    scheduleTrackFetch(track)
                    refreshRenderedState(force = true)
                }
            }
        }
    }

    private fun scheduleTrackFetch(track: TrackInfo) {
        pendingFetchJob?.cancel()
        fetchJob?.cancel()
        val expectedKey = track.cacheKey
        isFetchingLyrics = true
        pendingFetchJob = scope.launch {
            delay(TRACK_FETCH_DEBOUNCE_MS)
            val latestTrack = MusicPlaybackBus.state.value.track
                ?.takeIf { it.cacheKey == expectedKey } ?: track
            lastFetchDurationMs = latestTrack.durationMs
            lastFetchMediaId = latestTrack.mediaId

            fetchJob = launch {
                try {
                    repository.loadTrackLyrics(
                        track = latestTrack,
                        onOriginalReady = { lines ->
                            launch(Dispatchers.Main) {
                                if (currentTrackKey == expectedKey) {
                                    isFetchingLyrics = false
                                    if (lines.isEmpty()) {
                                        currentLines = emptyList()
                                        trackLyricsNotFound = true
                                        trackNotFoundAtElapsedMs = SystemClock.elapsedRealtime()
                                    } else {
                                        currentLines = lines
                                        trackLyricsNotFound = false
                                        trackNotFoundAtElapsedMs = null
                                    }
                                    refreshRenderedState(force = true)
                                }
                            }
                        },
                        onTranslationReady = { translatedLines ->
                            launch(Dispatchers.Main) {
                                if (currentTrackKey == expectedKey) {
                                    isFetchingLyrics = false
                                    currentLines = translatedLines
                                    refreshRenderedState(force = true)
                                }
                            }
                        },
                        onNotFound = {
                            launch(Dispatchers.Main) {
                                if (currentTrackKey == expectedKey) {
                                    isFetchingLyrics = false
                                    trackLyricsNotFound = true
                                    trackNotFoundAtElapsedMs = SystemClock.elapsedRealtime()
                                    refreshRenderedState(force = true)
                                }
                            }
                        }
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "loadTrackLyrics failed for $expectedKey", e)
                    if (currentTrackKey == expectedKey) {
                        isFetchingLyrics = false
                        trackLyricsNotFound = true
                        trackNotFoundAtElapsedMs = SystemClock.elapsedRealtime()
                        refreshRenderedState(force = true)
                    }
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

        // Respect autoHideOnPause (defaults to false in v2.1 so pausing keeps lyrics visible)
        if (isLocked && !isDocked && currentConfig.autoHideOnPause) {
            if (snap.isPlaying) {
                pausedSinceElapsedMs = null
                if (overlayHiddenForPause) {
                    overlayHiddenForPause = false
                    container.animate().cancel()
                    container.animate().alpha(1f).setDuration(180L).start()
                }
            } else {
                val startPause = pausedSinceElapsedMs ?: nowElapsed.also { pausedSinceElapsedMs = it }
                val delayMs = currentConfig.pauseHideDelaySec * 1000L
                if (!overlayHiddenForPause && nowElapsed - startPause >= delayMs) {
                    overlayHiddenForPause = true
                    container.animate().cancel()
                    container.animate().alpha(0f).setDuration(250L).start()
                }
            }
        } else if (!isDocked) {
            pausedSinceElapsedMs = null
            if (overlayHiddenForPause) {
                overlayHiddenForPause = false
                container.animate().cancel()
                container.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180L).start()
            }
        }

        val track = snap.track
        var alphaMult = 1.0f
        val displayState = when {
            track == null -> {
                if (!isLocked) {
                    LyricSyncEngine.computeDisplayState(
                        line = LyricLine(0L, SAMPLE_EN, SAMPLE_TR),
                        scaleFactor = scaleFactor,
                        displayMode = currentConfig.displayMode,
                        compactThreshold = OverlayGeometry.COMPACT_SCALE_THRESHOLD
                    )
                } else {
                    alphaMult = 0.65f
                    LyricSyncEngine.DisplayState(
                        showOriginal = true,
                        originalText = "♪ Müzik bekleniyor…",
                        showTurkish = false,
                        turkishText = ""
                    )
                }
            }

            currentLines.isEmpty() -> {
                val titleLabel = track.title.ifBlank { track.artist.ifBlank { "Müzik çalıyor" } }
                if (trackLyricsNotFound) {
                    val notFoundStart = trackNotFoundAtElapsedMs ?: nowElapsed
                    val showPinnedNotFound = isLocked && (nowElapsed - notFoundStart < NOT_FOUND_PINNED_VISIBLE_MS)
                    if (!isLocked || showPinnedNotFound) {
                        alphaMult = if (isLocked) 0.72f else 0.85f
                        LyricSyncEngine.DisplayState(
                            showOriginal = true,
                            originalText = "♪ $titleLabel · söz bulunamadı",
                            showTurkish = false,
                            turkishText = ""
                        )
                    } else {
                        LyricSyncEngine.EMPTY
                    }
                } else {
                    // Fetching (never show fake SAMPLE_EN while a real song is playing!)
                    alphaMult = if (isFetchingLyrics) 0.80f else 0.75f
                    LyricSyncEngine.DisplayState(
                        showOriginal = true,
                        originalText = "♪ $titleLabel",
                        showTurkish = true,
                        turkishText = "Sözler yükleniyor…"
                    )
                }
            }

            else -> {
                val rawPos = if (snap.isPlaying) {
                    snap.positionMs + ((nowElapsed - snap.updatedAtElapsedMs) * snap.playbackSpeed).toLong()
                } else {
                    snap.positionMs
                }
                val livePos = (rawPos + currentConfig.syncOffsetMs).coerceAtLeast(0L)
                val idx = LyricSyncEngine.findActiveLineIndex(currentLines, livePos)
                if (idx < 0) {
                    val titleLabel = track.title.ifBlank { track.artist.ifBlank { "Müzik çalıyor" } }
                    alphaMult = 0.72f
                    LyricSyncEngine.DisplayState(
                        showOriginal = true,
                        originalText = "♪ $titleLabel",
                        showTurkish = false,
                        turkishText = ""
                    )
                } else {
                    LyricSyncEngine.computeDisplayState(
                        line = currentLines[idx],
                        scaleFactor = scaleFactor,
                        displayMode = currentConfig.displayMode,
                        compactThreshold = OverlayGeometry.COMPACT_SCALE_THRESHOLD
                    )
                }
            }
        }

        val displayKey = "${displayState.showOriginal}|${displayState.originalText}|" +
            "${displayState.showTurkish}|${displayState.turkishText}|$alphaMult"
        if (!force && displayKey == lastDisplayKey) return

        val changedText = displayKey != lastDisplayKey
        lastDisplayKey = displayKey
        lastAlphaMult = alphaMult

        applyDisplayState(
            state = displayState,
            alphaMult = alphaMult,
            animate = changedText && !displayState.isEmpty && !overlayHiddenForPause && !isDocked
        )
    }

    private fun applyDisplayState(
        state: LyricSyncEngine.DisplayState,
        alphaMult: Float,
        animate: Boolean
    ) {
        val targetAlpha = currentConfig.textOpacity * alphaMult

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
                tvOriginal.alpha = targetAlpha * 0.25f
                tvOriginal.animate().alpha(targetAlpha).setDuration(140L).start()
            }
            if (state.showTurkish) {
                tvTurkish.animate().cancel()
                tvTurkish.alpha = targetAlpha * 0.25f
                tvTurkish.animate().alpha(targetAlpha).setDuration(140L).start()
            }
        } else {
            if (state.showOriginal) {
                tvOriginal.animate().cancel()
                tvOriginal.alpha = targetAlpha
            }
            if (state.showTurkish) {
                tvTurkish.animate().cancel()
                tvTurkish.alpha = targetAlpha
            }
        }
    }

    private fun getScreenWidthPx(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.width().coerceAtLeast(1)
        } else {
            resources.displayMetrics.widthPixels.coerceAtLeast(1)
        }
    }

    private fun getScreenHeightPx(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.height().coerceAtLeast(1)
        } else {
            resources.displayMetrics.heightPixels.coerceAtLeast(1)
        }
    }

    private fun parseColorSafe(hex: String, fallbackHex: String): Int {
        return try {
            Color.parseColor(hex)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Invalid color hex: $hex", e)
            Color.parseColor(fallbackHex)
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

    private fun updateNotification() {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIF_ID, buildNotification())
        } catch (e: Exception) {
            Log.w(TAG, "Failed updating notification", e)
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

        val dockIntent = Intent(this, FloatingLyricsService::class.java).apply {
            action = if (isDocked) ACTION_UNDOCK else ACTION_DOCK_RIGHT
        }
        val dockPi = PendingIntent.getService(
            this, 2, dockIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, FloatingLyricsService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this, 3, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val lockLabel = if (isLocked) "Düzenle" else "Sabitle"
        val dockLabel = if (isDocked) "Göster" else "Kenara Gizle"
        val statusText = when {
            isDocked -> "Kenarda gizli • Göster veya sekmeye dokun"
            isLocked -> "Sabit • Dokunmalar arkaya geçiyor"
            else -> "Taşı · Köşeden boyutlandır · Sağa at gizle"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("DualLyrics Aktif")
            .setContentText(statusText)
            .setContentIntent(openAppPi)
            .addAction(0, lockLabel, lockPi)
            .addAction(0, dockLabel, dockPi)
            .addAction(0, "Kapat", stopPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    override fun onDestroy() {
        MusicPlaybackBus.setServiceRunning(false)
        MusicPlaybackBus.setOverlayDocked(false)
        scope.cancel()
        borderFadeAnimator?.cancel()
        borderFadeAnimator = null
        recycleVelocityTracker()
        dismissTarget.destroy()

        if (isMainViewAdded) {
            container.animate().cancel()
            try {
                if (container.isAttachedToWindow) {
                    windowManager.removeView(container)
                }
            } catch (e: Exception) {
                Log.w(TAG, "removeView (container) failed", e)
            } finally {
                isMainViewAdded = false
            }
        }

        if (isDockViewAdded) {
            dockTabView.animate().cancel()
            try {
                if (dockTabView.isAttachedToWindow) {
                    windowManager.removeView(dockTabView)
                }
            } catch (e: Exception) {
                Log.w(TAG, "removeView (dockTab) failed", e)
            } finally {
                isDockViewAdded = false
            }
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
