package com.jarvis.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream
import kotlin.math.sqrt

class VoiceService : Service() {

    companion object {
        const val ACTION_START = "com.jarvis.assistant.START"
        const val ACTION_STOP = "com.jarvis.assistant.STOP"
        const val ACTION_STATUS = "com.jarvis.assistant.STATUS"
        const val EXTRA_STATE = "state"

        private const val CHANNEL_ID = "jarvis_voice_channel"
        private const val NOTIFICATION_ID = 1001

        private const val API_URL =
            "https://jarvis-api.irinkabir79.workers.dev/v1/chat"

        private const val MODEL_NAME =
            "vosk-model-small-en-us-0.15"

        private const val MODEL_URL =
            "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"

        private const val SYSTEM_PROMPT =
            "You are JARVIS, a helpful English-speaking voice assistant. " +
            "Reply naturally and concisely. Do not claim to perform actions " +
            "unless they were actually performed."
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    private val running = AtomicBoolean(false)
    private val listening = AtomicBoolean(false)

    @Volatile
    private var activeSession = false

    @Volatile
    private var audioRecord: AudioRecord? = null

    @Volatile
    private var tts: TextToSpeech? = null

    @Volatile
    private var ttsReady = false

    @Volatile
    private var pendingSpeech: String? = null

    @Volatile
    private var model: Model? = null

    private val conversation = JSONArray()

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        initializeTts()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVoice()
                return START_NOT_STICKY
            }

            else -> {
                if (!startForegroundSafely()) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                if (running.compareAndSet(false, true)) {
                    sendStatus("THINKING")
                    worker.execute {
                        initializeModel()
                    }
                }
            }
        }

        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "JARVIS Voice Assistant",
                NotificationManager.IMPORTANCE_LOW
            )

            channel.description = "JARVIS voice assistant is active"

            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun startForegroundSafely(): Boolean {
        if (
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            sendStatus("MIC_ERROR")
            return false
        }

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("JARVIS")
            .setContentText("Voice assistant is active")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: SecurityException) {
            sendStatus("MIC_ERROR")
            false
        }
    }

    private fun initializeTts() {
        tts = TextToSpeech(applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts ?: return@TextToSpeech

                // HayaiTTS-এর system-selected voice/settings পরিবর্তন করা হচ্ছে না।
                // এখানে setLanguage(), setVoice(), setPitch() বা setSpeechRate()
                // ব্যবহার করা হবে না।

                ttsReady = true

                engine.setOnUtteranceProgressListener(
                    object : UtteranceProgressListener() {

                        override fun onStart(utteranceId: String?) {
                            if (running.get()) {
                                sendStatus("SPEAKING")
                            }
                        }

                        override fun onRangeStart(
                            utteranceId: String?,
                            start: Int,
                            end: Int,
                            frame: Int
                        ) {
                            if (running.get()) {
                                sendStatus("SPEAKING")
                            }
                        }

                        override fun onDone(utteranceId: String?) {
                            resumeListeningAfterSpeech()
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            resumeListeningAfterSpeech()
                        }

                        override fun onError(
                            utteranceId: String?,
                            errorCode: Int
                        ) {
                            resumeListeningAfterSpeech()
                        }
                    }
                )

                val waiting = pendingSpeech
                pendingSpeech = null

                if (waiting != null) {
                    speak(waiting)
                }
            } else {
                ttsReady = false
                sendStatus("TTS_ERROR")
            }
        }
    }

    private fun resumeListeningAfterSpeech() {
        if (!running.get()) return

        mainHandler.postDelayed({
            if (running.get()) {
                sendStatus("LISTENING")
                startListening()
            }
        }, 350)
    }

    private fun initializeModel() {
        try {
            val modelDirectory = File(filesDir, MODEL_NAME)

            if (!modelDirectory.exists()) {
                sendStatus("DOWNLOADING_MODEL")

                val zipFile = File(filesDir, "vosk-model.zip")
                val connection = URL(MODEL_URL).openConnection()
                connection.connectTimeout = 20000
                connection.readTimeout = 60000

                connection.getInputStream().use { input ->
                    FileOutputStream(zipFile).use { output ->
                        input.copyTo(output)
                    }
                }

                val tempDirectory = File(filesDir, "model_tmp")
                tempDirectory.deleteRecursively()
                tempDirectory.mkdirs()

                extractZip(zipFile, tempDirectory)

                val extracted = File(tempDirectory, MODEL_NAME)

                if (!extracted.exists()) {
                    throw IllegalStateException("Extracted model not found")
                }

                if (!extracted.renameTo(modelDirectory)) {
                    throw IllegalStateException("Model move failed")
                }

                tempDirectory.deleteRecursively()
                zipFile.delete()
            }

            if (!running.get()) return

            model = Model(modelDirectory.absolutePath)

            activeSession = false
            sendStatus("LISTENING")
            startListening()

        } catch (e: Exception) {
            File(filesDir, MODEL_NAME).deleteRecursively()
            File(filesDir, "model_tmp").deleteRecursively()
            File(filesDir, "vosk-model.zip").delete()

            sendStatus("MODEL_ERROR")
            running.set(false)
        }
    }

    private fun extractZip(zipFile: File, destination: File) {
        ZipInputStream(zipFile.inputStream()).use { zip ->
            var entry = zip.nextEntry

            while (entry != null) {
                val outputFile = File(destination, entry.name)
                val destinationPath =
                    destination.canonicalPath + File.separator

                if (!outputFile.canonicalPath.startsWith(destinationPath)) {
                    throw SecurityException("Invalid archive path")
                }

                if (entry.isDirectory) {
                    outputFile.mkdirs()
                } else {
                    outputFile.parentFile?.mkdirs()
                    FileOutputStream(outputFile).use { output ->
                        zip.copyTo(output)
                    }
                }

                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
    }

    private fun startListening() {
        if (!running.get()) return
        if (!listening.compareAndSet(false, true)) return

        worker.execute {
            var restartAfterLoop = false

            try {
                restartAfterLoop = listenLoop()
            } catch (e: Exception) {
                if (running.get()) {
                    sendStatus("LISTENING_ERROR")
                    restartAfterLoop = true
                }
            } finally {
                listening.set(false)

                if (restartAfterLoop && running.get()) {
                    mainHandler.postDelayed({
                        startListening()
                    }, 250)
                }
            }
        }
    }

    // true মানে loop শেষ হলে আবার listening শুরু করতে হবে।
    private fun listenLoop(): Boolean {
        val loadedModel = model ?: return false

        val sampleRate = 16000

        val minimumBuffer = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        if (minimumBuffer <= 0) {
            sendStatus("MIC_ERROR")
            return false
        }

        val bufferSize = maxOf(minimumBuffer, 4096)

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize
        )

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            sendStatus("MIC_ERROR")
            return false
        }

        audioRecord = recorder

        var recognizer: Recognizer? = null
        val listeningForCommand = activeSession

        var restartAfterLoop = false

        try {
            recognizer = if (listeningForCommand) {
                Recognizer(loadedModel, sampleRate.toFloat())
            } else {
                Recognizer(
                    loadedModel,
                    sampleRate.toFloat(),
                    """["hey jarvis", "jarvis", "[unk]"]"""
                )
            }

            recorder.startRecording()
            sendStatus("LISTENING")

            val buffer = ShortArray(bufferSize / 2)

            var speechDetected = false
            var lastSpeechTime = System.currentTimeMillis()
            val startTime = System.currentTimeMillis()

            var finalText = ""
            var wakeDetected = false

            while (running.get()) {
                val count = recorder.read(buffer, 0, buffer.size)

                if (count <= 0) continue

                val samples = buffer.copyOf(count)
                val bytes = shortsToBytes(samples)

                val accepted = recognizer.acceptWaveForm(
                    bytes,
                    bytes.size
                )

                if (!listeningForCommand) {
                    if (accepted) {
                        val resultText = JSONObject(recognizer.result)
                            .optString("text")
                            .lowercase(Locale.US)
                            .trim()

                        if (
                            resultText.contains("hey jarvis") ||
                            resultText == "jarvis"
                        ) {
                            wakeDetected = true
                            activeSession = true

                            clearConversation()

                            conversation.put(
                                JSONObject().apply {
                                    put("role", "system")
                                    put("content", SYSTEM_PROMPT)
                                }
                            )

                            speak("Yes, sir. How can I help you?")
                            break
                        }
                    }

                    continue
                }

                val rms = calculateRms(samples)

                if (rms > 450) {
                    speechDetected = true
                    lastSpeechTime = System.currentTimeMillis()
                }

                if (accepted) {
                    val recognized = JSONObject(recognizer.result)
                        .optString("text")

                    if (recognized.isNotBlank()) {
                        finalText = recognized
                    }
                }

                val now = System.currentTimeMillis()

                if (!speechDetected && now - startTime > 7000) {
                    restartAfterLoop = true
                    break
                }

                if (now - startTime > 20000) {
                    val finalResult = JSONObject(recognizer.finalResult)
                        .optString("text")

                    if (finalResult.isNotBlank()) {
                        finalText = finalResult
                    }
                    break
                }

                if (
                    speechDetected &&
                    now - lastSpeechTime > 1200
                ) {
                    val finalResult = JSONObject(recognizer.finalResult)
                        .optString("text")

                    if (finalResult.isNotBlank()) {
                        finalText = finalResult
                    }
                    break
                }
            }

            if (wakeDetected) {
                return false
            }

            if (running.get() && listeningForCommand) {
                val command = finalText.trim()

                if (command.isNotBlank()) {
                    if (isDeactivationCommand(command)) {
                        activeSession = false
                        clearConversation()
                        speak("Understood. Returning to standby.")
                    } else {
                        handleCommand(command)
                    }
                } else {
                    restartAfterLoop = true
                }
            } else if (running.get() && !listeningForCommand) {
                // Standby-তে wake word না পাওয়া গেলে আবার standby listening।
                restartAfterLoop = true
            }

        } finally {
            try {
                if (
                    recorder.recordingState ==
                    AudioRecord.RECORDSTATE_RECORDING
                ) {
                    recorder.stop()
                }
            } catch (_: Exception) {
            }

            recorder.release()

            if (audioRecord === recorder) {
                audioRecord = null
            }

            try {
                recognizer?.close()
            } catch (_: Exception) {
            }
        }

        return restartAfterLoop
    }

    private fun isDeactivationCommand(raw: String): Boolean {
        val text = raw.lowercase(Locale.US)
            .replace(Regex("[^a-z\\s']"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        val phrases = listOf(
            "go to sleep",
            "go sleep",
            "deactivate",
            "stand by",
            "standby",
            "that's all for now",
            "that is all for now",
            "we are done",
            "we're done",
            "end this session",
            "end the session",
            "stop listening",
            "return to standby",
            "return to stand by",
            "you can rest now"
        )

        return phrases.any {
            text == it || text.endsWith(" $it")
        }
    }

    private fun readApiKey(): String {
        val masterKey = MasterKey.Builder(applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        val preferences = EncryptedSharedPreferences.create(
            applicationContext,
            "jarvis_settings",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )

        return preferences.getString("jarvis_api_key", "") ?: ""
    }

    private fun handleCommand(command: String) {
        if (!running.get()) return

        sendStatus("THINKING")

        worker.execute {
            var connection: HttpURLConnection? = null
            var userMessageAdded = false

            try {
                val apiKey = readApiKey()

                if (apiKey.isBlank()) {
                    speak("Please configure the API key first.")
                    return@execute
                }

                conversation.put(
                    JSONObject().apply {
                        put("role", "user")
                        put("content", command)
                    }
                )
                userMessageAdded = true

                connection = URL(API_URL)
                    .openConnection() as HttpURLConnection

                connection.requestMethod = "POST"
                connection.connectTimeout = 20000
                connection.readTimeout = 45000

                connection.setRequestProperty(
                    "Authorization",
                    "Bearer $apiKey"
                )

                connection.setRequestProperty(
                    "Content-Type",
                    "application/json"
                )

                connection.doOutput = true

                val requestBody = JSONObject().apply {
                    put("messages", conversation)
                }

                connection.outputStream.use { output ->
                    output.write(
                        requestBody.toString().toByteArray(Charsets.UTF_8)
                    )
                }

                val responseCode = connection.responseCode

                val responseStream = if (responseCode in 200..299) {
                    connection.inputStream
                } else {
                    connection.errorStream
                }

                val responseText = responseStream
                    ?.bufferedReader()
                    ?.use { it.readText() } ?: ""

                if (responseCode !in 200..299) {
                    removeLastUserMessage()
                    userMessageAdded = false
                    speak("The AI service is temporarily unavailable.")
                    return@execute
                }

                val reply = findReply(JSONObject(responseText))

                if (reply.isBlank()) {
                    removeLastUserMessage()
                    userMessageAdded = false
                    speak("I could not generate a response.")
                } else {
                    conversation.put(
                        JSONObject().apply {
                            put("role", "assistant")
                            put("content", reply)
                        }
                    )

                    while (conversation.length() > 21) {
                        // প্রথম system prompt রেখে পুরোনো message সরানো।
                        conversation.remove(1)
                    }

                    speak(reply)
                }

            } catch (e: Exception) {
                if (userMessageAdded) {
                    removeLastUserMessage()
                }

                speak(
                    "Sorry. I am unable to connect to the AI service right now."
                )
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun removeLastUserMessage() {
        if (conversation.length() <= 0) return

        val last = conversation.optJSONObject(
            conversation.length() - 1
        )

        if (last?.optString("role") == "user") {
            conversation.remove(conversation.length() - 1)
        }
    }

    private fun clearConversation() {
        while (conversation.length() > 0) {
            conversation.remove(0)
        }
    }

    private fun findReply(json: JSONObject): String {
        val keys = listOf(
            "reply",
            "response",
            "text",
            "content",
            "message"
        )

        for (key in keys) {
            val value = json.opt(key)

            if (value is String && value.isNotBlank()) {
                return value
            }

            if (value is JSONObject) {
                val nested = findReply(value)
                if (nested.isNotBlank()) return nested
            }
        }

        val choices = json.optJSONArray("choices")

        if (choices != null && choices.length() > 0) {
            val message = choices.optJSONObject(0)
                ?.optJSONObject("message")

            if (message != null) {
                return message.optString("content")
            }
        }

        return ""
    }

    private fun speak(message: String) {
        if (!running.get()) return

        mainHandler.post {
            if (!running.get()) return@post

            val engine = tts

            if (!ttsReady || engine == null) {
                pendingSpeech = message
                return@post
            }

            val spoken = cleanForSpeech(message)

            if (spoken.isBlank()) {
                resumeListeningAfterSpeech()
                return@post
            }

            val result = engine.speak(
                spoken,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "jarvis_${System.currentTimeMillis()}"
            )

            if (result == TextToSpeech.ERROR) {
                resumeListeningAfterSpeech()
            }
        }
    }

    private fun cleanForSpeech(raw: String): String {
        return raw
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("[*_`#>~|]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun calculateRms(samples: ShortArray): Double {
        if (samples.isEmpty()) return 0.0

        var sum = 0.0

        for (sample in samples) {
            sum += sample.toDouble() * sample.toDouble()
        }

        return sqrt(sum / samples.size)
    }

    private fun shortsToBytes(samples: ShortArray): ByteArray {
        val bytes = ByteArray(samples.size * 2)

        for (i in samples.indices) {
            val value = samples[i].toInt()
            bytes[i * 2] = (value and 0xFF).toByte()
            bytes[i * 2 + 1] =
                ((value shr 8) and 0xFF).toByte()
        }

        return bytes
    }

    private fun sendStatus(state: String) {
        val intent = Intent(ACTION_STATUS).apply {
            setPackage(packageName)
            putExtra(EXTRA_STATE, state)
        }

        sendBroadcast(intent)
    }

    private fun stopVoice() {
        running.set(false)
        activeSession = false

        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }

        mainHandler.post {
            try {
                tts?.stop()
            } catch (_: Exception) {
            }

            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        running.set(false)
        activeSession = false

        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }

        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }

        try {
            model?.close()
        } catch (_: Exception) {
        }

        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}