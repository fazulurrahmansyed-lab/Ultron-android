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

    private var isShehzadaSessionActive = false
    private var isWaitingForChatMessage = false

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
            isShehzadaSessionActive = true
            speak("Ji Shehzada, main tayar hoon. Apna step-by-step command bolein.")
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
            statusText.text = "ULTRON Locked — 'Hello Ultron, Shehzada is here' bolein"
        } else {
            statusText.text = "TTS init error ($status)"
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
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 303)
        }
    }

    private fun setupSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            statusText.text = "Speech recognition unavailable"
            return
        }

        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    statusText.text = when {
                        isWaitingForChatMessage -> "Chat message sun raha hoon... jo bhejna hai bolein"
                        isShehzadaSessionActive -> "Shehzada command sun raha hoon..."
                        else -> "Wake phrase ka intezar: 'Hello Ultron, Shehzada idhar'"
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
                        if (!isFinishing && !isDestroyed && !isTtsSpeaking()) {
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
                        handleSpokenText(spoken)
                    }
                    mainHandler.postDelayed({
                        if (!isFinishing && !isDestroyed && !isTtsSpeaking()) {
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

    private fun handleSpokenText(spoken: String) {
        val lower = spoken.lowercase(Locale.ROOT).trim()

        if (lower.contains("receive call ultron receive call") ||
            (lower.contains("receive call") && lower.contains("ultron"))
        ) {
            answerIncomingCall()
            return
        }

        val hasHelloUltron = lower.contains("hello ultron") || lower.contains("hello ulton")
        val hasShehzadaIdhar = lower.contains("shehzada idhar") || lower.contains("shehzada")

        if (!isShehzadaSessionActive) {
            if (hasHelloUltron && hasShehzadaIdhar) {
                isShehzadaSessionActive = true
                speak("Ji Shehzada, main pehchan gaya. Aap kya karna chahte hain?")
            } else {
                statusText.text = "Sirf Shehzada ke wake phrase par active hoga"
            }
            return
        }

        if (isWaitingForChatMessage) {
            val msgToSend = spoken.trim()
            if (msgToSend.isNotEmpty()) {
                isWaitingForChatMessage = false
                UltronAccessibilityService.sendWhatsAppMessageNow(msgToSend) { doneReply ->
                    speak(doneReply)
                }
            }
            return
        }

        val contact = extractWhatsAppChatContact(spoken)
        if (contact != null) {
            isWaitingForChatMessage = false
            UltronAccessibilityService.startWhatsAppChatStep(contact) { readyContact ->
                isWaitingForChatMessage = true
                speak(
                    "Ji Shehzada main WhatsApp khol chuka hoon aur $readyContact friend ki chatting mein main ready hoon. Aap kya bolna kya bhejna chahte ho?"
                )
            }
            speak("Ji Shehzada, WhatsApp khol kar $contact ki chat mein ja raha hoon.", autoListen = false) {
                launchPackage("com.whatsapp", "WhatsApp")
            }
            return
        }

        if (lower.contains("youtube") && lower.contains("like")) {
            UltronAccessibilityService.startYouTubeLike { doneReply ->
                speak(doneReply)
            }
            speak("Ji Shehzada, YouTube video like kar raha hoon.", autoListen = false) {
                launchPackage("com.google.android.youtube", "YouTube")
            }
            return
        }

        val ytQuery = extractYouTubeSearch(spoken)
        if (ytQuery != null) {
            UltronAccessibilityService.startYouTubeSearch(ytQuery) { doneReply ->
                speak(doneReply)
            }
            speak("Ji Shehzada, YouTube par $ytQuery search kar raha hoon.", autoListen = false) {
                launchPackage("com.google.android.youtube", "YouTube")
            }
            return
        }

        when {
            lower.contains("whatsapp") -> {
                speak("Ji Shehzada, WhatsApp khol raha hoon.", autoListen = false) {
                    launchPackage("com.whatsapp", "WhatsApp")
                }
            }
            lower.contains("youtube") -> {
                speak("Ji Shehzada, YouTube khol raha hoon.", autoListen = false) {
                    launchPackage("com.google.android.youtube", "YouTube")
                }
            }
            lower.contains("instagram") || lower.contains("insta") -> {
                speak("Ji Shehzada, Instagram khol raha hoon.", autoListen = false) {
                    launchPackage("com.instagram.android", "Instagram")
                }
            }
        }
    }

    private fun extractWhatsAppChatContact(spoken: String): String? {
        val lower = spoken.lowercase(Locale.ROOT)
        if (!lower.contains("whatsapp") && !lower.contains("chat") && !lower.contains("rizwan")) {
            return null
        }

        val nameMatch = Regex(
            "(?:friend\\s+)?([A-Za-z0-9_]+)\\s+(?:ki\\s+)?(?:chat|chatting|message|msg)",
            RegexOption.IGNORE_CASE
        ).find(spoken)

        if (nameMatch != null) {
            val candidate = nameMatch.groupValues[1].trim()
            val blocked = setOf("whatsapp", "mera", "mere", "uska", "uski", "open", "kholo", "khol")
            if (candidate.lowercase(Locale.ROOT) !in blocked) {
                return candidate
            }
        }

        if (lower.contains("rizwan")) return "Rizwan"
        return null
    }

    private fun extractYouTubeSearch(spoken: String): String? {
        val lower = spoken.lowercase(Locale.ROOT)
        if (!lower.contains("youtube") && !lower.contains("search")) return null

        val match = Regex("(?:search|dhundo|chalao|play)\\s+(.+)", RegexOption.IGNORE_CASE).find(spoken)
        val raw = match?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (raw.isEmpty()) return null

        return raw.replace(Regex("\\b(youtube mein|on youtube|youtube par|bolte hi|search karo)\\b", RegexOption.IGNORE_CASE), "")
            .trim()
            .takeIf { it.isNotEmpty() }
    }

    private fun answerIncomingCall() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS)
                == PackageManager.PERMISSION_GRANTED
            ) {
                val tm = getSystemService(TELECOM_SERVICE) as TelecomManager
                try {
                    @Suppress("MissingPermission")
                    tm.acceptRingingCall()
                    speak("Ji Shehzada, call receive kar raha hoon.")
                } catch (_: Exception) {
                    speak("Shehzada, is phone ka Android system call receive karne se rok raha hai.")
                }
            } else {
                requestPermissionsIfNeeded()
                speak("Shehzada, pehle phone call ki permission allow karein.")
            }
        } else {
            speak("Shehzada, call receive karne ke liye Android 8 ya us se upar ka version chahiye.")
        }
    }

    private fun launchPackage(pkg: String, label: String) {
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

        val utteranceId = "ULTRON_UTTERANCE_${System.currentTimeMillis()}"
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
                        if (autoListen) {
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
                        if (autoListen) {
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
            if (autoListen) {
                startListening()
            }
        }
    }

    private fun startListening() {
        if (isListening || speechRecognizer == null || isTtsSpeaking()) return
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
            if (!isTtsSpeaking()) {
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
        releaseFocusAfterTts()
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
