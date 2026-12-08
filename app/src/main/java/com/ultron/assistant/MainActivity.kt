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
import android.provider.MediaStore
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
import android.os.BatteryManager
import java.text.SimpleDateFormat
import java.util.Date

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var statusText: TextView
    private lateinit var transcriptText: TextView
    private lateinit var listenButton: Button

    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var isSpeakingNow = false

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var isAwake = false
    private var awaitingWhatsAppChoice = false
    private var awaitingWhatsAppMessage = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var audioFocusRequest: AudioFocusRequest? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#090D16"))
            setPadding(48, 48, 48, 48)
        }

        val titleText = TextView(this).apply {
            text = "ULTRON"
            textSize = 30f
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
        }

        statusText = TextView(this).apply {
            text = "Initializing Ultron..."
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 12)
        }

        transcriptText = TextView(this).apply {
            text = "Wake commands: 'Hello Ultron' / 'Shehzada is here'"
            textSize = 14f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 32)
        }

        listenButton = Button(this).apply {
            text = "ACTIVATE ULTRON"
            setBackgroundColor(Color.parseColor("#0284C7"))
            setTextColor(Color.WHITE)
            setPadding(52, 26, 52, 26)
        }

        root.addView(titleText)
        root.addView(statusText)
        root.addView(transcriptText)
        root.addView(listenButton)
        setContentView(root)

        requestNeededPermissions()
        tts = TextToSpeech(this, this)
        setupSpeechRecognizer()

        listenButton.setOnClickListener {
            isAwake = true
            speak("Ji Shehzada, Ultron online hai. Bataiye kya command dena hai?")
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isTtsReady = true
            val langResult = tts?.setLanguage(Locale("en", "IN"))
            if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.language = Locale.US
            }

            selectSmoothMaleVoice()
            tts?.setPitch(0.92f)
            tts?.setSpeechRate(0.98f)

            statusText.text = "Ready — Bolein 'Hello Ultron' ya 'Shehzada is here'"
            mainHandler.postDelayed({ startListeningSafe() }, 500)
        } else {
            statusText.text = "TTS engine error: $status"
        }
    }

            private fun selectSmoothMaleVoice(sampleText: String = "") {
        val engine = tts ?: return
        val voices: Set<Voice> = engine.voices ?: return
        if (voices.isEmpty()) return

        val hasDevanagari = sampleText.any { it in '\u0900'..'\u097F' }
        val hindiWords = listOf(
            "hai", "hain", "kya", "chahte", "aap", "sehzada", "ultron",
            "bataiye", "karna", "karo", "mera", "meri", "nahi", "haan", "ji"
        )
        val lowerText = sampleText.lowercase(Locale.ROOT)
        val looksHindi = hasDevanagari || hindiWords.any { word ->
            Regex("\\b$word\\b").containsMatchIn(lowerText)
        }

        val femaleHints = listOf(
            "female", "-f-", "_f_", "f01", "f02", "f03", "f04", "f05", "woman", "girl",
            "samantha", "karen", "victoria", "moira", "tessa", "veena", "lekha", "aditi", "heera"
        )
        val roboticOrBasicHints = listOf(
            "espeak", "pico", "flite", "festival", "robot", "classic", "old", "low"
        )
        val smoothMaleHints = listOf(
            "male", "-m-", "_m_", "m01", "m02", "m03", "m04", "m05", "man", "guy",
            "daniel", "arthur", "rishi", "prabhat", "george", "oliver", "ryan", "aaron"
        )

        val filtered = voices.filterNot { voice ->
            val nameLower = voice.name.lowercase(Locale.ROOT)
            femaleHints.any { nameLower.contains(it) } ||
                roboticOrBasicHints.any { nameLower.contains(it) }
        }

        val basePool = if (filtered.isNotEmpty()) filtered else voices.filterNot { voice ->
            val nameLower = voice.name.lowercase(Locale.ROOT)
            femaleHints.any { nameLower.contains(it) }
        }

        val hindiVoices = basePool.filter { it.locale.language.lowercase(Locale.ROOT) == "hi" }
        val pool = if (looksHindi && hindiVoices.isNotEmpty()) hindiVoices else basePool

        val chosen = pool.maxByOrNull { voice ->
            val nameLower = voice.name.lowercase(Locale.ROOT)
            val lang = voice.locale.language.lowercase(Locale.ROOT)
            val region = voice.locale.country.uppercase(Locale.ROOT)
            var score = 0

            if (looksHindi) {
                if (lang == "hi") score += 120
                else if (lang == "en") score -= 30
            } else {
                if (lang == "en") score += 60
                else if (lang == "hi") score += 10
            }

            if (region == "IN" || region == "GB" || region == "US") score += 15
            if (smoothMaleHints.any { nameLower.contains(it) }) score += 45

            when (voice.quality) {
                Voice.QUALITY_VERY_HIGH -> score += 35
                Voice.QUALITY_HIGH -> score += 25
                Voice.QUALITY_NORMAL -> score += 10
            }

            if (voice.isNetworkConnectionRequired) score += 10
            score
        }

        if (chosen != null) {
            try {
                engine.language = chosen.locale
                engine.voice = chosen
            } catch (_: Exception) {
            }
            mainHandler.post {
                transcriptText.text = "Voice: ${chosen.name} (${chosen.locale})"
            }
        }
            }
            
        

    private fun requestNeededPermissions() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.READ_PHONE_STATE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 101)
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
                    statusText.text = if (isAwake) {
                        "Shehzada sun raha hoon... command bolein"
                    } else {
                        "Bolein: 'Hello Ultron' ya 'Shehzada is here'"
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
                    if (!isSpeakingNow && !isFinishing && !isDestroyed) {
                        mainHandler.postDelayed({ startListeningSafe() }, 900)
                    }
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val spoken = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()

                    if (spoken.isNotEmpty()) {
                        transcriptText.text = "Aapne bola: $spoken"
                        handleSpokenCommand(spoken)
                    } else if (!isSpeakingNow) {
                        mainHandler.postDelayed({ startListeningSafe() }, 700)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty() && !isSpeakingNow) {
                        transcriptText.text = partial
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun startListeningSafe() {
        if (isFinishing || isDestroyed || isListening || isSpeakingNow) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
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

    private fun stopListeningSafe() {
        isListening = false
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
        } catch (_: Exception) {
        }
    }

        private fun handleSpokenCommand(spoken: String) {
        val lower = spoken.lowercase(Locale.ROOT).trim()
        val normalized = lower
            .replace("all trance", "ultron")
            .replace("ultran", "ultron")
            .replace("wake up all trance", "wake up ultron")
            .replace("shahzada", "shehzada")
            .replace("shehzada", "shehzada")
            .trim()

        val hasWakeWord = normalized.contains("hello ultron") ||
            normalized.contains("wake up ultron") ||
            normalized.contains("shehzada is here")

        if (!isAwake) {
            if (hasWakeWord) {
                isAwake = true
                speak("Ji Shehzada, main hazir hoon. Bataiye kya kaam karna hai?")
            } else {
                statusText.text = "Wake word bolein: 'Hello Ultron', 'Wake up Ultron' ya 'Shehzada is here'"
                mainHandler.postDelayed({ startListeningSafe() }, 700)
            }
            return
        }

        if (normalized.contains("receive call") || normalized.contains("call receive") || normalized.contains("answer call")) {
            receiveIncomingCall()
            return
        }

        if (normalized.contains("phonepe") || normalized.contains("scan") || normalized.contains("pay")) {
            val amount = extractAmount(normalized)
            if (amount != null) {
                speak("Ji Shehzada, PhonePe scan open kar raha hoon aur $amount rupees ke liye taiyar hoon.", resumeListeningAfter = false) {
                    openPhonePeAndScan(amount)
                }
            } else {
                speak("Ji Shehzada, PhonePe scan open kar raha hoon.", resumeListeningAfter = false) {
                    openPhonePeAndScan(null)
                }
            }
            return
        }
        if (awaitingWhatsAppChoice) {
            when {
                normalized.contains("first") || normalized.contains("pehla") || normalized.contains("1") -> {
                    awaitingWhatsAppChoice = false
                    awaitingWhatsAppMessage = true
                    UltronAccessibilityService.armWhatsAppInstanceSelection(false)
                    openAppByPackage("com.whatsapp", "WhatsApp")

                    mainHandler.postDelayed({
                        speak("Kis ko kya message bhejna hai?", resumeListeningAfter = true)
                    }, 900)
                    return
                }
                normalized.contains("second") || normalized.contains("dusra") || normalized.contains("doosra") || normalized.contains("2") -> {
                    awaitingWhatsAppChoice = false
                    awaitingWhatsAppMessage = true
                    UltronAccessibilityService.armWhatsAppInstanceSelection(true)
                val launchedSecond = openDualWhatsApp()

                    if (!launchedSecond) {
                        openAppByPackage("com.whatsapp", "WhatsApp")
                    }
                    mainHandler.postDelayed({
                        speak("Kis ko kya message bhejna hai?", resumeListeningAfter = true)
                    }, 900)
                    return
                }
                else -> {
                    speak("Shehzada, first wala ya second wala boliye.", resumeListeningAfter = true)
                    return
                }
            }
        }

        if (awaitingWhatsAppMessage) {
            val parsed = extractWhatsAppContactAndMessage(spoken)
            if (parsed != null) {
                awaitingWhatsAppMessage = false
                val (contact, msg) = parsed
                speak("Ji Shehzada, $contact ko message daal raha hoon.", resumeListeningAfter = false)
                UltronAccessibilityService.queueWhatsAppMessage(contact, msg) { reply ->
                    speak(reply)
                }
            } else {
                speak("Shehzada, naam aur message saath boliye, jaise Rizwan ko message bhejo Assalamu Alaikum.", resumeListeningAfter = true)
            }
            return
        }

        if (normalized.contains("whatsapp")) {
            val parsed = extractWhatsAppContactAndMessage(spoken)
            if (parsed != null) {
                val (contact, msg) = parsed
                speak("Ji Shehzada, WhatsApp open karke $contact ko '$msg' bhej raha hoon.", resumeListeningAfter = false)
                openAppByPackage("com.whatsapp", "WhatsApp")
                UltronAccessibilityService.queueWhatsAppMessage(contact, msg) { reply ->
                    speak(reply)
                }
            } else {
                awaitingWhatsAppChoice = true
                speak("Kaunsa WhatsApp open karna hai, first wala ya second wala?", resumeListeningAfter = true)
            }
            return
        }
        
        when {
            normalized.contains("who are you") || normalized.contains("tell me about yourself") || normalized.contains("tum kaun ho") -> {
                speak("Main ULTRON hoon Shehzada, aapka personal voice assistant. Har kaam ke liye hazir hoon.")
            }

            normalized.contains("what are you doing") || normalized.contains("kya kar rahe") -> {
                speak("Ji Shehzada, main aapki har command ke liye ready hoon. Bataiye kya kaam karna hai?")
            }

            normalized.contains("time") || normalized.contains("waqt") -> {
                val currentTime = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
                speak("Abhi waqt $currentTime ho raha hai, Shehzada.")
            }

            normalized.contains("date") || normalized.contains("today") || normalized.contains("tareekh") || normalized.contains("aaj kya hai") -> {
                val currentDate = SimpleDateFormat("dd MMMM yyyy, EEEE", Locale.getDefault()).format(Date())
                speak("Aaj $currentDate hai, Shehzada.")
            }

            normalized.contains("battery") || normalized.contains("charge") -> {
                val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
                val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                speak("Phone ki battery $level percent hai, Shehzada.")
            }

            normalized.contains("stop listening") || normalized.contains("stop listen") || normalized.contains("chup raho") -> {
                stopListeningSafe()
                speak("Theek hai Shehzada, main abhi silent ho raha hoon.", resumeListeningAfter = false)
            }

            normalized.contains("youtube") -> {
                speak("Ji Shehzada, YouTube open kar raha hoon.", resumeListeningAfter = false) {
                    openAppByPackage("com.google.android.youtube", "YouTube")
                }
            }

            normalized.contains("instagram") || normalized.contains("insta") -> {
                speak("Ji Shehzada, Instagram open kar raha hoon.", resumeListeningAfter = false) {
                    openAppByPackage("com.instagram.android", "Instagram")
                }
            }

            normalized.contains("facebook") || normalized.contains("fb") -> {
                speak("Ji Shehzada, Facebook open kar raha hoon.", resumeListeningAfter = false) {
                    openAppByPackage("com.facebook.katana", "Facebook")
                }
            }

            else -> {
                speak("Ji Shehzada, maine suna: $spoken. Bataiye is par kya karna hai?")
            }
        }
        }
        
    private fun extractAmount(lower: String): String? {
        val match = Regex("(?:rs\\.?|rupees|ruppe|amount|scan)?\\s*(\\d+(?:\\.\\d{1,2})?)").find(lower)
        return match?.groupValues?.getOrNull(1)
    }

    private fun extractWhatsAppContactAndMessage(spoken: String): Pair<String, String>? {
        val patterns = listOf(
            Regex("whatsapp\\s+(?:open\\s+kar\\s+ke\\s+|khol\\s+kar\\s+)?([A-Za-z0-9_]+)\\s+(?:ko|ka)\\s+(?:message|msg)?\\s*(?:type\\s+kar\\s+ke\\s+)?(?:bhej\\s+do|bhejo|send\\s+karo)?\\s*(.+)", RegexOption.IGNORE_CASE),
            Regex("([A-Za-z0-9_]+)\\s+ko\\s+whatsapp\\s+(?:pe|par|mein)\\s+(?:message|msg)?\\s*(.+)", RegexOption.IGNORE_CASE)
        )

        for (regex in patterns) {
            val match = regex.find(spoken)
            if (match != null) {
                val contact = match.groupValues[1].trim()
                val message = match.groupValues[2].trim()
                if (contact.isNotEmpty() && message.isNotEmpty()) {
                    return contact to message
                }
            }
        }
        return null
    }

    private fun receiveIncomingCall() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED) {
                val tm = getSystemService(TELECOM_SERVICE) as TelecomManager
                try {
                    @Suppress("MissingPermission")
                    tm.acceptRingingCall()
                    speak("Ji Shehzada, incoming call receive kar li hai.")
                } catch (_: Exception) {
                    speak("Shehzada, is device par call auto receive block ho rahi hai.")
                }
            } else {
                requestNeededPermissions()
                speak("Shehzada, call receive karne ke liye phone call permission allow karein.")
            }
        } else {
            speak("Shehzada, call receive feature ke liye Android 8 ya us se upar chahiye.")
        }
    }

    private fun openPhonePeAndScan(amount: String?) {
        val launchIntent = packageManager.getLaunchIntentForPackage("com.phonepe.app")
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launchIntent)
        } else {
            val scanIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                startActivity(scanIntent)
            } catch (_: Exception) {
                statusText.text = "PhonePe install nahi hai"
            }
        }

        if (amount != null) {
            UltronAccessibilityService.queuePhonePeAmount(amount) { reply ->
                speak(reply)
            }
        }
    }

    private fun openAppByPackage(pkg: String, label: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } else {
            statusText.text = "$label install nahi hai"
            speak("Shehzada, is device mein $label install nahi mila.")
        }
    }
    private fun openDualWhatsApp(): Boolean {
        return try {
            val intent = packageManager.getLaunchIntentForPackage("com.whatsapp")
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }
    
    private fun acquireAudioFocus() {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .build()
            audioFocusRequest = req
            am.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        }
    }

    private fun releaseAudioFocus() {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    }

    private fun speak(
        text: String,
        resumeListeningAfter: Boolean = true,
        onFinished: (() -> Unit)? = null
    ) {
        stopListeningSafe()
        isSpeakingNow = true
        acquireAudioFocus()

        val id = "ULTRON_${System.currentTimeMillis()}"
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                mainHandler.post {
                    statusText.text = "ULTRON: $text"
                }
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId == id) {
                    mainHandler.post {
                        isSpeakingNow = false
                        releaseAudioFocus()
                        onFinished?.invoke()
                        if (resumeListeningAfter) {
                            mainHandler.postDelayed({ startListeningSafe() }, 550)
                        }
                    }
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == id) {
                    mainHandler.post {
                        isSpeakingNow = false
                        releaseAudioFocus()
                        onFinished?.invoke()
                        if (resumeListeningAfter) {
                            mainHandler.postDelayed({ startListeningSafe() }, 550)
                        }
                    }
                }
            }
        })

        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, id)
        }

                if (isTtsReady && tts != null) {
                selectSmoothMaleVoice(text)

            statusText.text = "ULTRON: $text"
            val res = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, id)
            if (res == TextToSpeech.ERROR) {
                isSpeakingNow = false
                releaseAudioFocus()
                onFinished?.invoke()
                if (resumeListeningAfter) {
                    mainHandler.postDelayed({ startListeningSafe() }, 550)
                }
            }
        } else {
            isSpeakingNow = false
            releaseAudioFocus()
            onFinished?.invoke()
            if (resumeListeningAfter) {
                mainHandler.postDelayed({ startListeningSafe() }, 550)
            }
        }
    }
}
