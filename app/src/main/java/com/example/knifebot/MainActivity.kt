package com.example.knifebot

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var statusBox: LinearLayout
    private lateinit var startBtn: Button
    private lateinit var lockSub: TextView
    private lateinit var lockState: TextView
    private lateinit var chips: TextView

    private fun dp(v: Int) = UiKit.dp(this, v)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = UiKit.BG
        window.navigationBarColor = UiKit.BG

        // first time only: show the tutorial
        val sp = getSharedPreferences("app", MODE_PRIVATE)
        if (!sp.getBoolean("seen_tutorial", false)) {
            sp.edit().putBoolean("seen_tutorial", true).apply()
            startActivity(Intent(this, TutorialActivity::class.java))
        }

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(20), dp(48), dp(20), dp(24))

        val hero = LinearLayout(this)
        hero.orientation = LinearLayout.VERTICAL
        hero.background = UiKit.gradient(this, 0xFFFFC233.toInt(), 0xFFFF7A18.toInt(), 26)
        hero.setPadding(dp(22), dp(22), dp(22), dp(20))
        hero.addView(UiKit.txt(this, "Cash Bot", 34f, 0xFF2A1500.toInt(), true))
        hero.addView(UiKit.txt(this, "Knife bot, Paint bot and an Ad guard that works on its own", 14f, 0xFF4A2A00.toInt()))
        chips = UiKit.txt(this, "", 13f, 0xFF2A1500.toInt(), true)
        chips.setPadding(0, dp(12), 0, 0)
        hero.addView(chips)
        col.addView(hero, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(16) })

        val setup = UiKit.card(this)
        setup.addView(UiKit.txt(this, "Setup", 18f, UiKit.TEXT, true))
        statusBox = LinearLayout(this)
        statusBox.orientation = LinearLayout.VERTICAL
        setup.addView(statusBox)
        col.addView(setup)

        startBtn = UiKit.button(this, "Start knife bot", UiKit.GREEN) { onStartStop() }
        col.addView(startBtn)

        col.addView(lockCard())

        col.addView(paintCard())
        col.addView(navItem("\uD83D\uDEE1", "Ad guard", "Closes ads and pop-ups on its own and pauses your bots") {
            startActivity(Intent(this, AdGuardActivity::class.java))
        })
        col.addView(navItem("\uD83C\uDFC6", "Scores and runs", "Highest score, last scores, run data, interruptions") {
            startActivity(Intent(this, StatsActivity::class.java))
        })
        col.addView(navItem("\uD83E\uDDE0", "Smart play", "Read scores, beat the highest score, last resort exit") {
            startActivity(Intent(this, SmartActivity::class.java))
        })
        col.addView(navItem("\u2699", "Settings", "Speed, gaps, popups and overlay size") {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        col.addView(navItem("\uD83D\uDCD6", "Tutorial", "How to use the app, step by step") {
            startActivity(Intent(this, TutorialActivity::class.java))
        })

        val ver = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: Exception) {
            ""
        }
        val foot = UiKit.txt(this, "Version $ver", 12f, UiKit.MUTED)
        foot.gravity = Gravity.CENTER
        foot.setPadding(0, dp(8), 0, 0)
        col.addView(foot, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(UiKit.BG)
        scroll.addView(col)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    // Redraws the checklist and the Start button. Runs every time you come back to the app.
    private fun refresh() {
        statusBox.removeAllViews()
        val overlayOk = AndroidSettings.canDrawOverlays(this)
        val accessOk = TapService.instance != null
        statusBox.addView(statusRow("Draw over other apps", overlayOk, "Allow") {
            startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        statusBox.addView(statusRow("Accessibility (lets the bot tap)", accessOk, "Turn on") {
            startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        val note = UiKit.txt(this, "Screen capture is asked each time you press Start bot.", 13f, UiKit.MUTED)
        note.setPadding(0, dp(6), 0, 0)
        statusBox.addView(note)

        val running = OverlayService.instance != null
        val ready = overlayOk && accessOk
        fun st(on: Boolean) = if (on) "on" else "off"
        chips.text = "Knife bot " + st(running) + "   \u2022   Paint bot " + st(PaintService.instance != null) +
            "   \u2022   Ad guard " + st(Settings.popupOn && accessOk)
        startBtn.text = if (running) "Stop knife bot" else "Start knife bot"
        startBtn.background = UiKit.rounded(
            if (running) UiKit.RED else if (ready) UiKit.GREEN else UiKit.GREY, 14, this)
        refreshLock()
    }

    // The App lock card: stays on one app, so ads cannot throw you into another one.
    private fun lockCard(): LinearLayout {
        val card = UiKit.card(this)
        card.orientation = LinearLayout.HORIZONTAL
        card.gravity = Gravity.CENTER_VERTICAL
        card.isClickable = true
        card.setOnClickListener { onLockTap() }
        val ic = UiKit.txt(this, "\uD83D\uDD12", 28f)
        ic.setPadding(0, 0, dp(16), 0)
        card.addView(ic)
        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(UiKit.txt(this, "App lock", 18f, UiKit.TEXT, true))
        lockSub = UiKit.txt(this, "", 13f, UiKit.MUTED)
        texts.addView(lockSub)
        card.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        lockState = UiKit.txt(this, "Off", 16f, UiKit.MUTED, true)
        card.addView(lockState)
        return card
    }

    private fun refreshLock() {
        val pkg = AppLock.lockedPkg
        if (pkg == null) {
            lockSub.text = "Tap to pick an app to stay on while the bot runs"
            lockState.text = "Off"
            lockState.setTextColor(UiKit.MUTED)
        } else {
            lockSub.text = "Locked to " + AppLock.labelOf(this, pkg) + ". Tap to unlock."
            lockState.text = "On"
            lockState.setTextColor(UiKit.GREEN)
        }
    }

    private fun onLockTap() {
        if (AppLock.isOn) {
            AppLock.unlock()
            refreshLock()
            OverlayService.instance?.refreshLock()
            PaintService.instance?.refreshLock()
            return
        }
        if (TapService.instance == null) {
            Toast.makeText(this, "Turn on accessibility first (Setup above).", Toast.LENGTH_LONG).show()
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
                refreshLock()
                OverlayService.instance?.refreshLock()
                PaintService.instance?.refreshLock()
                Toast.makeText(this, "Locked to " + apps[which].second, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun statusRow(label: String, ok: Boolean, action: String, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(8), 0, dp(8))
        val dot = UiKit.txt(this, "\u25CF", 18f, if (ok) UiKit.GREEN else UiKit.RED)
        dot.setPadding(0, 0, dp(10), 0)
        row.addView(dot)
        row.addView(UiKit.txt(this, label, 15f),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (ok) {
            row.addView(UiKit.txt(this, "On", 14f, UiKit.GREEN, true))
        } else {
            row.addView(UiKit.pill(this, action, UiKit.BLUE) { onClick() })
        }
        return row
    }

    private fun navItem(icon: String, title: String, sub: String, onClick: () -> Unit): LinearLayout {
        val card = UiKit.card(this)
        card.orientation = LinearLayout.HORIZONTAL
        card.gravity = Gravity.CENTER_VERTICAL
        card.isClickable = true
        card.setOnClickListener { onClick() }
        val ic = UiKit.txt(this, icon, 28f)
        ic.setPadding(0, 0, dp(16), 0)
        card.addView(ic)
        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(UiKit.txt(this, title, 18f, UiKit.TEXT, true))
        texts.addView(UiKit.txt(this, sub, 13f, UiKit.MUTED))
        card.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(UiKit.txt(this, "\u203A", 30f, UiKit.MUTED))
        return card
    }

    // The Paint bot has its own screen and its own colors.
    private fun paintCard(): LinearLayout {
        val card = UiKit.card(this, PaintUi.CARD)
        card.orientation = LinearLayout.HORIZONTAL
        card.gravity = Gravity.CENTER_VERTICAL
        card.isClickable = true
        card.setOnClickListener { startActivity(Intent(this, PaintActivity::class.java)) }
        val ic = UiKit.txt(this, "\uD83C\uDFA8", 28f)
        ic.setPadding(0, 0, dp(16), 0)
        card.addView(ic)
        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(UiKit.txt(this, "Paint bot", 18f, PaintUi.PINK, true))
        texts.addView(UiKit.txt(this, "Plays color by number games like Happy Color", 13f, PaintUi.MUTED))
        card.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(UiKit.txt(this, "\u203A", 30f, PaintUi.MUTED))
        return card
    }

    private fun onStartStop() {
        if (OverlayService.instance != null) {
            stopService(Intent(this, OverlayService::class.java))
            startBtn.postDelayed({ refresh() }, 400)
            return
        }
        if (!AndroidSettings.canDrawOverlays(this) || TapService.instance == null) {
            Toast.makeText(this, "Finish the setup steps above first.", Toast.LENGTH_LONG).show()
            return
        }
        stopService(Intent(this, PaintService::class.java))   // only one bot can capture the screen
        stopService(Intent(this, AdGuardService::class.java))
        val mpm = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(mpm.createScreenCaptureIntent(), 1)
    }

    override fun onActivityResult(req: Int, code: Int, data: Intent?) {
        super.onActivityResult(req, code, data)
        if (req == 1 && code == RESULT_OK && data != null) {
            startForegroundService(Intent(this, OverlayService::class.java)
                .putExtra("code", code).putExtra("data", data))
            Toast.makeText(this, "Overlay started. Open your game.", Toast.LENGTH_LONG).show()
            startBtn.postDelayed({ refresh() }, 600)
        }
    }
}
