package com.example.knifebot

import android.content.Context
import kotlin.random.Random

object Tuner {
    var status = "Tuner ready"

    var taps = 0              // throws in the current round
    var pauseUntil = 0L       // no throws until this time, while the game over screen is up

    private class Params(val gap: Int, val look: Int, val cool: Int, val fl: Int)

    private val roundsPerTrial = 2
    private val overList = WordList { Settings.overWords }
    private val restartList = WordList { Settings.restartWords }

    private var best: Params? = null
    private var bestAvg = -1.0
    private val scores = mutableListOf<Int>()
    private var rounds = 0
    private var lastLoss = 0L

    private fun current() = Params(Settings.gapDeg, Settings.lookaheadDeg, Settings.cooldownMs, Settings.flightMs)

    private fun setAll(p: Params) {
        Settings.gapDeg = p.gap
        Settings.lookaheadDeg = p.look
        Settings.cooldownMs = p.cool
        Settings.flightMs = p.fl
    }

    fun onTap() { taps++ }

    fun isGameOver(screenText: String): Boolean {
        val t = screenText.lowercase()
        return overList.items().any { it in t }
    }

    fun isRestart(line: String): Boolean {
        val t = line.trim().lowercase()
        if (t.length > 25 || PopupCloser.isBlocked(t)) return false
        return restartList.items().any { it in t }
    }

    // Smart play took over: keep the current settings as the new starting point.
    fun adoptCurrent() {
        best = current()
    }

    fun onLoss(now: Long, ctx: Context, readScore: Int? = null) {
        pauseUntil = now + 2500           // no throws while the game over screen is up
        if (now - lastLoss < 6000) return // the same loss seen again
        lastLoss = now
        val thrown = taps
        taps = 0
        if (thrown == 0 && readScore == null) return   // nothing was thrown, so it was not a real round
        val score = readScore ?: thrown   // the score from the screen, or the number of throws if it could not be read
        val high = Stats.onScore(score, ctx)
        val coached = Coach.onRound(score, high, ctx)
        if (coached || !Settings.tuneOn) { report(); return }
        rounds++
        scores.add(score)
        if (scores.size < roundsPerTrial) { report(); return }

        val avg = scores.average()
        scores.clear()
        if (avg >= bestAvg) {
            bestAvg = avg                 // keep: it did as well or better
            best = current()
        } else {
            setAll(best!!)                // worse: go back to the best settings
            bestAvg *= 0.95               // forget a little, so one lucky run cannot block progress
        }
        setAll(nudge(best!!))             // then try one small change
        Settings.save(ctx)
        save(ctx)
        report()
    }

    private fun nudge(p: Params): Params {
        val sign = if (Random.nextBoolean()) 1 else -1
        return when (Random.nextInt(3)) {
            0 -> Params((p.gap + 3 * sign).coerceIn(5, 50), p.look, p.cool, p.fl)
            1 -> if (Settings.autoSpeed)
                Params(p.gap, p.look, p.cool, (p.fl + 15 * sign).coerceIn(0, 600))
            else
                Params(p.gap, (p.look + 4 * sign).coerceIn(-40, 40), p.cool, p.fl)
            else -> Params(p.gap, p.look, (p.cool + 50 * sign).coerceIn(200, 1500), p.fl)
        }
    }

    private fun report() {
        val b = "%.1f".format(bestAvg)
        status = "Rounds $rounds | best avg $b | gap ${Settings.gapDeg} look ${Settings.lookaheadDeg} flight ${Settings.flightMs} wait ${Settings.cooldownMs}"
    }

    private fun save(ctx: Context) {
        val b = best ?: return
        ctx.getSharedPreferences("tuner", Context.MODE_PRIVATE).edit()
            .putInt("gap", b.gap).putInt("look", b.look).putInt("cool", b.cool).putInt("fl", b.fl)
            .putFloat("avg", bestAvg.toFloat()).apply()
    }

    fun load(ctx: Context) {
        val sp = ctx.getSharedPreferences("tuner", Context.MODE_PRIVATE)
        if (!sp.contains("gap")) return
        setAll(Params(sp.getInt("gap", Settings.gapDeg),
            sp.getInt("look", Settings.lookaheadDeg), sp.getInt("cool", Settings.cooldownMs),
            sp.getInt("fl", Settings.flightMs)))
        best = current()
        bestAvg = sp.getFloat("avg", -1f).toDouble()
        report()
        status = "Loaded saved tuning. $status"
    }

    fun reset(ctx: Context) {
        ctx.getSharedPreferences("tuner", Context.MODE_PRIVATE).edit().clear().apply()
        best = null; bestAvg = -1.0; scores.clear(); rounds = 0; taps = 0
        status = "Tuning reset"
    }
}
