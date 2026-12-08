package com.ultron.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque
import java.util.Locale

class UltronAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        instance = this
        val root = rootInActiveWindow ?: return
        val desiredSecond = pendingWhatsAppIsSecond ?: return

        if (isSelectAppDialog(root)) {
            val handled = clickChooserWhatsApp(root, desiredSecond)
            if (handled) {
                pendingWhatsAppIsSecond = null
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) {
            instance = null
        }
    }

    private fun isSelectAppDialog(root: AccessibilityNodeInfo): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            val txt = n.text?.toString()?.lowercase(Locale.ROOT).orEmpty()
            if (txt.contains("select app") || txt.contains("choose an app") || txt.contains("open with")) {
                return true
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    private fun clickChooserWhatsApp(root: AccessibilityNodeInfo, isSecond: Boolean): Boolean {
        val whatsappNodes = mutableListOf<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            val txt = n.text?.toString()?.lowercase(Locale.ROOT).orEmpty()
            val desc = n.contentDescription?.toString()?.lowercase(Locale.ROOT).orEmpty()
            if (txt == "whatsapp" || desc.contains("whatsapp")) {
                whatsappNodes.add(n)
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.add(it) }
            }
        }

        if (whatsappNodes.isNotEmpty()) {
            whatsappNodes.sortBy {
                val r = Rect()
                it.getBoundsInScreen(r)
                r.left
            }
            val chosen = if (isSecond && whatsappNodes.size >= 2) {
                whatsappNodes.last()
            } else {
                whatsappNodes.first()
            }
            val rect = Rect()
            chosen.getBoundsInScreen(rect)
            if (rect.width() > 0 && rect.height() > 0) {
                tapAt(rect.centerX().toFloat(), rect.centerY().toFloat())
                return true
            }
        }

        val dm = resources.displayMetrics
        val x = if (isSecond) dm.widthPixels * 0.68f else dm.widthPixels * 0.32f
        val y = dm.heightPixels * 0.80f
        tapAt(x, y)
        return true
    }

    private fun tapAt(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 120L))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun performOpenContactAndSend(contactName: String, message: String, onDone: (String) -> Unit) {
        val root = rootInActiveWindow
        if (root == null) {
            onDone("Shehzada, WhatsApp khul gaya hai, ab $contactName ko message bhej dein.")
            return
        }

        val targetNode = findNodeByText(root, contactName)
        if (targetNode != null) {
            clickNode(targetNode)
            handler.postDelayed({
                val currentRoot = rootInActiveWindow
                if (currentRoot != null && typeInEditTextAndSend(currentRoot, message)) {
                    pendingContact = null
                    pendingMessage = null
                    onDone("Ji Shehzada, $contactName ko message bhej diya hai.")
                } else {
                    onDone("Shehzada, $contactName ki chat khol di hai, message '$message' ready hai.")
                }
            }, 1000)
        } else {
            val searchNode = findSearchTrigger(root)
            if (searchNode != null) {
                clickNode(searchNode)
                handler.postDelayed({
                    val searchRoot = rootInActiveWindow
                    val edits = mutableListOf<AccessibilityNodeInfo>()
                    if (searchRoot != null) {
                        collectEditTexts(searchRoot, edits)
                    }
                    val searchInput = edits.firstOrNull()
                    if (searchInput != null) {
                        val args = Bundle().apply {
                            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, contactName)
                        }
                        searchInput.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                        searchInput.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

                        handler.postDelayed({
                            val resultRoot = rootInActiveWindow
                            val matched = if (resultRoot != null) findNodeByText(resultRoot, contactName) else null
                            if (matched != null) {
                                clickNode(matched)
                                handler.postDelayed({
                                    val chatRoot = rootInActiveWindow
                                    if (chatRoot != null && typeInEditTextAndSend(chatRoot, message)) {
                                        pendingContact = null
                                        pendingMessage = null
                                        onDone("Ji Shehzada, $contactName ko message bhej diya hai.")
                                    } else {
                                        onDone("Shehzada, $contactName ki chat khol di hai, message '$message' ready hai.")
                                    }
                                }, 1000)
                            } else {
                                onDone("Shehzada, WhatsApp khul gaya hai. $contactName ki chat select karein, message '$message' taiyar hai.")
                            }
                        }, 1100)
                    } else {
                        onDone("Shehzada, WhatsApp khul gaya hai. $contactName ki chat select karein, message '$message' taiyar hai.")
                    }
                }, 600)
            } else {
                onDone("Shehzada, WhatsApp khul gaya hai. $contactName ki chat select karein, message '$message' taiyar hai.")
            }
        }
    }

    private fun findSearchTrigger(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            val desc = n.contentDescription?.toString()?.lowercase(Locale.ROOT).orEmpty()
            val txt = n.text?.toString()?.lowercase(Locale.ROOT).orEmpty()
            if (desc.contains("search") || txt.contains("search") || txt.contains("ask meta ai or search")) {
                return n
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun performEnterAmount(amount: String, onDone: (String) -> Unit) {
        val root = rootInActiveWindow
        if (root == null) {
            onDone("Shehzada, PhonePe scan screen khul gayi hai, amount $amount rupees ready rakha hai.")
            return
        }

        val editFields = mutableListOf<AccessibilityNodeInfo>()
        collectEditTexts(root, editFields)
        val field = editFields.firstOrNull()
        if (field != null) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, amount)
            }
            field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            pendingAmount = null
            onDone("Ji Shehzada, PhonePe mein $amount rupees daal diye hain.")
        } else {
            onDone("Shehzada, PhonePe open kar diya hai. QR scan karke $amount rupees enter karein.")
        }
    }

    private fun typeInEditTextAndSend(root: AccessibilityNodeInfo, message: String): Boolean {
        val edits = mutableListOf<AccessibilityNodeInfo>()
        collectEditTexts(root, edits)
        val input = edits.lastOrNull() ?: return false

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, message)
        }
        input.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val setOk = input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!setOk) return false

        handler.postDelayed({
            val updatedRoot = rootInActiveWindow ?: return@postDelayed
            val sendBtn = findSendButton(updatedRoot)
            if (sendBtn != null) {
                clickNode(sendBtn)
            }
        }, 500)
        return true
    }

    private fun findSendButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            val desc = n.contentDescription?.toString()?.lowercase(Locale.ROOT).orEmpty()
            if (n.isClickable && (desc.contains("send") || desc.contains("bhej"))) {
                return n
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun collectEditTexts(node: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>) {
        if (node.isEditable) {
            out.add(node)
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collectEditTexts(it, out) }
        }
    }

    private fun findNodeByText(root: AccessibilityNodeInfo, query: String): AccessibilityNodeInfo? {
        val q = query.lowercase(Locale.ROOT)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            val txt = n.text?.toString()?.lowercase(Locale.ROOT).orEmpty()
            val desc = n.contentDescription?.toString()?.lowercase(Locale.ROOT).orEmpty()
            if (txt.contains(q) || desc.contains(q)) {
                return n
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun clickNode(node: AccessibilityNodeInfo) {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) {
                current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return
            }
            current = current.parent
        }
    }

    companion object {
        private var instance: UltronAccessibilityService? = null
        private val handler = Handler(Looper.getMainLooper())

        private var pendingContact: String? = null
        private var pendingMessage: String? = null
        private var pendingAmount: String? = null
        private var pendingWhatsAppIsSecond: Boolean? = null

        fun armWhatsAppInstanceSelection(isSecond: Boolean) {
            pendingWhatsAppIsSecond = isSecond
            handler.postDelayed({
                if (pendingWhatsAppIsSecond == isSecond) {
                    pendingWhatsAppIsSecond = null
                }
            }, 6000L)
        }

        fun queueWhatsAppMessage(contactName: String, message: String, onDone: (String) -> Unit) {
            pendingContact = contactName
            pendingMessage = message

            val svc = instance
            if (svc == null) {
                onDone("Shehzada, WhatsApp message auto type karne ke liye Accessibility Service on karein.")
                return
            }

            handler.postDelayed({
                svc.performOpenContactAndSend(contactName, message, onDone)
            }, 1800)
        }

        fun queuePhonePeAmount(amount: String, onDone: (String) -> Unit) {
            pendingAmount = amount
            val svc = instance
            if (svc == null) {
                onDone("Shehzada, PhonePe mein amount daalne ke liye Accessibility Service on karein.")
                return
            }

            handler.postDelayed({
                svc.performEnterAmount(amount, onDone)
            }, 2000)
        }
    }
}
