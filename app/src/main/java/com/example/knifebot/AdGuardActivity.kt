package com.example.knifebot

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// The Ad guard screen: its switches, its log, the pause button and its own screen reader.
class AdGuardActivity : Activity() {
    private val BG = 0xFF0F1B2D.toInt()
    private val CARD = 0xFF1B2B45.toInt()
    private val ORANGE = 0xFFFF8A3D.toInt()
    private val BLUE = 0xFF3D8BFF.toInt()
    private val MUTED = 0xFF9FB3CF.toInt()

    private lateinit var root: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var pauseBtn: Button
    private lateinit var readBtn: Button
    private lateinit var logBox: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private val fmt = SimpleDateFormat("MMM d, h:mm:ss a", Locale.getDefault())

    private fun dp(v: Int) = UiKit.dp(this, v)

    private val refresher = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        if (TapService.instance == null) {
            Settings.load(this)
            AdGuard.init(this)
        }

        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(18), dp(40), dp(18), dp(24))
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(BG)
        scroll.addView(root)
        setContentView(scroll)

        root.addView(UiKit.txt(this, "Ad guard", 32f, ORANGE, true))
        val sub = UiKit.txt(this, "Closes ads and pop-ups on its own, and pauses your bot while it does.", 14f, MUTED)
        sub.setPadding(0, 0, 0, dp(16))
        root.addView(sub)

        val status = UiKit.card(this, CARD)
        statusText = UiKit.txt(this, "", 15f)
        status.addView(statusText)
        pauseBtn = UiKit.button(this, "Pause bots", BLUE) {
            AdGuard.togglePause()
            refresh()
        }
        status.addView(pauseBtn)
        root.addView(status)

        val how = UiKit.card(this, CARD)
        how.addView(UiKit.txt(this, "How it works", 18f, ORANGE, true))
        how.addView(UiKit.txt(this,
            "When an ad or pop-up shows up, the guard waits (5 seconds by default) and also waits for any countdown to end. " +
                "Then it presses the exit button: a close or skip button the screen reader can see, an X (also big, white or see-through), a double arrow, the Play Store skip symbol, or text like Skip and Close. " +
                "After the first wait, every tap is spaced 3 seconds apart (you can change this). Boxes you draw as tap zones are searched first. " +
                "If the ad is still there later, it reads the whole screen and tries every exit button it can find, then Back, then reopens the game. " +
                "While it works, the knife bot and the Paint bot pause by themselves and carry on afterward.", 13f, MUTED))
        root.addView(how)

        val set = UiKit.card(this, CARD)
        set.addView(UiKit.txt(this, "Settings", 18f, ORANGE, true))
        AdGuardUi.controls(this, set, ORANGE) { }
        UiKit.edit(this, set, "Words to tap", Settings.closeWords) { Settings.closeWords = it; Settings.save(this) }
        UiKit.edit(this, set, "Never tap these words", Settings.blockedWords) { Settings.blockedWords = it; Settings.save(this) }
        set.addView(UiKit.pill(this, "Save settings", ORANGE) {
            Settings.save(this)
            Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
        })
        root.addView(set)

        val read = UiKit.card(this, CARD)
        read.addView(UiKit.txt(this, "Screen reader", 18f, ORANGE, true))
        read.addView(UiKit.txt(this,
            "With accessibility on, the guard already sees close buttons the screen reader can find. Games that draw their own buttons need the screen reader below, " +
                "which reads the text on the screen. When a bot is running, the bot does this for the guard, so you do not need to start it.", 13f, MUTED))
        readBtn = UiKit.button(this, "Start screen reader", ORANGE) { onReadTap() }
        read.addView(readBtn)
        root.addView(read)

        val logCard = UiKit.card(this, CARD)
        logCard.addView(UiKit.txt(this, "What it did", 18f, ORANGE, true))
        logBox = LinearLayout(this)
        logBox.orientation = LinearLayout.VERTICAL
        logCard.addView(logBox)
        logCard.addView(UiKit.pill(this, "Clear the log", 0xFFE0475B.toInt()) {
            AlertDialog.Builder(this)
                .setTitle("Clear the log?")
                .setMessage("The log and the counts are deleted.")
                .setPositiveButton("Clear") { _, _ -> AdGuard.clearLog(); refresh() }
                .setNegativeButton("Cancel", null)
                .show()
        })
        root.addView(logCard)

        root.addView(UiKit.button(this, "Back to home", BLUE) { finish() })
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresher)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refresher)
        Settings.save(this)
    }

    private fun refresh() {
        statusText.text = AdGuardUi.status() +
            (if (TapService.instance == null) "\nTurn on accessibility on the home screen, the guard needs it." else "")
        pauseBtn.text = if (AdGuard.manualPause) "Resume bots" else "Pause bots"
        readBtn.text = if (AdGuardService.instance != null) "Stop screen reader" else "Start screen reader"
        logBox.removeAllViews()
        if (AdGuard.log.isEmpty()) {
            logBox.addView(UiKit.txt(this, "Nothing yet.", 14f, MUTED))
        }
        for (e in AdGuard.log) {
            val t = UiKit.txt(this, fmt.format(Date(e.t)), 12f, MUTED)
            t.setPadding(0, dp(8), 0, 0)
            logBox.addView(t)
            logBox.addView(UiKit.txt(this, e.text, 14f))
        }
    }

    private fun onReadTap() {
        if (AdGuardService.instance != null) {
            stopService(Intent(this, AdGuardService::class.java))
            readBtn.postDelayed({ refresh() }, 400)
            return
        }
        if (OverlayService.instance != null || PaintService.instance != null) {
            Toast.makeText(this, "A bot is running and already reads the screen for the guard.", Toast.LENGTH_LONG).show()
            return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(mpm.createScreenCaptureIntent(), 3)
    }

    override fun onActivityResult(req: Int, code: Int, data: Intent?) {
        super.onActivityResult(req, code, data)
        if (req == 3 && code == RESULT_OK && data != null) {
            startForegroundService(Intent(this, AdGuardService::class.java)
                .putExtra("code", code).putExtra("data", data))
            Toast.makeText(this, "Screen reader started", Toast.LENGTH_SHORT).show()
            readBtn.postDelayed({ refresh() }, 600)
        }
    }
}
