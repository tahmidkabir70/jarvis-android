
package com.jarvis.assistant

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class MainActivity : Activity() {

    private lateinit var root: LinearLayout
    private lateinit var hud: JarvisHudView
    private lateinit var setupPanel: LinearLayout
    private lateinit var keyInput: EditText

    private var receiverRegistered = false

    private val preferences by lazy {
        val masterKey = MasterKey.Builder(applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        EncryptedSharedPreferences.create(
            applicationContext,
            "jarvis_settings",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != VoiceService.ACTION_STATUS) return

            val state = intent.getStringExtra(
                VoiceService.EXTRA_STATE
            ) ?: return

            updateStatus(state)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        )

        createInterface()
    }

    override fun onStart() {
        super.onStart()

        if (!receiverRegistered) {
            val filter = IntentFilter(VoiceService.ACTION_STATUS)

            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(
                    statusReceiver,
                    filter,
                    RECEIVER_NOT_EXPORTED
                )
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(statusReceiver, filter)
            }

            receiverRegistered = true
        }

        checkSetupAndStart()
    }

    override fun onStop() {
        if (receiverRegistered) {
            unregisterReceiver(statusReceiver)
            receiverRegistered = false
        }
        super.onStop()
    }

    private fun createInterface() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
            setBackgroundColor(Color.BLACK)
        }

        hud = JarvisHudView(this)

        root.addView(
            hud,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        setupPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(24, 18, 24, 24)
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }

        val setupTitle = TextView(this).apply {
            text = "J.A.R.V.I.S. CONFIGURATION"
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(255, 190, 70))
            setPadding(0, 0, 0, 14)
        }
        setupPanel.addView(setupTitle)

        keyInput = EditText(this).apply {
            hint = "Enter your JARVIS API key"
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }

        setupPanel.addView(
            keyInput,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val saveButton = Button(this).apply {
            text = "SAVE API KEY"
            setOnClickListener { saveApiKey() }
        }

        setupPanel.addView(
            saveButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        root.addView(
            setupPanel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        setContentView(root)
    }

    private fun checkSetupAndStart() {
        val savedKey = preferences.getString(
            "jarvis_api_key", ""
        ) ?: ""

        if (savedKey.isBlank()) {
            setupPanel.visibility = View.VISIBLE
            hud.setStatusLabel("API KEY REQUIRED")
            return
        }

        setupPanel.visibility = View.GONE

        if (hasMicrophonePermission()) {
            startJarvis()
        } else {
            requestMicrophonePermission()
        }
    }

    private fun saveApiKey() {
        val key = keyInput.text.toString().trim()

        if (key.isBlank()) {
            hud.setStatusLabel("API KEY REQUIRED")
            return
        }

        preferences.edit()
            .putString("jarvis_api_key", key)
            .apply()

        keyInput.text.clear()
        setupPanel.visibility = View.GONE

        hud.setStatusLabel("INITIALIZING")
        checkSetupAndStart()
    }

    private fun hasMicrophonePermission(): Boolean {
        return checkSelfPermission(
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestMicrophonePermission() {
        val permissions = mutableListOf(
            Manifest.permission.RECORD_AUDIO
        )

        if (Build.VERSION.SDK_INT >= 33) {
            permissions.add(
                Manifest.permission.POST_NOTIFICATIONS
            )
        }

        requestPermissions(
            permissions.toTypedArray(),
            100
        )
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        if (requestCode == 100) {
            if (hasMicrophonePermission()) {
                startJarvis()
            } else {
                hud.setStatusLabel("MICROPHONE PERMISSION REQUIRED")
            }
        }
    }

    private fun startJarvis() {
        if (!hasMicrophonePermission()) return

        val savedKey = preferences.getString(
            "jarvis_api_key", ""
        ) ?: ""

        if (savedKey.isBlank()) {
            setupPanel.visibility = View.VISIBLE
            return
        }

        val intent = Intent(
            this,
            VoiceService::class.java
        ).apply {
            action = VoiceService.ACTION_START
        }

        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }

            hud.setStatusLabel("INITIALIZING")
            hud.setHudState(HudState.THINKING)

        } catch (_: Exception) {
            hud.setStatusLabel("UNABLE TO START")
        }
    }

    private fun updateStatus(state: String) {
        runOnUiThread {
            val hudState = when (state) {
                "LISTENING" -> HudState.LISTENING
                "THINKING" -> HudState.THINKING
                "SPEAKING" -> HudState.SPEAKING
                else -> HudState.STANDBY
            }

            val label = when (state) {
                "LISTENING" -> "STANDBY"
                "THINKING" -> "PROCESSING"
                "SPEAKING" -> "SPEAKING"
                "DOWNLOADING_MODEL" -> "LOADING VOICE SYSTEM"
                "MODEL_ERROR" -> "VOICE MODEL ERROR"
                "MIC_ERROR" -> "MICROPHONE ERROR"
                "TTS_ERROR" -> "SPEECH ENGINE ERROR"
                "LISTENING_ERROR" -> "VOICE RECOGNITION ERROR"
                "AI_ERROR" -> "AI SERVICE ERROR"
                else -> state.replace("_", " ")
            }

            hud.setHudState(hudState)
            hud.setStatusLabel(label)
        }
    }
}
