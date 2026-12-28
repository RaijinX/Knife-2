package com.example.knifebot

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import android.widget.ScrollView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Scores and runs, in three tabs: Scores, Runs and Interruptions.
class StatsActivity : Activity() {
    private lateinit var body: LinearLayout
    private lateinit var tabs: LinearLayout
    private var tab = 0
    private val handler = Handler(Looper.getMainLooper())
    private val fmt = SimpleDateFormat("MMM d, h:mm:ss a", Locale.getDefault())

    private fun dp(v: Int) = UiKit.dp(this, v)

    private val refresher = object : Runnable {
        override fun run() {
            show(tab)
            handler.postDelayed(this, 2000)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = UiKit.BG
        window.navigationBarColor = UiKit.BG

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(18), dp(40), dp(18), dp(24))
        root.addView(UiKit.txt(this, "Scores and runs", 28f, UiKit.TEXT, true))
        val sub = UiKit.txt(this, "Updates while the bot runs.", 14f, UiKit.MUTED)
        sub.setPadding(0, 0, 0, dp(12))
        root.addView(sub)

        tabs = LinearLayout(this)
        root.addView(tabs)
        body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        root.addView(body)

        root.addView(UiKit.button(this, "Back to home", UiKit.BLUE) { finish() })

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(UiKit.BG)
        scroll.addView(root)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        if (OverlayService.instance == null) Stats.load(this)
        handler.post(refresher)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refresher)
    }

    private fun clock(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "${h}h ${m}m ${sec}s" else "${m}m ${sec}s"
    }

    private fun show(i: Int) {
        tab = i
        tabs.removeAllViews()
        val names = listOf("Scores", "Runs", "Interruptions")
        for (k in names.indices) {
            tabs.addView(UiKit.halfButton(this, names[k], if (k == i) UiKit.GREEN else UiKit.GREY) { show(k) })
        }
        body.removeAllViews()
        when (i) {
            0 -> scoresTab()
            1 -> runsTab()
            else -> eventsTab()
        }
    }

    private fun scoresTab() {
        val hi = UiKit.card(this)
        hi.addView(UiKit.txt(this, "Highest score", 14f, UiKit.MUTED))
        hi.addView(UiKit.txt(this, Stats.highScore.toString(), 44f, UiKit.GREEN, true))
        body.addView(hi)

        val last = UiKit.card(this)
        last.addView(UiKit.txt(this, "Last 5 scores", 18f, UiKit.TEXT, true))
        if (Stats.lastScores.isEmpty()) {
            last.addView(UiKit.txt(this, "No scores yet. A score is saved each time a game ends.", 14f, UiKit.MUTED))
        }
        for (k in Stats.lastScores.indices) {
            val sc = Stats.lastScores[k]
            val line = UiKit.txt(this, (k + 1).toString() + ".   " + sc, 18f,
                if (sc >= Stats.highScore && sc > 0) UiKit.GREEN else UiKit.TEXT)
            line.setPadding(0, dp(6), 0, 0)
            last.addView(line)
        }
        body.addView(last)

        val smart = UiKit.card(this)
        smart.addView(UiKit.txt(this, "Smart play", 18f, UiKit.TEXT, true))
        smart.addView(UiKit.txt(this, Coach.status, 14f, UiKit.MUTED))
        body.addView(smart)

        body.addView(UiKit.button(this, "Clear scores and logs", UiKit.RED) {
            AlertDialog.Builder(this)
                .setTitle("Clear everything?")
                .setMessage("The highest score, last scores, runs and interruption log are deleted.")
                .setPositiveButton("Clear") { _, _ ->
                    Stats.clear(this)
                    Coach.reset(this)
                    show(tab)
                }
                .setNegativeButton("Cancel", null)
                .show()
        })
    }

    private fun runsTab() {
        if (Stats.runs.isEmpty()) {
            val c = UiKit.card(this)
            c.addView(UiKit.txt(this, "No runs yet. A run starts when you press GO and ends at STOP.", 14f, UiKit.MUTED))
            body.addView(c)
            return
        }
        for (r in Stats.runs) {
            val card = UiKit.card(this)
            val live = r.endMs >= System.currentTimeMillis() - 4000 && Stats.running && r === Stats.runs[0]
            card.addView(UiKit.txt(this, fmt.format(Date(r.start)) + if (live) "   (running)" else "", 16f, UiKit.TEXT, true))
            val rows = listOf(
                "Time ran" to clock(Stats.durationMs(r)),
                "Taps" to r.taps.toString(),
                "Game starts" to r.starts.toString(),
                "Interruptions" to r.interrupts.toString(),
                "Best score" to r.score.toString()
            )
            for ((k, v) in rows) {
                val row = LinearLayout(this)
                row.setPadding(0, dp(4), 0, 0)
                row.addView(UiKit.txt(this, k, 14f, UiKit.MUTED), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(UiKit.txt(this, v, 14f, UiKit.TEXT, true))
                card.addView(row)
            }
            body.addView(card)
        }
    }

    private fun eventsTab() {
        val top = UiKit.card(this)
        top.addView(UiKit.txt(this, "Interruptions in the last runs: " + Stats.totalInterrupts(), 16f, UiKit.TEXT, true))
        top.addView(UiKit.txt(this, "Popups it closed, ads and other apps that took over, and what the last resort pressed.", 13f, UiKit.MUTED))
        body.addView(top)
        if (Stats.events.isEmpty()) {
            val c = UiKit.card(this)
            c.addView(UiKit.txt(this, "Nothing yet.", 14f, UiKit.MUTED))
            body.addView(c)
            return
        }
        val card = UiKit.card(this)
        for (e in Stats.events) {
            card.addView(UiKit.txt(this, fmt.format(Date(e.t)), 12f, UiKit.MUTED).apply { setPadding(0, dp(8), 0, 0) })
            card.addView(UiKit.txt(this, e.text, 14f, UiKit.TEXT))
        }
        body.addView(card)
    }
}
