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
import android.telecom.TelecomManager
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

        requestPermissionsIfNeeded()

        tts = TextToSpeech(this, this)
        setupSpeechRecognizer()

        listenButton.setOnClickListener {
            if (!isDictationMode) {
                startWakeGreeting()
            } else {
                processDictatedBuffer()
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val usRes = tts?.setLanguage(Locale.US)
            if (usRes == TextToSpeech.LANG_MISSING_DATA || usRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.language = Locale.UK
            }

            selectClearMaleVoice()
            tts?.setSpeechRate(1.0f)
            tts?.setPitch(0.94f)
            isTtsReady = true
            statusText.text = "ULTRON Online — Command bolein ya 'Hello' kahein"
        } else {
            statusText.text = "TTS initialization failed ($status)"
        }
    }

    private fun selectClearMaleVoice() {
        val voices: Set<Voice> = tts?.voices ?: return
        if (voices.isEmpty()) return

        val maleHints = listOf("male", "-m-", "_m_", "m01", "m02", "m03", "m04", "man")

        val localEnglishMale = voices.firstOrNull { v ->
            val n = v.name.lowercase(Locale.ROOT)
            val isEn = v.locale.language.equals("en", ignoreCase = true)
            isEn && maleHints.any { n.contains(it) } && !v.isNetworkConnectionRequired
        }

        val anyMale = localEnglishMale ?: voices.firstOrNull { v ->
            val n = v.name.lowercase(Locale.ROOT)
            maleHints.any { n.contains(it) } && !v.isNetworkConnectionRequired
        } ?: voices.firstOrNull { v ->
            val n = v.name.lowercase(Locale.ROOT)
            maleHints.any { n.contains(it) }
        }

        if (anyMale != null) {
            tts?.voice = anyMale
        }
    }

    private fun requestPermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 202)
        }
    }

    private fun setupSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            statusText.text = "Speech recognition unavailable on this device"
            return
        }

        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    statusText.text = if (isDictationMode) {
                        "Message sun raha hoon... 'message bhej do' ya 'okay' bolein"
                    } else {
                        "Sun raha hoon... 'Hello' ya command bolein"
                    }
                }

                override fun onBeginningOfSpeech() {
                    statusText.text = "Awaaz sun raha hoon..."
                }

                override fun onRmsChanged(rmsdB: Float) {}

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    isListening = false
                }

                override fun onError(error: Int) {
                    isListening = false
                    mainHandler.postDelayed({
                        if (!isFinishing && !isDestroyed && !isTtsSpeaking() && appQueue.isEmpty()) {
                            startListening()
                        }
                    }, 450)
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()?.trim().orEmpty()
                    if (spoken.isNotEmpty()) {
                        transcriptText.text = spoken
                        handleCommand(spoken)
                    }
                    mainHandler.postDelayed({
                        if (!isFinishing && !isDestroyed && !isTtsSpeaking() && appQueue.isEmpty()) {
                            startListening()
                        }
                    }, 300)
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
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) < (maxVol * 0.45).toInt()) {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, (maxVol * 0.8).toInt().coerceAtLeast(1), 0)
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

    private fun speak(text: String, autoListen: Boolean = true, onComplete: (() -> Unit)? = null) {
        stopListening()
        requestFocusForTts()

        val utteranceId = "ULTRON_MSG_${System.currentTimeMillis()}"
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {
                mainHandler.post {
                    statusText.text = "ULTRON: $text"
                }
            }

            override fun onDone(id: String?) {
                if (id == utteranceId) {
                    mainHandler.post {
                        releaseFocusAfterTts()
                        onComplete?.invoke()
                        if (autoListen && appQueue.isEmpty()) {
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
                        onComplete?.invoke()
                        if (autoListen && appQueue.isEmpty()) {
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
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
        } else {
            releaseFocusAfterTts()
            onComplete?.invoke()
            if (autoListen && appQueue.isEmpty()) {
                startListening()
            }
        }
    }

    private fun startWakeGreeting() {
        isDictationMode = true
        dictatedChunks.clear()
        transcriptText.text = ""
        speak("Ji Shehzada, main tayar hoon. Apna command ya message bolein.")
    }

    private fun handleCommand(spoken: String) {
        val lower = spoken.lowercase(Locale.ROOT).trim()

        if (lower.contains("call receive") || lower.contains("receive call") || lower.contains("answer call")) {
            attemptAnswerCall()
            return
        }

        if (lower.contains("youtube") && lower.contains("like")) {
            UltronAccessibilityService.queueYouTubeLike()
            speak("YouTube video like kar raha hoon.", autoListen = false) {
                launchApp("com.google.android.youtube", "YouTube")
            }
            return
        }

        val ytQuery = extractYouTubeSearchQuery(spoken)
        if (ytQuery != null) {
            UltronAccessibilityService.queueYouTubeSearch(ytQuery)
            speak("YouTube par $ytQuery search kar raha hoon.", autoListen = false) {
                launchApp("com.google.android.youtube", "YouTube")
            }
            return
        }

        val waParsed = extractDirectMessage(spoken, platform = "whatsapp")
        if (waParsed != null) {
            val (name, body) = waParsed
            isDictationMode = false
            dictatedChunks.clear()
            triggerWhatsAppSend(name, body)
            return
        }

        val igParsed = extractDirectMessage(spoken, platform = "instagram")
        if (igParsed != null) {
            val (name, body) = igParsed
            isDictationMode = false
            dictatedChunks.clear()
            UltronAccessibilityService.queueInstagramMessage(name, body)
            speak("Instagram par $name ko message bhej raha hoon.", autoListen = false) {
                launchApp("com.instagram.android", "Instagram")
            }
            return
        }

        val apps = extractAppSequence(lower)
        if (apps.isNotEmpty()) {
            startAppSequence(apps)
            return
        }

        if (!isDictationMode) {
            if (lower.contains("hello") || lower.contains("hi") || lower.contains("ultron")) {
                startWakeGreeting()
            }
            return
        }

        val triggerSend = lower.contains("message bhej do") ||
            lower.contains("bhej do") ||
            lower.endsWith("okay") ||
            lower.endsWith("ok") ||
            lower.endsWith("send")

        val cleaned = spoken
            .replace(Regex("\\b(message bhej do|bhej do|okay|ok|send)\\b", RegexOption.IGNORE_CASE), "")
            .trim()

        if (cleaned.isNotEmpty()) {
            dictatedChunks.add(cleaned)
            transcriptText.text = dictatedChunks.joinToString(" ")
        }

        if (triggerSend) {
            processDictatedBuffer()
        }
    }

    private fun processDictatedBuffer() {
        val full = dictatedChunks.joinToString(" ").trim()
        isDictationMode = false
        dictatedChunks.clear()

        if (full.isEmpty()) {
            speak("Koi message sunai nahi diya Shehzada, dobara bolein.")
            return
        }

        val parsed = parseNameAndMessage(full)
        if (parsed == null) {
            speak("Naam aur message saaf nahi sunai diya, dobara bolein.")
            return
        }

        val (recipient, body) = parsed
        triggerWhatsAppSend(recipient, body)
    }

    private fun triggerWhatsAppSend(recipientName: String, messageBody: String) {
        UltronAccessibilityService.queueWhatsAppMessage(recipientName, messageBody)
        speak("WhatsApp par $recipientName ko message bhej raha hoon.", autoListen = false) {
            launchApp("com.whatsapp", "WhatsApp")
        }
    }

    private fun extractYouTubeSearchQuery(spoken: String): String? {
        val lower = spoken.lowercase(Locale.ROOT)
        if (!lower.contains("youtube") && !lower.contains("search")) return null

        val match = Regex("(?:search|dhundo|chalao|play)\\s+(.+)", RegexOption.IGNORE_CASE).find(spoken)
        val raw = match?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (raw.isEmpty()) return null

        return raw.replace(Regex("\\b(youtube mein|on youtube|youtube par|bolte hi|search karo)\\b", RegexOption.IGNORE_CASE), "")
            .trim()
            .takeIf { it.isNotEmpty() }
    }

    private fun extractDirectMessage(spoken: String, platform: String): Pair<String, String>? {
        val lower = spoken.lowercase(Locale.ROOT)
        if (!lower.contains(platform)) return null
        if (!lower.contains("message") && !lower.contains("msg") && !lower.contains("send")) return null

        val afterNamePattern = Regex(
            "(?:friend\\s+)?([A-Za-z0-9_]+)\\s+(?:ko\\s+|to\\s+)?(?:message|msg|send)\\s+(?:daalo|karo|bhejo|do)?\\s*(.+?)(?:\\s+(?:message bhej do|bhej do|okay|ok|send))?$",
            RegexOption.IGNORE_CASE
        ).find(spoken)

        if (afterNamePattern != null) {
            val recipient = afterNamePattern.groupValues[1].trim()
            val body = afterNamePattern.groupValues[2].trim()
            if (recipient.isNotEmpty() && body.isNotEmpty()) {
                return Pair(recipient, body)
            }
        }

        return parseNameAndMessage(spoken)
    }

    private fun parseNameAndMessage(input: String): Pair<String, String>? {
        val cleaned = input
            .replace(Regex("\\b(whatsapp|instagram|open karke|open karo|ko|friend|message daalo|message karo|message bhej do|bhej do|bol ke|okay|ok)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        val parts = cleaned.split(" ", limit = 2)
        if (parts.size < 2 || parts[0].isBlank() || parts[1].isBlank()) return null
        return Pair(parts[0].trim(), parts[1].trim())
    }

    private fun extractAppSequence(lower: String): List<Pair<String, String>> {
        val hasOpenWord = lower.contains("open") || lower.contains("kholo") || lower.contains("khol") || lower.contains("launch")
        val list = mutableListOf<Pair<String, String>>()

        if (lower.contains("whatsapp")) list.add("com.whatsapp" to "WhatsApp")
        if (lower.contains("youtube")) list.add("com.google.android.youtube" to "YouTube")
        if (lower.contains("instagram") || lower.contains("insta")) list.add("com.instagram.android" to "Instagram")
        if (lower.contains("facebook") || lower.contains("fb")) list.add("com.facebook.katana" to "Facebook")

        return if (hasOpenWord || list.size >= 2) list else emptyList()
    }

    private fun startAppSequence(apps: List<Pair<String, String>>) {
        appQueue.clear()
        appQueue.addAll(apps)
        val names = apps.joinToString(", ") { it.second }
        speak("$names khol raha hoon.", autoListen = false) {
            runQueueStep()
        }
    }

    private fun runQueueStep() {
        val next = appQueue.removeFirstOrNull()
        if (next == null) {
            isDictationMode = true
            speak("Apps khul gayin Shehzada. Ab jo message bhejna hai bolein.", autoListen = true)
            return
        }
        launchApp(next.first, next.second)
        mainHandler.postDelayed({ runQueueStep() }, 2200)
    }

    private fun launchApp(pkg: String, label: String) {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            val fallback = packageManager.getLaunchIntentForPackage(pkg)
            if (fallback != null) {
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(fallback)
            } else {
                statusText.text = "$label install nahi hai"
            }
        }
    }

    private fun attemptAnswerCall() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS)
                == PackageManager.PERMISSION_GRANTED
            ) {
                val tm = getSystemService(TELECOM_SERVICE) as TelecomManager
                try {
                    @Suppress("MissingPermission")
                    tm.acceptRingingCall()
                    speak("Call receive kar raha hoon.")
                } catch (_: Exception) {
                    speak("Is device par Android call receive karne se rok raha hai.")
                }
            } else {
                requestPermissionsIfNeeded()
                speak("Pehle phone call permission allow karein.")
            }
        } else {
            speak("Call receive karne ke liye Android 8 ya us se upar chahiye.")
        }
    }

    private fun startListening() {
        if (isListening || speechRecognizer == null || isTtsSpeaking() || appQueue.isNotEmpty()) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }

        try {
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            isListening = false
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
