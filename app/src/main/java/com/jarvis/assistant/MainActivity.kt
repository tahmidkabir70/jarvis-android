package com.jarvis.assistant

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Color
import android.text.InputType
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class MainActivity : Activity() {

    private lateinit var root: LinearLayout
    private lateinit var hud: JarvisHudView
    private lateinit var statusText: TextView

    private lateinit var setupPanel: LinearLayout
    private lateinit var keyInput: EditText
    private lateinit var saveButton: Button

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

        override fun onReceive(
            context: Context?,
            intent: Intent?
        ) {

            if (intent?.action != VoiceService.ACTION_STATUS) {
                return
            }

            val state = intent.getStringExtra(
                VoiceService.EXTRA_STATE
            ) ?: return

            updateStatus(state)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.rgb(5, 10, 18)
        window.navigationBarColor = Color.rgb(5, 10, 18)

        createInterface()
    }

    override fun onStart() {
        super.onStart()

        if (!receiverRegistered) {

            val filter = IntentFilter(
                VoiceService.ACTION_STATUS
            )

            if (Build.VERSION.SDK_INT >= 33) {

                registerReceiver(
                    statusReceiver,
                    filter,
                    RECEIVER_NOT_EXPORTED
                )

            } else {

                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(
                    statusReceiver,
                    filter
                )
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

            setPadding(
                24,
                24,
                24,
                24
            )

            setBackgroundColor(
                Color.rgb(5, 10, 18)
            )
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

        statusText = TextView(this).apply {

            text = "JARVIS INITIALIZING"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.CYAN)

            setPadding(
                10,
                20,
                10,
                20
            )
        }

        root.addView(
            statusText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        setupPanel = LinearLayout(this).apply {

            orientation = LinearLayout.VERTICAL

            setPadding(
                16,
                16,
                16,
                16
            )
        }

        val setupTitle = TextView(this).apply {

            text = "JARVIS SETUP"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }

        setupPanel.addView(setupTitle)

        keyInput = EditText(this).apply {

            hint = "Enter your JARVIS API key"
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)

            inputType =
                InputType.TYPE_CLASS_TEXT or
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

        saveButton = Button(this).apply {

            text = "SAVE API KEY"

            setOnClickListener {
                saveApiKey()
            }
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
            "jarvis_api_key",
            ""
        ) ?: ""

        if (savedKey.isBlank()) {

            setupPanel.visibility = View.VISIBLE
            statusText.text = "API KEY REQUIRED"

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

            statusText.text = "PLEASE ENTER API KEY"
            return
        }

        preferences.edit()
            .putString("jarvis_api_key", key)
            .apply()

        keyInput.text.clear()

        setupPanel.visibility = View.GONE

        statusText.text = "API KEY SAVED"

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

                statusText.text =
                    "MICROPHONE PERMISSION REQUIRED"
            }
        }
    }

    private fun startJarvis() {

        if (!hasMicrophonePermission()) {
            return
        }

        val savedKey = preferences.getString(
            "jarvis_api_key",
            ""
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

            statusText.text = "JARVIS STARTING"

        } catch (e: Exception) {

            statusText.text = "UNABLE TO START JARVIS"
        }
    }

    private fun updateStatus(state: String) {

        runOnUiThread {

            statusText.text = when (state) {

                "LISTENING" -> "LISTENING"

                "THINKING" -> "THINKING"

                "SPEAKING" -> "SPEAKING"

                "DOWNLOADING_MODEL" ->
                    "DOWNLOADING VOICE MODEL"

                "MODEL_ERROR" ->
                    "VOICE MODEL ERROR"

                "MIC_ERROR" ->
                    "MICROPHONE ERROR"

                "TTS_ERROR" ->
                    "SPEECH ENGINE ERROR"

                "LISTENING_ERROR" ->
                    "LISTENING ERROR"

                else -> state
            }

            val hudState = when (state) {

                "LISTENING" -> HudState.LISTENING

                "THINKING" -> HudState.THINKING

                "SPEAKING" -> HudState.SPEAKING

                else -> HudState.STANDBY
            }

            hud.setHudState(hudState)
        }
    }
}