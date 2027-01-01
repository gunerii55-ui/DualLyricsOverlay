package com.duallyrics.overlay

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var apiKeyInput: EditText
    private lateinit var btnOverlayPerm: Button
    private lateinit var btnNotifListenerPerm: Button
    private lateinit var btnPostNotifPerm: Button
    private lateinit var btnPrimary: Button
    private lateinit var btnStop: Button
    private lateinit var btnClearCache: Button

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        updateUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val density = resources.displayMetrics.density
        val pad = (24 * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#121218"))
            setPadding(pad, (48 * density).toInt(), pad, pad)
        }

        val title = TextView(this).apply {
            text = "DualLyrics"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

        val subtitle = TextView(this).apply {
            text = "YouTube Music şeffaf çift altyazı"
            setTextColor(Color.parseColor("#B0B0C0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, (4 * density).toInt(), 0, (28 * density).toInt())
        }

        apiKeyInput = EditText(this).apply {
            hint = "Gemini API Anahtarı"
            setHintTextColor(Color.parseColor("#78788A"))
            setTextColor(Color.WHITE)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString(KEY_GEMINI_API_KEY, ""))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    prefs.edit().putString(KEY_GEMINI_API_KEY, s?.toString()?.trim().orEmpty()).apply()
                }
            })
        }

        val apiLink = TextView(this).apply {
            text = "Ücretsiz API anahtarı al →"
            setTextColor(Color.parseColor("#FFE082"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, (6 * density).toInt(), 0, (24 * density).toInt())
            setOnClickListener {
                startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))
                )
            }
        }

        btnOverlayPerm = Button(this).apply {
            isAllCaps = false
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                } else {
                    Toast.makeText(this@MainActivity, "İzin zaten açık", Toast.LENGTH_SHORT).show()
                }
            }
        }

        btnNotifListenerPerm = Button(this).apply {
            isAllCaps = false
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }

        btnPostNotifPerm = Button(this).apply {
            isAllCaps = false
            visibility = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                View.VISIBLE
            } else {
                View.GONE
            }
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    if (!hasPostNotificationPermission()) {
                        notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        Toast.makeText(this@MainActivity, "Bildirim izni açık", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (20 * density).toInt()
            )
        }

        btnPrimary = Button(this).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setBackgroundColor(Color.parseColor("#FFE082"))
            setTextColor(Color.parseColor("#121218"))
            setOnClickListener { onPrimaryActionClick() }
        }

        btnStop = Button(this).apply {
            isAllCaps = false
            text = "Durdur"
            visibility = View.GONE
            setOnClickListener {
                startService(
                    Intent(this@MainActivity, FloatingLyricsService::class.java).apply {
                        action = FloatingLyricsService.ACTION_STOP
                    }
                )
            }
        }

        btnClearCache = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            isAllCaps = false
            setTextColor(Color.parseColor("#8A8AA0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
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

        fun topMargin(view: View, dp: Int) {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = (dp * density).toInt()
            view.layoutParams = lp
        }

        topMargin(btnOverlayPerm, 6)
        topMargin(btnNotifListenerPerm, 8)
        topMargin(btnPostNotifPerm, 8)
        topMargin(btnPrimary, 8)
        topMargin(btnStop, 8)
        topMargin(btnClearCache, 18)

        root.addView(title)
        root.addView(subtitle)
        root.addView(apiKeyInput)
        root.addView(apiLink)
        root.addView(btnOverlayPerm)
        root.addView(btnNotifListenerPerm)
        root.addView(btnPostNotifPerm)
        root.addView(spacer)
        root.addView(btnPrimary)
        root.addView(btnStop)
        root.addView(btnClearCache)

        setContentView(root)

        lifecycleScope.launch {
            combine(
                MusicPlaybackBus.isServiceRunning,
                MusicPlaybackBus.isOverlayLocked
            ) { running, locked -> running to locked }.collect {
                updateUi()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateUi()
        refreshCacheCount()
    }

    override fun onPause() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_GEMINI_API_KEY, apiKeyInput.text.toString().trim()).apply()
        super.onPause()
    }

    private fun onPrimaryActionClick() {
        if (MusicPlaybackBus.isServiceRunning.value) {
            val intent = Intent(this, FloatingLyricsService::class.java).apply {
                action = FloatingLyricsService.ACTION_TOGGLE_LOCK
            }
            startService(intent)
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Önce Üstte Gösterme iznini ver", Toast.LENGTH_SHORT).show()
            return
        }
        if (!isNotificationListenerEnabled()) {
            Toast.makeText(this, "Önce Şarkı Algılama iznini ver", Toast.LENGTH_SHORT).show()
            return
        }

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_GEMINI_API_KEY, apiKeyInput.text.toString().trim()).apply()

        ContextCompat.startForegroundService(
            this,
            Intent(this, FloatingLyricsService::class.java)
        )
        moveTaskToBack(true)
    }

    private fun updateUi() {
        val overlayOk = Settings.canDrawOverlays(this)
        val listenerOk = isNotificationListenerEnabled()
        val notifOk = hasPostNotificationPermission()

        btnOverlayPerm.text = if (overlayOk) "✓ Üstte Gösterme İzni" else "1. Üstte Gösterme İzni"
        btnNotifListenerPerm.text = if (listenerOk) "✓ Şarkı Algılama İzni" else "2. Şarkı Algılama İzni"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            btnPostNotifPerm.text = if (notifOk) "✓ Bildirim İzni" else "3. Bildirim İzni"
        }

        val running = MusicPlaybackBus.isServiceRunning.value
        val locked = MusicPlaybackBus.isOverlayLocked.value

        if (running) {
            btnPrimary.text = if (locked) {
                "Kilidi Aç (Taşı / Boyutlandır)"
            } else {
                "Sabitle (Hayalet Mod)"
            }
            btnStop.visibility = View.VISIBLE
        } else {
            btnPrimary.text = "Şeffaf Altyazıyı Başlat"
            btnStop.visibility = View.GONE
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
}
