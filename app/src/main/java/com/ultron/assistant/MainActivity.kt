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
                            tvOutput.text = "Main sun raha hoon, bolte rahein. Poora hone par 'Okay' ya 'Bhej do' bolein, Shehzada."
                        } else {
                            tvOutput.text = "Mic sun raha hai... 'Hello' bol kar shuru karein, Shehzada."
                        }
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
                    if (autoListenEnabled && !isBusyRequest && !isSpeaking) {
                        scheduleListenRetry(700)
                    }
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val heardText = matches?.firstOrNull()?.trim().orEmpty()
                    if (heardText.isNotEmpty()) {
                        handleSpokenPhrase(heardText)
                    } else {
                        scheduleListenRetry(400)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty() && !isBusyRequest && !isSpeaking) {
                        if (isDictationMode) {
                            val existing = dictatedChunks.joinToString(" ")
                            val combined = if (existing.isBlank()) partial else "$existing$partial"
                            etPrompt.setText(combined)
                        } else {
                            etPrompt.setText(partial)
                        }
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun recreateSpeechRecognizer() {
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
    }

    private fun scheduleListenRetry(delayMs: Long) {
        if (!autoListenEnabled || isBusyRequest || isSpeaking) return
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(delayMs)
            if (autoListenEnabled && !isBusyRequest && !isSpeaking && !isListening) {
                if (speechRecognizer == null) {
                    setupSpeechRecognizer()
                }
                startContinuousListening()
            }
        }
    }

    private fun startContinuousListening() {
        if (isListening || isBusyRequest || isSpeaking) return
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
            recreateSpeechRecognizer()
            scheduleListenRetry(1000)
        }
    }

    private fun stopListening() {
        retryJob?.cancel()
        isListening = false
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
        } catch (_: Exception) {
        }
    }

    private fun handleSpokenPhrase(spoken: String) {
        val trimmedSpoken = spoken.trim()
        val normalized = trimmedSpoken.lowercase(Locale.ROOT)

        val wakeWords = listOf("hello", "hello ultron", "hey ultron", "hi ultron", "ok ultron", "ultron")
        val isWakeWord = wakeWords.any { normalized == it || normalized.startsWith("$it ") }

        if (!isDictationMode) {
            if (!isWakeWord) {
                etPrompt.setText(trimmedSpoken)
                scheduleListenRetry(400)
                return
            }

            isDictationMode = true
            dictatedChunks.clear()

            val matchedPrefix = wakeWords
                .filter { normalized == it || normalized.startsWith("$it ") }
                .maxByOrNull { it.length }

            val remainder = if (matchedPrefix != null) {
                trimmedSpoken.substring(matchedPrefix.length).trim()
            } else {
                ""
            }

            if (remainder.isNotEmpty()) {
                dictatedChunks.add(remainder)
                etPrompt.setText(remainder)
            } else {
                etPrompt.setText("")
            }

            tvOutput.text = "Ji Shehzada, main sun aur type kar raha hoon. Jab poora ho jaye to 'Okay' ya 'Bhej do' bolein."
            scheduleListenRetry(350)
            return
        }

        val finishMarkers = listOf("okay", "ok", "bhej do", "send kar do", "send karo", "done")
        val foundMarker = finishMarkers.firstOrNull { marker ->
            normalized == marker ||
                normalized.endsWith(" $marker") ||
                normalized.startsWith("$marker ") ||
                normalized.contains(" $marker ")
        }

        if (foundMarker != null) {
            val cleanedTail = removeFinishMarker(trimmedSpoken, foundMarker)
            if (cleanedTail.isNotEmpty()) {
                dictatedChunks.add(cleanedTail)
            }

            val finalCommand = dictatedChunks.joinToString(" ").trim()
            isDictationMode = false
            dictatedChunks.clear()
            etPrompt.setText(finalCommand)

            if (finalCommand.isNotEmpty()) {
                submitPrompt(finalCommand)
            } else {
                updateOutput("Koi command nahi mili, Shehzada. 'Hello' bol kar dobara shuru karein.", speak = false)
                scheduleListenRetry(600)
            }
            return
        }

        dictatedChunks.add(trimmedSpoken)
        val currentFullText = dictatedChunks.joinToString(" ").trim()
        etPrompt.setText(currentFullText)
        tvOutput.text = "Type ho raha hai... 'Okay' ya 'Bhej do' bol kar mukammal karein, Shehzada."
        scheduleListenRetry(350)
    }

    private fun removeFinishMarker(text: String, marker: String): String {
        val regex = Regex("(?i)\\b${Regex.escape(marker)}\\b")
        return text.replace(regex, " ").replace(Regex("\\s+"), " ").trim()
    }

    private fun submitPrompt(prompt: String) {
        if (prompt.isEmpty()) {
            updateOutput("Pehle koi command likhein ya bolein, Shehzada.", speak = false)
            scheduleListenRetry(800)
            return
        }

        val lower = prompt.lowercase(Locale.ROOT).trim()
        etPrompt.text?.clear()

        if (lower == "clear chat" || lower == "clear") {
            chatHistory.clear()
            isSpeaking = false
            tts?.stop()
            updateOutput("Chat memory aur screen clear kar di gayi hai, Shehzada.", speak = false)
            scheduleListenRetry(700)
            return
        }

        if (lower == "mute voice" || lower == "mute") {
            isMuted = true
            isSpeaking = false
            tts?.stop()
            updateOutput("Voice output mute kar diya gaya hai, Shehzada.", speak = false)
            scheduleListenRetry(700)
            return
        }

        if (lower == "unmute voice" || lower == "unmute") {
            isMuted = false
            updateOutput("Voice output active kar diya gaya hai, Shehzada.", speak = true)
            return
        }

        if (lower == "stop listening") {
            autoListenEnabled = false
            isDictationMode = false
            dictatedChunks.clear()
            stopListening()
            updateOutput("Voice listener rok diya gaya hai, Shehzada.", speak = false)
            return
        }

        if (lower == "start listening") {
            autoListenEnabled = true
            ensureAudioPermissionAndListen()
            updateOutput("Voice listener chalu kar diya gaya hai, Shehzada.", speak = true)
            return
        }

        if (lower == "show notes" || lower == "my notes") {
            updateOutput(getSavedNotesText(), speak = false)
            scheduleListenRetry(800)
            return
        }

        if (lower.startsWith("note ") || lower.startsWith("remember ")) {
            val noteContent = prompt.substringAfter(" ").trim()
            if (noteContent.isNotEmpty()) {
                saveNote(noteContent)
                updateOutput("Note save kar liya gaya hai: $noteContent, Shehzada.", speak = true)
                return
            }
        }

        if (lower.startsWith("open ")) {
            val targetName = prompt.substringAfter(" ").trim()
            if (targetName.isNotEmpty()) {
                openAppByName(targetName)
                return
            }
        }

        if (handleWhatsAppMessageCommand(prompt)) {
            return
        }

        isBusyRequest = true
        stopListening()
        btnSend.isEnabled = false
        updateOutput("Ultron soch raha hoon, Shehzada...", speak = false)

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

            val shouldSpeak = !cleanedReply.startsWith("Error:") && !isMuted && isTtsReady
            updateOutput(cleanedReply, speak = shouldSpeak)
            btnSend.isEnabled = true
            isBusyRequest = false

            if (!shouldSpeak && !isSpeaking) {
                scheduleListenRetry(900)
            }
        }
    }

    private fun handleWhatsAppMessageCommand(rawCommand: String): Boolean {
        val lower = rawCommand.lowercase(Locale.ROOT).trim()
        val triggers = listOf(
            "send message to ",
            "send whatsapp to ",
            "message to ",
            "whatsapp to ",
            "message ",
            "whatsapp "
        )
        val matchedTrigger = triggers.firstOrNull { lower.startsWith(it) } ?: return false

        val rest = rawCommand.substring(matchedTrigger.length).trim()
        if (rest.isEmpty()) {
            updateOutput("Kis dost ka naam aur kya message bhejna hai, Shehzada?", speak = true)
            return true
        }

        val splitByPhrase = rest.split(
            Regex("\\s+(?:ye message|message|bol kar|ki)\\s+", RegexOption.IGNORE_CASE),
            limit = 2
        )

        val (contactName, messageBody) = if (splitByPhrase.size == 2) {
            splitByPhrase[0].trim() to splitByPhrase[1].trim()
        } else {
            val parts = rest.split(Regex("\\s+"), limit = 2)
            if (parts.size < 2) {
                updateOutput("${parts[0]} ko kya message bhejna hai, Shehzada?", speak = true)
                return true
            }
            parts[0].trim() to parts[1].trim()
        }

        val finalMessage = if (messageBody.isBlank()) {
            "Assalamu Alaikum wa Rahmatullah wa Barakatuh, khairiyat se ho?"
        } else {
            messageBody
        }

        UltronAccessibilityService.queueWhatsAppDelivery(contactName, finalMessage)

        return try {
            val launchIntent = packageManager.getLaunchIntentForPackage("com.whatsapp")
                ?: packageManager.getLaunchIntentForPackage("com.whatsapp.w4b")

            if (launchIntent == null) {
                UltronAccessibilityService.clearPending()
                updateOutput("WhatsApp phone mein nahi mila, Shehzada.", speak = true)
                return true
            }

            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launchIntent)
            updateOutput("$contactName ko message bhej raha hoon, Shehzada.", speak = true)
            true
        } catch (_: Exception) {
            UltronAccessibilityService.clearPending()
            updateOutput("WhatsApp open nahi ho saka, Shehzada.", speak = true)
            true
        }
    }

    private fun openAppByName(rawName: String) {
        val cleaned = rawName.lowercase(Locale.ROOT).trim()
        val knownPackages = mapOf(
            "youtube" to "com.google.android.youtube",
            "whatsapp" to "com.whatsapp",
            "whatsapp business" to "com.whatsapp.w4b",
            "instagram" to "com.instagram.android",
            "chrome" to "com.android.chrome",
            "maps" to "com.google.android.apps.maps",
            "google maps" to "com.google.android.apps.maps",
            "camera" to "com.android.camera",
            "settings" to "com.android.settings",
            "gmail" to "com.google.android.gm",
            "telegram" to "org.telegram.messenger",
            "capcut" to "com.lemon.lvoverseas"
        )

        val directPkg = knownPackages.entries.firstOrNull { cleaned.contains(it.key) }?.value
        if (directPkg != null) {
            val launchIntent = packageManager.getLaunchIntentForPackage(directPkg)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launchIntent)
                updateOutput("$rawName open kar raha hoon, Shehzada.", speak = true)
                return
            }
        }

        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val resolveList = packageManager.queryIntentActivities(mainIntent, 0)
        val matchedApp = resolveList.firstOrNull { info ->
            val label = info.loadLabel(packageManager)?.toString()?.lowercase(Locale.ROOT).orEmpty()
            label.isNotEmpty() && (label.contains(cleaned) || cleaned.contains(label))
        }

        if (matchedApp != null) {
            val pkg = matchedApp.activityInfo.packageName
            val launchIntent = packageManager.getLaunchIntentForPackage(pkg)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launchIntent)
                updateOutput("${matchedApp.loadLabel(packageManager)} open kar raha hoon, Shehzada.", speak = true)
                return
            }
        }

        updateOutput("$rawName app phone mein nahi mili, Shehzada.", speak = true)
    }

    private fun updateOutput(message: String, speak: Boolean) {
        tvOutput.text = message
        if (speak && !isMuted && isTtsReady) {
            isSpeaking = true
            stopListening()
            speakInChunks(message)
        } else if (!isSpeaking) {
            scheduleListenRetry(600)
        }
    }

    private fun speakInChunks(text: String) {
        val engine = tts ?: run {
            isSpeaking = false
            scheduleListenRetry(600)
            return
        }
        val sentences = text
            .split(Regex("(?<=[.!?])\\s+|\\n+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (sentences.isEmpty()) {
            isSpeaking = false
            scheduleListenRetry(600)
            return
        }

        sentences.forEachIndexed { index, part ->
            val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val utteranceId = if (index == sentences.lastIndex) {
                "ultron_last_chunk"
            } else {
                "ultron_chunk_$index"
            }
            engine.speak(part, queueMode, null, utteranceId)
        }
    }

    private fun saveNote(note: String) {
        val prefs = getSharedPreferences("ultron_notes", Context.MODE_PRIVATE)
        val existing = prefs.getString("notes_list", "").orEmpty()
        val updated = if (existing.isBlank()) note else "$existing\n$note"
        prefs.edit().putString("notes_list", updated).apply()
    }

    private fun getSavedNotesText(): String {
        val prefs = getSharedPreferences("ultron_notes", Context.MODE_PRIVATE)
        val existing = prefs.getString("notes_list", "").orEmpty()
        return if (existing.isBlank()) {
            "Abhi koi saved note nahi hai, Shehzada."
        } else {
            "Saved Notes:\n- ${existing.replace("\n", "\n- ")}"
        }
    }

    private fun cleanPlainText(raw: String): String {
        return raw
            .replace("**", "")
            .replace("__", "")
            .replace("```", "")
            .replace(Regex("(?m)^#{1,6}\\s*"), "")
            .replace(Regex("[*_~`]"), "")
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

            val sysPart = JSONObject().put("text", ultronSystemInstruction)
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
        isSpeaking = false
        stopListening()
        recreateSpeechRecognizer()
        tts?.stop()
        tts?.shutdown()
        scope.cancel()
    }
}

class UltronAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString().orEmpty()
        if (!pkg.contains("whatsapp")) return

        val targetContact = pendingContact?.trim().orEmpty()
        val messageToSend = pendingMessage?.trim().orEmpty()
        if (targetContact.isEmpty() || messageToSend.isEmpty()) return

        val root = rootInActiveWindow ?: return
        val now = System.currentTimeMillis()
        if (now - lastActionTime < 700) return

        val messageInput = findFirstEditableNode(root)
        if (messageInput != null) {
            val currentText = messageInput.text?.toString().orEmpty()
            if (currentText != messageToSend) {
                val args = Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        messageToSend
                    )
                }
                if (messageInput.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    lastActionTime = now
                }
                return
            }

            val sendBtn = findSendButton(root)
            if (sendBtn != null && performClickUpward(sendBtn)) {
                lastActionTime = now
                clearPending()
            }
            return
        }

        if (!searchClicked) {
            val searchNode = findSearchNode(root)
            if (searchNode != null && performClickUpward(searchNode)) {
                searchClicked = true
                lastActionTime = now
            }
            return
        }

        val searchInput = findFirstEditableNode(root)
        if (searchInput != null) {
            val currentSearch = searchInput.text?.toString().orEmpty()
            if (!currentSearch.equals(targetContact, ignoreCase = true)) {
                val args = Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        targetContact
                    )
                }
                if (searchInput.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    lastActionTime = now
                }
                return
            }

            val matchingRow = findMatchingContactRow(root, targetContact)
            if (matchingRow != null && performClickUpward(matchingRow)) {
                lastActionTime = now
                searchClicked = false
            }
        }
    }

    override fun onInterrupt() {}

    private fun findFirstEditableNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isEnabled) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findFirstEditableNode(child)
            if (found != null) return found
        }
        return null
    }

    private fun findSearchNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val desc = node.contentDescription?.toString().orEmpty().lowercase(Locale.ROOT)
        val txt = node.text?.toString().orEmpty().lowercase(Locale.ROOT)
        if (desc.contains("search") || txt.contains("search")) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findSearchNode(child)
            if (found != null) return found
        }
        return null
    }

    private fun findSendButton(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val desc = node.contentDescription?.toString().orEmpty().lowercase(Locale.ROOT)
        val txt = node.text?.toString().orEmpty().lowercase(Locale.ROOT)
        if (desc == "send" || txt == "send") {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findSendButton(child)
            if (found != null) return found
        }
        return null
    }

    private fun findMatchingContactRow(
        node: AccessibilityNodeInfo,
        targetName: String
    ): AccessibilityNodeInfo? {
        val lowerTarget = targetName.lowercase(Locale.ROOT)
        val txt = node.text?.toString().orEmpty().lowercase(Locale.ROOT)
        val desc = node.contentDescription?.toString().orEmpty().lowercase(Locale.ROOT)
        if (txt.contains(lowerTarget) || desc.contains(lowerTarget)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findMatchingContactRow(child, targetName)
            if (found != null) return found
        }
        return null
    }

    private fun performClickUpward(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
        }
        return false
    }

    companion object {
        @Volatile
        private var pendingContact: String? = null

        @Volatile
        private var pendingMessage: String? = null

        @Volatile
        private var searchClicked: Boolean = false

        @Volatile
        private var lastActionTime: Long = 0L

        fun queueWhatsAppDelivery(contactName: String, message: String) {
            pendingContact = contactName
            pendingMessage = message
            searchClicked = false
            lastActionTime = 0L
        }

        fun clearPending() {
            pendingContact = null
            pendingMessage = null
            searchClicked = false
        }
    }
}
