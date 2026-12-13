package com.ultron.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.net.Uri
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private lateinit var status: TextView
    private lateinit var transcript: TextView
    private lateinit var input: EditText
    private lateinit var listenButton: Button
    private lateinit var voiceSwitch: Switch
    private lateinit var retryButton: Button
    private lateinit var tts: TextToSpeech
    private var speechRecognizer: SpeechRecognizer? = null
    private var voiceMode = false
    private lateinit var serviceReceiver: BroadcastReceiver
    private val history = mutableListOf<Pair<String, String>>()
    private val aiClient = AiClient()
    private val prefs by lazy { getSharedPreferences("ultron", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        buildUi()
        registerServiceReceiver()
        showMessage("ULTRON online. Text commands work anytime; voice is foreground-only.")
        if (prefs.getBoolean("voice_mode", false)) {
            voiceSwitch.isChecked = true
            startWakeService()
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24, 28, 24, 20)
            setBackgroundColor(0xFF090B10.toInt())
        }
        val title = TextView(this).apply {
            text = "U L T R O N   //   AI"
            textSize = 23f
            setTextColor(0xFFFF4557.toInt())
            gravity = Gravity.CENTER
        }
        status = TextView(this).apply {
            text = "READY"
            textSize = 13f
            setTextColor(0xFF8A96A8.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 16)
        }
        val core = TextView(this).apply {
            text = "◉"
            textSize = 74f
            setTextColor(0xFFFF3448.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 8)
        }
        voiceSwitch = Switch(this).apply {
            text = "Voice Mode OFF"
            setTextColor(0xFFE7EAF0.toInt())
            setOnCheckedChangeListener { _, enabled ->
                voiceMode = enabled
                text = if (enabled) "Voice Mode ON" else "Voice Mode OFF"
                listenButton.isEnabled = enabled
                if (!enabled) {
                    stopListening()
                    stopWakeService()
                } else {
                    startWakeService()
                }
                setStatus(if (enabled) "VOICE READY — tap microphone to listen" else "TEXT AND VOICE CONTROLS READY")
            }
        }
        listenButton = Button(this).apply {
            text = "🎙  Start Listening"
            isEnabled = false
            setOnClickListener { startListening() }
        }
        val stopButton = Button(this).apply {
            text = "Stop Listening"
            setOnClickListener {
                stopListening()
                setStatus("LISTENING STOPPED")
            }
        }
        val historyScroll = ScrollView(this).apply {
            addView(TextView(this@MainActivity).also { transcript = it })
        }
        transcript.apply {
            textSize = 15f
            setTextColor(0xFFDCE2EC.toInt())
            setPadding(12, 12, 12, 12)
        }
        val historyParams = LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = 10
            bottomMargin = 8
        }
        input = EditText(this).apply {
            hint = "Ask ULTRON anything..."
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEND
            setTextColor(0xFFE7EAF0.toInt())
            setHintTextColor(0xFF788395.toInt())
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEND) {
                    submitText()
                    true
                } else false
            }
        }
        val send = Button(this).apply {
            text = "Send"
            setOnClickListener { submitText() }
        }
        retryButton = Button(this).apply {
            text = "Retry AI request"
            visibility = android.view.View.GONE
            setOnClickListener {
                val failed = lastFailedAiQuery ?: return@setOnClickListener
                visibility = android.view.View.GONE
                askAi(failed)
            }
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(send, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Button(this@MainActivity).apply {
                text = "Settings / Help"
                setOnClickListener { showSettings() }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(title)
        root.addView(status)
        root.addView(core)
        root.addView(voiceSwitch)
        root.addView(listenButton, LinearLayout.LayoutParams(-1, -2))
        root.addView(stopButton, LinearLayout.LayoutParams(-1, -2))
        root.addView(historyScroll, historyParams)
        root.addView(input, LinearLayout.LayoutParams(-1, -2))
        root.addView(retryButton, LinearLayout.LayoutParams(-1, -2))
        root.addView(actions, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    private fun submitText() {
        val text = input.text.toString().trim()
        if (text.isBlank()) {
            setStatus("Enter a command first")
            input.error = "Command cannot be empty"
            return
        }
        input.setText("")
        processCommand(text)
    }

    private fun startListening() {
        stopWakeService()
        if (!voiceMode) {
            setStatus("Turn Voice Mode ON before listening")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            setStatus("Speech recognition unavailable on this device")
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            explainAndRequestMicrophone()
            return
        }
        stopListening()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).also { recognizer ->
            recognizer.setRecognitionListener(object : android.speech.RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = setStatus("LISTENING — microphone active")
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = setStatus("PROCESSING SPEECH…")
                override fun onError(error: Int) {
                    setStatus("Speech error: ${speechError(error)}")
                    stopListening()
                }
                override fun onResults(results: Bundle?) {
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    stopListening()
                    if (spoken.isBlank()) setStatus("No speech recognized")
                    else processCommand(spoken)
                }
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            }
            recognizer.startListening(intent)
        }
        setStatus("Starting microphone…")
    }

    private fun stopListening() {
        speechRecognizer?.let {
            runCatching { it.cancel() }
            it.destroy()
        }
        speechRecognizer = null
        if (::listenButton.isInitialized) listenButton.text = "🎙  Start Listening"
    }

    private fun processCommand(raw: String) {
        val command = raw.trim()
        if (command.isEmpty()) {
            setStatus("Command cannot be empty")
            return
        }
        showMessage("Boss: $command")
        when (val parsed = CommandParser.parse(command)) {
            AssistantCommand.WakeWord -> {
                showMessage("ULTRON: Yes Boss, kya kaam hai?")
                speak("Yes Boss, kya kaam hai?")
            }
            AssistantCommand.StopAssistant -> {
                stopWakeService()
                voiceSwitch.isChecked = false
                complete("Theek hai, Boss. ULTRON listening band.")
            }
            AssistantCommand.ReadNotifications -> {
                val latest = UltronNotificationService.latest(this)
                complete(
                    if (latest.isBlank()) "Boss, koi nayi notification available nahi hai. Notification access Settings mein enable karein."
                    else "Latest notifications: $latest"
                )
            }
            is AssistantCommand.PlayMedia -> playMedia(parsed.query)
            AssistantCommand.PauseMedia -> sendMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE)
            AssistantCommand.ResumeMedia -> sendMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY)
            AssistantCommand.BatteryStatus -> {
                val batteryManager = getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
                val level = batteryManager.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
                complete("Battery $level percent hai, Boss.")
            }
            AssistantCommand.OpenCamera -> launch(
                Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE),
                "Opening Camera"
            )
            is AssistantCommand.OpenApp -> executeOpenApp(parsed.name)
            AssistantCommand.OpenSettings -> launch(Intent(Settings.ACTION_SETTINGS), "Opening Android Settings")
            AssistantCommand.ReadDateTime -> {
                val result = DateFormat.getDateTimeInstance(DateFormat.FULL, DateFormat.SHORT).format(Date())
                complete("Abhi $result hai, Boss.")
            }
            is AssistantCommand.SearchWeb -> launch(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=${Uri.encode(parsed.query)}")),
                "Searching the web for ${parsed.query}"
            )
            is AssistantCommand.SaveNote -> {
                val notes = prefs.getString("notes", "").orEmpty()
                val saved = prefs.edit().putString("notes", (notes + "\n" + parsed.note).trim()).commit()
                if (saved) complete("Note saved on this device.")
                else {
                    setStatus("Could not save note")
                    showMessage("Error: Note could not be saved to this device.")
                }
            }
            is AssistantCommand.SetAlarm -> launch(
                Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, parsed.hour)
                    .putExtra(AlarmClock.EXTRA_MINUTES, parsed.minute).putExtra(AlarmClock.EXTRA_MESSAGE, "ULTRON alarm"),
                "Opening the alarm confirmation in Clock"
            )
            is AssistantCommand.CreateReminder -> launch(
                Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.Events.TITLE, parsed.text)
                    .putExtra(CalendarContract.Events.DESCRIPTION, "Created with ULTRON AI"),
                "Opening Calendar to review and save your reminder"
            )
            is AssistantCommand.Dial -> {
                if (parsed.number.isBlank()) complete("Please provide a phone number.")
                else launch(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(parsed.number)}")), "Opening the dialer for your review")
            }
            is AssistantCommand.DraftMessage -> draftMessage(parsed)
            is AssistantCommand.Share -> share(parsed.text)
            AssistantCommand.Unsupported -> askAi(command)
        }
    }

    private fun playMedia(query: String) {
        val packageName = listOf(
            "com.google.android.apps.youtube.music",
            "com.spotify.music"
        ).firstOrNull {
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
                putExtra(android.provider.MediaStore.EXTRA_MEDIA_TITLE, query)
                putExtra(android.provider.MediaStore.EXTRA_MEDIA_PLAYLIST, query)
            }
            try {
                startActivity(intent)
                complete("$query ko media app mein play karne ki request di, Boss.")
                return
            } catch (_: Exception) {
            }
        }
        launch(
            Intent(Intent.ACTION_VIEW, Uri.parse(
                "https://www.youtube.com/results?search_query=${Uri.encode(query)}"
            )),
            "Opening music search for $query"
        )
    }

    private fun sendMediaKey(keyCode: Int) {
        val intent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
            putExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, keyCode))
        }
        sendOrderedBroadcast(intent, null)
        complete("Media playback command bhej di, Boss.")
    }

    private fun executeOpenApp(name: String) {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val match = packageManager.queryIntentActivities(launcher, 0).firstOrNull {
            it.loadLabel(packageManager).toString().contains(name, ignoreCase = true)
        }
        val intent = match?.let { packageManager.getLaunchIntentForPackage(it.activityInfo.packageName) }
        if (match == null || intent == null) complete("I couldn't find an installed app named \"$name\".")
        else launch(intent, "Opening ${match.loadLabel(packageManager)}")
    }

    private fun draftMessage(command: AssistantCommand.DraftMessage) {
        if (command.whatsapp) {
            val phone = command.recipient.filter(Char::isDigit)
            val intent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://wa.me/$phone?text=${Uri.encode(command.message)}")
            )
            if (phone.isBlank()) complete("Please provide a phone number for the WhatsApp draft.")
            else launch(intent, "Opening WhatsApp to review your draft; send it yourself")
        } else {
            if (command.recipient.none(Char::isDigit)) {
                complete("For an SMS draft, provide a phone number; contact-name lookup isn't enabled.")
                return
            }
            val intent = Intent(
                Intent.ACTION_SENDTO,
                Uri.parse("smsto:${Uri.encode(command.recipient)}")
            ).putExtra("sms_body", command.message)
            launch(intent, "Opening an SMS draft — review and send it yourself")
        }
    }

    private fun share(text: String) {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        launch(Intent.createChooser(intent, "Share with…"), "Opening Android share options")
    }

    private fun launch(intent: Intent, message: String) {
        try {
            startActivity(intent)
            complete(message)
        } catch (_: ActivityNotFoundException) {
            complete("No compatible app is available for that action.")
        } catch (e: SecurityException) {
            complete("Android blocked this action: ${e.localizedMessage ?: "permission required"}")
        }
    }

    private fun askAi(userText: String) {
        val endpoint = prefs.getString("backend_url", "").orEmpty().trim()
        if (endpoint.isBlank()) {
            complete("That phone action isn't supported yet. For general questions, configure your secure AI backend in Settings / Help.")
            return
        }
        setStatus("PROCESSING — contacting secure AI backend")
        lastFailedAiQuery = userText
        history += "user" to userText
        val clientToken = prefs.getString("backend_token", "").orEmpty()
        aiClient.respond(endpoint, clientToken, history.toList()) { result ->
            runOnUiThread {
                result.onSuccess { answer ->
                    lastFailedAiQuery = null
                    history += "assistant" to answer
                    showMessage("ULTRON: $answer")
                    setStatus("SUCCESS")
                    speak(answer)
                }.onFailure { error ->
                    history.removeLastOrNull()
                    setStatus("AI unavailable — ${error.localizedMessage ?: "network error"}. Check the backend and retry.")
                    showMessage("Error: AI service unavailable. ${error.localizedMessage ?: "Check network and backend URL, then retry."}")
                    retryButton.visibility = android.view.View.VISIBLE
                }
            }
        }
    }

    private fun complete(message: String) {
        setStatus("SUCCESS")
        showMessage("ULTRON: $message")
        speak(message)
    }

    private fun showMessage(message: String) {
        transcript.append("$message\n\n")
    }

    private fun registerServiceReceiver() {
        serviceReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    WakeAssistantService.ACTION_STATE ->
                        intent.getStringExtra(WakeAssistantService.EXTRA_STATE)?.let(::setStatus)
                    WakeAssistantService.ACTION_TRANSCRIPT ->
                        intent.getStringExtra(WakeAssistantService.EXTRA_TRANSCRIPT)?.let(::showMessage)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(WakeAssistantService.ACTION_STATE)
            addAction(WakeAssistantService.ACTION_TRANSCRIPT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(serviceReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(serviceReceiver, filter)
        }
    }

    private fun startWakeService() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            explainAndRequestMicrophone()
            voiceSwitch.isChecked = false
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
        val intent = Intent(this, WakeAssistantService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        setStatus("VOICE ASSISTANT STARTING")
    }

    private fun stopWakeService() {
        stopService(Intent(this, WakeAssistantService::class.java))
        prefs.edit().putBoolean("voice_mode", false).apply()
    }

    private fun setStatus(message: String) {
        if (::status.isInitialized) status.text = message.uppercase(Locale.ROOT)
    }

    private fun speak(message: String) {
        if (::tts.isInitialized) tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, "ultron-${System.currentTimeMillis()}")
    }

    private fun showSettings() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 8, 24, 0)
        }
        val endpoint = EditText(this).apply {
            hint = "Secure backend URL (e.g. https://your-server)"
            setSingleLine(true)
            setText(prefs.getString("backend_url", ""))
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val clientToken = EditText(this).apply {
            hint = "Backend access token (not the provider API key)"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString("backend_token", ""))
        }
        layout.addView(TextView(this).apply {
            text = "AI backend URL and access token. The provider API key stays on your server. Voice uses the Android speech service, foreground only."
        })
        layout.addView(endpoint)
        layout.addView(clientToken)
        layout.addView(Button(this).apply {
            text = "Notification access / Messages"
            setOnClickListener {
                startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
            }
        })
        layout.addView(Button(this).apply {
            text = "Clear chat and saved notes"
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setMessage("Delete this chat and all locally saved notes?")
                    .setPositiveButton("Delete") { _, _ ->
                        history.clear()
                        prefs.edit().remove("notes").apply()
                        transcript.text = ""
                        setStatus("LOCAL CHAT AND NOTES CLEARED")
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        })
        AlertDialog.Builder(this)
            .setTitle("ULTRON Settings & Help")
            .setView(layout)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit().putString("backend_url", endpoint.text.toString().trim()).apply()
                prefs.edit().putString("backend_token", clientToken.text.toString().trim()).apply()
                complete("Backend address saved on this device.")
            }
            .setNeutralButton("Microphone permission") { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == REQUEST_AUDIO) {
            if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) startWakeService()
            else {
                prefs.edit().putBoolean("asked_audio", true).apply()
                voiceSwitch.isChecked = false
                setStatus("Microphone permission denied — enable it in Android App Settings")
                if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                    Toast.makeText(this, "Microphone access is required for voice input. Enable it in App info > Permissions.", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, "Microphone access is only used when you tap Start Listening.", Toast.LENGTH_LONG).show()
                }
            }
        }
        if (requestCode == REQUEST_NOTIFICATIONS) {
            if (results.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
                setStatus("Voice works, but background notification permission was denied")
            }
        }
    }

    private fun explainAndRequestMicrophone() {
        val previouslyAsked = prefs.getBoolean("asked_audio", false)
        if (previouslyAsked && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            AlertDialog.Builder(this)
                .setMessage("Microphone permission is disabled. Enable it in Android App info > Permissions to use voice input.")
                .setPositiveButton("Open App Settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setMessage("ULTRON uses the microphone only after you tap Start Listening, to turn your speech into a command. It does not listen in the background.")
            .setPositiveButton("Continue") { _, _ ->
                prefs.edit().putBoolean("asked_audio", true).apply()
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_AUDIO)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onInit(statusCode: Int) {
        if (statusCode == TextToSpeech.SUCCESS) {
            val result = tts.setLanguage(Locale.getDefault())
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                setStatus("TTS language unavailable; text responses remain enabled")
            }
        } else setStatus("Text-to-speech unavailable; text responses remain enabled")
    }

    override fun onDestroy() {
        stopListening()
        if (::tts.isInitialized) tts.shutdown()
        if (::serviceReceiver.isInitialized) unregisterReceiver(serviceReceiver)
        super.onDestroy()
    }

    private fun speechError(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "audio capture failed"
        SpeechRecognizer.ERROR_CLIENT -> "recognizer stopped"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "microphone permission denied"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "speech service network error"
        SpeechRecognizer.ERROR_NO_MATCH -> "no speech recognized"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "recognizer busy"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "no speech detected"
        else -> "code $error"
    }

    companion object {
        private const val REQUEST_AUDIO = 10
        private const val REQUEST_NOTIFICATIONS = 11
    }

    private var lastFailedAiQuery: String? = null
}
