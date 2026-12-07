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

