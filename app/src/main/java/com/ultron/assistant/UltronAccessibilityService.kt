package com.ultron.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class UltronAccessibilityService : AccessibilityService() {

    enum class Mode {
        IDLE,
        WA_OPEN_CHAT,
        WA_READY_FOR_MSG,
        WA_SEND_MSG,
        IG_OPEN_CHAT,
        IG_READY_FOR_MSG,
        IG_SEND_MSG,
        YT_SEARCH,
        YT_LIKE
    }

    companion object {
        var mode: Mode = Mode.IDLE
        var targetPerson: String? = null
        var textPayload: String? = null
        var onReadyCallback: ((String, String) -> Unit)? = null
        var onCompleteCallback: ((String) -> Unit)? = null

        private var step = 0
        private var announcedReady = false

        fun prepareWhatsAppChat(person: String, onReady: (String, String) -> Unit) {
            mode = Mode.WA_OPEN_CHAT
            targetPerson = person.trim()
            textPayload = null
            onReadyCallback = onReady
            onCompleteCallback = null
            step = 0
            announcedReady = false
        }

        fun sendWhatsAppText(msg: String, onComplete: (String) -> Unit) {
            textPayload = msg.trim()
            mode = Mode.WA_SEND_MSG
            onCompleteCallback = onComplete
        }

        fun prepareInstagramChat(person: String, onReady: (String, String) -> Unit) {
            mode = Mode.IG_OPEN_CHAT
            targetPerson = person.trim()
            textPayload = null
            onReadyCallback = onReady
            onCompleteCallback = null
            step = 0
            announcedReady = false
        }

        fun sendInstagramText(msg: String, onComplete: (String) -> Unit) {
            textPayload = msg.trim()
            mode = Mode.IG_SEND_MSG
            onCompleteCallback = onComplete
        }

        fun runYouTubeSearch(query: String, onComplete: (String) -> Unit) {
            mode = Mode.YT_SEARCH
            textPayload = query.trim()
            onCompleteCallback = onComplete
            step = 0
        }

        fun runYouTubeLike(onComplete: (String) -> Unit) {
            mode = Mode.YT_LIKE
            textPayload = null
            onCompleteCallback = onComplete
            step = 0
        }

        fun clearAll() {
            mode = Mode.IDLE
            targetPerson = null
            textPayload = null
            onReadyCallback = null
            onCompleteCallback = null
            step = 0
            announcedReady = false
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var isWorking = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (mode == Mode.IDLE || isWorking) return
        val pkg = event?.packageName?.toString().orEmpty()

        isWorking = true
        handler.postDelayed({
            try {
                when (mode) {
                    Mode.WA_OPEN_CHAT, Mode.WA_READY_FOR_MSG, Mode.WA_SEND_MSG -> {
                        if (pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b") {
                            handleWhatsApp()
                        }
                    }

                    Mode.IG_OPEN_CHAT, Mode.IG_READY_FOR_MSG, Mode.IG_SEND_MSG -> {
                        if (pkg == "com.instagram.android") {
                            handleInstagram()
                        }
                    }

                    Mode.YT_SEARCH -> {
                        if (pkg == "com.google.android.youtube") {
                            handleYouTubeSearch()
                        }
                    }

                    Mode.YT_LIKE -> {
                        if (pkg == "com.google.android.youtube") {
                            handleYouTubeLike()
                        }
                    }

                    Mode.IDLE -> Unit
                }
            } finally {
                isWorking = false
            }
        }, 700)
    }

    private fun handleWhatsApp() {
        val root = rootInActiveWindow ?: return
        val person = targetPerson.orEmpty()
        val edits = mutableListOf<AccessibilityNodeInfo>()
        collectEditTexts(root, edits)

        when (mode) {
            Mode.WA_OPEN_CHAT -> {
                if (step == 0) {
                    if (edits.isNotEmpty()) {
                        setText(edits.first(), person)
                        step = 1
                    } else if (clickByKeywords(root, listOf("search", "tlash", "dhondein"))) {
                        step = 1
                    }
                } else if (step == 1) {
                    if (edits.isNotEmpty()) {
                        setText(edits.first(), person)
                        handler.postDelayed({
                            val r2 = rootInActiveWindow ?: return@postDelayed
                            if (clickMatchingText(r2, person)) {
                                step = 2
                            }
                        }, 650)
                    }
                } else if (step >= 2 && edits.isNotEmpty() && !announcedReady) {
                    announcedReady = true
                    mode = Mode.WA_READY_FOR_MSG
                    val cb = onReadyCallback
                    handler.post {
                        cb?.invoke("WhatsApp", person)
                    }
                }
            }

            Mode.WA_READY_FOR_MSG -> {
                // Waiting for user's spoken message
            }

            Mode.WA_SEND_MSG -> {
                val msg = textPayload.orEmpty()
                if (msg.isEmpty()) return
                val box = edits.lastOrNull() ?: return
                setText(box, msg)
                handler.postDelayed({
                    val r3 = rootInActiveWindow ?: return@postDelayed
                    if (!clickByKeywords(r3, listOf("send", "bhejein", "bhej"))) {
                        tapBottomRight()
                    }
                    val done = onCompleteCallback
                    clearAll()
                    handler.post {
                        done?.invoke("Ho gaya Shehzada, $person ko WhatsApp message bhej diya hai.")
                    }
                }, 500)
            }

            else -> Unit
        }
    }

    private fun handleInstagram() {
        val root = rootInActiveWindow ?: return
        val person = targetPerson.orEmpty()
        val edits = mutableListOf<AccessibilityNodeInfo>()
        collectEditTexts(root, edits)

        when (mode) {
            Mode.IG_OPEN_CHAT -> {
                if (step == 0) {
                    if (edits.isNotEmpty()) {
                        setText(edits.first(), person)
                        step = 1
                    } else if (clickByKeywords(root, listOf("search", "messenger", "direct", "share"))) {
                        step = 1
                    }
                } else if (step == 1) {
                    if (edits.isNotEmpty()) {
                        setText(edits.first(), person)
                        handler.postDelayed({
                            val r2 = rootInActiveWindow ?: return@postDelayed
                            if (clickMatchingText(r2, person)) {
                                step = 2
                            }
                        }, 700)
                    }
                } else if (step >= 2 && edits.isNotEmpty() && !announcedReady) {
                    announcedReady = true
                    mode = Mode.IG_READY_FOR_MSG
                    val cb = onReadyCallback
                    handler.post {
                        cb?.invoke("Instagram", person)
                    }
                }
            }

            Mode.IG_READY_FOR_MSG -> {
                // Waiting for user's spoken message
            }

            Mode.IG_SEND_MSG -> {
                val msg = textPayload.orEmpty()
                if (msg.isEmpty()) return
                val box = edits.lastOrNull() ?: return
                setText(box, msg)
                handler.postDelayed({
                    val r3 = rootInActiveWindow ?: return@postDelayed
                    if (!clickByKeywords(r3, listOf("send"))) {
                        tapBottomRight()
                    }
                    val done = onCompleteCallback
                    clearAll()
                    handler.post {
                        done?.invoke("Done Shehzada, Instagram par $person ko message bhej diya hai.")
                    }
                }, 500)
            }

            else -> Unit
        }
    }

    private fun handleYouTubeSearch() {
        val query = textPayload.orEmpty()
        if (query.isEmpty()) {
            clearAll()
            return
        }
        val root = rootInActiveWindow ?: return
        val boxes = mutableListOf<AccessibilityNodeInfo>()
        collectEditTexts(root, boxes)

        val searchBox = boxes.firstOrNull()
        if (searchBox != null) {
            setText(searchBox, query)
            handler.postDelayed({
                val r2 = rootInActiveWindow ?: return@postDelayed
                if (!clickByKeywords(r2, listOf("search", "enter", "go"))) {
                    tapBottomRight()
                }
                val done = onCompleteCallback
                clearAll()
                handler.post {
                    done?.invoke("YouTube par $query search kar diya hai Shehzada.")
                }
            }, 500)
        } else {
            clickByKeywords(root, listOf("search"))
        }
    }

    private fun handleYouTubeLike() {
        val root = rootInActiveWindow ?: return
        if (clickByKeywords(root, listOf("like this video", "like"))) {
            val done = onCompleteCallback
            clearAll()
            handler.post {
                done?.invoke("Video like kar diya hai Shehzada.")
            }
        }
    }

    private fun collectEditTexts(node: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        if (node.className?.toString()?.contains("EditText", ignoreCase = true) == true) {
            out.add(node)
        }
        for (i in 0 until node.childCount) {
            collectEditTexts(node.getChild(i), out)
        }
    }

    private fun setText(node: AccessibilityNodeInfo, text: String) {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun clickMatchingText(root: AccessibilityNodeInfo, target: String): Boolean {
        val lower = target.lowercase()
        val match = findNodeContainingText(root, lower) ?: return false
        var clickable: AccessibilityNodeInfo? = match
        while (clickable != null && !clickable.isClickable) {
            clickable = clickable.parent
        }
        return (clickable ?: match).performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun findNodeContainingText(node: AccessibilityNodeInfo?, query: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val t = node.text?.toString()?.lowercase().orEmpty()
        val d = node.contentDescription?.toString()?.lowercase().orEmpty()
        if (t.contains(query) || d.contains(query)) return node
        for (i in 0 until node.childCount) {
            val found = findNodeContainingText(node.getChild(i), query)
            if (found != null) return found
        }
        return null
    }

    private fun clickByKeywords(root: AccessibilityNodeInfo, keywords: List<String>): Boolean {
        val target = findClickableByKeywords(root, keywords) ?: return false
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun findClickableByKeywords(node: AccessibilityNodeInfo?, keywords: List<String>): AccessibilityNodeInfo? {
        if (node == null) return null
        val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
        val text = node.text?.toString()?.lowercase().orEmpty()
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        if (keywords.any { desc.contains(it) || text.contains(it) || id.contains(it) }) {
            var clickable: AccessibilityNodeInfo? = node
            while (clickable != null && !clickable.isClickable) {
                clickable = clickable.parent
            }
            if (clickable != null) return clickable
        }
        for (i in 0 until node.childCount) {
            val found = findClickableByKeywords(node.getChild(i), keywords)
            if (found != null) return found
        }
        return null
    }

    private fun tapBottomRight() {
        val metrics = resources.displayMetrics
        val path = Path().apply {
            moveTo(metrics.widthPixels * 0.90f, metrics.heightPixels * 0.90f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        dispatchGesture(gesture, null, null)
    }

    override fun onInterrupt() {}
}
