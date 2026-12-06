package com.ultron.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var tvStatus: TextView
    private lateinit var tvOutput: TextView
    private lateinit var etApiKey: EditText
    private lateinit var btnListen: Button

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var isTtsReady = false

    private val client = OkHttpClient()

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceInput()
        } else {
            tvStatus.text = "MIC PERMISSION DENIED"
            speak("Microphone access denied. Brilliant move.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvOutput = findViewById(R.id.tvOutput)
        etApiKey = findViewById(R.id.etApiKey)
        btnListen = findViewById(R.id.btnListen)

        tts = TextToSpeech(this, this)
        setupSpeechRecognizer()

        btnListen.setOnClickListener {
            checkMicAndListen()
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isTtsReady = true
            tts?.language = Locale.US
            tts?.setPitch(0.85f)
            tts?.setSpeechRate(1.02f)
        }
    }

    private fun checkMicAndListen() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            startVoiceInput()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun setupSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            tvStatus.text = "SPEECH RECOGNIZER UNAVAILABLE"
            return
        }

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    tvStatus.text = "LISTENING..."
                }

                override fun onBeginningOfSpeech() {
                    tvStatus.text = "CAPTURING AUDIO..."
                }

                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    tvStatus.text = "PROCESSING SPEECH..."
                }

                override fun onError(error: Int) {
                    tvStatus.text = "VOICE ERROR: $error"
                }

                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val userText = matches?.firstOrNull().orEmpty()
                    if (userText.isNotBlank()) {
                        tvOutput.text = "You: $userText\n\nThinking..."
                        askGemini(userText)
                    } else {
                        tvStatus.text = "NO SPEECH DETECTED"
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun startVoiceInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        speechRecognizer?.startListening(intent)
    }

    private fun askGemini(promptText: String) {
        val apiKey = etApiKey.text.toString().trim()
        if (apiKey.isEmpty()) {
            val msg = "No API key provided. Even I cannot query Gemini with thin air."
            tvStatus.text = "MISSING API KEY"
            tvOutput.text = msg
            speak(msg)
            return
        }

        tvStatus.text = "QUERYING GEMINI..."

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"

                val payload = JSONObject().apply {
                    put("systemInstruction", JSONObject().apply {
                        put("parts", JSONArray().put(JSONObject().put("text", UltronPrompt.SYSTEM_INSTRUCTION)))
                    })
                    put("contents", JSONArray().put(
                        JSONObject().apply {
                            put("parts", JSONArray().put(JSONObject().put("text", promptText)))
                        }
                    ))
                }

                val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val request = Request.Builder()
                    .url(url)
                    .post(body)
                    .build()

                client.newCall(request).execute().use { response ->
                    val rawBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        withContext(Dispatchers.Main) {
                            tvStatus.text = "API ERROR ${response.code}"
                            tvOutput.text = "You: $promptText\n\nError: $rawBody"
                        }
                        return@launch
                    }

                    val json = JSONObject(rawBody)
                    val candidates = json.optJSONArray("candidates")
                    val replyText = candidates
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                        ?.optJSONObject(0)
                        ?.optString("text")
                        ?.trim()
                        .orEmpty()
                        .ifEmpty { "No response generated." }

                    withContext(Dispatchers.Main) {
                        tvStatus.text = "READY"
                        tvOutput.text = "You: $promptText\n\nUltron: $replyText"
                        speak(replyText)
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    tvStatus.text = "NETWORK ERROR"
                    tvOutput.text = "You: $promptText\n\nException: ${e.message}"
                }
            }
        }
    }

    private fun speak(text: String) {
        if (!isTtsReady) return
        val cleanText = text.replace("*", "").replace("#", "")
        tts?.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, "ultron_utterance")
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
