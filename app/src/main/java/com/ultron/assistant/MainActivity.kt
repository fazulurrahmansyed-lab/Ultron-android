package com.ultron.assistant

import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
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
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val tvOutput = findViewById<TextView>(R.id.tvOutput)
        val etPrompt = findViewById<TextInputEditText>(R.id.etPrompt)
        val btnSend = findViewById<MaterialButton>(R.id.btnSend)

        btnSend.setOnClickListener {
            val prompt = etPrompt.text?.toString()?.trim().orEmpty()
            if (prompt.isEmpty()) {
                tvOutput.text = "Pehle koi command likhein."
                return@setOnClickListener
            }

            btnSend.isEnabled = false
            etPrompt.text?.clear()
            tvOutput.text = "Ultron soch raha hoon..."

            scope.launch {
                val reply = sendPromptToGemini(prompt)
                tvOutput.text = cleanPlainText(reply)
                btnSend.isEnabled = true
            }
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
            val partObj = JSONObject().put("text", prompt)
            val contentObj = JSONObject().put("parts", JSONArray().put(partObj))

            val sysPart = JSONObject().put("text", ultonSystemInstruction)
            val sysInstructionObj = JSONObject().put("parts", JSONArray().put(sysPart))

            val bodyJson = JSONObject()
                .put("system_instruction", sysInstructionObj)
                .put("contents", JSONArray().put(contentObj))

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
        scope.cancel()
    }
}
