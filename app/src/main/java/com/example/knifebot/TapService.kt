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

    // The Ad guard looks at the screen once a second, so it works with no bot running.
    private val guardTick = object : Runnable {
        override fun run() {
            try {
                AdGuard.onTick(this@TapService, SystemClock.uptimeMillis())
            } catch (ex: Exception) {
            }
            handler.postDelayed(this, 1000)
        }
    }

    // The app lock checks the front app twice a second, on top of the window events, so nothing slips through.
    private val lockTick = object : Runnable {
        override fun run() {
            try {
                enforceLock()
            } catch (ex: Exception) {
            }
            handler.postDelayed(this, 500)
        }
    }

    override fun onServiceConnected() {
        instance = this
        AdGuard.init(applicationContext)
        Settings.load(applicationContext)
        handler.removeCallbacks(guardTick)
        handler.postDelayed(guardTick, 1000)
        handler.removeCallbacks(lockTick)
        handler.postDelayed(lockTick, 500)
    }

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
        AdGuard.onWindow(pkg, e.className?.toString() ?: "", SystemClock.uptimeMillis())
        enforceLock()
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

    private fun frontPackage(): String? {
        val live = rootInActiveWindow?.packageName?.toString()
        return live ?: currentPkg
    }

    // The app lock: while a bot runs and an app is locked, any other app is sent straight back to the locked one.
    // With the strict lock on, the home screen counts too. Only this app and system screens are left alone.
    private fun enforceLock() {
        val locked = AppLock.lockedPkg ?: return
        if (OverlayService.instance == null && PaintService.instance == null) return   // the lock only works while a bot is running
        val front = frontPackage() ?: return
        if (front == locked || isSystemWindow(front)) return
        if (isLauncher(front) && !Settings.lockStrict) return
        val now = SystemClock.uptimeMillis()
        if (now - lastReturn < 500) return
        lastReturn = now
        launch(locked)
        // try again if it did not come to the front
        for (d in longArrayOf(450, 1200, 2500)) {
            handler.postDelayed({
                if (AppLock.lockedPkg != locked) return@postDelayed
                val f = frontPackage()
                if (f != null && f != locked && !isSystemWindow(f)) launch(locked)
            }, d)
        }
    }

    private fun sw() = resources.displayMetrics.widthPixels.toFloat()
    private fun sh() = resources.displayMetrics.heightPixels.toFloat()

    fun tap(x: Float, y: Float) {
        try {
            val p = Path().apply { moveTo(x.coerceIn(1f, sw() - 1), y.coerceIn(1f, sh() - 1)) }
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p, 0, 30)).build()
            dispatchGesture(g, null, null)
        } catch (ex: Exception) {
        }
    }

    // Drags one finger across the screen. Moves a zoomed picture.
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) {
        try {
            val p = Path().apply {
                moveTo(x1.coerceIn(1f, sw() - 1), y1.coerceIn(1f, sh() - 1))
                lineTo(x2.coerceIn(1f, sw() - 1), y2.coerceIn(1f, sh() - 1))
            }
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build()
            dispatchGesture(g, null, null)
        } catch (ex: Exception) {
        }
    }

    // Two fingers on the same row, moving from one gap to another. A bigger end gap zooms in.
    fun pinch(cx: Float, cy: Float, fromGap: Float, toGap: Float, ms: Long) {
        try {
            // both fingers must stay on the screen, so shrink the gaps and move the middle if needed
            val w = sw()
            val maxGap = w - 40f
            val big = maxOf(fromGap, toGap)
            val k = if (big > maxGap) maxGap / big else 1f
            val from = fromGap * k
            val to = toGap * k
            val half = maxOf(from, to) / 2f
            val x = cx.coerceIn(half + 20f, w - half - 20f)
            val y = cy.coerceIn(1f, sh() - 1)
            val a = Path().apply { moveTo(x - from / 2, y); lineTo(x - to / 2, y) }
            val b = Path().apply { moveTo(x + from / 2, y); lineTo(x + to / 2, y) }
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(a, 0, ms))
                .addStroke(GestureDescription.StrokeDescription(b, 0, ms)).build()
            dispatchGesture(g, null, null)
        } catch (ex: Exception) {
        }
    }

    // Every visible label on screen with its center, for the Ad guard to read countdowns without a screenshot.
    fun screenTexts(): List<Triple<String, Float, Float>> {
        val out = ArrayList<Triple<String, Float, Float>>()
        val rootList = roots()
        fun visit(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 40 || out.size > 200) return
            val label = (n.text ?: n.contentDescription)?.toString()?.trim()
            if (!label.isNullOrEmpty() && n.isVisibleToUser) {
                val r = Rect()
                n.getBoundsInScreen(r)
                out.add(Triple(label, r.exactCenterX(), r.exactCenterY()))
            }
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                visit(c, depth + 1)
            }
        }
        for (r0 in rootList) visit(r0, 0)
        return out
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
        val rootList = roots()
        if (rootList.isEmpty()) return null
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
                if (rank == 99 && n.isEnabled) {
                    val id = n.viewIdResourceName
                    if (id != null && PopupCloser.isCloseId(id)) {
                        rank = 1
                        shown = "button " + id.substringAfter('/')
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
        for (r0 in rootList) visit(r0, 0)
        val hit = best ?: return null
        press(hit)
        return "'$bestLabel'"
    }

    // True when a close-type button is on screen. Does not press it.
    fun hasCloseNode(corner: Boolean = false): Boolean = findCloseNode(corner) != null

    // Every window on screen except this app, system screens, the keyboard and the home screen.
    // Ads often sit in a window of their own, so the active window alone is not enough.
    private fun roots(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        try {
            for (w in windows) {
                val r = w.root ?: continue
                val p = r.packageName?.toString() ?: continue
                if (isSystemWindow(p) || isLauncher(p)) continue
                out.add(r)
            }
        } catch (ex: Exception) {
        }
        if (out.isEmpty()) {
            val r = rootInActiveWindow
            if (r != null) {
                val p = r.packageName?.toString()
                if (p != null && !isSystemWindow(p) && !isLauncher(p)) out.add(r)
            }
        }
        return out
    }

    // Looks for the best exit button in the screen's accessibility tree and presses it.
    // corner = true also allows unlabeled small buttons in the top corners (the usual place for an ad's X).
    // Returns what it pressed, or null.
    fun closePopupByNodes(corner: Boolean = false): String? {
        val found = findCloseNode(corner) ?: return null
        press(found.first)
        return found.second
    }

    // Best match first: a label such as Skip, Close or X, then a view id such as btn_close or skip_button,
    // then an unlabeled clickable icon in a top corner. Disabled buttons (a Skip that is still counting down) are ignored.
    private fun findCloseNode(corner: Boolean): Pair<AccessibilityNodeInfo, String>? {
        val dm = resources.displayMetrics
        var best: AccessibilityNodeInfo? = null
        var bestLabel = ""
        var bestRank = 99 * 2
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()

        fun visit(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 40) return
            if (n.isVisibleToUser && n.isEnabled) {
                val label = (n.text ?: n.contentDescription)?.toString() ?: ""
                var rank = 99
                if (label.isNotEmpty() && (PopupCloser.isCloseText(label) || PopupCloser.isXGlyph(label))) rank = 0
                if (rank == 99) {
                    val id = n.viewIdResourceName
                    if (id != null && PopupCloser.isCloseId(id)) rank = 1
                }
                if (rank == 99 && corner && label.isEmpty() && n.isClickable) {
                    val r = Rect()
                    n.getBoundsInScreen(r)
                    val lim = (dm.widthPixels * 0.2f).toInt()
                    val small = r.width() in 1..lim && r.height() in 1..lim
                    val top = r.centerY() < dm.heightPixels * 0.2f &&
                        (r.centerX() < dm.widthPixels * 0.25f || r.centerX() > dm.widthPixels * 0.75f)
                    if (small && top) rank = 2
                }
                if (rank < 99) {
                    val b = Rect()
                    n.getBoundsInScreen(b)
                    val inZone = AdZones.contains(b.exactCenterX(), b.exactCenterY(), w, h)
                    if (AdZones.only() && !inZone) rank = 99
                    else {
                        val score = rank * 2 + (if (inZone) 0 else 1)
                        if (score < bestRank) {
                            bestRank = score
                            best = n
                            bestLabel = if (label.isNotEmpty()) "'" + label.take(16) + "'"
                            else (n.viewIdResourceName?.substringAfter('/') ?: "a corner icon")
                        }
                    }
                }
            }
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                visit(c, depth + 1)
            }
        }
        for (r in roots()) visit(r, 0)
        val hit = best ?: return null
        return Pair(hit, bestLabel)
    }
}
