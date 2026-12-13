package com.ultron.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import java.util.Locale

class WakeAssistantService : Service(), TextToSpeech.OnInitListener {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var speaking = false
    private var awaitCommand = false
    private var awaitingStartedAt = 0L
    private var running = false
    private var userRequestedStop = false
    private val aiClient = AiClient()
    private val history = mutableListOf<Pair<String, String>>()

    override fun onCreate() {
        super.onCreate()
        tts = TextToSpeech(this, this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        userRequestedStop = false
        running = true
        startForeground(NOTIFICATION_ID, buildNotification("Listening for \"Ultron\""))
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("voice_mode", true)
            .apply()
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            broadcastState("Microphone permission required")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            broadcastState("On-device/Android speech recognition unavailable")
            stopSelf()
            return START_NOT_STICKY
        }
        broadcastState("Listening for \"Ultron\"")
        startListening()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        userRequestedStop = true
        destroyRecognizer()
        tts?.shutdown()
        tts = null
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("voice_mode", false)
            .apply()
        broadcastState("Voice assistant stopped")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            broadcastState("Text-to-speech unavailable")
        } else {
            tts?.language = Locale.getDefault()
            tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    speaking = true
                    broadcastState("Speaking")
                }
                override fun onDone(utteranceId: String?) {
                    speaking = false
                    broadcastState(if (awaitCommand) "Listening for your command" else "Listening for \"Ultron\"")
                    handler.postDelayed({ if (running) startListening() }, 350)
                }
                override fun onError(utteranceId: String?) {
                    speaking = false
                    handler.postDelayed({ if (running) startListening() }, 350)
                }
            })
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "ULTRON voice assistant",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shows when ULTRON is listening in the foreground"
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(status: String): Notification {
        val stopIntent = Intent(this, WakeAssistantService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this,
            100,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val launch = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(
                this,
                101,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("ULTRON is active")
            .setContentText(status)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(launch)
            .addAction(android.R.drawable.ic_delete, "Stop", stopPending)
            .build()
    }

    private fun updateNotification(status: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(status))
    }

    private fun startListening() {
        if (!running || speaking || userRequestedStop) return
        destroyRecognizer()
        if (awaitCommand && System.currentTimeMillis() - awaitingStartedAt > 12_000) {
            awaitCommand = false
            broadcastState("Listening for \"Ultron\"")
        }
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { recognizer ->
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        broadcastState(if (awaitCommand) "Listening for your command" else "Listening for \"Ultron\"")
                        updateNotification(if (awaitCommand) "Listening for your command" else "Listening for \"Ultron\"")
                    }
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = broadcastState("Processing voice")
                    override fun onError(error: Int) {
                        val message = speechError(error)
                        if (error != SpeechRecognizer.ERROR_NO_MATCH &&
                            error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                            broadcastState(message)
                        }
                        handler.postDelayed({ if (running) startListening() }, 500)
                    }
                    override fun onResults(results: Bundle?) {
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (text.isNotBlank()) handleSpokenText(text)
                        handler.postDelayed({ if (running) startListening() }, 350)
                    }
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900)
                }
                recognizer.startListening(intent)
            }
        } catch (_: Exception) {
            broadcastState("Speech recognition could not start")
            handler.postDelayed({ if (running) startListening() }, 1500)
        }
    }

    private fun handleSpokenText(text: String) {
        val lower = text.lowercase(Locale.ROOT)
        if (awaitCommand) {
            awaitCommand = false
            broadcastTranscript("Boss: $text")
            processCommand(text)
            return
        }
        val wakeIndex = lower.indexOf("ultron")
        if (wakeIndex >= 0) {
            val remainder = text.substring(wakeIndex + "ultron".length)
                .trim()
                .trimStart(',', ':', '-', ' ')
            broadcastTranscript("Boss: $text")
            if (remainder.isBlank()) {
                awaitCommand = true
                awaitingStartedAt = System.currentTimeMillis()
                speak("Yes Boss, kya kaam hai?")
            } else {
                processCommand(remainder)
            }
        }
    }

    private fun processCommand(text: String) {
        broadcastState("Processing command")
        when (val command = CommandParser.parse(text)) {
            is AssistantCommand.WakeWord -> speak("Yes Boss, kya kaam hai?")
            AssistantCommand.StopAssistant -> {
                complete("Theek hai, Boss. ULTRON listening band kar raha hoon.")
                handler.postDelayed({ stopSelf() }, 1800)
            }
            AssistantCommand.ReadNotifications -> readNotifications()
            is AssistantCommand.PlayMedia -> playMedia(command.query)
            AssistantCommand.PauseMedia -> sendMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE)
            AssistantCommand.ResumeMedia -> sendMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY)
            AssistantCommand.BatteryStatus -> readBattery()
            AssistantCommand.OpenCamera -> launch(
                Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE),
                "Opening Camera"
            )
            is AssistantCommand.OpenApp -> openApp(command.name)
            AssistantCommand.OpenSettings -> launch(Intent(android.provider.Settings.ACTION_SETTINGS), "Opening Android Settings")
            AssistantCommand.ReadDateTime -> {
                val result = java.text.DateFormat.getDateTimeInstance(
                    java.text.DateFormat.FULL,
                    java.text.DateFormat.SHORT
                ).format(java.util.Date())
                complete("Abhi $result hai, Boss.")
            }
            is AssistantCommand.SearchWeb -> launch(
                Intent(Intent.ACTION_VIEW, android.net.Uri.parse(
                    "https://www.google.com/search?q=${android.net.Uri.encode(command.query)}"
                )),
                "Searching the web for ${command.query}"
            )
            is AssistantCommand.SaveNote -> {
                val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val previous = prefs.getString("notes", "").orEmpty()
                val saved = prefs.edit().putString("notes", (previous + "\n" + command.note).trim()).commit()
                complete(if (saved) "Note save ho gayi, Boss." else "Note save nahi ho saki.")
            }
            is AssistantCommand.SetAlarm -> launch(
                Intent(android.provider.AlarmClock.ACTION_SET_ALARM)
                    .putExtra(android.provider.AlarmClock.EXTRA_HOUR, command.hour)
                    .putExtra(android.provider.AlarmClock.EXTRA_MINUTES, command.minute)
                    .putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, "ULTRON alarm"),
                "Opening Clock for alarm confirmation"
            )
            is AssistantCommand.CreateReminder -> launch(
                Intent(Intent.ACTION_INSERT)
                    .setData(android.provider.CalendarContract.Events.CONTENT_URI)
                    .putExtra(android.provider.CalendarContract.Events.TITLE, command.text),
                "Opening Calendar for reminder confirmation"
            )
            is AssistantCommand.Dial -> launch(
                Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:${android.net.Uri.encode(command.number)}")),
                "Opening the dialer for your confirmation"
            )
            is AssistantCommand.DraftMessage -> {
                if (command.whatsapp) {
                    val phone = command.recipient.filter(Char::isDigit)
                    if (phone.isBlank()) complete("WhatsApp ke liye phone number chahiye, Boss.")
                    else launch(
                        Intent(Intent.ACTION_VIEW, android.net.Uri.parse(
                            "https://wa.me/$phone?text=${android.net.Uri.encode(command.message)}"
                        )),
                        "Opening WhatsApp draft"
                    )
                } else {
                    if (command.recipient.none(Char::isDigit)) {
                        complete("SMS ke liye phone number chahiye, Boss.")
                    } else launch(
                        Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:${android.net.Uri.encode(command.recipient)}"))
                            .putExtra("sms_body", command.message),
                        "Opening SMS draft"
                    )
                }
            }
            is AssistantCommand.Share -> launch(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, command.text),
                    "Share with"
                ),
                "Opening share options"
            )
            AssistantCommand.Unsupported -> askAi(text)
        }
    }

    private fun readNotifications() {
        val latest = UltronNotificationService.latest(this)
        if (latest.isBlank()) {
            complete("Boss, notification access enabled nahi hai ya koi nayi notification available nahi hai.")
        } else {
            complete("Latest notifications: $latest")
        }
    }

    private fun playMedia(query: String) {
        val searchPackages = listOf(
            "com.google.android.apps.youtube.music",
            "com.spotify.music"
        )
        val packageName = searchPackages.firstOrNull {
            try {
                packageManager.getApplicationInfo(it, 0)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }
        if (packageName != null) {
            val intent = Intent("android.media.action.MEDIA_PLAY_FROM_SEARCH").apply {
                setPackage(packageName)
                putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                putExtra(android.provider.MediaStore.EXTRA_MEDIA_TITLE, query)
                putExtra(android.provider.MediaStore.EXTRA_MEDIA_PLAYLIST, query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                startActivity(intent)
                complete("$query ko media app mein play karne ki request di, Boss.")
                return
            } catch (_: Exception) {
            }
        }
        launch(
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse(
                "https://www.youtube.com/results?search_query=${android.net.Uri.encode(query)}"
            )),
            "Opening music search for $query"
        )
    }

    private fun sendMediaKey(keyCode: Int) {
        val intent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
            putExtra(
                Intent.EXTRA_KEY_EVENT,
                android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, keyCode)
            )
        }
        sendOrderedBroadcast(intent, null)
        complete("Media playback command bhej di, Boss.")
    }

    private fun readBattery() {
        val manager = getSystemService(android.content.Context.BATTERY_SERVICE) as android.os.BatteryManager
        val level = manager.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val status = manager.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_STATUS)
        val charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
            status == android.os.BatteryManager.BATTERY_STATUS_FULL
        complete("Battery $level percent hai${if (charging) " aur charging chal rahi hai" else ""}, Boss.")
    }

    private fun openApp(name: String) {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val match = packageManager.queryIntentActivities(launcher, 0).firstOrNull {
            it.loadLabel(packageManager).toString().contains(name, ignoreCase = true)
        }
        val intent = match?.let { packageManager.getLaunchIntentForPackage(it.activityInfo.packageName) }
        if (match == null || intent == null) complete("\"$name\" app installed nahi mila, Boss.")
        else launch(intent, "Opening ${match.loadLabel(packageManager)}")
    }

    private fun launch(intent: Intent, successText: String) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            complete(successText)
        } catch (e: Exception) {
            complete("This action could not be opened: ${e.javaClass.simpleName}")
        }
    }

    private fun askAi(text: String) {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val endpoint = prefs.getString("backend_url", "").orEmpty().trim()
        val token = prefs.getString("backend_token", "").orEmpty()
        if (endpoint.isBlank()) {
            complete("Boss, secure AI backend abhi configured nahi hai. App Settings mein backend URL aur token daaliye.")
            return
        }
        broadcastState("Asking secure AI backend")
        history += "user" to text
        aiClient.respond(endpoint, token, history.toList()) { result ->
            handler.post {
                result.onSuccess { answer ->
                    history += "assistant" to answer
                    broadcastTranscript("ULTRON: $answer")
                    complete(answer)
                }.onFailure { error ->
                    history.removeLastOrNull()
                    complete("AI service se response nahi mila, Boss. ${error.localizedMessage ?: "Check network"}")
                }
            }
        }
    }

    private fun complete(message: String) {
        broadcastTranscript("ULTRON: $message")
        broadcastState("Success")
        speak(message)
    }

    private fun speak(message: String) {
        destroyRecognizer()
        broadcastState("Speaking")
        tts?.speak(
            message,
            TextToSpeech.QUEUE_FLUSH,
            Bundle(),
            "ultron-${System.currentTimeMillis()}"
        ) ?: run {
            broadcastState("Text-to-speech unavailable")
            broadcastTranscript("ULTRON: $message")
        }
    }

    private fun broadcastState(state: String) {
        sendBroadcast(Intent(ACTION_STATE).apply {
            setPackage(packageName)
            putExtra(EXTRA_STATE, state)
        })
        updateNotification(state)
    }

    private fun broadcastTranscript(text: String) {
        sendBroadcast(Intent(ACTION_TRANSCRIPT).apply {
            setPackage(packageName)
            putExtra(EXTRA_TRANSCRIPT, text)
        })
    }

    private fun destroyRecognizer() {
        recognizer?.let {
            runCatching { it.cancel() }
            it.destroy()
        }
        recognizer = null
    }

    private fun speechError(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission denied"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition network error"
        SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer busy"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected"
        else -> "Speech recognition error $error"
    }

    companion object {
        const val PREFS = "ultron"
        const val ACTION_STATE = "com.ultron.assistant.STATE"
        const val ACTION_TRANSCRIPT = "com.ultron.assistant.TRANSCRIPT"
        const val EXTRA_STATE = "state"
        const val EXTRA_TRANSCRIPT = "transcript"
        const val ACTION_STOP = "com.ultron.assistant.STOP"
        private const val CHANNEL_ID = "ultron_voice"
        private const val NOTIFICATION_ID = 4401
    }
}
