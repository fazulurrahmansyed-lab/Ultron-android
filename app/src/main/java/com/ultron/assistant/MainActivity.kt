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
import java.util.Locale
import java.text.SimpleDateFormat
import java.util.Date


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
                resumeListeningAfter = true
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
                            mainHandler.postDelayed({ startListeningSafe() }, 250)
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        isSpeakingNow = false
                        val shouldResume = utteranceId?.endsWith("_RESUME") == true
                        if (shouldResume && isAwake && !isFinishing && !isDestroyed) {
                            mainHandler.postDelayed({ startListeningSafe() }, 400)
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
                if (isAwake && !isSpeakingNow && !isFinishing && !isDestroyed) {
                    mainHandler.postDelayed({ startListeningSafe() }, 700)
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

    private fun ensureAudioPermissionAndActivate() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            isAwake = true
            statusText.text = "ULTRON Activated - Command boliye"
            speak(
                "Ji Shehzada, ULTRON active hai. Bataye kya kaam karna hai?",
                resumeListeningAfter = true
            )
        } else {
            permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
    }

    private fun startListeningSafe() {
        if (!isAwake || isListening || isSpeakingNow || isFinishing || isDestroyed) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)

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
        } catch (_: Exception) {
        }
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
        } catch (_: Exception) {
        }
        isListening = false

        val utteranceId = if (resumeListeningAfter) {
            "ULTRON_UTT_${System.currentTimeMillis()}_RESUME"
        } else {
            "ULTRON_UTT_${System.currentTimeMillis()}_STOP"
        }

        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }
        isSpeakingNow = true
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
    }

    private fun handleSpokenCommand(spoken: String) {
        val lower = spoken.lowercase(Locale.ROOT).trim()
        val normalized = lower
            .replace("all trance", "ultron")
            .replace("ultran", "ultron")
            .replace("wake up all trance", "wake up ultron")
            .replace("shahzada", "shehzada")
            .trim()
         val detectedLang = detectLanguageCode(spoken)
currentLangCode = detectedLang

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
                resumeListeningAfter = false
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
                    resumeListeningAfter = true
                )
            } else {
                statusText.text = "Sleeping - Bolein: 'Hello Ultron' ya 'Shehzada is here'"
                mainHandler.postDelayed({ startListeningSafe() }, 800)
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
                    speak(reply, resumeListeningAfter = false)
                }
            } else {
                speak(
                    "Shehzada, naam aur message saath boliye, jaise Rizwan ko message bhejo Assalamu Alaikum.",
                    resumeListeningAfter = true
                )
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
                    speak(reply, resumeListeningAfter = false)
                }
            } else {
                awaitingWhatsAppChoice = true
                speak("Kaunsa WhatsApp open karna hai, first wala ya second wala?", resumeListeningAfter = true)
            }
            return
        }

        if (normalized.contains("phonepe") || normalized.contains("phone pe") || normalized.contains("scanner") || normalized.contains("qr")) {
            val amount = extractAmount(normalized)
            if (amount != null) {
                speak("Ji Shehzada, PhonePe scan open kar raha hoon aur $amount rupees ke liye taiyar hoon.", resumeListeningAfter = false)
                openPhonePeAndScan(amount)
            } else {
                speak("Ji Shehzada, PhonePe scan open kar raha hoon.", resumeListeningAfter = false)
                openPhonePeAndScan(null)
            }
            return
        }

        if (normalized.contains("who are you") || normalized.contains("tell me about yourself") || normalized.contains("tum kaun ho")) {
            speak("Main ULTRON hoon Shehzada, aapka personal voice assistant. Har kaam ke liye hazir hoon.", resumeListeningAfter = false)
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
            speak("Ji Shehzada, Settings open kar raha hoon.", resumeListeningAfter = false)
            return
        }

        speak("Ji Shehzada, maine sun liya: $spoken", resumeListeningAfter = false)
    }

    private fun extractWhatsAppContactAndMessage(rawSpoken: String): Pair<String, String>? {
        val cleaned = rawSpoken.trim()
        val lower = cleaned.lowercase(Locale.ROOT)

        val koIndex = lower.indexOf(" ko ")
        if (koIndex > 0) {
            val contact = cleaned.substring(0, koIndex)
                .replace(Regex("(?i)^(whatsapp\\s*(par|pe)?\\s*)"), "")
                .replace(Regex("(?i)^(send\\s+message\\s+to\\s+)"), "")
                .trim()

            val afterKo = cleaned.substring(koIndex + 4).trim()
            val message = afterKo
                .replace(Regex("(?i)^(message\\s+(bhejo|likho|send|karo)\\s*)"), "")
                .replace(Regex("(?i)^(bhejo\\s+|likho\\s+|bol do\\s+)"), "")
                .trim()

            if (contact.isNotEmpty() && message.isNotEmpty()) {
                return contact to message
            }
        }

        val toIndex = lower.indexOf(" to ")
        if (toIndex > 0 && (lower.contains("send") || lower.contains("message") || lower.contains("whatsapp"))) {
            val beforeTo = cleaned.substring(0, toIndex)
            val contact = beforeTo.replace(Regex("(?i).*(send|message|whatsapp)\\s*"), "").trim()
            val message = cleaned.substring(toIndex + 4).trim()
            if (contact.isNotEmpty() && message.isNotEmpty()) {
                return contact to message
            }
        }

        return null
    }

    private fun extractAmount(normalized: String): String? {
        val match = Regex("\\b(\\d+(?:\\.\\d+)?)\\b").find(normalized)
        return match?.value
    }

    private fun openPhonePeAndScan(amount: String?) {
        val launched = openAppByPackage("com.phonepe.app", "PhonePe")
        if (launched && amount != null) {
            UltronAccessibilityService.queuePhonePeAmount(amount) { reply ->
                speak(reply, resumeListeningAfter = false)
            }
        }
    }

    private fun openDualWhatsApp(): Boolean {
        val candidateIntents = listOf(
            Intent("miui.intent.action.XSPACE_LAUNCH").apply {
                putExtra("android.intent.extra.PACKAGE_NAME", "com.whatsapp")
            },
            packageManager.getLaunchIntentForPackage("com.whatsapp")?.apply {
                putExtra("com.miui.xspace.isXSpaceApp", true)
            }
        )

        for (intent in candidateIntents) {
            if (intent != null) {
                try {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                    return true
                } catch (_: Exception) {
                }
            }
        }
        return false
    }

    private fun openAppByPackage(packageName: String, appLabel: String): Boolean {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        return if (launchIntent != null) {
            try {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launchIntent)
                speak("Ji Shehzada, $appLabel open kar raha hoon.", resumeListeningAfter = false)
                true
            } catch (_: ActivityNotFoundException) {
                speak("Shehzada, $appLabel open nahi ho saka.", resumeListeningAfter = false)
                false
            }
        } else {
            val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))
            try {
                startActivity(viewIntent)
            } catch (_: Exception) {
            }
            speak("Shehzada, is phone mein $appLabel install nahi mila.", resumeListeningAfter = false)
            false
        }
    }

    override fun onDestroy() {
        stopListeningSafe()
        tts?.stop()
        tts?.shutdown()
        speechRecognizer?.destroy()
        super.onDestroy()
    }
    private fun detectLanguageCode(text: String): String {
    if (text.any { it in '\u0600'..'\u06FF' }) return "ur"
    if (text.any { it in '\u0900'..'\u097F' }) return "hi"
    if (text.any { it in '\u0C00'..'\u0C7F' }) return "te"

    val lower = text.lowercase(Locale.ROOT)
    val teluguHints = listOf("samayam", "ippudu", "entha", "cheppandi", "naku", "unnara", "ledu")
    if (teluguHints.any { lower.contains(it) }) return "te"

    val urduHindiHints = listOf("waqt", "kitne", "baj", "kya", "hai", "hain", "karo", "batao", "chup", "rabo", "raho", "bhi")
    if (urduHindiHints.any { lower.contains(it) }) return "hi"

    return "en"
}

private fun applyVoiceForLanguage(langCode: String) {
    val engine = tts ?: return
    val availableVoices = engine.voices ?: return

    val targetLocales = when (langCode) {
        "ur" -> listOf(Locale("ur", "PK"), Locale("ur"), Locale("hi", "IN"), Locale("hi"))
        "hi" -> listOf(Locale("hi", "IN"), Locale("hi"), Locale("en", "IN"))
        "te" -> listOf(Locale("te", "IN"), Locale("te"), Locale("en", "IN"))
        else -> listOf(Locale("en", "IN"), Locale("en", "GB"), Locale("en", "US"), Locale.ENGLISH)
    }

    val safeVoices = availableVoices.filter { voice ->
        val voiceName = voice.name.lowercase(Locale.ROOT)
        !voiceName.contains("gbb") && !voice.isNetworkConnectionRequired
    }

    val candidates = if (safeVoices.isNotEmpty()) safeVoices else availableVoices.toList()

    for (loc in targetLocales) {
        val exactMatch = candidates.firstOrNull { v ->
            v.locale.language.equals(loc.language, ignoreCase = true) &&
                (loc.country.isEmpty() || v.locale.country.equals(loc.country, ignoreCase = true))
        }
        if (exactMatch != null) {
            engine.voice = exactMatch
            engine.language = exactMatch.locale
            return
        }

        val langMatch = candidates.firstOrNull { v ->
            v.locale.language.equals(loc.language, ignoreCase = true)
        }
        if (langMatch != null) {
            engine.voice = langMatch
            engine.language = langMatch.locale
            return
        }
    }

    engine.language = Locale("en", "IN")
}

}
