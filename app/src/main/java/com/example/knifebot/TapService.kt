package com.example.knifebot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class TapService : AccessibilityService() {
    companion object { var instance: TapService? = null }

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(i: android.content.Intent?): Boolean { instance = null; return super.onUnbind(i) }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun tap(x: Float, y: Float) {
        val p = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 30)).build()
        dispatchGesture(g, null, null)
    }

    // Looks for a close-type button in the screen's accessibility tree and presses it.
    fun closePopupByNodes(): Boolean {
        val root = rootInActiveWindow ?: return false
        val found = findClose(root) ?: return false
        var n: AccessibilityNodeInfo? = found
        while (n != null && !n.isClickable) n = n.parent
        if (n != null && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        val r = Rect()
        found.getBoundsInScreen(r)
        tap(r.exactCenterX(), r.exactCenterY())
        return true
    }

    private fun findClose(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val label = (n.text ?: n.contentDescription)?.toString() ?: ""
        if (n.isVisibleToUser && (PopupCloser.isCloseText(label) || PopupCloser.isXGlyph(label))) return n
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            findClose(c)?.let { return it }
        }
        return null
    }
}
