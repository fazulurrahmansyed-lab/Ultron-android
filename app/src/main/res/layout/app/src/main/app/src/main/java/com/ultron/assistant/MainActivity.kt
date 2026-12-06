package com.ultron.assistant

import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val tvOutput = findViewById<TextView>(R.id.tvOutput)
        val etPrompt = findViewById<TextInputEditText>(R.id.etPrompt)
        val btnSend = findViewById<MaterialButton>(R.id.btnSend)

        btnSend.setOnClickListener {
            val prompt = etPrompt.text?.toString()?.trim().orEmpty()
            if (prompt.isNotEmpty()) {
                tvOutput.text = "Command received: $prompt"
                etPrompt.text?.clear()
            } else {
                tvOutput.text = "Kripya pehle kuch likhein."
            }
        }
    }
}
