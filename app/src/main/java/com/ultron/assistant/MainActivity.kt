package com.ultron.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var statusText: TextView
    private lateinit var transcriptText: TextView
    private lateinit var listenButton: Button

    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var isDictationMode = false
    private val dictatedChunks = mutableListOf<String>()
    private val appQueue = ArrayDeque<Pair<String, String>>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var audioFocusRequest: AudioFocusRequest? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        transcriptText = findViewById(R.id.transcriptText)
        listenButton = findViewById(R.id.listenButton)

        requestAudioPermissionIfNeeded()

        tts = TextToSpeech(this, this)
        setupSpeechRecognizer()

        listenButton.setOnClickListener {
            if (!isDictationMode) {
                startWakeGreeting()
            } else {
                finishDictationAndSend()
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val defaultLang = tts?.setLanguage(Locale.getDefault())
            if (defaultLang == TextToSpeech.LANG_MISSING_DATA || defaultLang == TextToSpeech.LANG_NOT_SUPPORTED) {
                val hiLang = tts?.setLanguage(Locale("hi", "IN"))
                if (hiLang == TextToSpeech.LANG_MISSING_DATA || hiLang == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.US)
                }
            }

            selectMaleVoice()
            tts?.setSpeechRate(0.98f)
            tts?.setPitch(0.85f)
            isTtsReady = true
            statusText.text = "ULTRON Ready — 'Hello' ya command bolein"
        } else {
            statusText.text = "TTS init failed (status: $status)"
        }
    }

    private fun selectMaleVoice() {
        val voices: Set<Voice> = tts?.voices ?: return
        if (voices.isEmpty()) return

        val currentLocale = tts?.language ?: Locale.getDefault()
        val maleKeywords = listOf("male", "-m-", "_m_", "m01", "m02", "m03", "m04", "man")

        val sameLangMale = voices.firstOrNull { voice ->
            val nameLower = voice.name.lowercase(Locale.ROOT)
            val langMatch = voice.locale.language.equals(currentLocale.language, ignoreCase = true)
            val isMale = maleKeywords.any { nameLower.contains(it) }
            langMatch && isMale && !voice.isNetworkConnectionRequired
        }

        val anyMale = sameLangMale ?: voices.firstOrNull { voice ->
            val nameLower = voice.name.lowercase(Locale.ROOT)
            maleKeywords.any { nameLower.contains(it) } && !voice.isNetworkConnectionRequired
        } ?: voices.firstOrNull { voice ->
            val nameLower = voice.name.lowercase(Locale.ROOT)
            maleKeywords.any { nameLower.contains(it) }
        }

        if (anyMale != null) {
            tts?.voice = anyMale
        }
    }

    private fun requestAudioPermissionIfNeeded() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                101
            )
        }
    }

    private fun setupSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            statusText.text = "Speech recognition available nahi hai"
            return
        }

        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    statusText.text = if (isDictationMode) {
                        "Dictation on... message bolein ('Okay' / 'Bhej do' se bhejein)"
                    } else {
                        "Sun raha hoon... ('Hello' ya app command bolein)"
                    }
                }

                override fun onBeginningOfSpeech() {
                    statusText.text = "Awaaz sun raha hoon..."
                }

                override fun onRmsChanged(rmsdB: Float) {}

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    isListening = false
                    statusText.text = "Process kar raha hoon..."
                }

                override fun onError(error: Int) {
                    isListening = false
                    val errMsg = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH -> "Kuch samajh nahi aaya, dobara bolein"
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Awaaz ka intezar... dobara bolein"
                        SpeechRecognizer.ERROR_AUDIO -> "Mic audio error"
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network error"
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Mic busy, retry kar raha hoon..."
                        else -> "Mic retry (code: $error)"
                    }
                    statusText.text = errMsg

                    mainHandler.postDelayed({
                        if (!isFinishing && !isDestroyed && !isTtsSpeaking() && appQueue.isEmpty()) {
                            startListening()
                        }
                    }, 500)
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()?.trim().orEmpty()
                    if (spoken.isNotEmpty()) {
                        transcriptText.text = spoken
                        handleSpokenInput(spoken)
                    } else {
                        statusText.text = "Khali result mila, dobara bolein"
                    }

                    mainHandler.postDelayed({
                        if (!isFinishing && !isDestroyed && !isTtsSpeaking() && appQueue.isEmpty()) {
                            startListening()
                        }
                    }, 350)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val partial = matches?.firstOrNull()?.trim().orEmpty()
                    if (partial.isNotEmpty()) {
                        transcriptText.text = partial
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun isTtsSpeaking(): Boolean = tts?.isSpeaking == true

    private fun requestFocusForTts() {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) < (maxVol * 0.4).toInt()) {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, (maxVol * 0.75).toInt().coerceAtLeast(1), 0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attrs)
                .build()
            audioFocusRequest = req
            am.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        }
    }

    private fun releaseFocusAfterTts() {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    }

    private fun speakThenListen(
        message: String,
        autoStartMicAfter: Boolean = true,
        onDone: (() -> Unit)? = null
    ) {
        stopListening()
        requestFocusForTts()

        val utteranceId = "ULTRON_UTTERANCE_${System.currentTimeMillis()}"
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {
                mainHandler.post {
                    statusText.text = "Bol raha hoon: $message"
                }
            }

            override fun onDone(id: String?) {
                if (id == utteranceId) {
                    mainHandler.post {
                        releaseFocusAfterTts()
                        onDone?.invoke()
                        if (autoStartMicAfter && appQueue.isEmpty()) {
                            startListening()
                        }
                    }
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                if (id == utteranceId) {
                    mainHandler.post {
                        releaseFocusAfterTts()
                        onDone?.invoke()
                        if (autoStartMicAfter && appQueue.isEmpty()) {
                            startListening()
                        }
                    }
                }
            }
        })

        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }

        if (isTtsReady && tts != null) {
            val res = tts?.speak(message, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
            if (res == TextToSpeech.ERROR) {
                releaseFocusAfterTts()
                onDone?.invoke()
                if (autoStartMicAfter && appQueue.isEmpty()) {
                    startListening()
                }
            }
        } else {
            releaseFocusAfterTts()
            onDone?.invoke()
            if (autoStartMicAfter && appQueue.isEmpty()) {
                startListening()
            }
        }
    }

    private fun startWakeGreeting() {
        isDictationMode = true
        dictatedChunks.clear()
        transcriptText.text = ""
        speakThenListen("Ji boliye Shehzada, aap ki kya madad kar sakta hoon?")
    }

    private fun extractRequestedApps(lower: String): List<Pair<String, String>> {
        val found = mutableListOf<Pair<String, String>>()
        val hasOpenIntent = lower.contains("open") ||
            lower.contains("kholo") ||
            lower.contains("khol") ||
            lower.contains("chalao") ||
            lower.contains("start")

        if (lower.contains("whatsapp")) {
            found.add("com.whatsapp" to "WhatsApp")
        }
        if (lower.contains("youtube")) {
            found.add("com.google.android.youtube" to "YouTube")
        }
        if (lower.contains("instagram") || lower.contains("insta")) {
            found.add("com.instagram.android" to "Instagram")
        }
        if (lower.contains("facebook") || lower.contains("fb")) {
            found.add("com.facebook.katana" to "Facebook")
        }

        return if (hasOpenIntent || found.size >= 2) found else emptyList()
    }

    private fun startAppSequence(apps: List<Pair<String, String>>) {
        appQueue.clear()
        appQueue.addAll(apps)
        dictatedChunks.clear()
        transcriptText.text = ""

        val namesText = apps.joinToString(", ") { it.second }
        speakThenListen("Ji Shehzada, $namesText khol raha hoon.", autoStartMicAfter = false) {
            runNextAppInQueue()
        }
    }

    private fun runNextAppInQueue() {
        val next = appQueue.removeFirstOrNull()
        if (next == null) {
            isDictationMode = true
            speakThenListen("Sab apps khul gayin Shehzada. Ab jo bhi message bolna hai bolein.", autoStartMicAfter = true)
            return
        }

        val (pkg, label) = next
        launchPackage(pkg, label)

        mainHandler.postDelayed({
            runNextAppInQueue()
        }, 2300)
    }

    private fun launchPackage(packageName: String, appLabel: String) {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            setPackage(packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            val fallback = packageManager.getLaunchIntentForPackage(packageName)
            if (fallback != null) {
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(fallback)
            } else {
                statusText.text = "$appLabel install nahi hai"
            }
        }
    }

    private fun handleSpokenInput(spoken: String) {
        val lower = spoken.lowercase(Locale.ROOT).trim()

        val requestedApps = extractRequestedApps(lower)
        if (requestedApps.isNotEmpty()) {
            startAppSequence(requestedApps)
            return
        }

        if (!isDictationMode) {
            if (lower.contains("hello") || lower.contains("hi") || lower.contains("ultron") || lower.contains("hallo")) {
                startWakeGreeting()
            } else {
                statusText.text = "Suna: '$spoken' — 'Hello' ya app command bolein"
            }
            return
        }

        val hasStopCommand = lower.endsWith("okay") ||
            lower.endsWith("ok") ||
            lower.endsWith("bhej do") ||
            lower.endsWith("send") ||
            lower == "okay" ||
            lower == "ok" ||
            lower == "bhej do" ||
            lower == "send"

        val cleanedText = spoken
            .replace(Regex("\\b(okay|ok|bhej do|send)\\b", RegexOption.IGNORE_CASE), "")
            .trim()

        if (cleanedText.isNotEmpty()) {
            dictatedChunks.add(cleanedText)
            transcriptText.text = dictatedChunks.joinToString(" ")
        }

        if (hasStopCommand) {
            finishDictationAndSend()
        }
    }

    private fun finishDictationAndSend() {
        val fullCommand = dictatedChunks.joinToString(" ").trim()
        isDictationMode = false
        dictatedChunks.clear()

        if (fullCommand.isEmpty()) {
            speakThenListen("Shehzada, koi paigham sunai nahi diya. Dobara batayiye.")
            return
        }

        val parsed = parseRecipientAndMessage(fullCommand)
        if (parsed == null) {
            speakThenListen("Shehzada, naam aur paigham wazeh nahi hua. Meherbani karke naam aur message dobara bolein.")
            return
        }

        val (recipientName, messageBody) = parsed
        speakThenListen("$recipientName ko paigham bhej raha hoon.") {
            triggerWhatsAppSend(recipientName, messageBody)
        }
    }

    private fun parseRecipientAndMessage(input: String): Pair<String, String>? {
        val normalized = input.trim()
        val prefixes = listOf("message ", "msg ", "whatsapp ", "send message to ")
        var working = normalized
        for (p in prefixes) {
            if (working.lowercase(Locale.ROOT).startsWith(p)) {
                working = working.substring(p.length).trim()
                break
            }
        }

        if (working.isEmpty()) return null

        val parts = working.split(Regex("\\s+"), limit = 2)
        if (parts.size < 2 || parts[0].isBlank() || parts[1].isBlank()) {
            return null
        }

        return Pair(parts[0].trim(), parts[1].trim())
    }

    private fun triggerWhatsAppSend(recipientName: String, messageBody: String) {
        UltronAccessibilityService.pendingRecipient = recipientName
        UltronAccessibilityService.pendingMessage = messageBody
        UltronAccessibilityService.shouldSendMessage = true

        launchPackage("com.whatsapp", "WhatsApp")
    }

    private fun startListening() {
        if (isListening || speechRecognizer == null || isTtsSpeaking() || appQueue.isNotEmpty()) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            statusText.text = "Mic permission nahi mili"
            return
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }

        try {
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            isListening = false
            statusText.text = "Start listening error: ${e.message}"
        }
    }

    private fun stopListening() {
        try {
            speechRecognizer?.stopListening()
        } catch (_: Exception) {
        }
        isListening = false
    }

    override fun onResume() {
        super.onResume()
        mainHandler.postDelayed({
            if (!isTtsSpeaking() && appQueue.isEmpty()) {
                startListening()
            }
        }, 400)
    }

    override fun onPause() {
        super.onPause()
        stopListening()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        appQueue.clear()
        releaseFocusAfterTts()
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
