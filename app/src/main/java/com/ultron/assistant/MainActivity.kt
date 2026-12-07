package com.ultron.assistant

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private val apiKey = BuildConfig.GEMINI_API_KEY
    private val endpoint =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-lite:generateContent"

    private val ultronSystemInstruction =
        "You are ULTRON, a sharp, direct, capable personal assistant. Always reply in natural Roman English without formatting symbols like asterisks or bullet characters, and address the user as Shehzada when fitting."

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(Dispatchers.Main + Job())

    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var isSpeaking = false
    private var isMuted = false

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var isBusyRequest = false
    private var autoListenEnabled = true
    private var retryJob: Job? = null

    private var isDictationMode = false
    private val dictatedChunks = mutableListOf<String>()

    private val chatHistory = mutableListOf<Pair<String, String>>()

    private lateinit var tvOutput: TextView
    private lateinit var etPrompt: TextInputEditText
    private lateinit var btnSend: MaterialButton

    private val audioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) {
                setupSpeechRecognizer()
                scheduleListenRetry(300)
            } else {
                autoListenEnabled = false
                updateOutput(
                    "Mic permission nahi mili, Shehzada. Type karke command dein.",
                    speak = false
                )
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvOutput = findViewById(R.id.tvOutput)
        etPrompt = findViewById(R.id.etPrompt)
        btnSend = findViewById(R.id.btnSend)

        tts = TextToSpeech(this, this, "com.google.android.tts")

        btnSend.setOnClickListener {
            val prompt = etPrompt.text?.toString()?.trim().orEmpty()
            if (prompt.isNotEmpty()) {
                isDictationMode = false
                dictatedChunks.clear()
                submitPrompt(prompt)
            }
        }

        etPrompt.setOnLongClickListener {
            autoListenEnabled = true
            isDictationMode = false
            dictatedChunks.clear()
            stopListening()
            recreateSpeechRecognizer()
            ensureAudioPermissionAndListen()
            true
        }

        ensureAudioPermissionAndListen()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val enResult = tts?.setLanguage(Locale("en", "IN"))
            val isEnInvalid = enResult == TextToSpeech.LANG_MISSING_DATA ||
                enResult == TextToSpeech.LANG_NOT_SUPPORTED

            if (!isEnInvalid) {
                isTtsReady = true
            } else {
                val usResult = tts?.setLanguage(Locale.US)
                isTtsReady = usResult != TextToSpeech.LANG_MISSING_DATA &&
                    usResult != TextToSpeech.LANG_NOT_SUPPORTED
            }

            tts?.setPitch(1.0f)
            tts?.setSpeechRate(0.92f)

            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isSpeaking = true
                    runOnUiThread { stopListening() }
                }

                override fun onDone(utteranceId: String?) {
                    if (utteranceId == "ultron_last_chunk") {
                        isSpeaking = false
                        runOnUiThread {
                            scheduleListenRetry(600)
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    isSpeaking = false
                    runOnUiThread {
                        scheduleListenRetry(600)
                    }
                }
            })
        }
    }

    private fun ensureAudioPermissionAndListen() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            setupSpeechRecognizer()
            scheduleListenRetry(300)
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun setupSpeechRecognizer() {
        if (speechRecognizer != null) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            tvOutput.text = "Speech recognizer available nahi hai. Type karke command dein."
            return
        }

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    if (!isBusyRequest && !isSpeaking) {
                        if (isDictationMode) {
                            tvOutput.text = "Main
