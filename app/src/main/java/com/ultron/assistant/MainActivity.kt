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
            tts?.setSpeechRate(1.0f)
            tts?.setPitch(0.96f)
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

        val candidates = voices.filter { v ->
            val n = v.name.lowercase(Locale.ROOT)
            val isFemale = femaleWords.any { n.contains(it) }
            !isFemale
        }

        val best = candidates
            .sortedByDescending { v ->
                val n = v.name.lowercase(Locale.ROOT)
                val lang = v.locale.language.lowercase(Locale.ROOT)
                var score = 0

                if (lang == "en") score += 25
                if (!v.isNetworkConnectionRequired) score += 20
                if (maleWords.any { n.contains(it) }) score += 30
                if (v.quality == Voice.QUALITY_VERY_HIGH) score += 15
                else if (v.quality == Voice.QUALITY_HIGH) score += 10
                if (n.contains("network")) score -= 5

                score
            }
            .firstOrNull()

        if (best != null) {
            tts?.voice = best
        }
    }
