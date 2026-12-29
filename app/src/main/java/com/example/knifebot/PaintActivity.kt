package com.example.knifebot

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

// The Paint bot's own menu: start it, lock the app, tune every setting. Purple and pink instead of the first bot's green.
class PaintActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var startBtn: Button
    private lateinit var lockText: TextView
    private lateinit var statText: TextView

    private fun dp(v: Int) = UiKit.dp(this, v)

    private fun section(title: String, hint: String): LinearLayout {
        val card = UiKit.card(this, PaintUi.CARD)
        card.addView(UiKit.txt(this, title, 18f, PaintUi.PINK, true))
        val h = UiKit.txt(this, hint, 13f, PaintUi.MUTED)
        h.setPadding(0, 0, 0, dp(6))
        card.addView(h)
        root.addView(card)
        return card
    }

    private fun sl(card: LinearLayout, name: String, min: Int, max: Int, value: Int, suffix: String, set: (Int) -> Unit) {
        UiKit.slider(this, card, name, min, max, value, suffix,
            { set(it) }, { PaintSettings.save(this); Settings.save(this) }, PaintUi.PINK)
    }

    private fun sw(card: LinearLayout, label: String, on: Boolean, set: (Boolean) -> Unit) {
        UiKit.switchRow(this, card, label, on) { set(it); PaintSettings.save(this); Settings.save(this) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = PaintUi.BG
        window.navigationBarColor = PaintUi.BG
        if (PaintService.instance == null) {
            Settings.load(this)
            PaintSettings.load(this)
        }
        val s = PaintSettings
        val dm = resources.displayMetrics

        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(18), dp(40), dp(18), dp(24))
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(PaintUi.BG)
        scroll.addView(root)
        setContentView(scroll)

        root.addView(UiKit.txt(this, "Paint bot", 32f, PaintUi.PINK, true))
        val sub = UiKit.txt(this, "Plays color by number games like Happy Color", 14f, PaintUi.MUTED)
        sub.setPadding(0, 0, 0, dp(16))
        root.addView(sub)

        startBtn = UiKit.button(this, "Start paint bot", PaintUi.PINK) { onStartStop() }
        root.addView(startBtn)

        val how = section("How it works",
            "1. Press Start paint bot, then open your game and a picture.\n" +
                "2. Open MENU on the overlay. Move the teal line to the top of the picture and the pink line just above the color circles.\n" +
                "3. Press GO. The bot picks a color circle at the bottom first, then finds that color's number on the picture and taps every one, zooming in and out through 8 sections. Then the next color, until every color is done.\n" +
                "4. When the picture is done, pick a new one yourself, or turn on automatic picking below. The bot carries on by itself.")
        how.addView(UiKit.txt(this, "Small numbers need a clear screen read. If it misses them, raise Capture size.", 13f, PaintUi.MUTED))

        // app lock, shared with the first bot
        val lock = UiKit.card(this, PaintUi.CARD)
        lock.addView(UiKit.txt(this, "App lock", 18f, PaintUi.PINK, true))
        lockText = UiKit.txt(this, "", 13f, PaintUi.MUTED)
        lockText.setPadding(0, 0, 0, dp(6))
        lock.addView(lockText)
        lock.addView(UiKit.pill(this, "Pick the app to lock to", PaintUi.VIOLET) { onLockTap() })
        sw(lock, "Strict lock (also brings the game back from the home screen)", Settings.lockStrict) { Settings.lockStrict = it }
        root.addView(lock)

        val layout = section("Screen layout", "Shown as two colored lines when you open MENU on the overlay.")
        sl(layout, "Picture starts at", 0, 50, s.canvasPct, " %") { s.canvasPct = it }
        sl(layout, "Color circles start at", 50, 98, s.palettePct, " %") { s.palettePct = it }
        sl(layout, "Capture size (restart the bot to change)", 50, 100, s.capPct, " %") { s.capPct = it }

        val speed = section("Speed", "How fast it reads and taps.")
        sl(speed, "Read the screen every", 200, 3000, s.scanMs, " ms") { s.scanMs = it }
        sl(speed, "Time between taps", 20, 300, s.tapGapMs, " ms") { s.tapGapMs = it }
        sl(speed, "Regions per read", 1, 40, s.maxTaps, "") { s.maxTaps = it }

        val zoom = section("Colors and zoom",
            "The bot takes the color circles one by one, left to right. For each color it taps the circle first. The game then lights up the regions that take that color with a gray checkerboard, and the bot taps those (and any printed number like it), first on the whole picture, then zoomed into the sections where it saw something. It scrolls the color list when the next circle is off screen. At the end it sweeps every section for numbers that are still printed and paints those colors again.")
        sw(zoom, "Zoom in and out to find numbers", s.zoomSections) { s.zoomSections = it }
        sl(zoom, "Zoom steps", 1, 2, s.zoomSteps, "") { s.zoomSteps = it }
        sl(zoom, "Clear checks before moving on", 1, 4, s.checkMax, "") { s.checkMax = it }
        sw(zoom, "Zoom into every section for every color (slow)", s.fullTour) { s.fullTour = it }
        sw(zoom, "Read small numbers sharper (slower)", s.sharpRead) { s.sharpRead = it }
        sw(zoom, "Show a dot on every number it reads", s.showReads) { s.showReads = it }
        sl(zoom, "Color list scroll distance", 20, 80, s.palScrollPct, " %") { s.palScrollPct = it }
        sl(zoom, "Color list scrolls before it stops", 1, 20, s.palMax, "") { s.palMax = it }

        val after = section("After a picture",
            "With the switch off, you pick the next picture yourself and the bot carries on when it sees colors again. With it on, the bot taps the spot you set with the pink circle (MENU on the overlay).")
        sw(after, "Pick the next picture by itself", s.autoPick) { s.autoPick = it }
        sl(after, "Picture spot X", 0, dm.widthPixels, s.picX.toInt(), "") { s.picX = it.toFloat() }
        sl(after, "Picture spot Y", 0, dm.heightPixels, s.picY.toInt(), "") { s.picY = it.toFloat() }
        UiKit.edit(this, after, "Buttons to tap when a picture is done", s.nextWords) { s.nextWords = it; PaintSettings.save(this) }

        val pop = section("Pop-ups", "The same pop-up stopper as the first bot. The word lists are shared.")
        sw(pop, "Close popups", Settings.popupOn) { Settings.popupOn = it }
        sw(pop, "Look for drawn X buttons in the corners", Settings.xIconOn) { Settings.xIconOn = it }
        sl(pop, "Wait before closing an ad", 0, 30, Settings.adWaitSec, " sec") { Settings.adWaitSec = it }
        sw(pop, "Wait for ad countdowns to end", Settings.adCountdown) { Settings.adCountdown = it }
        sl(pop, "Time between every tap after that", 1, 10, Settings.adTapGapSec, " sec") { Settings.adTapGapSec = it }
        pop.addView(UiKit.txt(this, "Tap zones and more are on the Ad guard screen.", 13f, PaintUi.MUTED))
        UiKit.edit(this, pop, "Words to tap", Settings.closeWords) { Settings.closeWords = it; Settings.save(this) }
        UiKit.edit(this, pop, "Never tap these words", Settings.blockedWords) { Settings.blockedWords = it; Settings.save(this) }

        val stats = UiKit.card(this, PaintUi.CARD)
        stats.addView(UiKit.txt(this, "Counters", 18f, PaintUi.PINK, true))
        statText = UiKit.txt(this, "", 14f)
        stats.addView(statText)
        stats.addView(UiKit.pill(this, "Reset counters", PaintUi.RED) {
            AlertDialog.Builder(this)
                .setTitle("Reset counters?")
                .setMessage("Pictures finished and regions painted go back to zero.")
                .setPositiveButton("Reset") { _, _ ->
                    PaintSettings.pictures = 0
                    PaintSettings.totalTaps = 0
                    PaintSettings.save(this)
                    refresh()
                }
                .setNegativeButton("Cancel", null)
                .show()
        })
        root.addView(stats)

        root.addView(UiKit.button(this, "Save settings", PaintUi.TEAL) {
            PaintSettings.save(this)
            Settings.save(this)
            Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
        })
        root.addView(UiKit.button(this, "Back to home", PaintUi.VIOLET) { finish() })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onPause() {
        super.onPause()
        PaintSettings.save(this)
        Settings.save(this)
    }

    private fun refresh() {
        val running = PaintService.instance != null
        val ready = AndroidSettings.canDrawOverlays(this) && TapService.instance != null
        startBtn.text = if (running) "Stop paint bot" else "Start paint bot"
        startBtn.background = UiKit.rounded(
            if (running) PaintUi.RED else if (ready) PaintUi.PINK else PaintUi.GREY, 14, this)
        val pkg = AppLock.lockedPkg
        lockText.text = if (pkg == null) "Off. Pick an app to stay on while the bot runs."
        else "Locked to " + AppLock.labelOf(this, pkg) + ". The LOCK button on the overlay turns it off."
        statText.text = "Pictures finished: " + PaintSettings.pictures + "\nRegions painted: " + PaintSettings.totalTaps
    }

    private fun onLockTap() {
        if (TapService.instance == null) {
            Toast.makeText(this, "Turn on accessibility first (on the home screen).", Toast.LENGTH_LONG).show()
            return
        }
        val apps = AppLock.installedApps(this)
        if (apps.isEmpty()) {
            Toast.makeText(this, "No apps found.", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Lock to which app?")
            .setItems(apps.map { it.second }.toTypedArray()) { _, which ->
                AppLock.lockTo(apps[which].first)
                OverlayService.instance?.refreshLock()
                PaintService.instance?.refreshLock()
                refresh()
                Toast.makeText(this, "Locked to " + apps[which].second, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun onStartStop() {
        if (PaintService.instance != null) {
            stopService(Intent(this, PaintService::class.java))
            startBtn.postDelayed({ refresh() }, 400)
            return
        }
        if (!AndroidSettings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow Draw over other apps on the home screen first.", Toast.LENGTH_LONG).show()
            startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (TapService.instance == null) {
            Toast.makeText(this, "Turn on accessibility on the home screen first.", Toast.LENGTH_LONG).show()
            return
        }
        stopService(Intent(this, OverlayService::class.java))   // only one bot can capture the screen
        stopService(Intent(this, AdGuardService::class.java))
        val mpm = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(mpm.createScreenCaptureIntent(), 2)
    }

    override fun onActivityResult(req: Int, code: Int, data: Intent?) {
        super.onActivityResult(req, code, data)
        if (req == 2 && code == RESULT_OK && data != null) {
            startForegroundService(Intent(this, PaintService::class.java)
                .putExtra("code", code).putExtra("data", data))
            Toast.makeText(this, "Paint overlay started. Open your game.", Toast.LENGTH_LONG).show()
            startBtn.postDelayed({ refresh() }, 600)
        }
    }
}
