package com.jarvis.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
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
import android.speech.tts.Voice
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

        // JARVIS voice tuning: raise/lower these to taste.
        // Pitch 1.0 = normal. Lower = deeper. Rate 1.0 = normal speed.
        private const val TTS_PITCH = 0.9f
        private const val TTS_RATE = 0.95f

        private const val MODEL_URL =
            "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private val worker = Executors.newSingleThreadExecutor()

    private val running = AtomicBoolean(false)
    private val listening = AtomicBoolean(false)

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

    private var isStopping = false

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
                startForegroundSafely()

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

            val manager =
                getSystemService(NotificationManager::class.java)

            manager.createNotificationChannel(channel)
        }
    }

    private fun startForegroundSafely() {

        val notification = Notification.Builder(
            this,
            CHANNEL_ID
        )
            .setContentTitle("JARVIS")
            .setContentText("Voice assistant is active")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 29) {

            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )

        } else {

            startForeground(
                NOTIFICATION_ID,
                notification
            )
        }
    }

    private fun initializeTts() {

        tts = TextToSpeech(
            applicationContext
        ) { status ->

            if (status == TextToSpeech.SUCCESS) {

                val engine = tts ?: return@TextToSpeech

                val languageResult =
                    engine.setLanguage(Locale.UK)

                pickJarvisVoice(engine)

                engine.setSpeechRate(TTS_RATE)
                engine.setPitch(TTS_PITCH)

                ttsReady =
                    languageResult != TextToSpeech.LANG_MISSING_DATA &&
                    languageResult != TextToSpeech.LANG_NOT_SUPPORTED

                engine.setOnUtteranceProgressListener(
                    object : UtteranceProgressListener() {

                        override fun onStart(utteranceId: String?) {
                            sendStatus("SPEAKING")
                        }

                        override fun onDone(utteranceId: String?) {

                            if (running.get()) {

                                sendStatus("LISTENING")
                                startListening()
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {

                            if (running.get()) {
                                sendStatus("LISTENING")
                                startListening()
                            }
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

    private fun initializeModel() {

        try {

            val modelDirectory = File(
                filesDir,
                "vosk-model-small-en-us-0.15"
            )

            if (!modelDirectory.exists()) {

                sendStatus("DOWNLOADING_MODEL")

                val zipFile = File(
                    filesDir,
                    "vosk-model.zip"
                )

                URL(MODEL_URL).openStream().use { input ->

                    FileOutputStream(zipFile).use { output ->
                        input.copyTo(output)
                    }
                }

                val tempDirectory = File(filesDir, "model_tmp")
                tempDirectory.deleteRecursively()
                tempDirectory.mkdirs()

                extractZip(zipFile, tempDirectory)

                val extracted = File(
                    tempDirectory,
                    "vosk-model-small-en-us-0.15"
                )

                if (!extracted.renameTo(modelDirectory)) {
                    throw IllegalStateException("Model move failed")
                }

                tempDirectory.deleteRecursively()
                zipFile.delete()
            }

            if (!running.get()) return

            model = Model(modelDirectory.absolutePath)

            sendStatus("LISTENING")

            startListening()

        } catch (e: Exception) {

            // Remove any half-downloaded or half-extracted files so the next start retries cleanly.
            try {
                File(filesDir, "vosk-model-small-en-us-0.15").deleteRecursively()
                File(filesDir, "model_tmp").deleteRecursively()
                File(filesDir, "vosk-model.zip").delete()
            } catch (ignored: Exception) {
            }

            sendStatus("MODEL_ERROR")

            running.set(false)
        }
    }

    private fun extractZip(
        zipFile: File,
        destination: File
    ) {

        ZipInputStream(zipFile.inputStream()).use { zip ->

            var entry = zip.nextEntry

            while (entry != null) {

                val outputFile = File(
                    destination,
                    entry.name
                )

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

            var again = false

            try {
                again = listenLoop()
            } catch (e: Exception) {
                if (running.get()) {
                    sendStatus("LISTENING_ERROR")
                }
            } finally {
                listening.set(false)
            }

            if (again && running.get()) {
                sendStatus("LISTENING")
                startListening()
            }
        }
    }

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

        var wakeRecognizer: Recognizer? = null
        var commandRecognizer: Recognizer? = null
        var restart = false

        try {

            wakeRecognizer = Recognizer(
                loadedModel,
                sampleRate.toFloat(),
                "[\"hey jarvis\", \"jarvis\", \"[unk]\"]"
            )

            recorder.startRecording()

            sendStatus("LISTENING")

            val buffer = ShortArray(bufferSize / 2)

            var commandStarted = false
            var speechDetected = false
            var lastSpeechTime = 0L
            var commandStartTime = 0L

            var finalCommand = ""

            while (running.get()) {

                val count = recorder.read(
                    buffer,
                    0,
                    buffer.size
                )

                if (count <= 0) continue

                val currentBuffer = buffer.copyOf(count)

                val audioBytes = shortsToBytes(currentBuffer)

                val currentRms = calculateRms(currentBuffer)

                if (!commandStarted) {

                    val accepted =
                        wakeRecognizer.acceptWaveForm(
                            audioBytes,
                            audioBytes.size
                        )

                    val resultText =
                        if (accepted) {
                            JSONObject(
                                wakeRecognizer.result
                            ).optString("text")
                        } else {
                            JSONObject(
                                wakeRecognizer.partialResult
                            ).optString("partial")
                        }

                    if (resultText.contains("jarvis")) {

                        commandStarted = true

                        sendStatus("LISTENING")

                        commandRecognizer = Recognizer(
                            loadedModel,
                            sampleRate.toFloat()
                        )

                        // Feed the wake-triggering audio buffer too.
                        // This helps avoid losing words spoken immediately
                        // after "Hey Jarvis".
                        commandRecognizer.acceptWaveForm(
                            audioBytes,
                            audioBytes.size
                        )

                        // The wake word itself is not the command: wait for new speech.
                        speechDetected = false
                        commandStartTime = System.currentTimeMillis()
                        lastSpeechTime = commandStartTime
                    }

                } else {

                    val recognizer = commandRecognizer ?: break

                    val accepted = recognizer.acceptWaveForm(
                        audioBytes,
                        audioBytes.size
                    )

                    if (accepted) {

                        val recognized = JSONObject(
                            recognizer.result
                        ).optString("text")

                        if (recognized.isNotBlank()) {
                            finalCommand = recognized
                        }
                    }

                    if (currentRms > 450) {

                        speechDetected = true
                        lastSpeechTime =
                            System.currentTimeMillis()
                    }

                    val now = System.currentTimeMillis()

                    // Nobody spoke after the wake word: go back to sleep.
                    if (!speechDetected && now - commandStartTime > 7000) {
                        break
                    }

                    // Safety limit for very long speech.
                    if (now - commandStartTime > 20000) {
                        val limitText = JSONObject(
                            recognizer.finalResult
                        ).optString("text")

                        if (limitText.isNotBlank()) {
                            finalCommand = limitText
                        }

                        break
                    }

                    val silenceDuration = now - lastSpeechTime

                    if (
                        speechDetected &&
                        silenceDuration > 1200
                    ) {

                        val finalText = JSONObject(
                            recognizer.finalResult
                        ).optString("text")

                        if (finalText.isNotBlank()) {
                            finalCommand = finalText
                        }

                        break
                    }
                }
            }

            if (
                running.get() &&
                commandStarted
            ) {

                finalCommand = finalCommand
                    .replace(
                        Regex("^\\s*hey\\s+jarvis\\s*", RegexOption.IGNORE_CASE),
                        ""
                    )
                    .trim()

                if (finalCommand.isNotBlank()) {
                    handleCommand(finalCommand)
                } else {
                    restart = true
                }
            }

        } finally {

            try {
                if (recorder.recordingState ==
                    AudioRecord.RECORDSTATE_RECORDING
                ) {
                    recorder.stop()
                }
            } catch (ignored: Exception) {
            }

            recorder.release()

            if (audioRecord === recorder) {
                audioRecord = null
            }

            try {
                wakeRecognizer?.close()
            } catch (ignored: Exception) {
            }

            try {
                commandRecognizer?.close()
            } catch (ignored: Exception) {
            }
        }

        return restart && running.get()
    }

    private fun handleCommand(command: String) {

        if (!running.get()) return

        sendStatus("THINKING")

        worker.execute {

            try {

                val preferences = getSharedPreferences(
                    "jarvis_settings",
                    MODE_PRIVATE
                )

                val apiKey = preferences.getString(
                    "jarvis_api_key",
                    ""
                ) ?: ""

                if (apiKey.isBlank()) {

                    speak("Please configure the API key first.")
                    return@execute
                }

                val connection =
                    URL(API_URL).openConnection() as HttpURLConnection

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

                    put(
                        "messages",
                        org.json.JSONArray().put(
                            JSONObject().apply {
                                put("role", "user")
                                put("content", command)
                            }
                        )
                    )
                }

                connection.outputStream.use { output ->
                    output.write(
                        requestBody.toString().toByteArray(
                            Charsets.UTF_8
                        )
                    )
                }

                val responseCode = connection.responseCode

                val responseStream =
                    if (responseCode in 200..299) {
                        connection.inputStream
                    } else {
                        connection.errorStream
                    }

                val responseText =
                    responseStream?.bufferedReader()?.use {
                        it.readText()
                    } ?: ""

                connection.disconnect()

                if (responseCode !in 200..299) {
                    speak("The AI service is temporarily unavailable.")
                    return@execute
                }

                val response = JSONObject(responseText)

                val reply = findReply(response)

                if (reply.isBlank()) {
                    speak("I could not generate a response.")
                } else {
                    speak(reply)
                }

            } catch (e: Exception) {

                speak(
                    "Sorry. I am unable to connect to the AI service right now."
                )
            }
        }
    }

    private fun findReply(json: JSONObject): String {

        val possibleKeys = listOf(
            "reply",
            "response",
            "text",
            "content",
            "message"
        )

        for (key in possibleKeys) {

            val value = json.opt(key)

            if (value is String && value.isNotBlank()) {
                return value
            }

            if (value is JSONObject) {

                val nested = findReply(value)

                if (nested.isNotBlank()) {
                    return nested
                }
            }
        }

        val choices = json.optJSONArray("choices")

        if (choices != null && choices.length() > 0) {

            val first = choices.optJSONObject(0)

            if (first != null) {

                val message = first.optJSONObject("message")

                if (message != null) {
                    return message.optString("content")
                }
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
                sendStatus("LISTENING")
                startListening()
                return@post
            }

            sendStatus("SPEAKING")

            engine.speak(
                spoken,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "jarvis_${System.currentTimeMillis()}"
            )
        }
    }

    /** Prefer a calm British male voice from the installed engine (Google TTS names: rjs, gbd, gbb). */
    private fun pickJarvisVoice(engine: TextToSpeech) {

        try {

            val all = engine.voices ?: return

            val british = all
                .filter {
                    it.locale.language == "en" &&
                        it.locale.country == "GB"
                }
                .sortedBy { it.isNetworkConnectionRequired }

            if (british.isEmpty()) return

            val preferred = listOf(
                "en-gb-x-rjs",
                "en-gb-x-gbd",
                "en-gb-x-gbb"
            )

            var chosen: Voice? = null

            for (name in preferred) {

                chosen = british.firstOrNull {
                    it.name.contains(name, ignoreCase = true)
                }

                if (chosen != null) break
            }

            if (chosen != null) {
                engine.voice = chosen
            }

        } catch (e: Exception) {
            // keep the default UK voice
        }
    }

    /** Remove symbols and links that would be read aloud ("asterisk", web addresses, etc). */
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

        if (isStopping) return

        isStopping = true
        running.set(false)

        try {
            audioRecord?.stop()
        } catch (ignored: Exception) {
        }

        mainHandler.post {

            tts?.stop()

            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {

        running.set(false)

        try {
            audioRecord?.stop()
        } catch (ignored: Exception) {
        }

        try {
            tts?.stop()
            tts?.shutdown()
        } catch (ignored: Exception) {
        }

        worker.shutdownNow()

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}