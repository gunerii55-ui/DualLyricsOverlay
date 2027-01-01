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
    val autoHideOnPause: Boolean = false,
    val pauseHideDelaySec: Int = 4,
    val syncOffsetMs: Long = 0L,
    val autoLockOnUndock: Boolean = false
)

object OverlaySettingsStore {
    private const val KEY_TRANSLATION_COLOR = "cfg_translation_color_hex"
    private const val KEY_TEXT_OPACITY = "cfg_text_opacity"
    private const val KEY_HALO_STRENGTH = "cfg_halo_strength"
    private const val KEY_DISPLAY_MODE = "cfg_display_mode"
    private const val KEY_AUTO_HIDE_ON_PAUSE = "cfg_auto_hide_on_pause"
    private const val KEY_PAUSE_HIDE_DELAY_SEC = "cfg_pause_hide_delay_sec"
    private const val KEY_SYNC_OFFSET_MS = "cfg_sync_offset_ms"
    private const val KEY_AUTO_LOCK_ON_UNDOCK = "cfg_auto_lock_on_undock"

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
            val current = if (initialized) _configFlow.value else readConfig(prefs)
            val updated = sanitize(transform(current))
            writeConfig(prefs, updated)
            _configFlow.value = updated
            initialized = true
            return updated
        }
    }

    private fun readConfig(prefs: SharedPreferences): OverlayConfig {
        val rawColor = prefs.getString(KEY_TRANSLATION_COLOR, DEFAULT_COLOR_HEX) ?: DEFAULT_COLOR_HEX
        val rawOpacity = prefs.getFloat(KEY_TEXT_OPACITY, 1.0f)
        val rawHalo = prefs.getString(KEY_HALO_STRENGTH, HaloStrength.BALANCED.name)
        val rawMode = prefs.getString(KEY_DISPLAY_MODE, DisplayMode.AUTO.name)
        val autoHide = prefs.getBoolean(KEY_AUTO_HIDE_ON_PAUSE, false)
        val rawDelay = prefs.getInt(KEY_PAUSE_HIDE_DELAY_SEC, 4)
        val rawSyncOffset = prefs.getLong(KEY_SYNC_OFFSET_MS, 0L)
        val autoLockOnUndock = prefs.getBoolean(KEY_AUTO_LOCK_ON_UNDOCK, false)

        return sanitize(
            OverlayConfig(
                translationColorHex = rawColor,
                textOpacity = rawOpacity,
                haloStrength = parseEnum(rawHalo, HaloStrength.BALANCED),
                displayMode = parseEnum(rawMode, DisplayMode.AUTO),
                autoHideOnPause = autoHide,
                pauseHideDelaySec = rawDelay,
                syncOffsetMs = rawSyncOffset,
                autoLockOnUndock = autoLockOnUndock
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
