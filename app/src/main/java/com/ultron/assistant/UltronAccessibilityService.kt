package com.ultron.assistant

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

class UltronAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        instance = this
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) {
            instance = null
        }
    }

    companion object {
        private var instance: UltronAccessibilityService? = null
        private val handler = Handler(Looper.getMainLooper())

        private var pendingContact: String? = null
        private var pendingMessage: String? = null
        private var pendingAmount: String? = null

        fun queueWhatsAppMessage(contactName: String, message: String, onDone: (String) -> Unit) {
            pendingContact = contactName
            pendingMessage = message

            val svc = instance
            if (svc == null) {
                onDone("Shahzada, WhatsApp message auto type karne ke liye Accessibility Service on karein.")
                return
            }

            handler.postDelayed({
                svc.tryOpenContactAndSend(contactName, message, onDone)
            }, 1800)
        }

        fun queuePhonePeAmount(amount: String, onDone: (String) -> Unit) {
            pendingAmount = amount
            val svc = instance
            if (svc == null) {
                onDone("Shahzada, PhonePe mein amount daalne ke liye Accessibility Service on karein.")
                return
            }

            handler.postDelayed({
                svc.tryEnterAmount(amount, onDone)
            }, 2000)
        }

        private fun tryOpenContactAndSend(contactName: String, message: String, onDone: (String) -> Unit) {
            val root = rootInActiveWindow ?: run {
                onDone("Shahzada, WhatsApp khul gaya hai, ab $contactName ko message bhej dein.")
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
                        onDone("Ji Shahzada, $contactName ko message bhej diya hai.")
                    } else {
                        onDone("Shahzada, $contactName ki chat khol di hai, message '$message' ready hai.")
                    }
                }, 1000)
            } else {
                onDone("Shahzada, WhatsApp khul gaya hai. $contactName ki chat select karein, message '$message' taiyar hai.")
            }
        }

        private fun tryEnterAmount(amount: String, onDone: (String) -> Unit) {
            val root = rootInActiveWindow ?: run {
                onDone("Shahzada, PhonePe scan screen khul gayi hai, amount $amount rupees ready rakha hai.")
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
                onDone("Ji Shahzada, PhonePe mein $amount rupees daal diye hain.")
            } else {
                onDone("Shahzada, PhonePe open kar diya hai. QR scan karke $amount rupees enter karein.")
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
    }
}
