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
                tapAt(rect.centerX().toFloat(), rect.centerY().
                      
