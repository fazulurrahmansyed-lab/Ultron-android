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
import com.ultron.assistant.BuildConfig

class MainActivity : AppCompatActivity() {

    private val apiKey = BuildConfig.GEMINI_API_KEY

    private val endpoint =
            private val endpoint =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent"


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
                tvOutput.text = "Kripya pehle kuch likhein."
                return@setOnClickListener
            }

            if (apiKey == "YOUR_GEMINI_API_KEY" || apiKey.isBlank()) {
                tvOutput.text = "Pehle MainActivity.kt mein apni Gemini API key daalein."
                return@setOnClickListener
            }

            etPrompt.text?.clear()
            tvOutput.text = "Ultron soch raha hai..."
            btnSend.isEnabled = false

            scope.launch {
                try {
                    val reply = askGemini(prompt)
                    tvOutput.text = reply
                } catch (e: Exception) {
                    tvOutput.text = "Error: ${e.localizedMessage ?: "Connection failed"}"
                } finally {
                    btnSend.isEnabled = true
                }
            }
        }
    }

    private suspend fun askGemini(prompt: String): String = withContext(Dispatchers.IO) {
        val partObj = JSONObject().put("text", prompt)
        val contentObj = JSONObject().put("parts", JSONArray().put(partObj))
        val bodyJson = JSONObject().put("contents", JSONArray().put(contentObj))

        val mediaType = "application/json; charset=utf-8".toMediaType()
        val requestBody = bodyJson.toString().toRequestBody(mediaType)

        val request = Request.Builder()
            .url("$endpoint?key=$apiKey")
            .post(requestBody)
            .build()

        client.newCall(request).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw Exception("HTTP ${response.code}: $responseBody")
            }
            extractTextFromGeminiResponse(responseBody)
        }
    }

    private fun extractTextFromGeminiResponse(jsonText: String): String {
        val root = JSONObject(jsonText)
        val candidates = root.optJSONArray("candidates")
            ?: return "Koi jawab nahi mila."
        if (candidates.length() == 0) return "Koi jawab nahi mila."

        val content = candidates.getJSONObject(0).optJSONObject("content")
            ?: return "Jawab ka content nahi mila."
        val parts = content.optJSONArray("parts")
            ?: return "Jawab ke parts nahi mile."
        if (parts.length() == 0) return "Khali jawab aaya."

        val builder = StringBuilder()
        for (i in 0 until parts.length()) {
            val text = parts.getJSONObject(i).optString("text", "")
            if (text.isNotEmpty()) {
                builder.append(text)
            }
        }
        return builder.toString().trim().ifEmpty { "Khali jawab aaya." }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }
}
