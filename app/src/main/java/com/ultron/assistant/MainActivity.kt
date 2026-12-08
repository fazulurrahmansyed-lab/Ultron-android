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
                val indianLocale = Locale("en", "IN")
                val ukLocale = Locale.UK
                val locResult = tts?.setLanguage(indianLocale)
                if (locResult == TextToSpeech.LANG_MISSING_DATA || locResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(ukLocale)
                }

                val selectedVoice = tts?.voices?.firstOrNull { v ->
                    val name = v.name.lowercase(Locale.ROOT)
                    (v.locale.language == "en" && (name.contains("male") || name.contains("gbb") || name.contains("network")))
                } ?: tts?.voices?.firstOrNull { it.locale.language == "en" }

                if (selectedVoice != null) {
                    tts?.voice = selectedVoice
                    voiceInfoText.text = "Voice: ${selectedVoice.name} (${selectedVoice.locale})"
                } else {
                    voiceInfoText.text = "Voice: Default English"
                }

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

                ttsReady = true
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
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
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

    private fun speak(text: String, resumeListeningAfter: Boolean = false) {
        transcriptText.text = "ULTRON: $text"
        if (!ttsReady || tts == null) {
            if (resumeListeningAfter && isAwake) {
                mainHandler.postDelayed({ startListeningSafe() }, 500)
            }
            return
        }

        try {
            speechRecognizer?.stopListening()
        } catch (_: Exception) {
        }
        isListening = false

        val utteranceId = if (resumeListeningAfter) {
            "ULTRON_UTT_${System.
            
