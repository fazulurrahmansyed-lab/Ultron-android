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

    enum class StepState {
        IDLE,
        WA_OPEN_SEARCH,
        WA_TYPE_CONTACT,
        WA_OPEN_CHAT,
        WA_READY_FOR_MESSAGE,
        WA_SENDING_MESSAGE,
        YT_SEARCHING,
        YT_LIKING
    }

    companion object {
        var state: StepState = StepState.IDLE
        var contactName: String? = null
        var pendingText: String? = null
        var onChatReadyCallback: ((String) -> Unit)? = null
        var onTaskDoneCallback: ((String) -> Unit)? = null
        private var chatReadyAnnounced = false

        fun startWhatsAppChatStep(
            contact: String,
            onReady: (String) -> Unit
        ) {
            state = StepState.WA_OPEN_SEARCH
            contactName = contact.trim()
            pendingText = null
            chatReadyAnnounced = false
            onChatReadyCallback = onReady
            onTaskDoneCallback = null
        }

        fun sendWhatsAppMessageNow(
            message: String,
            onDone: (String) -> Unit
        ) {
            pendingText = message.trim()
            state = StepState.WA_SENDING_MESSAGE
            onTaskDoneCallback = onDone
        }

        fun startYouTubeSearch(query: String, onDone: (String) -> Unit) {
            state = StepState.YT_SEARCHING
            pendingText = query.trim()
            onTaskDoneCallback = onDone
        }

        fun startYouTubeLike(onDone: (String) -> Unit) {
            state = StepState.YT_LIKING
            pendingText = null
            onTaskDoneCallback = onDone
        }

        fun resetState() {
            state = StepState.IDLE
            contactName = null
            pendingText = null
            chatReadyAnnounced = false
            onChatReadyCallback = null
            onTaskDoneCallback = null
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var busy = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (state == StepState.IDLE || busy) return
        val pkg = event?.packageName?.toString().orEmpty()

        busy = true
        handler.postDelayed({
            try {
                when (state) {
                    StepState.WA_OPEN_SEARCH,
                    StepState.WA_TYPE_CONTACT,
                    StepState.WA_OPEN_CHAT,
                    StepState.WA_READY_FOR_MESSAGE,
                    StepState.WA_SENDING_MESSAGE -> {
                        if (pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b") {
                            stepWhatsApp()
                        }
                    }

                    StepState.YT_SEARCHING -> {
                        if (pkg == "com.google.android.youtube") {
                            stepYouTubeSearch()
                        }
                    }

                    StepState.YT_LIKING -> {
                        if (pkg == "com.google.android.youtube") {
                            stepYouTubeLike()
                        }
                    }

                    else -> Unit
                }
            } finally {
                busy = false
            }
        }, 750)
    }

    private fun stepWhatsApp() {
        val root = rootInActiveWindow ?: return
        val target = contactName.orEmpty()
        val edits = mutableListOf<AccessibilityNodeInfo>()
        collectEditTexts(root, edits)

        when (state) {
            StepState.WA_OPEN_SEARCH -> {
                if (edits.isNotEmpty()) {
                    state = StepState.WA_TYPE_CONTACT
                    setText(edits.first(), target)
                } else if (clickByKeywords(root, listOf("search", "tlash", "dhondein"))) {
                    state = StepState.WA_TYPE_CONTACT
                }
            }

            StepState.WA_TYPE_CONTACT -> {
                if (edits.isNotEmpty()) {
                    setText(edits.first(), target)
                    handler.postDelayed({
                        val r2 = rootInActiveWindow ?: return@postDelayed
                        if (clickMatchingText(r2, target)) {
                            state = StepState.WA_OPEN_CHAT
                        }
                    }, 700)
                }
            }

            StepState.WA_OPEN_CHAT -> {
                val chatBoxes = mutableListOf<AccessibilityNodeInfo>()
                collectEditTexts(root, chatBoxes)
                if (chatBoxes.isNotEmpty() && !chatReadyAnnounced) {
                    chatReadyAnnounced = true
                    state = StepState.WA_READY_FOR_MESSAGE
                    val cb = onChatReadyCallback
                    handler.post {
                        cb?.invoke(target)
                    }
                }
            }

            StepState.WA_READY_FOR_MESSAGE -> {
                // Waiting for user's spoken message
            }

            StepState.WA_SENDING_MESSAGE -> {
                val msg = pendingText.orEmpty()
                if (msg.isEmpty()) return
                val chatBoxes = mutableListOf<AccessibilityNodeInfo>()
                collectEditTexts(root, chatBoxes)
                val msgInput = chatBoxes.lastOrNull()
                if (msgInput != null) {
                    setText(msgInput, msg)
                    handler.postDelayed({
                        val r3 = rootInActiveWindow ?: return@postDelayed
                        if (!clickByKeywords(r3, listOf("send", "bhejein", "bhej"))) {
                            tapBottomRight()
                        }
                        val doneCb = onTaskDoneCallback
                        resetState()
                        handler.post {
                            doneCb?.invoke("Ji Shehzada, $target ko message bhej diya gaya hai.")
                        }
                    }, 550)
                }
            }

            else -> Unit
        }
    }

    private fun stepYouTubeSearch() {
        val query = pendingText.orEmpty()
        if (query.isEmpty()) {
            resetState()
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
                val doneCb = onTaskDoneCallback
                resetState()
                handler.post {
                    doneCb?.invoke("Ji Shehzada, YouTube par $query search kar diya gaya hai.")
                }
            }, 500)
        } else {
            clickByKeywords(root, listOf("search"))
        }
    }

    private fun stepYouTubeLike() {
        val root = rootInActiveWindow ?: return
        if (clickByKeywords(root, listOf("like this video", "like"))) {
            val doneCb = onTaskDoneCallback
            resetState()
            handler.post {
                doneCb?.invoke("Ji Shehzada, YouTube video like kar diya gaya hai.")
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
