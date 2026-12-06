package com.ultron.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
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
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent"

    private val ultonSystemInstruction =
        "You are ULTRON, a sharp, direct, capable personal assistant. Address the user respectfully as Shehzada when fitting. Reply clearly and concisely in plain text without markdown symbols like **, ##, or backticks."

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(Dispatchers.Main + Job())

    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var isMuted = false

    private val chatHistory = mutableListOf<Pair<String, String>>()

    private lateinit var tvOutput: TextView
    private lateinit var etPrompt: TextInputEditText
    private lateinit var btnSend: MaterialButton

    private val voiceInputLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                val spokenText = matches?.firstOrNull()?.trim().orEmpty()
                if (spokenText.isNotEmpty()) {
                    etPrompt.setText(spokenText)
                    submitPrompt(spokenText)
                }
            }
        }

    private val audioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) {
                launchVoiceRecognizer()
            } else {
                updateOutput("Mic permission nahi mili, Shehzada. Type karke command dein.", speak = false)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvOutput = findViewById(R.id.tvOutput)
        etPrompt = findViewById(R.id.etPrompt)
        btnSend = findViewById(R.id.btnSend)

        tts = TextToSpeech(this, this)

        btnSend.setOnClickListener {
            val prompt = etPrompt.text?.toString()?.trim().orEmpty()
            submitPrompt(prompt)
        }

        etPrompt.setOnLongClickListener {
            startVoiceInput()
            true
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val langResult = tts?.setLanguage(Locale.US)
            isTtsReady = langResult != TextToSpeech.LANG_MISSING_DATA &&
                langResult != TextToSpeech.LANG_NOT_SUPPORTED
            tts?.setPitch(0.9f)
            tts?.setSpeechRate(1.0f)
        }
    }

    private fun startVoiceInput() {
        val hasPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (hasPermission) {
            launchVoiceRecognizer()
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun launchVoiceRecognizer() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Ultron ko command dein...")
        }
        try {
            voiceInputLauncher.launch(intent)
        } catch (_: Exception) {
            updateOutput("Is device par voice recognizer available nahi hai.", speak = false)
        }
    }

    private fun submitPrompt(prompt: String) {
        if (prompt.isEmpty()) {
            updateOutput("Pehle koi command likhein ya input box dabakar bolein.", speak = false)
            return
        }

        val lower = prompt.lowercase(Locale.ROOT)
        etPrompt.text?.clear()

        if (lower == "clear chat" || lower == "clear") {
            chatHistory.clear()
            tts?.stop()
            updateOutput("Chat memory aur screen clear kar di gayi hai, Shehzada.", speak = false)
            return
        }

        if (lower == "mute voice" || lower == "mute") {
            isMuted = true
            tts?.stop()
            updateOutput("Voice output mute kar diya gaya hai.", speak = false)
            return
        }

        if (lower == "unmute voice" || lower == "unmute") {
            isMuted = false
            updateOutput("Voice output active kar diya gaya hai.", speak = true)
            return
        }

        if (lower == "show notes" || lower == "my notes") {
            updateOutput(getSavedNotesText(), speak = false)
            return
        }

        if (lower.startsWith("note ") || lower.startsWith("remember ")) {
            val noteContent = prompt.substringAfter(" ").trim()
            if (noteContent.isNotEmpty()) {
                saveNote(noteContent)
                updateOutput("Note save kar liya gaya hai: $noteContent", speak = true)
                return
            }
        }

        btnSend.isEnabled = false
        updateOutput("Ultron soch raha hoon...", speak = false)

        scope.launch {
            val rawReply = sendPromptToGemini(prompt)
            val cleanedReply = cleanPlainText(rawReply)

            if (!cleanedReply.startsWith("Error:")) {
                chatHistory.add("user" to prompt)
                chatHistory.add("model" to cleanedReply)
                if (chatHistory.size > 20) {
                    chatHistory.subList(0, chatHistory.size - 20).clear()
                }
            }

            updateOutput(cleanedReply, speak = !cleanedReply.startsWith("Error:"))
            btnSend.isEnabled = true
        }
    }

    private fun updateOutput(message: String, speak: Boolean) {
        tvOutput.text = message
        if (speak && !isMuted && isTtsReady) {
            tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "ultron_utterance")
        }
    }

    private fun saveNote(note: String) {
        val prefs = getSharedPreferences("ultron_notes", Context.MODE_PRIVATE)
        val existing = prefs.getString("notes_list", "").orEmpty()
        val updated = if (existing.isBlank()) note else "$existing\n- $note"
        prefs.edit().putString("notes_list", updated).apply()
    }

    private fun getSavedNotesText(): String {
        val prefs = getSharedPreferences("ultron_notes", Context.MODE_PRIVATE)
        val existing = prefs.getString("notes_list", "").orEmpty()
        return if (existing.isBlank()) {
            "Abhi koi saved note nahi hai, Shehzada."
        } else {
            "Saved Notes:\n- ${existing.replace("\n", "\n")}"
        }
    }

    private fun cleanPlainText(raw: String): String {
        return raw
            .replace("**", "")
            .replace("__", "")
            .replace("```", "")
            .replace(Regex("(?m)^#{1,6}\\s*"), "")
            .trim()
    }

    private suspend fun sendPromptToGemini(prompt: String): String = withContext(Dispatchers.IO) {
        try {
            val contentsArray = JSONArray()

            for ((role, msg) in chatHistory) {
                val part = JSONObject().put("text", msg)
                val turn = JSONObject()
                    .put("role", role)
                    .put("parts", JSONArray().put(part))
                contentsArray.put(turn)
            }

            val currentPart = JSONObject().put("text", prompt)
            val currentTurn = JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(currentPart))
            contentsArray.put(currentTurn)

            val sysPart = JSONObject().put("text", ultonSystemInstruction)
            val sysInstructionObj = JSONObject().put("parts", JSONArray().put(sysPart))

            val bodyJson = JSONObject()
                .put("system_instruction", sysInstructionObj)
                .put("contents", contentsArray)

            val requestBody = bodyJson.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url("$endpoint?key=$apiKey")
                .post(requestBody)
                .build()

            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext "Error: HTTP ${response.code}: $rawBody"
                }

                val json = JSONObject(rawBody)
                val candidates = json.optJSONArray("candidates") ?: return@withContext "Koi reply nahi aaya."
                val firstContent = candidates.optJSONObject(0)?.optJSONObject("content")
                val parts = firstContent?.optJSONArray("parts")
                val text = parts?.optJSONObject(0)?.optString("text")
                if (text.isNullOrBlank()) "Khali reply aaya." else text.trim()
            }
        } catch (e: Exception) {
            "Error: ${e.message ?: "Network problem"}"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        tts?.stop()
        tts?.shutdown()
        scope.cancel()
    }
}
package com.ultron.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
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
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent"

    private val ultonSystemInstruction =
        "You are ULTRON, a sharp, direct, capable personal assistant. Address the user respectfully as Shehzada when fitting. Reply clearly and concisely in plain text without markdown symbols like **, ##, or backticks."

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(Dispatchers.Main + Job())

    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var isMuted = false

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var isBusyRequest = false
    private var autoListenEnabled = true

    private val chatHistory = mutableListOf<Pair<String, String>>()

    private lateinit var tvOutput: TextView
    private lateinit var etPrompt: TextInputEditText
    private lateinit var btnSend: MaterialButton

    private val audioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) {
                setupSpeechRecognizer()
                startContinuousListening()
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

        tts = TextToSpeech(this, this)

        btnSend.setOnClickListener {
            val prompt = etPrompt.text?.toString()?.trim().orEmpty()
            submitPrompt(prompt)
        }

        // Long-press input box to manually speak a command anytime
        etPrompt.setOnLongClickListener {
            autoListenEnabled = true
            ensureAudioPermissionAndListen()
            true
        }

        ensureAudioPermissionAndListen()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val langResult = tts?.setLanguage(Locale.US)
            isTtsReady = langResult != TextToSpeech.LANG_MISSING_DATA &&
                langResult != TextToSpeech.LANG_NOT_SUPPORTED
            tts?.setPitch(0.9f)
            tts?.setSpeechRate(1.0f)
        }
    }

    private fun ensureAudioPermissionAndListen() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            setupSpeechRecognizer()
            startContinuousListening()
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun setupSpeechRecognizer() {
        if (speechRecognizer != null) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {}

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    isListening = false
                }

                override fun onError(error: Int) {
                    isListening = false
                    if (autoListenEnabled && !isBusyRequest) {
                        scope.launch {
                            delay(700)
                            if (autoListenEnabled && !isBusyRequest && !isListening) {
                                startContinuousListening()
                            }
                        }
                    }
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val heardText = matches?.firstOrNull()?.trim().orEmpty()

                    if (heardText.isNotEmpty()) {
                        handleSpokenPhrase(heardText)
                    }

                    if (autoListenEnabled && !isBusyRequest) {
                        scope.launch {
                            delay(800)
                            if (autoListenEnabled && !isBusyRequest && !isListening) {
                                startContinuousListening()
                            }
                        }
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {}

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun startContinuousListening() {
        if (isListening || isBusyRequest) return
        val recognizer = speechRecognizer ?: return

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        try {
            recognizer.startListening(intent)
        } catch (_: Exception) {
            isListening = false
        }
    }

    private fun stopListening() {
        isListening = false
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
        } catch (_: Exception) {
        }
    }

    private fun handleSpokenPhrase(spoken: String) {
        val normalized = spoken.lowercase(Locale.ROOT).trim()
        val wakePrefixes = listOf(
            "hello ultron",
            "hey ultron",
            "hi ultron",
            "ok ultron",
            "ultron"
        )

        val matchedPrefix = wakePrefixes.firstOrNull { prefix ->
            normalized == prefix || normalized.startsWith("$prefix ")
        }

        if (matchedPrefix != null) {
            val commandPart = spoken.substring(matchedPrefix.length).trim()
            etPrompt.setText(spoken)
            if (commandPart.isEmpty()) {
                submitPrompt("Hello Ultron, I am here.")
            } else {
                submitPrompt(commandPart)
            }
        }
    }

    private fun submitPrompt(prompt: String) {
        if (prompt.isEmpty()) {
            updateOutput("Pehle koi command likhein ya bolein.", speak = false)
            return
        }

        val lower = prompt.lowercase(Locale.ROOT)
        etPrompt.text?.clear()

        if (lower == "clear chat" || lower == "clear") {
            chatHistory.clear()
            tts?.stop()
            updateOutput("Chat memory aur screen clear kar di gayi hai, Shehzada.", speak = false)
            return
        }

        if (lower == "mute voice" || lower == "mute") {
            isMuted = true
            tts?.stop()
            updateOutput("Voice output mute kar diya gaya hai.", speak = false)
            return
        }

        if (lower == "unmute voice" || lower == "unmute") {
            isMuted = false
            updateOutput("Voice output active kar diya gaya hai.", speak = true)
            return
        }

        if (lower == "stop listening") {
            autoListenEnabled = false
            stopListening()
            updateOutput("Voice listener rok diya gaya hai.", speak = false)
            return
        }

        if (lower == "start listening") {
            autoListenEnabled = true
            ensureAudioPermissionAndListen()
            updateOutput("Voice listener chalu kar diya gaya hai.", speak = true)
            return
        }

        if (lower == "show notes" || lower == "my notes") {
            updateOutput(getSavedNotesText(), speak = false)
            return
        }

        if (lower.startsWith("note ") || lower.startsWith("remember ")) {
            val noteContent = prompt.substringAfter(" ").trim()
            if (noteContent.isNotEmpty()) {
                saveNote(noteContent)
                updateOutput("Note save kar liya gaya hai: $noteContent", speak = true)
                return
            }
        }

        isBusyRequest = true
        stopListening()
        btnSend.isEnabled = false
        updateOutput("Ultron soch raha hoon...", speak = false)

        scope.launch {
            val rawReply = sendPromptToGemini(prompt)
            val cleanedReply = cleanPlainText(rawReply)

            if (!cleanedReply.startsWith("Error:")) {
                chatHistory.add("user" to prompt)
                chatHistory.add("model" to cleanedReply)
                if (chatHistory.size > 20) {
                    chatHistory.subList(0, chatHistory.size - 20).clear()
                }
            }

            updateOutput(cleanedReply, speak = !cleanedReply.startsWith("Error:"))
            btnSend.isEnabled = true
            isBusyRequest = false

            if (autoListenEnabled) {
                delay(1200)
                if (autoListenEnabled && !isBusyRequest && !isListening) {
                    startContinuousListening()
                }
            }
        }
    }

    private fun updateOutput(message: String, speak: Boolean) {
        tvOutput.text = message
        if (speak && !isMuted && isTtsReady) {
            tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "ultron_utterance")
        }
    }

    private fun saveNote(note: String) {
        val prefs = getSharedPreferences("ultron_notes", Context.MODE_PRIVATE)
        val existing = prefs.getString("notes_list", "").orEmpty()
        val updated = if (existing.isBlank()) note else "$existing\n- $note"
        prefs.edit().putString("notes_list", updated).apply()
    }

    private fun getSavedNotesText(): String {
        val prefs = getSharedPreferences("ultron_notes", Context.MODE_PRIVATE)
        val existing = prefs.getString("notes_list", "").orEmpty()
        return if (existing.isBlank()) {
            "Abhi koi saved note nahi hai, Shehzada."
        } else {
            "Saved Notes:\n- ${existing.replace("\n", "\n")}"
        }
    }

    private fun cleanPlainText(raw: String): String {
        return raw
            .replace("**", "")
            .replace("__", "")
            .replace("```", "")
            .replace(Regex("(?m)^#{1,6}\\s*"), "")
            .trim()
    }

    private suspend fun sendPromptToGemini(prompt: String): String = withContext(Dispatchers.IO) {
        try {
            val contentsArray = JSONArray()

            for ((role, msg) in chatHistory) {
                val part = JSONObject().put("text", msg)
                val turn = JSONObject()
                    .put("role", role)
                    .put("parts", JSONArray().put(part))
                contentsArray.put(turn)
            }

            val currentPart = JSONObject().put("text", prompt)
            val currentTurn = JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(currentPart))
            contentsArray.put(currentTurn)

            val sysPart = JSONObject().put("text", ultonSystemInstruction)
            val sysInstructionObj = JSONObject().put("parts", JSONArray().put(sysPart))

            val bodyJson = JSONObject()
                .put("system_instruction", sysInstructionObj)
                .put("contents", contentsArray)

            val requestBody = bodyJson.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url("$endpoint?key=$apiKey")
                .post(requestBody)
                .build()

            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext "Error: HTTP ${response.code}: $rawBody"
                }

                val json = JSONObject(rawBody)
                val candidates = json.optJSONArray("candidates") ?: return@withContext "Koi reply nahi aaya."
                val firstContent = candidates.optJSONObject(0)?.optJSONObject("content")
                val parts = firstContent?.optJSONArray("parts")
                val text = parts?.optJSONObject(0)?.optString("text")
                if (text.isNullOrBlank()) "Khali reply aaya." else text.trim()
            }
        } catch (e: Exception) {
            "Error: ${e.message ?: "Network problem"}"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        autoListenEnabled = false
        stopListening()
        speechRecognizer?.destroy()
        speechRecognizer = null
        tts?.stop()
        tts?.shutdown()
        scope.cancel()
    }
}
