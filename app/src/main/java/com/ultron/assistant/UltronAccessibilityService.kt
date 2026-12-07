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

    companion object {
        var pendingRecipient: String? = null
        var pendingMessage: String? = null
        var shouldSendMessage: Boolean = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private var isProcessing = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!shouldSendMessage || isProcessing) return
        val pkg = event?.packageName?.toString() ?: return
        if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") return

        val recipient = pendingRecipient?.trim().orEmpty()
        val message = pendingMessage?.trim().orEmpty()
        if (recipient.isEmpty() || message.isEmpty()) return

        isProcessing = true
        handler.postDelayed({
            try {
                attemptSendOnWhatsApp(recipient, message)
            } finally {
                isProcessing = false
            }
        }, 700)
    }

    private fun attemptSendOnWhatsApp(recipient: String, message: String) {
        val root = rootInActiveWindow ?: return

        val editBoxes = mutableListOf<AccessibilityNodeInfo>()
        collectEditTexts(root, editBoxes)

        if (editBoxes.isNotEmpty()) {
            val messageBox = editBoxes.last()
            setNodeText(messageBox, message)

            handler.postDelayed({
                val currentRoot = rootInActiveWindow ?: return@postDelayed
                if (!clickSendButton(currentRoot)) {
                    tapBottomRightSendFallback()
                }
                clearPendingState()
            }, 500)
            return
        }

        val searchBox = editBoxes.firstOrNull()
        if (searchBox != null) {
            setNodeText(searchBox, recipient)
            handler.postDelayed({
                val updatedRoot = rootInActiveWindow ?: return@postDelayed
                clickMatchingText(updatedRoot, recipient)
            }, 600)
        } else {
            clickSearchIcon(root)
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

    private fun setNodeText(node: AccessibilityNodeInfo, text: String) {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun clickSearchIcon(root: AccessibilityNodeInfo): Boolean {
        val candidates = mutableListOf<AccessibilityNodeInfo>()
        collectClickableWithHintOrDesc(root, listOf("search", "tlash", "dhondein"), candidates)
        val target = candidates.firstOrNull() ?: return false
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun clickMatchingText(root: AccessibilityNodeInfo, targetName: String): Boolean {
        val lowerTarget = targetName.lowercase()
        val match = findNodeByTextContains(root, lowerTarget) ?: return false
        var clickable: AccessibilityNodeInfo? = match
        while (clickable != null && !clickable.isClickable) {
            clickable = clickable.parent
        }
        return (clickable ?: match).performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun findNodeByTextContains(node: AccessibilityNodeInfo?, query: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val text = node.text?.toString()?.lowercase().orEmpty()
        val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
        if (text.contains(query) || desc.contains(query)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findNodeByTextContains(node.getChild(i), query)
            if (found != null) return found
        }
        return null
    }

    private fun clickSendButton(root: AccessibilityNodeInfo): Boolean {
        val candidates = mutableListOf<AccessibilityNodeInfo>()
        collectClickableWithHintOrDesc(root, listOf("send", "bhejein", "bhej"), candidates)
        val sendNode = candidates.lastOrNull() ?: return false
        return sendNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun collectClickableWithHintOrDesc(
        node: AccessibilityNodeInfo?,
        keywords: List<String>,
        out: MutableList<AccessibilityNodeInfo>
    ) {
        if (node == null) return
        val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
        val text = node.text?.toString()?.lowercase().orEmpty()
        val viewId = node.viewIdResourceName?.lowercase().orEmpty()
        if (keywords.any { desc.contains(it) || text.contains(it) || viewId.contains(it) }) {
            var clickable: AccessibilityNodeInfo? = node
            while (clickable != null && !clickable.isClickable) {
                clickable = clickable.parent
            }
            if (clickable != null) {
                out.add(clickable)
            }
        }
        for (i in 0 until node.childCount) {
            collectClickableWithHintOrDesc(node.getChild(i), keywords, out)
        }
    }

    private fun tapBottomRightSendFallback() {
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels * 0.90f
        val y = metrics.heightPixels * 0.90f
        val path = Path().apply {
            moveTo(x, y)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun clearPendingState() {
        shouldSendMessage = false
        pendingRecipient = null
        pendingMessage = null
    }

    override fun onInterrupt() {}
}
