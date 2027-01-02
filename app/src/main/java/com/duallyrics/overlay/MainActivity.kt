package com.duallyrics.overlay

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "DualLyricsMain"

        private val COLOR_BG = Color.parseColor("#0D0D14")
        private val COLOR_CARD = Color.parseColor("#181822")
        private val COLOR_SURFACE_ALT = Color.parseColor("#232332")
        private val COLOR_STROKE = Color.parseColor("#1EFFFFFF")
        private val COLOR_GOLD = Color.parseColor("#FFE082")
        private val COLOR_GOLD_DIM_BG = Color.parseColor("#262216")
        private val COLOR_GOLD_STROKE = Color.parseColor("#55FFE082")
        private val COLOR_TEXT_PRIMARY = Color.WHITE
        private val COLOR_TEXT_SECONDARY = Color.parseColor("#A8A8BC")
        private val COLOR_TEXT_MUTED = Color.parseColor("#8A8AA0")
        private val COLOR_GREEN = Color.parseColor("#81C784")
        private val COLOR_AMBER = Color.parseColor("#FFD54F")
        private val COLOR_DANGER = Color.parseColor("#EF9A9A")
        private val COLOR_ON_GOLD = Color.parseColor("#121218")

        private const val PREVIEW_EN = "I can't feel my face when I'm with you"
        private const val PREVIEW_TR = "Seninleyken kendimden geçiyorum"
        private const val PREVIEW_NEXT_EN = "And I know she'll be the death of me"
        private const val PREVIEW_NEXT_TR = "Ve biliyorum ki benim sonum olacak"

        private val TRANSLATION_COLORS = listOf(
            "#FFE082",
            "#FFFFFF",
            "#80DEEA",
            "#A5D6A7",
            "#CE93D8"
        )
        private val PAUSE_DELAY_OPTIONS = listOf(1, 2, 4)
        private const val SYNC_STEP_MS = 250L
        private const val SYNC_MIN_MS = -2000L
        private const val SYNC_MAX_MS = 2000L
        private const val UPDATE_CHECK_INTERVAL_MS = 5 * 60_000L
    }

    private var density = 1f
    private var isSettingsOpen = false
    private var isBindingConfig = false
    private var isApiKeyVisible = false
    private var isDownloadingUpdate = false
    private var availableUpdate: UpdateInfo? = null
    private var pendingInstallUpdate: UpdateInfo? = null
    private var downloadJob: Job? = null
    private var updateCheckJob: Job? = null
    private var lastUpdateCheckElapsedMs = 0L

    private lateinit var rootContainer: FrameLayout
    private lateinit var homeScreen: ScrollView
    private lateinit var settingsScreen: ScrollView

    // Home views
    private lateinit var updateBannerCard: LinearLayout
    private lateinit var updateBannerTitle: TextView
    private lateinit var updateBannerSubtitle: TextView
    private lateinit var updateProgressBar: ProgressBar
    private lateinit var btnBannerUpdate: TextView

    private lateinit var permissionsCard: LinearLayout
    private lateinit var permissionsRowsContainer: LinearLayout

    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var statusSubtitle: TextView
    private lateinit var homeOriginalSwitch: SwitchMaterial
    private lateinit var homeTranslatedSwitch: SwitchMaterial
    private lateinit var btnPrimary: TextView
    private lateinit var btnStop: TextView
    private lateinit var runningTip: TextView

    // Settings views
    private lateinit var previewOriginalView: HaloTextView
    private lateinit var previewTurkishView: HaloTextView
    private lateinit var previewNextLineView: HaloTextView
    private lateinit var settingsOriginalSwitch: SwitchMaterial
    private lateinit var settingsTranslatedSwitch: SwitchMaterial
    private val swatchViews = LinkedHashMap<String, View>()
    private lateinit var opacityValueText: TextView
    private lateinit var opacitySeekBar: SeekBar
    private val haloButtons = LinkedHashMap<HaloStrength, TextView>()
    private lateinit var nextLineSwitch: SwitchMaterial

    private lateinit var autoStartSwitch: SwitchMaterial
    private lateinit var onlyYtmSwitch: SwitchMaterial
    private lateinit var autoHideSwitch: SwitchMaterial
    private val delayChipViews = LinkedHashMap<Int, TextView>()
    private lateinit var delayChipsRow: LinearLayout
    private lateinit var ghostDefaultSwitch: SwitchMaterial
    private lateinit var syncValueText: TextView
    private lateinit var autoLockSwitch: SwitchMaterial
    private lateinit var btnBatteryOpt: TextView

    private lateinit var translationStatusText: TextView
    private lateinit var apiKeyInput: EditText
    private lateinit var apiEyeButton: ImageButton
    private lateinit var btnClearCache: TextView

    private lateinit var settingsUpdateStatus: TextView
    private lateinit var btnCheckUpdate: TextView
    private lateinit var btnSettingsInstall: TextView

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        updatePermissionsCard()
    }

    private val settingsBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            showHomeScreen()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        OverlaySettingsStore.init(this)
        density = resources.displayMetrics.density

        @Suppress("DEPRECATION")
        window.statusBarColor = COLOR_BG
        @Suppress("DEPRECATION")
        window.navigationBarColor = COLOR_BG
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        onBackPressedDispatcher.addCallback(this, settingsBackCallback)

        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(COLOR_BG)
        }

        homeScreen = buildHomeScreen()
        settingsScreen = buildSettingsScreen().apply { visibility = View.GONE }

        rootContainer.addView(
            homeScreen,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        rootContainer.addView(
            settingsScreen,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        setContentView(rootContainer)

        observeState()
        checkForUpdate(silent = true)
    }

    override fun onResume() {
        super.onResume()
        updatePermissionsCard()
        updateHomeControls()
        refreshCacheCount()
        if (::apiKeyInput.isInitialized) {
            updateTranslationStatus(apiKeyInput.text?.toString().orEmpty())
        }

        val pending = pendingInstallUpdate
        if (pending != null) {
            pendingInstallUpdate = null
            if (canInstallPackages()) {
                startApkDownloadAndInstall(pending)
            } else {
                Toast.makeText(this, "Kurulum izni verilmedi", Toast.LENGTH_SHORT).show()
            }
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        if (!isDownloadingUpdate &&
            (lastUpdateCheckElapsedMs == 0L || nowElapsed - lastUpdateCheckElapsedMs >= UPDATE_CHECK_INTERVAL_MS)
        ) {
            checkForUpdate(silent = true)
        }
    }

    override fun onPause() {
        persistApiKey(apiKeyInput.text?.toString().orEmpty())
        super.onPause()
    }

    override fun onDestroy() {
        updateCheckJob?.cancel()
        downloadJob?.cancel()
        super.onDestroy()
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(
                        MusicPlaybackBus.isServiceRunning,
                        MusicPlaybackBus.isOverlayLocked,
                        MusicPlaybackBus.isOverlayDocked
                    ) { running, locked, docked ->
                        Triple(running, locked, docked)
                    }.collect {
                        updateHomeControls()
                    }
                }
                launch {
                    OverlaySettingsStore.configFlow.collect { config ->
                        bindConfig(config)
                    }
                }
            }
        }
    }

    private fun buildHomeScreen(): ScrollView {
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(28))
        }

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val titleView = TextView(this).apply {
            text = "DualLyrics"
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 27f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

        val versionPill = TextView(this).apply {
            text = "v${BuildConfig.VERSION_NAME}"
            setTextColor(COLOR_TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(9), dp(3), dp(9), dp(3))
            background = roundedRect(COLOR_SURFACE_ALT, dp(10).toFloat(), COLOR_STROKE, dp(1))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(10) }
        }

        titleGroup.addView(titleView)
        titleGroup.addView(versionPill)

        val settingsButton = ImageButton(this).apply {
            contentDescription = "Ayarlar"
            setImageDrawable(createGearDrawable(COLOR_TEXT_SECONDARY))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(11), dp(11), dp(11), dp(11))
            background = circleDrawable(COLOR_CARD, COLOR_STROKE, dp(1))
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setOnClickListener { showSettingsScreen() }
        }

        header.addView(titleGroup)
        header.addView(settingsButton)
        content.addView(header)

        // Update banner (hidden unless a newer GitHub release is found)
        updateBannerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = roundedRect(COLOR_GOLD_DIM_BG, dp(18).toFloat(), COLOR_GOLD_STROKE, dp(1))
            layoutParams = matchWrap(topDp = 18)
        }

        val bannerTopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val bannerTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(12)
            }
        }

        updateBannerTitle = TextView(this).apply {
            setTextColor(COLOR_GOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

        updateBannerSubtitle = TextView(this).apply {
            setTextColor(COLOR_TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 2
            layoutParams = matchWrap(topDp = 2)
        }

        bannerTextCol.addView(updateBannerTitle)
        bannerTextCol.addView(updateBannerSubtitle)

        btnBannerUpdate = TextView(this).apply {
            text = "Güncelle"
            setTextColor(COLOR_ON_GOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(16), dp(9), dp(16), dp(9))
            background = roundedRect(COLOR_GOLD, dp(22).toFloat())
            setOnClickListener {
                availableUpdate?.let { triggerUpdateInstall(it) }
            }
        }

        bannerTopRow.addView(bannerTextCol)
        bannerTopRow.addView(btnBannerUpdate)

        updateProgressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            progressTintList = ColorStateList.valueOf(COLOR_GOLD)
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#33FFFFFF"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(6)
            ).apply { topMargin = dp(12) }
        }

        updateBannerCard.addView(bannerTopRow)
        updateBannerCard.addView(updateProgressBar)
        content.addView(updateBannerCard)

        // Missing permissions card (hidden automatically once all required permissions are granted)
        permissionsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(18), dp(16), dp(18), dp(14))
            background = roundedRect(COLOR_CARD, dp(18).toFloat(), COLOR_STROKE, dp(1))
            layoutParams = matchWrap(topDp = 18)
        }

        val permHeader = TextView(this).apply {
            text = "Gerekli İzinler"
            setTextColor(COLOR_TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = matchWrap(bottomDp = 6)
        }

        permissionsRowsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        permissionsCard.addView(permHeader)
        permissionsCard.addView(permissionsRowsContainer)
        content.addView(permissionsCard)

        // Center spacer so the main control card breathes cleanly
        content.addView(
            View(this).apply { minimumHeight = dp(24) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        // Main Control Card
        val controlCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(26), dp(22), dp(22))
            background = roundedRect(COLOR_CARD, dp(24).toFloat(), COLOR_STROKE, dp(1))
            layoutParams = matchWrap()
        }

        val statusPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = roundedRect(COLOR_SURFACE_ALT, dp(20).toFloat())
        }

        statusDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) }
        }

        statusText = TextView(this).apply {
            text = "Hazır"
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

        statusPill.addView(statusDot)
        statusPill.addView(statusText)

        statusSubtitle = TextView(this).apply {
            text = "Çift altyazı · YouTube Music çalınca otomatik açılır"
            setTextColor(COLOR_TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            visibility = View.VISIBLE
            layoutParams = matchWrap(topDp = 10)
        }

        val homeToggleCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(4), dp(14), dp(4))
            background = roundedRect(COLOR_SURFACE_ALT, dp(16).toFloat(), COLOR_STROKE, dp(1))
            layoutParams = matchWrap(topDp = 18)
        }

        homeOriginalSwitch = createStyledSwitch { checked ->
            if (!isBindingConfig) {
                val updated = OverlaySettingsStore.update(this@MainActivity) {
                    it.withOriginalToggle(checked)
                }
                bindConfig(updated)
            }
        }.apply {
            contentDescription = "Orijinal sözü göster"
        }

        homeTranslatedSwitch = createStyledSwitch { checked ->
            if (!isBindingConfig) {
                val updated = OverlaySettingsStore.update(this@MainActivity) {
                    it.withTranslatedToggle(checked)
                }
                bindConfig(updated)
            }
        }.apply {
            contentDescription = "Çeviriyi göster"
        }

        homeToggleCard.addView(switchRow("Orijinal sözü göster", homeOriginalSwitch))
        homeToggleCard.addView(dividerLine())
        homeToggleCard.addView(switchRow("Çeviriyi göster (Türkçe)", homeTranslatedSwitch))

        btnPrimary = TextView(this).apply {
            text = "Altyazıyı Başlat"
            setTextColor(COLOR_ON_GOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedRect(COLOR_GOLD, dp(16).toFloat())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(56)
            ).apply { topMargin = dp(18) }
            setOnClickListener { onPrimaryActionClick() }
        }

        btnStop = TextView(this).apply {
            text = "Durdur"
            setTextColor(COLOR_DANGER)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            visibility = View.GONE
            background = roundedRect(Color.TRANSPARENT, dp(14).toFloat(), Color.parseColor("#44EF9A9A"), dp(1))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { topMargin = dp(10) }
            setOnClickListener { sendServiceAction(FloatingLyricsService.ACTION_STOP) }
        }

        controlCard.addView(statusPill)
        controlCard.addView(statusSubtitle)
        controlCard.addView(homeToggleCard)
        controlCard.addView(btnPrimary)
        controlCard.addView(btnStop)
        content.addView(controlCard)

        // Bottom spacer
        content.addView(
            View(this).apply { minimumHeight = dp(24) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        // 1-line running tip
        runningTip = TextView(this).apply {
            text = "Sürükle · Dokun boyutlandır · Sağa at gizle · Alta ✕ kapat"
            setTextColor(COLOR_TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
            visibility = View.INVISIBLE
            layoutParams = matchWrap(topDp = 12)
        }
        content.addView(runningTip)

        scroll.addView(content)
        return scroll
    }

    private fun buildSettingsScreen(): ScrollView {
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(36))
        }

        // Top Back Header ("← Ayarlar")
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(0, dp(6), dp(12), dp(10))
            setOnClickListener { showHomeScreen() }
        }

        val backIcon = ImageView(this).apply {
            setImageDrawable(createBackArrowDrawable(COLOR_TEXT_PRIMARY))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(10) }
        }

        val headerTitle = TextView(this).apply {
            text = "Ayarlar"
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

        header.addView(backIcon)
        header.addView(headerTitle)
        content.addView(header)

        // Section 1: Görünüm
        content.addView(sectionTitle("Görünüm", topDp = 8))
        val appearanceCard = settingsCard()

        val previewCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = dp(86)
            clipChildren = false
            clipToPadding = false
            setPadding(dp(12), dp(14), dp(12), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#CC1E2030"), Color.parseColor("#CC0A0A12"))
            ).apply {
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), COLOR_STROKE)
            }
            layoutParams = matchWrap(bottomDp = 14)
        }

        previewOriginalView = HaloTextView(this).apply {
            text = PREVIEW_EN
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        previewTurkishView = HaloTextView(this).apply {
            text = PREVIEW_TR
            gravity = Gravity.CENTER
            setTextColor(COLOR_GOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }

        previewNextLineView = HaloTextView(this).apply {
            text = PREVIEW_NEXT_EN
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(3) }
        }

        previewCard.addView(previewOriginalView)
        previewCard.addView(previewTurkishView)
        previewCard.addView(previewNextLineView)
        appearanceCard.addView(previewCard)

        settingsOriginalSwitch = createStyledSwitch { checked ->
            if (!isBindingConfig) {
                val updated = OverlaySettingsStore.update(this@MainActivity) {
                    it.withOriginalToggle(checked)
                }
                bindConfig(updated)
            }
        }.apply {
            contentDescription = "Orijinal sözü göster"
        }

        settingsTranslatedSwitch = createStyledSwitch { checked ->
            if (!isBindingConfig) {
                val updated = OverlaySettingsStore.update(this@MainActivity) {
                    it.withTranslatedToggle(checked)
                }
                bindConfig(updated)
            }
        }.apply {
            contentDescription = "Çeviriyi göster"
        }

        appearanceCard.addView(switchRow("Orijinal sözü göster", settingsOriginalSwitch))
        appearanceCard.addView(dividerLine())
        appearanceCard.addView(switchRow("Çeviriyi göster (Türkçe)", settingsTranslatedSwitch))

        appearanceCard.addView(dividerLine().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1)
            ).apply { topMargin = dp(4); bottomMargin = dp(14) }
        })

        appearanceCard.addView(fieldLabel("Çeviri Rengi"))
        val swatchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = matchWrap(topDp = 10, bottomDp = 16)
        }
        for (hex in TRANSLATION_COLORS) {
            val container = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) }
                setOnClickListener {
                    OverlaySettingsStore.update(this@MainActivity) {
                        it.copy(translationColorHex = hex)
                    }
                }
            }
            val innerDot = View(this).apply {
                background = circleDrawable(Color.parseColor(hex))
                layoutParams = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)
            }
            container.addView(innerDot)
            swatchViews[hex] = container
            swatchRow.addView(container)
        }
        appearanceCard.addView(swatchRow)

        val opacityHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        opacityHeader.addView(
            fieldLabel("Yazı Opaklığı").apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        opacityValueText = TextView(this).apply {
            setTextColor(COLOR_GOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        opacityHeader.addView(opacityValueText)
        appearanceCard.addView(opacityHeader)

        opacitySeekBar = SeekBar(this).apply {
            max = 50
            minimumHeight = dp(44)
            progressTintList = ColorStateList.valueOf(COLOR_GOLD)
            thumbTintList = ColorStateList.valueOf(COLOR_GOLD)
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#33FFFFFF"))
            layoutParams = matchWrap(topDp = 2, bottomDp = 12)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val percent = (50 + progress).coerceIn(50, 100)
                    opacityValueText.text = "%$percent"
                    if (fromUser && !isBindingConfig) {
                        OverlaySettingsStore.update(this@MainActivity) {
                            it.copy(textOpacity = percent / 100f)
                        }
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        appearanceCard.addView(opacitySeekBar)

        appearanceCard.addView(fieldLabel("Koyu Hare"))
        val haloRow = segmentedContainer().apply {
            layoutParams = matchWrap(topDp = 8)
        }
        listOf(
            HaloStrength.LIGHT to "Hafif",
            HaloStrength.BALANCED to "Dengeli",
            HaloStrength.STRONG to "Güçlü"
        ).forEach { (strength, label) ->
            val btn = segmentButton(label) {
                OverlaySettingsStore.update(this@MainActivity) {
                    it.copy(haloStrength = strength)
                }
            }
            haloButtons[strength] = btn
            haloRow.addView(btn)
        }
        appearanceCard.addView(haloRow)

        appearanceCard.addView(dividerLine().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1)
            ).apply { topMargin = dp(16); bottomMargin = dp(6) }
        })

        nextLineSwitch = createStyledSwitch { checked ->
            if (!isBindingConfig) {
                OverlaySettingsStore.update(this@MainActivity) {
                    it.copy(showNextLinePreview = checked)
                }
            }
        }
        appearanceCard.addView(switchRow("Sonraki Satır Önizleme", nextLineSwitch))
        content.addView(appearanceCard)

        // Section 2: Davranış & Senkron
        content.addView(sectionTitle("Davranış & Senkron", topDp = 18))
        val behaviorCard = settingsCard()

        autoStartSwitch = createStyledSwitch { checked ->
            if (!isBindingConfig) {
                OverlaySettingsStore.update(this@MainActivity) {
                    it.copy(autoStartOnYouTubeMusic = checked)
                }
            }
        }
        behaviorCard.addView(switchRow("YouTube Music Açılınca Otomatik Başlat", autoStartSwitch))

        onlyYtmSwitch = createStyledSwitch { checked ->
            if (!isBindingConfig) {
                OverlaySettingsStore.update(this@MainActivity) {
                    it.copy(onlyYouTubeMusic = checked)
                }
            }
        }
        behaviorCard.addView(
            switchRow("Sadece YouTube Music", onlyYtmSwitch).apply {
                layoutParams = matchWrap(topDp = 8, bottomDp = 10)
            }
        )

        behaviorCard.addView(dividerLine().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1)
            ).apply { bottomMargin = dp(10) }
        })

        autoHideSwitch = createStyledSwitch { checked ->
            if (!isBindingConfig) {
                OverlaySettingsStore.update(this@MainActivity) {
                    it.copy(autoHideOnPause = checked)
                }
            }
        }
        behaviorCard.addView(switchRow("Müzik Durunca Gizle", autoHideSwitch))

        delayChipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = matchWrap(topDp = 8, bottomDp = 14)
        }
        PAUSE_DELAY_OPTIONS.forEachIndexed { idx, sec ->
            val chip = TextView(this).apply {
                text = "${sec}sn"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                minHeight = dp(44)
                minWidth = dp(56)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { if (idx < PAUSE_DELAY_OPTIONS.lastIndex) marginEnd = dp(8) }
                setOnClickListener {
                    if (OverlaySettingsStore.get(this@MainActivity).autoHideOnPause) {
                        OverlaySettingsStore.update(this@MainActivity) {
                            it.copy(pauseHideDelaySec = sec)
                        }
                    }
                }
            }
            delayChipViews[sec] = chip
            delayChipsRow.addView(chip)
        }
        behaviorCard.addView(delayChipsRow)

        behaviorCard.addView(dividerLine())

        val syncRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = matchWrap(topDp = 12, bottomDp = 12)
        }
        syncRow.addView(
            fieldLabel("Senkron Kayması").apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        val btnSyncMinus = stepperButton("−") { adjustSyncOffset(-SYNC_STEP_MS) }
        syncValueText = TextView(this).apply {
            text = "0.00sn"
            setTextColor(COLOR_GOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            minWidth = dp(68)
        }
        val btnSyncPlus = stepperButton("+") { adjustSyncOffset(SYNC_STEP_MS) }
        syncRow.addView(btnSyncMinus)
        syncRow.addView(syncValueText)
        syncRow.addView(btnSyncPlus)
        behaviorCard.addView(syncRow)

        behaviorCard.addView(dividerLine())

        ghostDefaultSwitch = createStyledSwitch { checked ->
            if (!isBindingConfig) {
                OverlaySettingsStore.update(this@MainActivity) {
                    it.copy(ghostTouchThroughByDefault = checked)
                }
            }
        }
        behaviorCard.addView(
            switchRow("Varsayılan Hayalet Mod (Dokunma Geçir)", ghostDefaultSwitch).apply {
                layoutParams = matchWrap(topDp = 2, bottomDp = 8)
            }
        )

        autoLockSwitch = createStyledSwitch { checked ->
            if (!isBindingConfig) {
                OverlaySettingsStore.update(this@MainActivity) {
                    it.copy(autoLockOnUndock = checked)
                }
            }
        }
        behaviorCard.addView(
            switchRow("Kenardan Çekince Otomatik Sabitle", autoLockSwitch).apply {
                layoutParams = matchWrap(topDp = 4, bottomDp = 10)
            }
        )

        btnBatteryOpt = TextView(this).apply {
            text = "Pil Kısıtlamasını Kaldır"
            setTextColor(COLOR_GOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            visibility = View.GONE
            minHeight = dp(44)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = roundedRect(COLOR_GOLD_DIM_BG, dp(12).toFloat(), COLOR_GOLD_STROKE, dp(1))
            layoutParams = matchWrap(topDp = 2, bottomDp = 8)
            setOnClickListener {
                openExternalIntent(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                    "Pil ayarları açılamadı"
                )
            }
        }
        behaviorCard.addView(btnBatteryOpt)

        val btnResetPos = TextView(this).apply {
            text = "Konumu Ortala"
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = roundedRect(COLOR_SURFACE_ALT, dp(12).toFloat(), COLOR_STROKE, dp(1))
            layoutParams = matchWrap(topDp = 4)
            setOnClickListener { resetOverlayPosition() }
        }
        behaviorCard.addView(btnResetPos)
        content.addView(behaviorCard)

        // Section 3: Çeviri & Önbellek
        content.addView(sectionTitle("Çeviri & Önbellek", topDp = 18))
        val translationCard = settingsCard()
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val initialApiKey = prefs.getString(KEY_GEMINI_API_KEY, "").orEmpty()

        translationStatusText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = roundedRect(COLOR_SURFACE_ALT, dp(12).toFloat(), COLOR_STROKE, dp(1))
            layoutParams = matchWrap(bottomDp = 14)
        }
        translationCard.addView(translationStatusText)

        translationCard.addView(fieldLabel("Gemini API Anahtarı (İsteğe Bağlı · Daha doğal AI çeviri)"))

        val keyBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedRect(COLOR_SURFACE_ALT, dp(12).toFloat(), COLOR_STROKE, dp(1))
            setPadding(dp(12), dp(2), dp(4), dp(2))
            layoutParams = matchWrap(topDp = 8)
        }

        apiKeyInput = EditText(this).apply {
            hint = "AIza..."
            setHintTextColor(COLOR_TEXT_MUTED)
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = null
            minHeight = dp(44)
            maxLines = 1
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(initialApiKey)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    val value = s?.toString().orEmpty()
                    persistApiKey(value)
                    updateTranslationStatus(value)
                }
            })
        }
        updateTranslationStatus(initialApiKey)

        apiEyeButton = ImageButton(this).apply {
            contentDescription = "Anahtarı göster"
            setImageDrawable(createEyeDrawable(visible = false, color = COLOR_TEXT_SECONDARY))
            background = null
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(11), dp(11), dp(11), dp(11))
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setOnClickListener { toggleApiKeyVisibility() }
        }

        keyBox.addView(apiKeyInput)
        keyBox.addView(apiEyeButton)
        translationCard.addView(keyBox)

        val apiLink = TextView(this).apply {
            text = "Ücretsiz API anahtarı al →"
            setTextColor(COLOR_GOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(44)
            setPadding(dp(2), dp(8), dp(2), dp(8))
            setOnClickListener {
                openExternalIntent(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")),
                    "Tarayıcı açılamadı"
                )
            }
        }
        translationCard.addView(apiLink)

        btnClearCache = TextView(this).apply {
            text = "Önbelleği Temizle (0 şarkı)"
            setTextColor(COLOR_TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = roundedRect(COLOR_SURFACE_ALT, dp(12).toFloat(), COLOR_STROKE, dp(1))
            layoutParams = matchWrap(topDp = 4)
            setOnClickListener {
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        LyricsRepository(this@MainActivity).clearCache()
                    }
                    Toast.makeText(this@MainActivity, "Önbellek temizlendi", Toast.LENGTH_SHORT).show()
                    refreshCacheCount()
                }
            }
        }
        translationCard.addView(btnClearCache)
        content.addView(translationCard)

        // Section 4: Güncelleme
        content.addView(sectionTitle("Güncelleme", topDp = 18))
        val updateCard = settingsCard()

        val versionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val currentVersionText = TextView(this).apply {
            text = "Sürüm v${BuildConfig.VERSION_NAME}"
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }

        btnCheckUpdate = TextView(this).apply {
            text = "Güncelleme Kontrol Et"
            setTextColor(COLOR_ON_GOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dp(44)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            background = roundedRect(COLOR_GOLD, dp(14).toFloat())
            setOnClickListener { checkForUpdate(silent = false) }
        }

        versionRow.addView(currentVersionText)
        versionRow.addView(btnCheckUpdate)
        updateCard.addView(versionRow)

        settingsUpdateStatus = TextView(this).apply {
            text = "Son sürüm kontrol edilmedi"
            setTextColor(COLOR_TEXT_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = matchWrap(topDp = 10)
        }
        updateCard.addView(settingsUpdateStatus)

        btnSettingsInstall = TextView(this).apply {
            text = "Şimdi Güncelle"
            setTextColor(COLOR_ON_GOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            visibility = View.GONE
            minHeight = dp(44)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = roundedRect(COLOR_GOLD, dp(12).toFloat())
            layoutParams = matchWrap(topDp = 10)
            setOnClickListener {
                availableUpdate?.let { triggerUpdateInstall(it) }
            }
        }
        updateCard.addView(btnSettingsInstall)
        content.addView(updateCard)

        scroll.addView(content)
        return scroll
    }

    private fun showSettingsScreen() {
        isSettingsOpen = true
        settingsBackCallback.isEnabled = true
        homeScreen.visibility = View.GONE
        settingsScreen.visibility = View.VISIBLE
        settingsScreen.scrollTo(0, 0)
        refreshCacheCount()
        updateTranslationStatus(apiKeyInput.text?.toString().orEmpty())
    }

    private fun showHomeScreen() {
        isSettingsOpen = false
        settingsBackCallback.isEnabled = false
        settingsScreen.visibility = View.GONE
        homeScreen.visibility = View.VISIBLE
        updatePermissionsCard()
        updateHomeControls()
    }

    private fun bindConfig(config: OverlayConfig) {
        isBindingConfig = true
        try {
            if (homeOriginalSwitch.isChecked != config.showOriginalLyrics) {
                homeOriginalSwitch.isChecked = config.showOriginalLyrics
            }
            if (homeTranslatedSwitch.isChecked != config.showTranslatedLyrics) {
                homeTranslatedSwitch.isChecked = config.showTranslatedLyrics
            }
            if (settingsOriginalSwitch.isChecked != config.showOriginalLyrics) {
                settingsOriginalSwitch.isChecked = config.showOriginalLyrics
            }
            if (settingsTranslatedSwitch.isChecked != config.showTranslatedLyrics) {
                settingsTranslatedSwitch.isChecked = config.showTranslatedLyrics
            }

            val activeHex = config.translationColorHex.uppercase(Locale.US)
            swatchViews.forEach { (hex, container) ->
                val selected = hex.uppercase(Locale.US) == activeHex
                container.background = if (selected) {
                    circleDrawable(Color.TRANSPARENT, Color.WHITE, dp(2))
                } else {
                    null
                }
            }

            val opacityPercent = (config.textOpacity * 100f).roundToInt().coerceIn(50, 100)
            val targetProgress = opacityPercent - 50
            if (opacitySeekBar.progress != targetProgress) {
                opacitySeekBar.progress = targetProgress
            }
            opacityValueText.text = "%$opacityPercent"

            haloButtons.forEach { (strength, btn) ->
                styleSegmentButton(btn, strength == config.haloStrength)
            }

            val previewState = LyricSyncEngine.computeDisplayState(
                line = LyricLine(0L, PREVIEW_EN, PREVIEW_TR),
                showOriginal = config.showOriginalLyrics,
                showTranslation = config.showTranslatedLyrics
            )
            previewOriginalView.visibility = if (previewState.showOriginal) View.VISIBLE else View.GONE
            previewOriginalView.text = previewState.originalText
            previewOriginalView.alpha = config.textOpacity
            previewOriginalView.applyHaloStrength(config.haloStrength)

            previewTurkishView.visibility = if (previewState.showTurkish) View.VISIBLE else View.GONE
            previewTurkishView.text = previewState.turkishText
            previewTurkishView.setTextColor(parseColorSafe(activeHex, "#FFE082"))
            previewTurkishView.alpha = config.textOpacity
            previewTurkishView.applyHaloStrength(config.haloStrength)

            if (config.showNextLinePreview) {
                previewNextLineView.text = if (!config.showOriginalLyrics && config.showTranslatedLyrics) {
                    PREVIEW_NEXT_TR
                } else {
                    PREVIEW_NEXT_EN
                }
                previewNextLineView.alpha = config.textOpacity * 0.45f
                previewNextLineView.applyHaloStrength(config.haloStrength)
                previewNextLineView.visibility = View.VISIBLE
            } else {
                previewNextLineView.visibility = View.GONE
            }

            nextLineSwitch.isChecked = config.showNextLinePreview
            autoStartSwitch.isChecked = config.autoStartOnYouTubeMusic
            onlyYtmSwitch.isChecked = config.onlyYouTubeMusic
            ghostDefaultSwitch.isChecked = config.ghostTouchThroughByDefault

            autoHideSwitch.isChecked = config.autoHideOnPause
            delayChipsRow.alpha = if (config.autoHideOnPause) 1f else 0.4f
            delayChipViews.forEach { (sec, chip) ->
                val selected = sec == config.pauseHideDelaySec
                chip.setTextColor(if (selected) COLOR_ON_GOLD else COLOR_TEXT_SECONDARY)
                chip.background = if (selected) {
                    roundedRect(COLOR_GOLD, dp(12).toFloat())
                } else {
                    roundedRect(COLOR_SURFACE_ALT, dp(12).toFloat(), COLOR_STROKE, dp(1))
                }
            }

            syncValueText.text = formatSyncOffset(config.syncOffsetMs)
            autoLockSwitch.isChecked = config.autoLockOnUndock
            updateHomeControls()
        } finally {
            isBindingConfig = false
        }
    }

    private fun adjustSyncOffset(deltaMs: Long) {
        OverlaySettingsStore.update(this) { cfg ->
            val next = (cfg.syncOffsetMs + deltaMs).coerceIn(SYNC_MIN_MS, SYNC_MAX_MS)
            cfg.copy(syncOffsetMs = next)
        }
    }

    private fun resetOverlayPosition() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove(KEY_OVERLAY_X).remove(KEY_OVERLAY_Y).apply()
        if (MusicPlaybackBus.isServiceRunning.value) {
            sendServiceAction(FloatingLyricsService.ACTION_RESET_POSITION)
        }
        Toast.makeText(this, "Konum ortalandı", Toast.LENGTH_SHORT).show()
    }

    private fun toggleApiKeyVisibility() {
        val selection = apiKeyInput.selectionEnd.coerceAtLeast(0)
        isApiKeyVisible = !isApiKeyVisible
        apiKeyInput.inputType = if (isApiKeyVisible) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        } else {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        apiKeyInput.setSelection(selection.coerceAtMost(apiKeyInput.text?.length ?: 0))
        apiEyeButton.setImageDrawable(createEyeDrawable(isApiKeyVisible, COLOR_TEXT_SECONDARY))
    }

    private fun onPrimaryActionClick() {
        if (MusicPlaybackBus.isServiceRunning.value) {
            val action = when {
                MusicPlaybackBus.isOverlayDocked.value -> FloatingLyricsService.ACTION_UNDOCK
                MusicPlaybackBus.isOverlayLocked.value -> FloatingLyricsService.ACTION_UNLOCK
                else -> FloatingLyricsService.ACTION_LOCK
            }
            sendServiceAction(action)
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Önce Üstte Gösterme iznini ver", Toast.LENGTH_SHORT).show()
            updatePermissionsCard()
            return
        }
        if (!isNotificationListenerEnabled()) {
            Toast.makeText(this, "Önce Şarkı Algılama iznini ver", Toast.LENGTH_SHORT).show()
            updatePermissionsCard()
            return
        }

        persistApiKey(apiKeyInput.text?.toString().orEmpty())
        MusicPlaybackBus.clearUserDismissed()

        try {
            ContextCompat.startForegroundService(
                this,
                Intent(this, FloatingLyricsService::class.java)
            )
            moveTaskToBack(true)
        } catch (e: Exception) {
            Log.w(TAG, "Failed starting FloatingLyricsService", e)
            Toast.makeText(this, "Servis başlatılamadı", Toast.LENGTH_SHORT).show()
        }
    }

    private fun sendServiceAction(action: String) {
        try {
            startService(
                Intent(this, FloatingLyricsService::class.java).apply {
                    this.action = action
                }
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed sending service action: $action", e)
            Toast.makeText(this, "Komut gönderilemedi", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateHomeControls() {
        val running = MusicPlaybackBus.isServiceRunning.value
        val locked = MusicPlaybackBus.isOverlayLocked.value
        val docked = MusicPlaybackBus.isOverlayDocked.value
        val config = OverlaySettingsStore.get(this)
        val permsReady = Settings.canDrawOverlays(this) && isNotificationListenerEnabled()

        val (dotColor, label, primaryText) = when {
            !running && permsReady && config.autoStartOnYouTubeMusic ->
                Triple(COLOR_GREEN, "Otomatik Hazır", "Önizleme & Yerleştir")
            !running -> Triple(COLOR_TEXT_MUTED, "Hazır", "Altyazıyı Başlat")
            docked -> Triple(COLOR_GOLD, "Kenarda Gizli", "Ortaya Çek")
            locked -> Triple(COLOR_GREEN, "Aktif · Sabit", "Düzenle")
            else -> Triple(COLOR_AMBER, "Aktif · Açık", "Sabitle")
        }

        val modeLabel = when {
            config.showOriginalLyrics && config.showTranslatedLyrics -> "Çift altyazı"
            config.showOriginalLyrics -> "Sadece orijinal"
            else -> "Sadece Türkçe"
        }
        val subtitleTail = when {
            running && docked -> "Kenarda gizli · Dokunarak aç"
            running && locked -> "Dokunmalar arkaya geçiyor"
            running -> "Taşı veya sabitle"
            permsReady && config.autoStartOnYouTubeMusic -> "YouTube Music çalınca otomatik açılır"
            !permsReady -> "Başlamak için izinleri ver"
            else -> "Manuel başlatmaya hazır"
        }

        statusDot.background = circleDrawable(dotColor)
        statusText.text = label
        statusSubtitle.text = "$modeLabel · $subtitleTail"
        statusSubtitle.visibility = View.VISIBLE
        btnPrimary.text = primaryText
        btnStop.visibility = if (running) View.VISIBLE else View.GONE
        runningTip.visibility = if (running) View.VISIBLE else View.INVISIBLE
        updateBatteryOptButton()
    }

    private fun updateBatteryOptButton() {
        val pm = getSystemService(PowerManager::class.java)
        val ignoring = pm?.isIgnoringBatteryOptimizations(packageName) ?: true
        btnBatteryOpt.visibility = if (ignoring) View.GONE else View.VISIBLE
    }

    private fun updatePermissionsCard() {
        permissionsRowsContainer.removeAllViews()
        val missing = mutableListOf<Pair<String, () -> Unit>>()

        if (!Settings.canDrawOverlays(this)) {
            missing.add("Üstte Gösterme" to {
                openExternalIntent(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    ),
                    "İzin ekranı açılamadı"
                )
            })
        }

        if (!isNotificationListenerEnabled()) {
            missing.add("Şarkı Algılama" to {
                openExternalIntent(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                    "Bildirim erişimi ekranı açılamadı"
                )
            })
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasPostNotificationPermission()) {
            missing.add("Bildirim İzni" to {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            })
        }

        if (missing.isEmpty()) {
            permissionsCard.visibility = View.GONE
            return
        }

        permissionsCard.visibility = View.VISIBLE
        missing.forEachIndexed { idx, (label, onGrant) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setPadding(dp(12), dp(11), dp(12), dp(11))
                background = roundedRect(COLOR_SURFACE_ALT, dp(12).toFloat())
                layoutParams = matchWrap(topDp = if (idx == 0) 2 else 8)
                setOnClickListener { onGrant() }
            }

            val rowLabel = TextView(this).apply {
                text = label
                setTextColor(COLOR_TEXT_PRIMARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val rowAction = TextView(this).apply {
                text = "İzin Ver →"
                setTextColor(COLOR_GOLD)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            }

            row.addView(rowLabel)
            row.addView(rowAction)
            permissionsRowsContainer.addView(row)
        }
    }

    private fun checkForUpdate(silent: Boolean) {
        if (isDownloadingUpdate) return
        lastUpdateCheckElapsedMs = SystemClock.elapsedRealtime()
        updateCheckJob?.cancel()
        if (!silent) {
            settingsUpdateStatus.text = "Kontrol ediliyor…"
            settingsUpdateStatus.setTextColor(COLOR_TEXT_SECONDARY)
            btnCheckUpdate.isEnabled = false
            btnCheckUpdate.alpha = 0.6f
        }

        updateCheckJob = lifecycleScope.launch {
            try {
                val info = AppUpdater.checkForUpdate(BuildConfig.VERSION_NAME)
                availableUpdate = info
                if (info != null) {
                    showUpdateBanner(info)
                    settingsUpdateStatus.text = "Yeni sürüm hazır: v${info.versionName}"
                    settingsUpdateStatus.setTextColor(COLOR_GOLD)
                    btnSettingsInstall.visibility = View.VISIBLE
                    btnSettingsInstall.text = "Güncelle (v${info.versionName})"
                } else {
                    updateBannerCard.visibility = View.GONE
                    btnSettingsInstall.visibility = View.GONE
                    if (!silent) {
                        settingsUpdateStatus.text = "Uygulama güncel"
                        settingsUpdateStatus.setTextColor(COLOR_GREEN)
                    } else {
                        settingsUpdateStatus.text = "Uygulama güncel"
                        settingsUpdateStatus.setTextColor(COLOR_TEXT_MUTED)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update check coroutine error", e)
                if (!silent) {
                    settingsUpdateStatus.text = "Güncelleme kontrol edilemedi"
                    settingsUpdateStatus.setTextColor(COLOR_DANGER)
                }
            } finally {
                btnCheckUpdate.isEnabled = true
                btnCheckUpdate.alpha = 1f
            }
        }
    }

    private fun showUpdateBanner(info: UpdateInfo) {
        updateBannerCard.visibility = View.VISIBLE
        updateBannerTitle.text = "Yeni sürüm hazır · v${info.versionName}"
        val sizePart = formatSizeMb(info.sizeBytes)
        val firstNote = info.releaseNotes.lineSequence()
            .map { it.trim().trimStart('#', '-', '*', ' ') }
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
        updateBannerSubtitle.text = when {
            sizePart.isNotEmpty() && firstNote.isNotEmpty() -> "$sizePart · $firstNote"
            sizePart.isNotEmpty() -> "$sizePart · Tek dokunuşla kur"
            firstNote.isNotEmpty() -> firstNote
            else -> "Tek dokunuşla indir ve kur"
        }
        updateBannerSubtitle.visibility = View.VISIBLE
        updateProgressBar.visibility = View.GONE
        btnBannerUpdate.text = "Güncelle"
        btnBannerUpdate.isEnabled = true
        btnBannerUpdate.alpha = 1f
    }

    private fun triggerUpdateInstall(info: UpdateInfo) {
        if (isDownloadingUpdate) return
        if (!canInstallPackages()) {
            pendingInstallUpdate = info
            Toast.makeText(this, "Uygulama yükleme iznini aç", Toast.LENGTH_LONG).show()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                openExternalIntent(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:$packageName")
                    ),
                    "İzin ekranı açılamadı"
                )
            }
            return
        }
        startApkDownloadAndInstall(info)
    }

    private fun startApkDownloadAndInstall(info: UpdateInfo) {
        if (isDownloadingUpdate) return
        isDownloadingUpdate = true
        updateBannerCard.visibility = View.VISIBLE
        updateProgressBar.visibility = View.VISIBLE
        updateProgressBar.progress = 0
        btnBannerUpdate.text = "%0"
        btnBannerUpdate.isEnabled = false
        btnBannerUpdate.alpha = 0.7f
        btnSettingsInstall.isEnabled = false
        btnSettingsInstall.alpha = 0.7f
        btnSettingsInstall.text = "İndiriliyor… %0"
        settingsUpdateStatus.text = "İndiriliyor… %0"
        settingsUpdateStatus.setTextColor(COLOR_GOLD)

        downloadJob?.cancel()
        downloadJob = lifecycleScope.launch {
            try {
                val apkFile = AppUpdater.downloadApk(this@MainActivity, info.downloadUrl) { pct ->
                    updateProgressBar.progress = pct
                    btnBannerUpdate.text = "%$pct"
                    btnSettingsInstall.text = "İndiriliyor… %$pct"
                    settingsUpdateStatus.text = "İndiriliyor… %$pct"
                }

                if (apkFile != null) {
                    settingsUpdateStatus.text = "Kurulum başlatılıyor…"
                    openExternalIntent(
                        AppUpdater.buildInstallIntent(this@MainActivity, apkFile),
                        "Kurulum ekranı açılamadı"
                    )
                } else {
                    settingsUpdateStatus.text = "İndirme başarısız"
                    settingsUpdateStatus.setTextColor(COLOR_DANGER)
                    Toast.makeText(this@MainActivity, "Güncelleme indirilemedi", Toast.LENGTH_SHORT).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update install flow failed", e)
                settingsUpdateStatus.text = "Güncelleme başarısız"
                settingsUpdateStatus.setTextColor(COLOR_DANGER)
                Toast.makeText(this@MainActivity, "Güncelleme başarısız", Toast.LENGTH_SHORT).show()
            } finally {
                isDownloadingUpdate = false
                updateProgressBar.visibility = View.GONE
                btnBannerUpdate.text = "Güncelle"
                btnBannerUpdate.isEnabled = true
                btnBannerUpdate.alpha = 1f
                btnSettingsInstall.isEnabled = true
                btnSettingsInstall.alpha = 1f
                btnSettingsInstall.text = availableUpdate?.let { "Güncelle (v${it.versionName})" }
                    ?: "Şimdi Güncelle"
            }
        }
    }

    private fun refreshCacheCount() {
        lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) {
                LyricsRepository(this@MainActivity).getCachedTrackCount()
            }
            btnClearCache.text = "Önbelleği Temizle ($count şarkı)"
        }
    }

    private fun persistApiKey(raw: String) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GEMINI_API_KEY, raw.trim())
            .apply()
    }

    private fun updateTranslationStatus(rawKey: String) {
        if (!::translationStatusText.isInitialized) return
        val hasKey = rawKey.trim().isNotEmpty()
        translationStatusText.text = if (hasKey) {
            "● Gemini AI çeviri aktif (hata durumunda otomatik yedek)"
        } else {
            "● Otomatik Türkçe çeviri aktif (API anahtarı gerekmez)"
        }
        translationStatusText.setTextColor(if (hasKey) COLOR_GOLD else COLOR_GREEN)
    }

    private fun parseColorSafe(hex: String, fallbackHex: String): Int {
        return try {
            Color.parseColor(hex)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Invalid color hex: $hex", e)
            Color.parseColor(fallbackHex)
        }
    }

    private fun canInstallPackages(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    private fun isNotificationListenerEnabled(): Boolean {
        val cn = ComponentName(this, MusicNotificationListener::class.java)
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?: return false
        return flat.contains(cn.flattenToString())
    }

    private fun hasPostNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun openExternalIntent(intent: Intent, fallbackMessage: String) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Failed opening external intent: ${intent.action}", e)
            Toast.makeText(this, fallbackMessage, Toast.LENGTH_SHORT).show()
        }
    }

    private fun formatSyncOffset(ms: Long): String = when {
        ms == 0L -> "0.00sn"
        ms > 0L -> String.format(Locale.US, "+%.2fsn", ms / 1000.0)
        else -> String.format(Locale.US, "−%.2fsn", -ms / 1000.0)
    }

    private fun formatSizeMb(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f MB", mb)
    }

    // --- UI helper builders ---

    private fun sectionTitle(text: String, topDp: Int = 14): TextView = TextView(this).apply {
        this.text = text.uppercase(Locale("tr", "TR"))
        setTextColor(COLOR_TEXT_MUTED)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        letterSpacing = 0.08f
        setPadding(dp(4), 0, 0, dp(8))
        layoutParams = matchWrap(topDp = topDp)
    }

    private fun settingsCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(16))
        background = roundedRect(COLOR_CARD, dp(18).toFloat(), COLOR_STROKE, dp(1))
        layoutParams = matchWrap()
    }

    private fun fieldLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(COLOR_TEXT_PRIMARY)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun segmentedContainer(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(4), dp(4), dp(4), dp(4))
        background = roundedRect(COLOR_SURFACE_ALT, dp(14).toFloat())
    }

    private fun segmentButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        minHeight = dp(44)
        setPadding(dp(6), dp(9), dp(6), dp(9))
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        setOnClickListener { onClick() }
    }

    private fun styleSegmentButton(btn: TextView, selected: Boolean) {
        if (selected) {
            btn.setTextColor(COLOR_ON_GOLD)
            btn.background = roundedRect(COLOR_GOLD, dp(10).toFloat())
        } else {
            btn.setTextColor(COLOR_TEXT_SECONDARY)
            btn.background = null
        }
    }

    private fun createStyledSwitch(onChanged: (Boolean) -> Unit): SwitchMaterial =
        SwitchMaterial(this).apply {
            val states = arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf()
            )
            thumbTintList = ColorStateList(states, intArrayOf(COLOR_GOLD, Color.parseColor("#B0B0C0")))
            trackTintList = ColorStateList(
                states,
                intArrayOf(Color.parseColor("#66FFE082"), Color.parseColor("#38FFFFFF"))
            )
            setOnCheckedChangeListener { _, checked -> onChanged(checked) }
        }

    private fun switchRow(label: String, toggle: SwitchMaterial): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(0, dp(4), 0, dp(4))
            addView(
                fieldLabel(label).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(10)
                    }
                }
            )
            addView(toggle)
        }

    private fun stepperButton(symbol: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = symbol
        setTextColor(COLOR_TEXT_PRIMARY)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        gravity = Gravity.CENTER
        background = circleDrawable(COLOR_SURFACE_ALT, COLOR_STROKE, dp(1))
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        setOnClickListener { onClick() }
    }

    private fun dividerLine(): View = View(this).apply {
        setBackgroundColor(COLOR_STROKE)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1)
        )
    }

    private fun roundedRect(
        fillColor: Int,
        radiusPx: Float,
        strokeColor: Int = Color.TRANSPARENT,
        strokeWidthPx: Int = 0
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        setColor(fillColor)
        if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
    }

    private fun circleDrawable(
        fillColor: Int,
        strokeColor: Int = Color.TRANSPARENT,
        strokeWidthPx: Int = 0
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fillColor)
        if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
    }

    private fun matchWrap(topDp: Int = 0, bottomDp: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(topDp)
            bottomMargin = dp(bottomDp)
        }

    private fun dp(value: Int): Int = (value * density).roundToInt()

    // --- Crisp Canvas-drawn icons (zero font-glyph dependency) ---

    private fun createGearDrawable(color: Int): Drawable = object : Drawable() {
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            val r = minOf(b.width(), b.height()) * 0.42f
            strokePaint.strokeWidth = r * 0.22f

            // Inner hole
            canvas.drawCircle(cx, cy, r * 0.36f, strokePaint)
            // Outer ring
            canvas.drawCircle(cx, cy, r * 0.72f, strokePaint)
            // 8 teeth
            for (i in 0 until 8) {
                val angle = Math.toRadians(i * 45.0)
                val sx = cx + cos(angle).toFloat() * (r * 0.74f)
                val sy = cy + sin(angle).toFloat() * (r * 0.74f)
                val ex = cx + cos(angle).toFloat() * r
                val ey = cy + sin(angle).toFloat() * r
                canvas.drawLine(sx, sy, ex, ey, strokePaint)
            }
        }

        override fun setAlpha(alpha: Int) {
            strokePaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            strokePaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private fun createBackArrowDrawable(color: Int): Drawable = object : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            val l = bounds.left.toFloat()
            val t = bounds.top.toFloat()
            paint.strokeWidth = minOf(w, h) * 0.09f

            val path = Path().apply {
                moveTo(l + w * 0.64f, t + h * 0.24f)
                lineTo(l + w * 0.32f, t + h * 0.50f)
                lineTo(l + w * 0.64f, t + h * 0.76f)
            }
            canvas.drawPath(path, paint)
            canvas.drawLine(l + w * 0.34f, t + h * 0.50f, l + w * 0.78f, t + h * 0.50f, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private fun createEyeDrawable(visible: Boolean, color: Int): Drawable = object : Drawable() {
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            val l = bounds.left.toFloat()
            val t = bounds.top.toFloat()
            val cx = l + w * 0.5f
            val cy = t + h * 0.5f
            strokePaint.strokeWidth = minOf(w, h) * 0.085f

            val eyePath = Path().apply {
                moveTo(l + w * 0.12f, cy)
                quadTo(cx, t + h * 0.16f, l + w * 0.88f, cy)
                quadTo(cx, t + h * 0.84f, l + w * 0.12f, cy)
                close()
            }
            canvas.drawPath(eyePath, strokePaint)
            canvas.drawCircle(cx, cy, minOf(w, h) * 0.13f, fillPaint)

            if (!visible) {
                canvas.drawLine(
                    l + w * 0.22f,
                    t + h * 0.80f,
                    l + w * 0.78f,
                    t + h * 0.20f,
                    strokePaint
                )
            }
        }

        override fun setAlpha(alpha: Int) {
            strokePaint.alpha = alpha
            fillPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            strokePaint.colorFilter = colorFilter
            fillPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
