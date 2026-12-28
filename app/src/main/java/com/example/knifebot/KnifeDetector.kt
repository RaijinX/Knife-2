package com.example.knifebot

import android.media.Image
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// Live numbers that the overlay menu and the ring picture show.
object Vision {
    @Volatile var speedDps = 0f   // how fast the target turns, in degrees per second
    @Volatile var leadDeg = 0f    // how far ahead of the landing spot the bot looks
    @Volatile var clear = false   // is the landing zone clear right now
}

// Watches a ring-shaped zone around the target.
// Every degree of the zone is marked blocked or free, so a stuck knife, an apple or anything else
// sticking out past the circle blocks the throw. Comparing the marks from a moment ago with the
// marks now tells how fast the target turns, so the bot can aim at where the gap will be.
class KnifeDetector(private val scale: Float) {
    private val bins = 360
    private val rings = 5                       // circles checked across the width of the zone
    private val cosT = DoubleArray(bins) { cos(Math.toRadians(it.toDouble())) }
    private val sinT = DoubleArray(bins) { sin(Math.toRadians(it.toDouble())) }

    private class Frame(val t: Long, val hit: BooleanArray)

    private val history = ArrayList<Frame>()
    private var profile = BooleanArray(bins)
    private var ready = false
    private var lastStamp = 0L
    private var speed = 0f
    private var stageFlag = false
    private var lastStageNs = 0L

    private val reds = Array(rings) { IntArray(bins) }
    private val greens = Array(rings) { IntArray(bins) }
    private val blues = Array(rings) { IntArray(bins) }
    private val seen = Array(rings) { BooleanArray(bins) }
    private val tmpR = IntArray(bins)
    private val tmpG = IntArray(bins)
    private val tmpB = IntArray(bins)

    // Forget the past marks. Used when the ring is moved, because old marks no longer line up.
    fun resetHistory() {
        history.clear()
    }

    // True once after the stuck knives disappear, which means a new stage started.
    fun consumeStageChange(): Boolean {
        val v = stageFlag
        stageFlag = false
        return v
    }

    private fun median(vals: IntArray, count: Int): Int {
        java.util.Arrays.sort(vals, 0, count)
        return vals[count / 2]
    }

    private fun circularDist(a: Int, b: Int): Int {
        val d = abs(a - b) % bins
        return if (d > bins / 2) bins - d else d
    }

    // Reads one screen frame: marks the zone, then measures the turning speed.
    fun update(img: Image) {
        val stamp = img.timestamp
        if (stamp == lastStamp) return
        lastStamp = stamp
        val s = Settings
        val plane = img.planes[0]
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val pixStride = plane.pixelStride
        val w = img.width
        val h = img.height

        // read the colors along each circle of the zone
        val half = rings / 2
        for (k in 0 until rings) {
            val r = s.radius + (k - half) * s.zoneWidth.toDouble() / half
            for (a in 0 until bins) {
                seen[k][a] = false
                val x = ((s.centerX + r * cosT[a]) * scale).toInt()
                val y = ((s.centerY + r * sinT[a]) * scale).toInt()
                if (x < 0 || y < 0 || x >= w || y >= h) continue
                val i = y * rowStride + x * pixStride
                reds[k][a] = buf.get(i).toInt() and 255
                greens[k][a] = buf.get(i + 1).toInt() and 255
                blues[k][a] = buf.get(i + 2).toInt() and 255
                seen[k][a] = true
            }
        }

        // a spot is blocked when its color differs from the usual color on its own circle
        val raw = BooleanArray(bins)
        for (k in 0 until rings) {
            var n = 0
            for (a in 0 until bins) {
                if (seen[k][a]) {
                    tmpR[n] = reds[k][a]
                    tmpG[n] = greens[k][a]
                    tmpB[n] = blues[k][a]
                    n++
                }
            }
            if (n == 0) continue
            val mr = median(tmpR, n)
            val mg = median(tmpG, n)
            val mb = median(tmpB, n)
            for (a in 0 until bins) {
                if (!seen[k][a]) continue
                val blocked = if (s.colorMode) {
                    maxOf(abs(reds[k][a] - mr), abs(greens[k][a] - mg), abs(blues[k][a] - mb)) > s.colorTol
                } else {
                    val v = (reds[k][a] + greens[k][a] + blues[k][a]) / 3
                    if (s.knifeIsDark) v < s.brightness else v > s.brightness
                }
                if (blocked) raw[a] = true
            }
        }

        // a single stray degree is noise, so a mark needs a neighbour
        val clean = BooleanArray(bins)
        for (a in 0 until bins) {
            clean[a] = raw[a] && (raw[(a + bins - 1) % bins] || raw[(a + 1) % bins])
        }
        profile = clean
        ready = true

        history.add(Frame(stamp, clean))
        while (history.size > 1 && stamp - history[0].t > 800_000_000L) history.removeAt(0)

        // a new stage: most of the marks (stuck knives) vanish at once
        if (history.size > 4 && stamp - lastStageNs > 1_500_000_000L) {
            val before = history[0].hit.count { it }
            val now = clean.count { it }
            if (before >= 8 && now * 10 <= before * 3) {
                stageFlag = true
                lastStageNs = stamp
            }
        }

        if (s.autoSpeed) {
            measureSpeed(stamp, clean)
        } else {
            speed = 0f
        }
        Vision.speedDps = speed
        // Something at angle A now will be at A + speed * T when the knife lands, so look at 90 - speed * T.
        Vision.leadDeg = if (s.autoSpeed) (-speed * s.flightMs / 1000f).coerceIn(-150f, 150f) else 0f
    }

    // Finds how many degrees the marks moved between a frame from about 120 ms ago and now.
    private fun measureSpeed(nowNs: Long, cur: BooleanArray) {
        var ref: Frame? = null
        var bestDiff = Long.MAX_VALUE
        for (f in history) {
            val dt = nowNs - f.t
            if (dt < 60_000_000L || dt > 250_000_000L) continue
            val diff = abs(dt - 120_000_000L)
            if (diff < bestDiff) {
                bestDiff = diff
                ref = f
            }
        }
        val prev = ref ?: return
        val dtSec = (nowNs - prev.t) / 1e9
        val maxShift = minOf(179, (Settings.maxSpeedDps * dtSec).toInt() + 2)

        // ignore the landing area, where the knife you throw flies through
        val mask = BooleanArray(bins) { circularDist(it, Settings.landDeg) > 22 }
        var marks = 0
        for (i in 0 until bins) if (mask[i] && prev.hit[i]) marks++
        if (marks < 4) return

        val expected = (speed * dtSec).toInt()
        var bestShift = 0
        var bestCost = Int.MAX_VALUE
        var bestMis = 0
        var bestCount = 1
        for (sh in -maxShift..maxShift) {
            var mis = 0
            var count = 0
            for (i in 0 until bins) {
                if (!mask[i]) continue
                val j = (i + sh + bins) % bins
                if (!mask[j]) continue
                count++
                if (prev.hit[i] != cur[j]) mis++
            }
            if (count == 0) continue
            val rate = mis * 1000 / count
            val cost = rate * 1000 + abs(sh - expected)
            if (cost < bestCost) {
                bestCost = cost
                bestShift = sh
                bestMis = mis
                bestCount = count
            }
        }
        // not a believable match, so keep the old speed
        if (bestMis * 1000 / bestCount > 150) return
        val sample = (bestShift / dtSec).toFloat()
        if (abs(sample) > Settings.maxSpeedDps) return
        speed = speed * 0.6f + sample * 0.4f
    }

    // True when nothing is in the zone at the place the knife will land, allowing for the turning.
    fun gapIsClear(): Boolean {
        if (!ready) return false
        val s = Settings
        val mid = Math.round(s.landDeg + s.lookaheadDeg + Vision.leadDeg)
        var blocked = false
        for (d in -s.gapDeg..s.gapDeg) {
            val a = (((mid + d) % bins) + bins) % bins
            if (profile[a]) {
                blocked = true
                break
            }
        }
        Vision.clear = !blocked
        return !blocked
    }
}
