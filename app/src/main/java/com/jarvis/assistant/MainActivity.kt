
package com.jarvis.assistant

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private val apiUrl =
        "https://jarvis-api.irinkabir79.workers.dev/v1/chat"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var hud: JarvisHudView
    private lateinit var apiKeyInput: EditText
    private lateinit var messageInput: EditText
    private lateinit var sendButton: Button
    private lateinit var responseText: TextView
    private lateinit var root: LinearLayout

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.rgb(2, 6, 9)
        window.navigationBarColor = Color.rgb(2, 6, 9)
        window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )

        buildInterface()
        initializeVoice()
    }

    private fun initializeVoice() {
        tts = TextToSpeech(this) { status ->

            if (status != TextToSpeech.SUCCESS) {
                mainHandler.post {
                    responseText.text =
                        "Voice engine initialization failed."
                }
                return@TextToSpeech
            }

            val engine = tts ?: return@TextToSpeech

            val britishAvailable =
                engine.isLanguageAvailable(Locale.UK) >=
                    TextToSpeech.LANG_AVAILABLE

            val result = if (britishAvailable) {
                engine.setLanguage(Locale.UK)
            } else {
                engine.setLanguage(Locale.getDefault())
            }

            if (result == TextToSpeech.LANG_MISSING_DATA ||
                result == TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                engine.setLanguage(Locale.getDefault())
            }

            engine.setSpeechRate(0.92f)
            engine.setPitch(0.85f)

            engine.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {

                    override fun onStart(utteranceId: String?) {
                        mainHandler.post {
                            hud.setHudState(HudState.SPEAKING)
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        mainHandler.post {
                            hud.setHudState(HudState.STANDBY)
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        mainHandler.post {
                            hud.setHudState(HudState.STANDBY)
                        }
                    }
                }
            )

            mainHandler.post {
                ttsReady = true

                pendingSpeech?.let {
                    pendingSpeech = null
                    speakReply(it)
                }
            }
        }
    }

    private fun speakReply(message: String) {
        if (!ttsReady) {
            pendingSpeech = message
            return
        }

        val engine = tts ?: return

        engine.speak(
            message,
            TextToSpeech.QUEUE_FLUSH,
            Bundle(),
            "JARVIS_REPLY"
        )
    }

    private fun buildInterface() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(2, 6, 9))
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

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(12))
            setBackgroundColor(Color.rgb(8, 15, 20))
        }

        apiKeyInput = EditText(this).apply {
            hint = "Enter your JARVIS API key"
            setSingleLine(true)
            inputType = 129
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            textSize = 14f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedBackground()
        }

        messageInput = EditText(this).apply {
            hint = "Ask JARVIS something..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            textSize = 15f
            minLines = 1
            maxLines = 3
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedBackground()
        }

        sendButton = Button(this).apply {
            text = "SEND"
            setTextColor(Color.BLACK)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setBackgroundColor(Color.rgb(255, 193, 7))
            setOnClickListener { sendMessage() }
        }

        responseText = TextView(this).apply {
            text = "JARVIS is ready."
            setTextColor(Color.rgb(255, 213, 79))
            textSize = 14f
            setPadding(0, dp(8), 0, dp(4))
            maxLines = 5
        }

        panel.addView(apiKeyInput)
        panel.addView(space(8))
        panel.addView(messageInput)
        panel.addView(space(8))

        panel.addView(
            sendButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(46)
            )
        )

        panel.addView(responseText)

        root.addView(
            panel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        setContentView(root)
    }

    private fun sendMessage() {
        val apiKey = apiKeyInput.text.toString().trim()
        val message = messageInput.text.toString().trim()

        if (apiKey.isEmpty()) {
            responseText.text = "Please enter your JARVIS API key."
            return
        }

        if (message.isEmpty()) {
            responseText.text = "Please enter a message."
            return
        }

        sendButton.isEnabled = false
        sendButton.text = "CONNECTING..."
        responseText.text = "JARVIS is thinking..."
        hud.setHudState(HudState.THINKING)

        executor.execute {
            try {
                val reply = requestJarvis(apiKey, message)

                mainHandler.post {
                    responseText.text = reply
                    sendButton.isEnabled = true
                    sendButton.text = "SEND"

                    speakReply(reply)
                    messageInput.text.clear()
                }

            } catch (error: Exception) {

                mainHandler.post {
                    responseText.text =
                        "Connection failed: ${error.message ?: "Unknown error"}"

                    hud.setHudState(HudState.STANDBY)
                    sendButton.isEnabled = true
                    sendButton.text = "SEND"
                }
            }
        }
    }

    private fun requestJarvis(
        apiKey: String,
        message: String
    ): String {

        val messages = JSONArray().put(
            JSONObject()
                .put("role", "user")
                .put("content", message)
        )

        val body = JSONObject()
            .put("messages", messages)
            .toString()

        val connection =
            (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20000
                readTimeout = 30000
                doOutput = true

                setRequestProperty(
                    "Authorization",
                    "Bearer $apiKey"
                )

                setRequestProperty(
                    "Content-Type",
                    "application/json; charset=utf-8"
                )
            }

        try {
            connection.outputStream.use { output ->
                output.write(
                    body.toByteArray(StandardCharsets.UTF_8)
                )
            }

            val status = connection.responseCode

            val stream = if (status in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val responseBody = stream?.bufferedReader()?.use {
                it.readText()
            } ?: ""

            val result = JSONObject(responseBody)

            if (status !in 200..299 ||
                !result.optBoolean("success", false)
            ) {
                val error = result.optString(
                    "error",
                    "Server returned HTTP $status"
                )
                throw Exception(error)
            }

            return result.optString(
                "reply",
                "JARVIS returned an empty reply."
            )

        } finally {
            connection.disconnect()
        }
    }

    private fun roundedBackground(): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.rgb(20, 29, 35))
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), Color.rgb(120, 90, 30))
        }
    }

    private fun space(height: Int): View {
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                1,
                dp(height)
            )
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)

        if (hasFocus) {
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                )
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
