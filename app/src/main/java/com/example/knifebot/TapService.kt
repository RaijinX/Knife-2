package com.example.knifebot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager

class TapService : AccessibilityService() {
    companion object { var instance: TapService? = null }

    private val handler = Handler(Looper.getMainLooper())
    private var lastReturn = 0L
    @Volatile var currentPkg: String? = null
        private set

    override fun onServiceConnected() { instance = this }

    override fun onUnbind(i: Intent?): Boolean {
        instance = null
        handler.removeCallbacksAndMessages(null)
        return super.onUnbind(i)
    }

    override fun onInterrupt() {}

    // Runs whenever a different window comes to the front. This is how the app lock works.
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null || e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        if (isSystemWindow(pkg)) return
        currentPkg = pkg
        OverlayService.instance?.onWindowChanged(pkg, e.className?.toString() ?: "")
        val locked = AppLock.lockedPkg ?: return
        if (OverlayService.instance == null && PaintService.instance == null) return   // the lock only works while a bot is running
        if (pkg == locked || isLauncher(pkg)) return  // Home always works, so you can never get stuck
        returnToLockedApp(locked)
    }

    // This app, the notification shade, permission dialogs and the keyboard never count as a switch.
    private fun isSystemWindow(pkg: String): Boolean {
        if (pkg == packageName || pkg == "android" || pkg == "com.android.systemui") return true
        if (pkg.contains("permissioncontroller")) return true
        return keyboardPackages().contains(pkg)
    }

    private fun keyboardPackages(): Set<String> {
        val imm = getSystemService(InputMethodManager::class.java) ?: return emptySet()
        return imm.enabledInputMethodList.map { it.packageName }.toSet()
    }

    fun isHome(pkg: String): Boolean = isLauncher(pkg)

    private fun isLauncher(pkg: String): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val found = packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
        return found?.activityInfo?.packageName == pkg
    }

    // The app on screen right now, if it can be locked to. Null on the home screen, in this app and on system screens.
    fun lockablePackage(): String? {
        val live = rootInActiveWindow?.packageName?.toString()
        val p = if (live != null && !isSystemWindow(live)) live else currentPkg
        if (p == null || isSystemWindow(p) || isLauncher(p)) return null
        return p
    }

    private fun returnToLockedApp(locked: String) {
        val now = SystemClock.uptimeMillis()
        if (now - lastReturn < 1200) return
        lastReturn = now
        handler.postDelayed({
            if (AppLock.lockedPkg != locked) return@postDelayed
            val launch = packageManager.getLaunchIntentForPackage(locked) ?: return@postDelayed
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            try {
                startActivity(launch)
            } catch (ex: Exception) {
            }
        }, 250)
    }

    fun tap(x: Float, y: Float) {
        val p = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 30)).build()
        dispatchGesture(g, null, null)
    }

    // Drags one finger across the screen. Moves a zoomed picture.
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) {
        val p = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build()
        dispatchGesture(g, null, null)
    }

    // Two fingers on the same row, moving from one gap to another. A bigger end gap zooms in.
    fun pinch(cx: Float, cy: Float, fromGap: Float, toGap: Float, ms: Long) {
        val a = Path().apply { moveTo(cx - fromGap / 2, cy); lineTo(cx - toGap / 2, cy) }
        val b = Path().apply { moveTo(cx + fromGap / 2, cy); lineTo(cx + toGap / 2, cy) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(a, 0, ms))
            .addStroke(GestureDescription.StrokeDescription(b, 0, ms)).build()
        dispatchGesture(g, null, null)
    }

    fun pressBack() {
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    fun launch(pkg: String) {
        val launch = packageManager.getLaunchIntentForPackage(pkg) ?: return
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        try {
            startActivity(launch)
        } catch (ex: Exception) {
        }
    }

    private fun press(n: AccessibilityNodeInfo) {
        var c: AccessibilityNodeInfo? = n
        while (c != null && !c.isClickable) c = c.parent
        if (c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
        val r = Rect()
        n.getBoundsInScreen(r)
        tap(r.exactCenterX(), r.exactCenterY())
    }

    // Last resort: reads every label on the screen and presses the best exit-type button.
    // Returns what it pressed, or null when it found nothing.
    fun tapExitButton(): String? {
        val root = rootInActiveWindow ?: return null
        val dm = resources.displayMetrics
        var best: AccessibilityNodeInfo? = null
        var bestRank = 99
        var bestLabel = ""

        fun visit(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 40) return
            if (n.isVisibleToUser) {
                val label = (n.text ?: n.contentDescription)?.toString()?.trim() ?: ""
                var rank = 99
                var shown = label
                if (label.isNotEmpty()) {
                    rank = PopupCloser.exitRank(label)
                } else if (n.isClickable) {
                    val r = Rect()
                    n.getBoundsInScreen(r)
                    val lim = dm.widthPixels * 0.15f
                    val small = r.width() in 1..lim.toInt() && r.height() in 1..lim.toInt()
                    val corner = r.centerY() < dm.heightPixels * 0.2f &&
                        (r.centerX() < dm.widthPixels * 0.25f || r.centerX() > dm.widthPixels * 0.75f)
                    if (small && corner) {
                        rank = 2
                        shown = "a corner icon"
                    }
                }
                if (rank < bestRank) {
                    bestRank = rank
                    best = n
                    bestLabel = shown
                }
            }
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                visit(c, depth + 1)
            }
        }
        visit(root, 0)
        val hit = best ?: return null
        press(hit)
        return "'$bestLabel'"
    }

    // True when a close-type button is on screen. Does not press it.
    fun hasCloseNode(): Boolean {
        val root = rootInActiveWindow ?: return false
        return findClose(root) != null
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
