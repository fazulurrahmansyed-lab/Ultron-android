package com.ultron.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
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
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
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

    private var isSessionUnlocked = false
    private var waitingPlatform: String? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var audioFocusRequest: AudioFocusRequest? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0B0F19"))
            setPadding(48, 48, 48, 48)
        }

        val titleText = TextView(this).apply {
            text = "ULTRON"
            textSize = 28f
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
        }

        statusText = TextView(this).apply {
            text = "Initializing..."
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 28, 0, 12)
        }

        transcriptText = TextView(this).apply {
            text = ""
            textSize = 14f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 32)
        }

        listenButton = Button(this).apply {
            text = "BOLNA SHURU KAREIN"
            setBackgroundColor(Color.parseColor("#0284C7"))
            setTextColor(Color.WHITE)
            setPadding(48, 24, 48, 24)
        }

        root.addView(titleText)
        root.addView(statusText)
        root.addView(transcriptText)
        root.addView(listenButton)
        setContentView(root)

        requestPermissionsIfNeeded()
        tts = TextToSpeech(this, this)
        setupSpeechRecognizer()

        listenButton.setOnClickListener {
            isSessionUnlocked = true
            speak("Ji Shehzada, main ready hoon. Bataiye ab kya karna hai?")
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val usRes = tts?.setLanguage(Locale.US)
            if (usRes == TextToSpeech.LANG_MISSING_DATA || usRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                val gbRes = tts?.setLanguage(Locale.UK)
                if (gbRes == TextToSpeech.LANG_MISSING_DATA || gbRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.language = Locale("en", "IN")
                }
            }

            selectClearMaleVoice()
            tts?.setSpeechRate(0.94f)
            tts?.setPitch(0.78f)
            isTtsReady = true
            statusText.text = "ULTRON Ready — 'Shehzada is here' bolein"
        } else {
            statusText.text = "TTS error ($status)"
        }
    }

    private fun selectClearMaleVoice() {
        val voices: Set<Voice> = tts?.voices ?: return
        if (voices.isEmpty()) return

        val femaleWords = listOf(
            "female", "-f-", "_f_", "f01", "f02", "f03", "f04", "f05",
            "woman", "girl", "samantha", "karen", "moira", "tessa", "victoria"
        )
        val maleWords = listOf(
            "male", "-m-", "_m_", "m01", "m02", "m03", "m04", "m05",
            "man", "guy", "daniel", "arthur", "rishi", "prabhat"
        )

        val best = voices
            .filterNot { v ->
                val n = v.name.lowercase(Locale.ROOT)
                femaleWords.any { n.contains(it) }
            }
            .maxByOrNull { v ->
                val n = v.name.lowercase(Locale.ROOT)
                val lang = v.locale.language.lowercase(Locale.ROOT)
                var score = 0
                if (lang == "en") score += 25
                if (!v.isNetworkConnectionRequired) score += 20
                if (maleWords.any { n.contains(it) }) score += 30
                if (v.quality == Voice.QUALITY_VERY_HIGH) score += 15
                else if (v.quality == Voice.QUALITY_HIGH) score += 10
                score
            }

        if (best != null) {
            tts?.voice = best
        }
    }

    private fun requestPermissionsIfNeeded() {
        val perms = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            perms.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            perms.add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        if (perms.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, perms.toTypedArray(), 404)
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
                    statusText.text = when {
                        waitingPlatform != null -> "Message sun raha hoon... jo bhejna hai bolein"
                        isSessionUnlocked -> "Shehzada sun raha hoon... command bolein"
                        else -> "Wake phrase bolein: 'Shehzada is here'"
                    }
                }

                override fun onBeginningOfSpeech() {
                    statusText.text = "Awaaz aa rahi hai..."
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
                    }, 500)
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()?.trim().orEmpty()
                    if (spoken.isNotEmpty()) {
                        transcriptText.text = spoken
                        processVoiceCommand(spoken)
                    }
                    mainHandler.postDelayed({
                        if (!isFinishing && !isDestroyed && !isTtsSpeaking()) {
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

    private fun startListening() {
        if (isFinishing || isDestroyed || isListening || isTtsSpeaking()) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (speechRecognizer == null) {
            setupSpeechRecognizer()
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        try {
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            isListening = false
        }
    }

    private fun stopListening() {
        isListening = false
        try {
            speechRecognizer?.stopListening()
        } catch (_: Exception) {
        }
    }

    private fun processVoiceCommand(spoken: String) {
        val lower = spoken.lowercase(Locale.ROOT).trim()

        if (lower.contains("receive call") || lower.contains("call receive") || lower.contains("answer call")) {
            handleCallAction(accept = true)
            return
        }
        if (lower.contains("reject call") || lower.contains("call reject") || lower.contains("decline call") || lower.contains("cut call")) {
            handleCallAction(accept = false)
            return
        }

        val wakeMatched = lower.contains("shehzada is here") ||
            lower.contains("shehzada idhar") ||
            lower.contains("hello ultron")

        if (!isSessionUnlocked) {
            if (wakeMatched) {
                isSessionUnlocked = true
                speak("Ji Shehzada, main aa gaya. Bataiye ab kya karna hai?")
            } else {
                statusText.text = "'Shehzada is here' bol kar activate karein"
            }
            return
        }

        val activePlatform = waitingPlatform
        if (activePlatform != null) {
            val msg = spoken.trim()
            if (msg.isNotEmpty()) {
                waitingPlatform = null
                if (activePlatform == "instagram") {
                    UltronAccessibilityService.sendInstagramText(msg) { reply ->
                        speak(reply)
                    }
                } else {
                    UltronAccessibilityService.sendWhatsAppText(msg) { reply ->
                        speak(reply)
                    }
                }
            }
            return
        }

        val igPerson = extractChatContact(spoken, "instagram")
        if (igPerson != null) {
            waitingPlatform = null
            UltronAccessibilityService.prepareInstagramChat(igPerson) { appLabel, contact ->
                waitingPlatform = "instagram"
                speak(
                    "Ji Shehzada main $appLabel khol chuka hoon aur $contact friend ki chatting mein main ready hoon. Aap kya bolna kya bhejna chahte ho?"
                )
            }
            speak("Ji Shehzada, Instagram khol kar $igPerson ki chat mein ja raha hoon.", autoListen = false) {
                openApp("com.instagram.android", "Instagram")
            }
            return
        }

        val waPerson = extractChatContact(spoken, "whatsapp")
        if (waPerson != null) {
            waitingPlatform = null
            UltronAccessibilityService.prepareWhatsAppChat(waPerson) { appLabel, contact ->
                waitingPlatform = "whatsapp"
                speak(
                    "Ji Shehzada main $appLabel khol chuka hoon aur $contact friend ki chatting mein main ready hoon. Aap kya bolna kya bhejna chahte ho?"
                )
            }
            speak("Ji Shehzada, WhatsApp khol kar $waPerson ki chat mein ja raha hoon.", autoListen = false) {
                openApp("com.whatsapp", "WhatsApp")
            }
            return
        }

        if (lower.contains("youtube") && lower.contains("like")) {
            UltronAccessibilityService.runYouTubeLike { reply ->
                speak(reply)
            }
            speak("Ji Shehzada, YouTube video like kar raha hoon.", autoListen = false) {
                openApp("com.google.android.youtube", "YouTube")
            }
            return
        }

        val ytQuery = extractSearchQuery(spoken)
        if (ytQuery != null) {
            UltronAccessibilityService.runYouTubeSearch(ytQuery) { reply ->
                speak(reply)
            }
            speak("Ji Shehzada, YouTube par $ytQuery search kar raha hoon.", autoListen = false) {
                openApp("com.google.android.youtube", "YouTube")
            }
            return
        }

        when {
            lower.contains("whatsapp") -> {
                speak("Ji Shehzada, WhatsApp khol raha hoon.", autoListen = false) {
                    openApp("com.whatsapp", "WhatsApp")
                }
            }
            lower.contains("youtube") -> {
                speak("Ji Shehzada, YouTube khol raha hoon.", autoListen = false) {
                    openApp("com.google.android.youtube", "YouTube")
                }
            }
            lower.contains("instagram") || lower.contains("insta") -> {
                speak("Ji Shehzada, Instagram khol raha hoon.", autoListen = false) {
                    openApp("com.instagram.android", "Instagram")
                }
            }
            lower.contains("facebook") || lower.contains("fb") -> {
                speak("Ji Shehzada, Facebook khol raha hoon.", autoListen = false) {
                    openApp("com.facebook.katana", "Facebook")
                }
            }
            lower.contains("snapchat") || lower.contains("snap") -> {
                speak("Ji Shehzada, Snapchat khol raha hoon.", autoListen = false) {
                    openApp("com.snapchat.android", "Snapchat")
                }
            }
            lower.contains("twitter") || lower.contains("x kholo") -> {
                speak("Ji Shehzada, X khol raha hoon.", autoListen = false) {
                    openApp("com.twitter.android", "X")
                }
            }
            else -> {
                speak("Ji Shehzada, maine sun liya: $spoken. Bataiye aage kya karoon?")
            }
        }
    }

    private fun extractChatContact(spoken: String, platform: String): String? {
        val lower = spoken.lowercase(Locale.ROOT)
        val hasPlatform = if (platform == "instagram") {
            lower.contains("instagram") || lower.contains("insta")
        } else {
            lower.contains("whatsapp") || lower.contains("chat") || lower.contains("rizwan")
        }
        if (!hasPlatform) return null

        val match = Regex(
            "(?:friend\\s+)?([A-Za-z0-9_]+)\\s+(?:ki\\s+)?(?:chat|chatting|message|msg)",
            RegexOption.IGNORE_CASE
        ).find(spoken)

        if (match != null) {
            val name = match.groupValues[1].trim()
            val skipWords = setOf("whatsapp", "instagram", "insta", "mera", "mere", "uska", "uski", "open", "kholo", "khol")
            if (name.lowercase(Locale.ROOT) !in skipWords) {
                return name
            }
        }

        if (platform == "whatsapp" && lower.contains("rizwan")) return "Rizwan"
        return null
    }

    private fun extractSearchQuery(spoken: String): String? {
        val lower = spoken.lowercase(Locale.ROOT)
        if (!lower.contains("youtube") && !lower.contains("search")) return null

        val match = Regex("(?:search|dhundo|chalao|play)\\s+(.+)", RegexOption.IGNORE_CASE).find(spoken)
        val raw = match?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (raw.isEmpty()) return null

        return raw.replace(Regex("\\b(youtube mein|on youtube|youtube par|search karo)\\b", RegexOption.IGNORE_CASE), "")
            .trim()
            .takeIf { it.isNotEmpty() }
    }

    private fun handleCallAction(accept: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS)
                == PackageManager.PERMISSION_GRANTED
            ) {
                val tm = getSystemService(TELECOM_SERVICE) as TelecomManager
                try {
                    @Suppress("MissingPermission")
                    if (accept) {
                        tm.acceptRingingCall()
                        speak("Ji Shehzada, call receive kar li hai.")
                    } else {
                        tm.endCall()
                        speak("Ji Shehzada, call reject kar di hai.")
                    }
                } catch (_: Exception) {
                    speak(
                        if (accept) "Shehzada, is device ka system call receive karne se rok raha hai."
                        else "Shehzada, is device ka system call reject karne se rok raha hai."
                    )
                }
            } else {
                requestPermissionsIfNeeded()
                speak("Shehzada, pehle phone call permission allow karein.")
            }
        } else {
            speak("Shehzada, call control ke liye Android 8 ya us se upar ka version chahiye.")
        }
    }

    private fun openApp(pkg: String, label: String) {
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

        val utteranceId = "ULTRON_TTS_${System.currentTimeMillis()}"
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
        if (isTtsReady) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
        } else {
            mainHandler.post {
                releaseFocusAfterTts()
                onComplete?.invoke()
                if (autoListen) {
                    startListening()
                }
            }
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        stopListening()
        speechRecognizer?.destroy()
        speechRecognizer = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        releaseFocusAfterTts()
        super.onDestroy()
    }
}
