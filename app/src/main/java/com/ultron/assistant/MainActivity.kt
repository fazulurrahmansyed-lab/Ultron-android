package com.ultron.assistant

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var transcriptText: TextView
    private lateinit var voiceInfoText: TextView
    private lateinit var activateButton: Button

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null

    private var isAwake = false
    private var isListening = false
    private var isSpeakingNow = false
    private var awaitingWhatsAppChoice = false
    private var awaitingWhatsAppMessage = false
    private var currentLangCode = "en"

    private val mainHandler = Handler(Looper.getMainLooper())

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val audioGranted = grants[Manifest.permission.RECORD_AUDIO] == true
        if (audioGranted) {
            isAwake = true
            statusText.text = "ULTRON Activated - Wake word ya command boliye"
            speak(
                "Ji Shehzada, main wake up ho gaya hoon. Bataye kya kaam karna hai?",
                resumeListeningAfter = true,
                langCode = currentLangCode
            )
        } else {
            statusText.text = "Microphone permission zaroori hai"
            Toast.makeText(this, "Microphone permission allow karein", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        transcriptText = findViewById(R.id.transcriptText)
        voiceInfoText = findViewById(R.id.voiceInfoText)
        activateButton = findViewById(R.id.activateButton)

        initTextToSpeech()
        initSpeechRecognizer()

        activateButton.setOnClickListener {
            ensureAudioPermissionAndActivate()
        }
    }

    private fun ensureAudioPermissionAndActivate() {
        val hasAudio = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (hasAudio) {
            isAwake = true
            statusText.text = "ULTRON Activated - Command boliye"
            speak(
                "Ji Shehzada, main sun raha hoon. Boliye kya kaam karna hai?",
                resumeListeningAfter = true,
                langCode = currentLangCode
            )
        } else {
            permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
    }

    private fun initTextToSpeech() {
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true
                applyVoiceForLanguage(currentLangCode)
                tts?.setPitch(0.95f)
                tts?.setSpeechRate(1.0f)

                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        isSpeakingNow = true
                    }

                    override fun onDone(utteranceId: String?) {
                        isSpeakingNow = false
                        val shouldResume = utteranceId?.endsWith("_RESUME") == true
                        if (shouldResume && isAwake && !isFinishing && !isDestroyed) {
                            mainHandler.postDelayed({ startListeningSafe() }, 350)
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        isSpeakingNow = false
                        val shouldResume = utteranceId?.endsWith("_RESUME") == true
                        if (shouldResume && isAwake && !isFinishing && !isDestroyed) {
                            mainHandler.postDelayed({ startListeningSafe() }, 450)
                        }
                    }
                })
            } else {
                statusText.text = "TTS initialization failed"
            }
        }
    }

    private fun initSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            statusText.text = "Google Speech Recognition available nahi hai"
            return
        }

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (isAwake) {
                    statusText.text = "Sun raha hoon Shehzada... ('stop' bol kar band kar sakte hain)"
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
                if (isFinishing || isDestroyed || !isAwake || isSpeakingNow) return

                when (error) {
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                    SpeechRecognizer.ERROR_CLIENT -> {
                        try {
                            speechRecognizer?.cancel()
                        } catch (_: Exception) { }
                        mainHandler.postDelayed({ startListeningSafe() }, 1000)
                    }
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        mainHandler.postDelayed({ startListeningSafe() }, 800)
                    }
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        statusText.text = "Mic permission nahi hai"
                    }
                    else -> {
                        mainHandler.postDelayed({ startListeningSafe() }, 900)
                    }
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
                } else if (isAwake && !isSpeakingNow && !isFinishing && !isDestroyed) {
                    mainHandler.postDelayed({ startListeningSafe() }, 700)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (isSpeakingNow) return
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()

                if (partial.isNotEmpty()) {
                    transcriptText.text = "Sun raha hoon: $partial"
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
    }

    private fun startListeningSafe() {
        if (!isAwake || isListening || isSpeakingNow || isFinishing || isDestroyed) return
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) return

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }

        try {
            isListening = true
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            isListening = false
        }
    }

    private fun stopListeningSafe() {
        mainHandler.removeCallbacksAndMessages(null)
        isListening = false
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
        } catch (_: Exception) { }
    }

    private fun speak(text: String, resumeListeningAfter: Boolean = false, langCode: String? = null) {
        transcriptText.text = "ULTRON: $text"
        val targetLang = langCode ?: currentLangCode
        currentLangCode = targetLang

        if (!ttsReady || tts == null) {
            if (resumeListeningAfter && isAwake) {
                mainHandler.postDelayed({ startListeningSafe() }, 500)
            }
            return
        }

        applyVoiceForLanguage(targetLang)

        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
        } catch (_: Exception) { }
        isListening = false
        isSpeakingNow = true

        val utteranceId = if (resumeListeningAfter) {
            "ULTRON_UTT_${System.currentTimeMillis()}_RESUME"
        } else {
            "ULTRON_UTT_${System.currentTimeMillis()}_STOP"
        }

        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }

        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
    }

    private fun handleSpokenCommand(spoken: String) {
        val lower = spoken.lowercase(Locale.ROOT).trim()
        val normalized = lower
            .replace("all trance", "ultron")
            .replace("ultran", "ultron")
            .replace("ultra on", "ultron")
            .replace("wake up all trance", "wake up ultron")
            .replace("shahzada", "shehzada")
            .trim()

        val detectedLang = detectLanguageCode(spoken)
        currentLangCode = detectedLang

        val isStopCommand = normalized.contains("stop listening") ||
            normalized.contains("stop listen") ||
            normalized == "stop" ||
            normalized.contains("chup raho") ||
            normalized.contains("mic band")

        if (isStopCommand) {
            isAwake = false
            awaitingWhatsAppChoice = false
            awaitingWhatsAppMessage = false
            stopListeningSafe()
            statusText.text = "Stopped - Mic off. 'Hello Ultron' bol kar jagayein"
            speak(
                "Theek hai Shehzada, main stop ho gaya hoon. Jab zaroorat ho wake word bol dena.",
                resumeListeningAfter = false,
                langCode = detectedLang
            )
            return
        }

        val hasWakeWord = normalized.contains("hello ultron") ||
            normalized.contains("wake up ultron") ||
            normalized.contains("shehzada is here") ||
            normalized.contains("ultron wake up")

        if (!isAwake) {
            if (hasWakeWord) {
                isAwake = true
                statusText.text = "ULTRON Awake - Command boliye"
                speak(
                    "Ji Shehzada, main wake up ho gaya hoon. Bataye kya kaam karna hai?",
                    resumeListeningAfter = true,
                    langCode = detectedLang
                )
            } else {
                statusText.text = "Sleeping - Bolein: 'Hello Ultron' ya 'Shehzada is here'"
                mainHandler.postDelayed({ startListeningSafe() }, 800)
            }
            return
        }

        if (hasWakeWord) {
            statusText.text = "ULTRON Awake - Command boliye"
            speak(
                "Ji Shehzada, main awake hi hoon. Boliye kya kaam karna hai?",
                resumeListeningAfter = true,
                langCode = detectedLang
            )
            return
        }

        if (normalized.contains("cancel") || normalized.contains("ruko")) {
            awaitingWhatsAppChoice = false
            awaitingWhatsAppMessage = false
            speak(
                "Theek hai Shehzada, cancel kar diya. Nayi command boliye.",
                resumeListeningAfter = true,
                langCode = detectedLang
            )
            return
        }

        val isTimeQuery = normalized.contains("time") ||
            normalized.contains("waqt") ||
            normalized.contains("kitne baj") ||
            spoken.contains("وقت") ||
            spoken.contains("समय")

        if (isTimeQuery) {
            val currentTime = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
            val timeReply = if (detectedLang == "en") {
                "The current time is $currentTime."
            } else {
                "Abhi $currentTime baj rahe hain, Shehzada."
            }
            speak(timeReply, resumeListeningAfter = true, langCode = detectedLang)
            return
        }

        val isDataQuery = normalized.contains("data") ||
            normalized.contains("mobile data") ||
            normalized.contains("internet") ||
            spoken.contains("डेटा") ||
            spoken.contains("डाटा") ||
            spoken.contains("انٹرنیٹ")

        if (isDataQuery) {
            try {
                startActivity(Intent(Settings.ACTION_DATA_ROAMING_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) { }
            }
            speak(
                "Shehzada, mobile data aur network settings khol raha hoon.",
                resumeListeningAfter = true,
                langCode = detectedLang
            )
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
                        speak("Kis ko kya message bhejna hai?", resumeListeningAfter = true, langCode = detectedLang)
                    }, 900)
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
                        speak("Kis ko kya message bhejna hai?", resumeListeningAfter = true, langCode = detectedLang)
                    }, 900)
                }
                else -> {
                    speak("Shehzada, first wala ya second wala boliye.", resumeListeningAfter = true, langCode = detectedLang)
                }
            }
            return
        }

        if (awaitingWhatsAppMessage) {
            val parsed = extractWhatsAppContactAndMessage(spoken)
            if (parsed != null) {
                awaitingWhatsAppMessage = false
                val (contact, msg) = parsed
                speak("Ji Shehzada, $contact ko message daal raha hoon.", resumeListeningAfter = false, langCode = detectedLang)
                UltronAccessibilityService.queueWhatsAppMessage(contact, msg) { reply ->
                    speak(reply, resumeListeningAfter = false, langCode = detectedLang)
                }
            } else {
                speak(
                    "Shehzada, naam aur message saath boliye, jaise Rizwan ko message bhejo Assalamu Alaikum.",
                    resumeListeningAfter = true,
                    langCode = detectedLang
                )
            }
            return
        }

        if (normalized.contains("whatsapp")) {
            val parsed = extractWhatsAppContactAndMessage(spoken)
            if (parsed != null) {
                val (contact, msg) = parsed
                speak("Ji Shehzada, WhatsApp open karke $contact ko '$msg' bhej raha hoon.", resumeListeningAfter = false, langCode = detectedLang)
                openAppByPackage("com.whatsapp", "WhatsApp")
                UltronAccessibilityService.queueWhatsAppMessage(contact, msg) { reply ->
                    speak(reply, resumeListeningAfter = false, langCode = detectedLang)
                }
            } else {
                awaitingWhatsAppChoice = true
                speak("Kaunsa WhatsApp open karna hai, first wala ya second wala?", resumeListeningAfter = true, langCode = detectedLang)
            }
            return
        }

        if (normalized.contains("phonepe") || normalized.contains("phone pe") || normalized.contains("scanner")) {
            val amount = extractAmount(normalized)
            if (amount != null) {
                speak("Ji Shehzada, PhonePe scan open kar raha hoon aur $amount rupees ke liye taiyar hoon.", resumeListeningAfter = false, langCode = detectedLang)
                openPhonePeAndScan(amount)
            } else {
                speak("Ji Shehzada, PhonePe scan open kar raha hoon.", resumeListeningAfter = false, langCode = detectedLang)
                openPhonePeAndScan(null)
            }
            return
        }

        if (normalized.contains("who are you") || normalized.contains("tell me about yourself")) {
            speak(
                "Main ULTRON hoon Shehzade, aapka personal voice assistant. Har kaam ke liye hazir hoon.",
                resumeListeningAfter = true,
                langCode = detectedLang
            )
            return
        }

        if (normalized.contains("open youtube")) {
            openAppByPackage("com.google.android.youtube", "YouTube")
            return
        }

        if (normalized.contains("open instagram")) {
            openAppByPackage("com.instagram.android", "Instagram")
            return
        }

        if (normalized.contains("open settings")) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
            speak("Ji Shehzada, Settings open kar raha hoon.", resumeListeningAfter = false, langCode = detectedLang)
            return
        }

        speak("Ji Shehzada, maine sun liya: $spoken", resumeListeningAfter = true, langCode = detectedLang)
    }

    private fun extractWhatsAppContactAndMessage(rawSpoken: String): Pair<String, String>? {
        val cleaned = rawSpoken.trim()
        val lower = cleaned.lowercase(Locale.ROOT)

        val koIndex = lower.indexOf(" ko ")
      
