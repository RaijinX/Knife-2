package com.example.knifebot

import android.content.Context

// The score book: highest score, last five scores, the last ten runs and a list of interruptions.
object Stats {
    class Run(val start: Long, var endMs: Long, var taps: Int, var starts: Int, var interrupts: Int, var score: Int)
    class Event(val t: Long, val text: String)

    @Volatile var highScore = 0
    val lastScores = ArrayList<Int>()      // newest first, at most 5
    val runs = ArrayList<Run>()            // newest first, at most 10
    val events = ArrayList<Event>()        // newest first, at most 60
    private var cur: Run? = null
    private var lastStartMs = 0L

    val running: Boolean
        get() = cur != null

    fun durationMs(r: Run): Long {
        val end = if (r === cur) System.currentTimeMillis() else r.endMs
        return (end - r.start).coerceAtLeast(0L)
    }

    private fun clean(s: String) = s.replace('|', ' ').replace('\n', ' ').replace('\r', ' ')

    fun load(ctx: Context) {
        val sp = ctx.getSharedPreferences("stats", Context.MODE_PRIVATE)
        highScore = sp.getInt("high", 0)
        lastScores.clear()
        for (p in (sp.getString("scores", "") ?: "").split(",")) {
            p.trim().toIntOrNull()?.let { lastScores.add(it) }
        }
        runs.clear()
        for (line in (sp.getString("runs", "") ?: "").split("\n")) {
            val f = line.split("|")
            if (f.size < 6) continue
            val start = f[0].toLongOrNull() ?: continue
            runs.add(Run(start, f[1].toLongOrNull() ?: start, f[2].toIntOrNull() ?: 0,
                f[3].toIntOrNull() ?: 0, f[4].toIntOrNull() ?: 0, f[5].toIntOrNull() ?: 0))
        }
        events.clear()
        for (line in (sp.getString("events", "") ?: "").split("\n")) {
            val i = line.indexOf('|')
            if (i < 1) continue
            val t = line.substring(0, i).toLongOrNull() ?: continue
            events.add(Event(t, line.substring(i + 1)))
        }
        cur = null
    }

    fun save(ctx: Context) {
        val c = cur
        if (c != null) c.endMs = System.currentTimeMillis()
        val runText = runs.joinToString("\n") {
            "${it.start}|${it.endMs}|${it.taps}|${it.starts}|${it.interrupts}|${it.score}"
        }
        val eventText = events.joinToString("\n") { "${it.t}|${clean(it.text)}" }
        ctx.getSharedPreferences("stats", Context.MODE_PRIVATE).edit()
            .putInt("high", highScore)
            .putString("scores", lastScores.joinToString(","))
            .putString("runs", runText)
            .putString("events", eventText)
            .apply()
    }

    fun startRun(ctx: Context) {
        val now = System.currentTimeMillis()
        val r = Run(now, now, 0, 1, 0, 0)
        cur = r
        runs.add(0, r)
        while (runs.size > 10) runs.removeAt(runs.size - 1)
        save(ctx)
    }

    fun endRun(ctx: Context) {
        if (cur == null) return
        cur?.endMs = System.currentTimeMillis()
        cur = null
        save(ctx)
    }

    fun onTap(ctx: Context) {
        val c = cur ?: return
        c.taps++
        if (c.taps % 25 == 0) save(ctx)
    }

    // The game was started again, for example by the Retry button.
    fun onRestart(ctx: Context) {
        val c = cur ?: return
        val now = System.currentTimeMillis()
        if (now - lastStartMs < 4000) return
        lastStartMs = now
        c.starts++
        save(ctx)
    }

    fun onInterrupt(text: String, ctx: Context) {
        cur?.let { it.interrupts++ }
        log(text, ctx)
    }

    fun log(text: String, ctx: Context) {
        events.add(0, Event(System.currentTimeMillis(), text))
        while (events.size > 60) events.removeAt(events.size - 1)
        save(ctx)
    }

    // Returns true when this score beats the highest one so far.
    fun onScore(score: Int, ctx: Context): Boolean {
        lastScores.add(0, score)
        while (lastScores.size > 5) lastScores.removeAt(lastScores.size - 1)
        cur?.let { if (score > it.score) it.score = score }
        val high = score > highScore
        if (high) highScore = score
        save(ctx)
        return high
    }

    fun totalInterrupts(): Int = runs.sumOf { it.interrupts }

    fun clear(ctx: Context) {
        highScore = 0
        lastScores.clear()
        events.clear()
        val c = cur
        runs.clear()
        if (c != null) {
            c.taps = 0; c.starts = 1; c.interrupts = 0; c.score = 0
            runs.add(c)
        }
        save(ctx)
    }
}
