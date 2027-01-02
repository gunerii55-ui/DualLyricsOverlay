package com.duallyrics.overlay

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DisplayMode { AUTO, DUAL_ONLY, TURKISH_ONLY }
enum class HaloStrength { LIGHT, BALANCED, STRONG }

data class OverlayConfig(
    val translationColorHex: String = "#FFE082",
    val textOpacity: Float = 1.0f,
    val haloStrength: HaloStrength = HaloStrength.BALANCED,
    val displayMode: DisplayMode = DisplayMode.AUTO,
    val autoHideOnPause: Boolean = true,
    val pauseHideDelaySec: Int = 1,
    val syncOffsetMs: Long = 0L,
    val autoLockOnUndock: Boolean = false,
    val autoStartOnYouTubeMusic: Boolean = true,
    val onlyYouTubeMusic: Boolean = true,
    val ghostTouchThroughByDefault: Boolean = false,
    val showNextLinePreview: Boolean = false
)

object OverlaySettingsStore {
    private const val KEY_CONFIG_SCHEMA_VERSION = "cfg_schema_ver"
    private const val CURRENT_SCHEMA_VERSION = 2

    private const val KEY_TRANSLATION_COLOR = "cfg_translation_color_hex"
    private const val KEY_TEXT_OPACITY = "cfg_text_opacity"
    private const val KEY_HALO_STRENGTH = "cfg_halo_strength"
    private const val KEY_DISPLAY_MODE = "cfg_display_mode"
    private const val KEY_AUTO_HIDE_ON_PAUSE = "cfg_auto_hide_on_pause"
    private const val KEY_PAUSE_HIDE_DELAY_SEC = "cfg_pause_hide_delay_sec"
    private const val KEY_SYNC_OFFSET_MS = "cfg_sync_offset_ms"
    private const val KEY_AUTO_LOCK_ON_UNDOCK = "cfg_auto_lock_on_undock"
    private const val KEY_AUTO_START_YTM = "cfg_auto_start_ytm"
    private const val KEY_ONLY_YTM = "cfg_only_ytm"
    private const val KEY_GHOST_TOUCH_DEFAULT = "cfg_ghost_touch_default"
    private const val KEY_SHOW_NEXT_LINE = "cfg_show_next_line"

    private const val DEFAULT_COLOR_HEX = "#FFE082"
    private val hexColorRegex = Regex("^#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?$")

    private val lock = Any()
    @Volatile
    private var initialized = false

    private val _configFlow = MutableStateFlow(OverlayConfig())
    val configFlow: StateFlow<OverlayConfig> = _configFlow.asStateFlow()

    fun init(context: Context) {
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            migrateIfNeeded(prefs)
            _configFlow.value = readConfig(prefs)
            initialized = true
        }
    }

    fun get(context: Context): OverlayConfig {
        if (!initialized) {
            init(context)
        }
        return _configFlow.value
    }

    fun update(context: Context, transform: (OverlayConfig) -> OverlayConfig): OverlayConfig {
        synchronized(lock) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            migrateIfNeeded(prefs)
            val current = if (initialized) _configFlow.value else readConfig(prefs)
            val updated = sanitize(transform(current))
            writeConfig(prefs, updated)
            _configFlow.value = updated
            initialized = true
            return updated
        }
    }

    private fun migrateIfNeeded(prefs: SharedPreferences) {
        val version = prefs.getInt(KEY_CONFIG_SCHEMA_VERSION, 0)
        if (version >= CURRENT_SCHEMA_VERSION) return
        // One-time upgrade from v2.0/v2.1: switch pause behavior to auto-hide (1s) and enable YTM auto-start
        // while preserving appearance, sync offset, API key, position, and size.
        prefs.edit()
            .putBoolean(KEY_AUTO_HIDE_ON_PAUSE, true)
            .putInt(KEY_PAUSE_HIDE_DELAY_SEC, 1)
            .putBoolean(KEY_AUTO_START_YTM, true)
            .putBoolean(KEY_ONLY_YTM, true)
            .putBoolean(KEY_GHOST_TOUCH_DEFAULT, false)
            .putBoolean(KEY_SHOW_NEXT_LINE, false)
            .putInt(KEY_CONFIG_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION)
            .apply()
    }

    private fun readConfig(prefs: SharedPreferences): OverlayConfig {
        val rawColor = prefs.getString(KEY_TRANSLATION_COLOR, DEFAULT_COLOR_HEX) ?: DEFAULT_COLOR_HEX
        val rawOpacity = prefs.getFloat(KEY_TEXT_OPACITY, 1.0f)
        val rawHalo = prefs.getString(KEY_HALO_STRENGTH, HaloStrength.BALANCED.name)
        val rawMode = prefs.getString(KEY_DISPLAY_MODE, DisplayMode.AUTO.name)
        val autoHide = prefs.getBoolean(KEY_AUTO_HIDE_ON_PAUSE, true)
        val rawDelay = prefs.getInt(KEY_PAUSE_HIDE_DELAY_SEC, 1)
        val rawSyncOffset = prefs.getLong(KEY_SYNC_OFFSET_MS, 0L)
        val autoLockOnUndock = prefs.getBoolean(KEY_AUTO_LOCK_ON_UNDOCK, false)
        val autoStartYtm = prefs.getBoolean(KEY_AUTO_START_YTM, true)
        val onlyYtm = prefs.getBoolean(KEY_ONLY_YTM, true)
        val ghostDefault = prefs.getBoolean(KEY_GHOST_TOUCH_DEFAULT, false)
        val showNextLine = prefs.getBoolean(KEY_SHOW_NEXT_LINE, false)

        return sanitize(
            OverlayConfig(
                translationColorHex = rawColor,
                textOpacity = rawOpacity,
                haloStrength = parseEnum(rawHalo, HaloStrength.BALANCED),
                displayMode = parseEnum(rawMode, DisplayMode.AUTO),
                autoHideOnPause = autoHide,
                pauseHideDelaySec = rawDelay,
                syncOffsetMs = rawSyncOffset,
                autoLockOnUndock = autoLockOnUndock,
                autoStartOnYouTubeMusic = autoStartYtm,
                onlyYouTubeMusic = onlyYtm,
                ghostTouchThroughByDefault = ghostDefault,
                showNextLinePreview = showNextLine
            )
        )
    }

    private fun writeConfig(prefs: SharedPreferences, config: OverlayConfig) {
        prefs.edit()
            .putString(KEY_TRANSLATION_COLOR, config.translationColorHex)
            .putFloat(KEY_TEXT_OPACITY, config.textOpacity)
            .putString(KEY_HALO_STRENGTH, config.haloStrength.name)
            .putString(KEY_DISPLAY_MODE, config.displayMode.name)
            .putBoolean(KEY_AUTO_HIDE_ON_PAUSE, config.autoHideOnPause)
            .putInt(KEY_PAUSE_HIDE_DELAY_SEC, config.pauseHideDelaySec)
            .putLong(KEY_SYNC_OFFSET_MS, config.syncOffsetMs)
            .putBoolean(KEY_AUTO_LOCK_ON_UNDOCK, config.autoLockOnUndock)
            .putBoolean(KEY_AUTO_START_YTM, config.autoStartOnYouTubeMusic)
            .putBoolean(KEY_ONLY_YTM, config.onlyYouTubeMusic)
            .putBoolean(KEY_GHOST_TOUCH_DEFAULT, config.ghostTouchThroughByDefault)
            .putBoolean(KEY_SHOW_NEXT_LINE, config.showNextLinePreview)
            .putInt(KEY_CONFIG_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION)
            .apply()
    }

    private fun sanitize(config: OverlayConfig): OverlayConfig {
        val color = config.translationColorHex.trim().uppercase()
            .takeIf { hexColorRegex.matches(it) } ?: DEFAULT_COLOR_HEX
        val opacity = if (config.textOpacity.isFinite()) {
            config.textOpacity.coerceIn(0.5f, 1.0f)
        } else {
            1.0f
        }
        return config.copy(
            translationColorHex = color,
            textOpacity = opacity,
            pauseHideDelaySec = config.pauseHideDelaySec.coerceIn(1, 30),
            syncOffsetMs = config.syncOffsetMs.coerceIn(-2000L, 2000L)
        )
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
        return enumValues<T>().firstOrNull { it.name == raw } ?: fallback
    }
}
