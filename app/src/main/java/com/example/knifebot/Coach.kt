package com.example.knifebot

import android.content.Context
import kotlin.random.Random

// Smart play: when the bot cannot beat its highest score, it changes its own settings, one small step at a time,
// and keeps whatever did better than the last try. If it is still stuck it waits at the start of each stage.
object Coach {
    var status = "Smart play ready"
    @Volatile var holdUntil = 0L    // no throws until this time, so the bot can watch the new stage
    var failed = 0                  // tries in a row that did not beat the highest score
        private set
    var adjusting = false
        private set

    private class Snap(val gap: Int, val look: Int, val cool: Int, val fl: Int, val zw: Int, val tol: Int)

    private fun snap() = Snap(Settings.gapDeg, Settings.lookaheadDeg, Settings.cooldownMs,
        Settings.flightMs, Settings.zoneWidth, Settings.colorTol)

    private fun restore(s: Snap) {
        Settings.gapDeg = s.gap
        Settings.lookaheadDeg = s.look
        Settings.cooldownMs = s.cool
        Settings.flightMs = s.fl
        Settings.zoneWidth = s.zw
        Settings.colorTol = s.tol
    }

    private var anchor: Snap? = null   // the settings of the best try since the bot started adjusting
    private var anchorScore = -1
    private var lastIdx = -1
    private var lastSign = 1
    private var tries = 0

    // True when stages should start with a wait, because the bot is stuck.
    val delayActive: Boolean
        get() {
            if (!Settings.stageDelayOn) return false
            if (Settings.stageDelayAfter == 0) return true
            val need = if (Settings.beatBestOn) Settings.beatAfter + Settings.stageDelayAfter else Settings.stageDelayAfter
            return failed >= need
        }

    fun stageStart(nowUptime: Long) {
        if (delayActive) holdUntil = nowUptime + Settings.stageDelayMs
    }

    // Called after every finished round. Returns true when it changed the settings, so the old tuner sits this one out.
    fun onRound(score: Int, isHigh: Boolean, ctx: Context): Boolean {
        if (isHigh) {
            val was = adjusting
            failed = 0
            adjusting = false
            anchor = null
            anchorScore = -1
            tries = 0
            holdUntil = 0L
            if (was) Tuner.adoptCurrent()
            status = "New highest score: $score"
            save(ctx)
            return false
        }
        failed++
        save(ctx)
        if (!Settings.beatBestOn || failed < Settings.beatAfter) {
            status = "Score $score, highest ${Stats.highScore}. Tries without a record: $failed"
            return false
        }
        adjusting = true
        val keep: Boolean
        val a = anchor
        if (a == null || score >= anchorScore) {
            anchor = snap()
            anchorScore = score
            keep = true
        } else {
            restore(a)
            keep = false
        }
        tries++
        nudge(keep)
        Settings.save(ctx)
        status = "Chasing ${Stats.highScore}: change $tries, last score $score" +
            (if (delayActive) ", waiting at each stage" else "")
        return true
    }

    private fun nudge(keepDirection: Boolean) {
        val idx: Int
        val sign: Int
        if (keepDirection && lastIdx >= 0 && Random.nextInt(10) < 7) {
            idx = lastIdx
            sign = lastSign
        } else {
            idx = Random.nextInt(5)
            sign = if (Random.nextBoolean()) 1 else -1
        }
        lastIdx = idx
        lastSign = sign
        when (idx) {
            0 -> Settings.gapDeg = (Settings.gapDeg + 3 * sign).coerceIn(5, 50)
            1 -> {
                if (Settings.autoSpeed) {
                    Settings.flightMs = (Settings.flightMs + 15 * sign).coerceIn(0, 600)
                } else {
                    Settings.lookaheadDeg = (Settings.lookaheadDeg + 4 * sign).coerceIn(-40, 40)
                }
            }
            2 -> Settings.cooldownMs = (Settings.cooldownMs + 50 * sign).coerceIn(200, 1500)
            3 -> Settings.zoneWidth = (Settings.zoneWidth + 4 * sign).coerceIn(4, 80)
            else -> Settings.colorTol = (Settings.colorTol + 10 * sign).coerceIn(30, 150)
        }
    }

    fun load(ctx: Context) {
        failed = ctx.getSharedPreferences("coach", Context.MODE_PRIVATE).getInt("failed", 0)
    }

    private fun save(ctx: Context) {
        ctx.getSharedPreferences("coach", Context.MODE_PRIVATE).edit().putInt("failed", failed).apply()
    }

    fun reset(ctx: Context) {
        failed = 0
        adjusting = false
        anchor = null
        anchorScore = -1
        tries = 0
        holdUntil = 0L
        status = "Smart play ready"
        save(ctx)
    }
}
