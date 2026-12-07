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

    enum class ActionType {
        NONE,
        WHATSAPP_SEND,
        YOUTUBE_SEARCH,
        YOUTUBE_LIKE,
        INSTAGRAM_MESSAGE
    }

    companion object {
        var currentAction: ActionType = ActionType.NONE
        var targetName: String? = null
        var messageOrQuery: String? = null
        private var stepCounter: Int = 0

        fun queueWhatsAppMessage(recipient: String, message: String) {
            currentAction = ActionType.WHATSAPP_SEND
            targetName = recipient.trim()
            messageOrQuery = message.trim()
            stepCounter = 0
        }

        fun queueYouTubeSearch(query: String) {
            currentAction = ActionType.YOUTUBE_SEARCH
            targetName = null
            messageOrQuery = query.trim()
            stepCounter = 0
        }

        fun queueYouTubeLike() {
            currentAction = ActionType.YOUTUBE_LIKE
            targetName = null
            messageOrQuery = null
            stepCounter = 0
        }

        fun queueInstagramMessage(recipient: String, message: String) {
            currentAction = ActionType.INSTAGRAM_MESSAGE
            targetName = recipient.trim()
            messageOrQuery = message.trim()
            stepCounter = 0
        }

        fun clearQueue() {
            currentAction = ActionType.NONE
            targetName = null
            messageOrQuery = null
            stepCounter = 0
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var isBusy = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (currentAction == ActionType.NONE || isBusy) return
        val pkg = event?.packageName?.toString().orEmpty()

        isBusy = true
        handler.postDelayed({
            try {
                when (currentAction) {
                    ActionType.WHATSAPP_SEND -> {
                        if (pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b") {
                            handleWhatsAppSend()
                        }
                    }
                    ActionType.YOUTUBE_SEARCH -> {
                        if (pkg == "com.google.android.youtube") {
                            handleYouTubeSearch()
                        }
                    }
                    ActionType.YOUTUBE_LIKE -> {
                        if (pkg == "com.google.android.youtube") {
                            handleYouTubeLike()
                        }
                    }
                    ActionType.INSTAGRAM_MESSAGE -> {
                        if (pkg == "com.instagram.android") {
                            handleInstagramMessage()
                        }
                    }
                    ActionType.NONE -> Unit
                }
            } finally {
                isBusy = false
            }
        }, 800)
    }

    private fun handleWhatsAppSend() {
        val recipient = targetName.orEmpty()
        val msg = messageOrQuery.orEmpty()
        if (recipient.isEmpty() || msg.isEmpty()) {
            clearQueue()
            return
        }

        val root = rootInActiveWindow ?: return
        val editBoxes = mutableListOf<AccessibilityNodeInfo>()
        collectEditTexts(root, editBoxes)

        if (stepCounter == 0) {
            if (!clickByKeywords(root, listOf("search", "tlash", "dhondein"))) {
                val firstBox = editBoxes.firstOrNull()
                if (firstBox != null) {
                    setText(firstBox, recipient)
                    stepCounter = 1
                }
            } else {
                stepCounter = 1
            }
            return
        }

        if (stepCounter == 1) {
            val updatedBoxes = mutableListOf<AccessibilityNodeInfo>()
            collectEditTexts(root, updatedBoxes)
            val searchInput = updatedBoxes.firstOrNull()
            if (searchInput != null) {
                setText(searchInput, recipient)
                stepCounter = 2
                handler.postDelayed({
                    val r2 = rootInActiveWindow ?: return@postDelayed
                    if (clickMatchingText(r2, recipient)) {
                        stepCounter = 3
                    }
                }, 700)
            }
            return
        }

        if (stepCounter >= 2) {
            val chatBoxes = mutableListOf<AccessibilityNodeInfo>()
            collectEditTexts(root, chatBoxes)
            val msgBox = chatBoxes.lastOrNull()
            if (msgBox != null) {
                setText(msgBox, msg)
                handler.postDelayed({
                    val r3 = rootInActiveWindow ?: return@postDelayed
                    if (!clickByKeywords(r3, listOf("send", "bhejein", "bhej"))) {
                        tapBottomRight()
                    }
                    clearQueue()
                }, 550)
            }
        }
    }

    private fun handleYouTubeSearch() {
        val query = messageOrQuery.orEmpty()
        if (query.isEmpty()) {
            clearQueue()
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
                    pressImeAction(searchBox)
                }
                clearQueue()
            }, 500)
        } else {
            clickByKeywords(root, listOf("search"))
        }
    }

    private fun handleYouTubeLike() {
        val root = rootInActiveWindow ?: return
        val liked = clickByKeywords(root, listOf("like this video", "like"))
        if (liked) {
            clearQueue()
        }
    }

    private fun handleInstagramMessage() {
        val recipient = targetName.orEmpty()
        val msg = messageOrQuery.orEmpty()
        if (recipient.isEmpty() || msg.isEmpty()) {
            clearQueue()
            return
        }

        val root = rootInActiveWindow ?: return
        if (stepCounter == 0) {
            if (clickByKeywords(root, listOf("search", "explore", "messenger", "direct"))) {
                stepCounter = 1
            }
            return
        }

        val boxes = mutableListOf<AccessibilityNodeInfo>()
        collectEditTexts(root, boxes)
        if (stepCounter == 1 && boxes.isNotEmpty()) {
            setText(boxes.first(), recipient)
            stepCounter = 2
            handler.postDelayed({
                val r2 = rootInActiveWindow ?: return@postDelayed
                if (clickMatchingText(r2, recipient)) {
                    stepCounter = 3
                }
            }, 750)
            return
        }

        if (stepCounter >= 2 && boxes.isNotEmpty()) {
            setText(boxes.last(), msg)
            handler.postDelayed({
                val r3 = rootInActiveWindow ?: return@postDelayed
                if (!clickByKeywords(r3, listOf("send"))) {
                    tapBottomRight()
                }
                clearQueue()
            }, 550)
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

    private fun pressImeAction(node: AccessibilityNodeInfo) {
        val args = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT, 0)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_IME_ENTER, args)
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
