package com.example.knifebot

import android.content.Context
import android.os.SystemClock
import android.widget.LinearLayout

// The Ad guard. It closes ads and pop-ups on its own, and pauses whatever bot is running while it does.
// All ad and pop-up handling lives here: the wait and countdown reading, close buttons found by the screen reader
// or by reading the screen text, drawn X buttons, ad screens and other apps taking over, and the last resort
// exit button. The knife bot, the Paint bot and the Ad guard screen reader all feed it.
object AdGuard {
    class Entry(val t: Long, val text: String)

    @Volatile var manualPause = false          // the PAUSE button
    @Volatile private var settleUntil = 0L     // a short pause after an ad so the game can come back
    private var since = 0L                     // when this ad was first seen, 0 = no ad
    private var lastSeen = 0L
    private var lastCountdown = 0L
    private var lastTap = 0L
    private var awayWindow = false             // an ad screen or another app is in front
    private var resumed = false
    private var gamePkg: String? = null
    private var step = 0                       // last resort step
    private var lrNextAt = 0L
    private var xSeenAt = 0L
    private var xSeenX = -1000f
    private var xSeenY = -1000f
    private var ctx: Context? = null
    private var loaded = false

    var closedTotal = 0
        private set
    var seenTotal = 0
        private set
    val log = ArrayList<Entry>()               // newest first

    private val keyword = Regex("(?i)\\b(skip|close|reward|continue|resume|ends?|ad|video|wait|unlock|claim)\\b")
    private val timer = Regex("\\b\\d{1,2}:\\d{2}\\b")
    private val secs = Regex("(?i)\\b\\d{1,3}\\s*(s|sec|secs|seconds)\\b")
    private val inN = Regex("(?i)\\b(in|after|wait|left|remaining)\\s*\\d{1,3}\\b")
    private val keyNum = Regex("(?i)\\b(skip|close|reward|continue)\\W{0,3}\\d{1,3}\\b")
    private val loneDigit = Regex("\\d{1,2}")

    fun init(c: Context) {
        ctx = c.applicationContext
        if (loaded) return
        loaded = true
        val sp = c.getSharedPreferences("adguard", Context.MODE_PRIVATE)
        closedTotal = sp.getInt("closed", 0)
        seenTotal = sp.getInt("seen", 0)
        log.clear()
        for (line in (sp.getString("log", "") ?: "").split("\n")) {
            val i = line.indexOf('|')
            if (i < 1) continue
            val t = line.substring(0, i).toLongOrNull() ?: continue
            log.add(Entry(t, line.substring(i + 1)))
        }
    }

    private fun save() {
        val c = ctx ?: return
        c.getSharedPreferences("adguard", Context.MODE_PRIVATE).edit()
            .putInt("closed", closedTotal)
            .putInt("seen", seenTotal)
            .putString("log", log.joinToString("\n") { it.t.toString() + "|" + it.text.replace('|', ' ').replace('\n', ' ') })
            .apply()
    }

    fun clearLog() {
        log.clear()
        closedTotal = 0
        seenTotal = 0
        save()
    }

    private fun note(text: String) {
        log.add(0, Entry(System.currentTimeMillis(), text))
        while (log.size > 50) log.removeAt(log.size - 1)
        save()
    }

    // The bots tell the guard which game they are playing, so it can tell when another app takes over.
    fun setGame(pkg: String?) {
        gamePkg = pkg
        if (pkg == null) awayWindow = false
    }

    fun togglePause(): Boolean {
        manualPause = !manualPause
        return manualPause
    }

    fun consumeResumed(): Boolean {
        val v = resumed
        resumed = false
        return v
    }

    // ---- state ---------------------------------------------------------------------------------

    private fun finish(now: Long, text: String) {
        val secsGone = (now - since) / 1000
        since = 0L
        lastCountdown = 0L
        step = 0
        awayWindow = false
        settleUntil = now + 1500
        resumed = true
        note("$text after $secsGone s")
    }

    private fun expire(now: Long) {
        if (since != 0L && !awayWindow && now - lastSeen > 4000) finish(now, "Ad finished")
    }

    // Something that looks like an ad or pop-up is on screen.
    private fun signal(now: Long, why: String) {
        expire(now)
        if (now < settleUntil) return
        if (since == 0L) {
            since = now
            step = 0
            lrNextAt = 0L
            seenTotal++
            note("Ad or pop-up seen: $why")
            val c = ctx
            if (Stats.running && c != null) Stats.onInterrupt("Ad or pop-up: $why", c)
        }
        lastSeen = now
    }

    private fun onClosed(how: String, now: Long) {
        lastTap = now
        closedTotal++
        since = 0L
        lastCountdown = 0L
        step = 0
        settleUntil = now + 1500
        resumed = true
        note("Closed: $how")
        val c = ctx
        if (Stats.running && c != null) Stats.log("Ad guard closed: $how", c)
    }

    fun countingDown(now: Long): Boolean {
        expire(now)
        return Settings.adCountdown && since != 0L && now - lastCountdown < 1200
    }

    // True when it is time to close the ad: the wait is over and no countdown is running. Never waits past 40 seconds.
    private fun ready(now: Long): Boolean {
        expire(now)
        if (since == 0L) return true
        if (now - since > 40000) return true
        return now - since >= Settings.adWaitSec * 1000L && !countingDown(now)
    }

    // An ad is on screen and it is not time to close it yet.
    fun holding(now: Long): Boolean {
        expire(now)
        return since != 0L && !ready(now)
    }

    // Bots stop throwing or painting while this is true.
    fun paused(now: Long): Boolean = manualPause || holding(now) || now < settleUntil

    private fun overdue(now: Long): Boolean =
        since != 0L && Settings.lastResortOn && now - since > Settings.lastResortSec * 1000L && ready(now)

    fun describe(now: Long): String {
        if (manualPause) return "Paused by you"
        if (holding(now)) {
            if (countingDown(now)) return "Ad countdown running, waiting for it to end"
            val left = ((Settings.adWaitSec * 1000L - (now - since)) / 1000L + 1).coerceAtLeast(1)
            return "Ad or pop-up seen, waiting $left s"
        }
        if (since != 0L) return "Ad still showing, looking for the exit button"
        if (now < settleUntil) return "Ad closed, getting back to the game"
        return ""
    }

    fun summary(): String = "Closed $closedTotal, seen $seenTotal"

    // ---- where it works --------------------------------------------------------------------------

    // The guard works on the game it knows about (a running bot or the app lock) and on whatever took over from it.
    // The "every app" switch makes it work everywhere. It never touches this app, the home screen or system screens.
    private fun inScope(svc: TapService): Boolean {
        val p = svc.rootInActiveWindow?.packageName?.toString()
        if (p != null && (p == svc.packageName || svc.isHome(p) || p == "com.android.systemui")) return false
        if (Settings.guardAll) return true
        return (gamePkg ?: AppLock.lockedPkg) != null
    }

    // ---- countdowns ------------------------------------------------------------------------------

    // Reads text lines as (text, x, y) in screen pixels and looks for countdowns.
    private fun scan(lines: List<Triple<String, Float, Float>>, w: Float, h: Float, now: Long) {
        expire(now)
        for (l in lines) {
            val t = l.first.trim()
            if (t.isEmpty()) continue
            val withWords = keyword.containsMatchIn(t) &&
                (timer.containsMatchIn(t) || secs.containsMatchIn(t) || inN.containsMatchIn(t) || keyNum.containsMatchIn(t))
            if (withWords) {
                signal(now, "countdown")
                lastCountdown = now
            } else if (since != 0L) {
                val pure = timer.matches(t) || secs.matches(t)
                val corner = loneDigit.matches(t) && l.third < h * 0.25f && (l.second < w * 0.25f || l.second > w * 0.75f)
                if (pure || corner) {
                    lastCountdown = now
                    lastSeen = now
                }
            }
        }
    }

    // ---- the ways it sees an ad ------------------------------------------------------------------

    // Another window came to the front.
    fun onWindow(pkg: String, cls: String, now: Long) {
        if (!Settings.popupOn) return
        val svc = TapService.instance
        val game = gamePkg ?: AppLock.lockedPkg
        if (PopupCloser.isAdClass(cls)) {
            awayWindow = true
            signal(now, "ad screen " + cls.substringAfterLast('.'))
            return
        }
        if (game != null && pkg != game) {
            if (svc != null && !svc.isHome(pkg)) {
                awayWindow = true
                signal(now, "another app took over")
            }
            return
        }
        if (awayWindow) {
            awayWindow = false
            if (since != 0L) finish(now, "Back in the game")
        }
    }

    // Every second, from the accessibility service, so it works with no bot running.
    fun onTick(svc: TapService, now: Long) {
        if (!Settings.popupOn) return
        expire(now)
        if (!inScope(svc)) return
        val dm = svc.resources.displayMetrics
        scan(svc.screenTexts(), dm.widthPixels.toFloat(), dm.heightPixels.toFloat(), now)
        if (awayWindow && since != 0L) lastSeen = now
        // after the wait, unlabeled icon buttons in the top corners count too
        val corner = since != 0L && ready(now)
        if (now - lastTap > 1200 && svc.hasCloseNode(corner)) {
            signal(now, "close button")
            if (ready(now)) {
                svc.closePopupByNodes(corner)
                onClosed("pressed a close button (screen reader)", now)
                return
            }
        }
        if (overdue(now)) lastResortStep(svc, emptyList(), now)
    }

    // A screen read by a bot or the guard's own screen reader. Returns true while an ad is being handled.
    fun onScreen(svc: TapService?, lines: List<Triple<String, Float, Float>>, w: Float, h: Float, now: Long): Boolean {
        if (!Settings.popupOn || svc == null) return false
        if (!inScope(svc)) return false
        scan(lines, w, h, now)
        if (now - lastTap > 1200) {
            for (l in lines) {
                if (PopupCloser.isCloseText(l.first)) {
                    signal(now, "close button '" + l.first.take(16) + "'")
                    if (ready(now)) {
                        svc.tap(l.second, l.third)
                        onClosed("tapped '" + l.first.take(16) + "'", now)
                        return true
                    }
                    break
                }
            }
        }
        if (overdue(now)) lastResortStep(svc, lines, now)
        return holding(now) || now < settleUntil
    }

    // A drawn X was found in a corner. It must be seen twice in the same place, unless the ad is overdue.
    fun onX(x: Float, y: Float, now: Long) {
        val svc = TapService.instance ?: return
        if (!Settings.popupOn || !Settings.xIconOn || !inScope(svc)) return
        val near = Math.abs(x - xSeenX) < 40f && Math.abs(y - xSeenY) < 40f
        val age = now - xSeenAt
        if ((near && age in 300L..4000L) || overdue(now)) {
            signal(now, "drawn X")
            if (!ready(now) || now - lastTap < 1200) return
            svc.tap(x, y)
            onClosed("tapped a drawn X", now)
            xSeenAt = 0L
            xSeenX = -1000f
            xSeenY = -1000f
            return
        }
        if (!near || age > 4000L) {
            xSeenX = x
            xSeenY = y
            xSeenAt = now
        }
    }

    // The ad is still there long after it should be gone: read the whole screen and press the best exit button.
    // Each try goes one step further: screen reader labels, text on the picture, Back, then reopening the game.
    private fun lastResortStep(svc: TapService, lines: List<Triple<String, Float, Float>>, now: Long) {
        if (now < lrNextAt || countingDown(now)) return
        lrNextAt = now + 2500
        step++
        when {
            step <= 3 -> {
                val label = svc.tapExitButton()
                if (label != null) {
                    lastTap = now
                    note("Last resort: pressed $label")
                    return
                }
                var best = 99
                var bx = 0f
                var by = 0f
                var bl = ""
                for (l in lines) {
                    val r = PopupCloser.exitRank(l.first)
                    if (r < best) {
                        best = r
                        bx = l.second
                        by = l.third
                        bl = l.first
                    }
                }
                if (best < 99) {
                    svc.tap(bx, by)
                    lastTap = now
                    note("Last resort: tapped '" + bl.take(16) + "' on the screen")
                }
            }
            step == 4 || step == 5 -> {
                // the X of most ads is in the top-right corner, and Unity's skip is usually top-left
                val dm = svc.resources.displayMetrics
                val w = dm.widthPixels.toFloat()
                val h = dm.heightPixels.toFloat()
                if (step == 4) svc.tap(w * 0.93f, h * 0.07f) else svc.tap(w * 0.07f, h * 0.07f)
                lastTap = now
                note(if (step == 4) "Last resort: tapped the top-right corner" else "Last resort: tapped the top-left corner")
            }
            step == 6 -> {
                svc.pressBack()
                note("Last resort: pressed Back")
            }
            step == 7 -> {
                val g = gamePkg ?: AppLock.lockedPkg
                if (g != null) svc.launch(g)
                note("Last resort: reopened the game")
            }
            else -> {
                note("Last resort: gave up")
                since = 0L
                lastCountdown = 0L
                step = 0
                awayWindow = false
                settleUntil = now + 1500
            }
        }
    }
}

// The Ad guard controls, shared by the overlay menus of both bots and the Ad guard screen.
object AdGuardUi {
    fun controls(c: Context, parent: LinearLayout, tint: Int, onChange: () -> Unit) {
        fun save() { Settings.save(c); onChange() }
        UiKit.switchRow(c, parent, "Close ads and pop-ups on its own", Settings.popupOn) { Settings.popupOn = it; save() }
        UiKit.switchRow(c, parent, "Work in every app, not only the game", Settings.guardAll) { Settings.guardAll = it; save() }
        UiKit.switchRow(c, parent, "Look for drawn X buttons in the corners", Settings.xIconOn) { Settings.xIconOn = it; save() }
        UiKit.slider(c, parent, "Wait before closing an ad", 0, 30, Settings.adWaitSec, " sec",
            { Settings.adWaitSec = it }, { save() }, tint)
        UiKit.switchRow(c, parent, "Wait for ad countdowns to end", Settings.adCountdown) { Settings.adCountdown = it; save() }
        UiKit.switchRow(c, parent, "Last resort exit button", Settings.lastResortOn) { Settings.lastResortOn = it; save() }
        UiKit.slider(c, parent, "Wait before the last resort", 3, 30, Settings.lastResortSec, " sec",
            { Settings.lastResortSec = it }, { save() }, tint)
    }

    fun status(): String {
        val now = SystemClock.uptimeMillis()
        val d = AdGuard.describe(now)
        val head = if (!Settings.popupOn) "Ad guard is off" else "Ad guard is watching"
        return head + " | " + AdGuard.summary() + (if (d.isEmpty()) "" else "\n$d")
    }
}
