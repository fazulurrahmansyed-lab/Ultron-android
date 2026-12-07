package com.ultron.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
    private val mainHandler = Handler(Looper.getMainLooper())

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
            val hiResult = tts?.setLanguage(Locale("hi", "IN"))
            if (hiResult == TextToSpeech.LANG_MISSING_DATA || hiResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                val urResult = tts?.setLanguage(Locale("ur", "PK"))
                if (urResult == TextToSpeech.LANG_MISSING_DATA || urResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.language = Locale.getDefault()
                }
            }
            tts?.setSpeechRate(1.0f)
            tts?.setPitch(1.0f)
            isTtsReady = true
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
                        "Dictation chal rahi hai... ('Okay' ya 'Bhej do' bolein)"
                    } else {
                        "Sun raha hoon... ('Hello' bolein)"
                    }
                }

                override fun onBeginningOfSpeech() {}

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
                    }, 350)
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()?.trim().orEmpty()
                    if (spoken.isNotEmpty()) {
                        handleSpokenInput(spoken)
                    }
                    mainHandler.postDelayed({
                        if (!isFinishing && !isDestroyed && !isTtsSpeaking()) {
                            startListening()
                        }
                    }, 250)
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

    private fun speakThenListen(message: String, onDone: (() -> Unit)? = null) {
        stopListening()
        val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        if (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (maxVol * 0.75).toInt().coerceAtLeast(1), 0)
        }

        val utteranceId = "ULTRON_UTTERANCE_${System.currentTimeMillis()}"
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}

            override fun onDone(id: String?) {
                if (id == utteranceId) {
                    mainHandler.post {
                        onDone?.invoke()
                        startListening()
                    }
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                if (id == utteranceId) {
                    mainHandler.post {
                        onDone?.invoke()
                        startListening()
                    }
                }
            }
        })

        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }

        if (isTtsReady && tts != null) {
            tts?.speak(message, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
        } else {
            onDone?.invoke()
            startListening()
        }
    }

    private fun startWakeGreeting() {
        isDictationMode = true
        dictatedChunks.clear()
        transcriptText.text = ""
        statusText.text = "Jawab de raha hoon..."
        speakThenListen("Ji boliye Shehzada, aap ki kya madad kar sakta hoon?")
    }

    private fun handleSpokenInput(spoken: String) {
        val lower = spoken.lowercase(Locale.ROOT).trim()

        if (!isDictationMode) {
            if (lower.contains("hello") || lower.contains("hi") || lower.contains("ultron")) {
                startWakeGreeting()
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
        statusText.text = "$recipientName ko bhej raha hoon: $messageBody"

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

        val intent = Intent(Intent.ACTION_MAIN).apply {
            setPackage("com.whatsapp")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        try {
            startActivity(intent)
        } catch (_: Exception) {
            val fallback = packageManager.getLaunchIntentForPackage("com.whatsapp")
            if (fallback != null) {
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(fallback)
            } else {
                statusText.text = "WhatsApp install nahi hai"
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
            if (!isDictationMode && !isTtsSpeaking()) {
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
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
