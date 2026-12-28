package com.example.knifebot

import android.media.Image
import java.util.concurrent.Executors
import kotlin.math.abs

// Finds a drawn X close button (two crossing strokes) in the four screen corners.
// Text recognition cannot read these, so we look for the shape itself.
object XFinder {
    private val pool = Executors.newSingleThreadExecutor()
    @Volatile private var busy = false

    private const val MIN_SCORE = 60
    private val sizes = intArrayOf(14, 20, 28, 38, 50)
    private val fracs = floatArrayOf(0.2f, 0.35f, 0.65f, 0.8f)

    private class Region(val x0: Int, val y0: Int, val w: Int, val h: Int, val g: IntArray)

    fun scan(img: Image, scale: Float, onFound: (Float, Float) -> Unit) {
        if (busy) return
        val iw = img.width
        val ih = img.height
        val p = img.planes[0]
        val buf = p.buffer
        val rs = p.rowStride
        val ps = p.pixelStride
        val rw = iw / 4
        val rh = (ih * 0.15f).toInt().coerceAtLeast(40)
        val starts = listOf(
            intArrayOf(0, 0), intArrayOf(iw - rw, 0),
            intArrayOf(0, ih - rh), intArrayOf(iw - rw, ih - rh)
        )
        val regions = ArrayList<Region>()
        for (s in starts) {
            val g = IntArray(rw * rh)
            for (y in 0 until rh) for (x in 0 until rw) {
                val idx = (s[1] + y) * rs + (s[0] + x) * ps
                g[y * rw + x] = buf.get(idx + 1).toInt() and 0xFF   // green channel
            }
            regions.add(Region(s[0], s[1], rw, rh, g))
        }
        busy = true
        pool.execute {
            try {
                var best: Triple<Int, Float, Float>? = null
                for (r in regions) {
                    val hit = findIn(r) ?: continue
                    if (best == null || hit.first > best.first) best = hit
                }
                if (best != null) onFound(best.second / scale, best.third / scale)
            } catch (e: Exception) {
            } finally {
                busy = false
            }
        }
    }

    // returns score and center in capture pixels
    private fun findIn(r: Region): Triple<Int, Float, Float>? {
        val g = r.g
        val w = r.w
        val h = r.h
        var bestScore = 0
        var bx = 0f
        var by = 0f
        for (sz in sizes) {
            val m = 3
            val full = sz + 2 * m
            if (full >= w || full >= h) continue
            var y = 0
            while (y + full < h) {
                var x = 0
                while (x + full < w) {
                    val s = score(g, w, x + m, y + m, sz)
                    if (s > bestScore) {
                        bestScore = s
                        bx = r.x0 + x + m + sz / 2f
                        by = r.y0 + y + m + sz / 2f
                    }
                    x += 2
                }
                y += 2
            }
        }
        return if (bestScore >= MIN_SCORE) Triple(bestScore, bx, by) else null
    }

    private fun px(g: IntArray, w: Int, x: Int, y: Int) = g[y * w + x]

    // square with top-left (x, y) and side sz
    private fun score(g: IntArray, w: Int, x: Int, y: Int, sz: Int): Int {
        val m = 3
        val mid = sz / 2
        // background from the points just outside the middle of each edge
        val bg = (px(g, w, x + mid, y - m) + px(g, w, x + mid, y + sz + m - 1) +
            px(g, w, x - m, y + mid) + px(g, w, x + sz + m - 1, y + mid)) / 4
        val outs = intArrayOf(
            px(g, w, x + mid, y - m), px(g, w, x + mid, y + sz + m - 1),
            px(g, w, x - m, y + mid), px(g, w, x + sz + m - 1, y + mid)
        )
        for (o in outs) if (abs(o - bg) > 25) return 0
        val c = px(g, w, x + mid, y + mid)
        val contrast = c - bg
        if (abs(contrast) < 55) return 0
        // the gaps between the strokes must look like the background
        val q1 = intArrayOf(
            px(g, w, x + mid, y + sz / 5), px(g, w, x + mid, y + sz - 1 - sz / 5),
            px(g, w, x + sz / 5, y + mid), px(g, w, x + sz - 1 - sz / 5, y + mid)
        )
        for (q in q1) if (abs(q - bg) > 30) return 0
        // both diagonals must carry the stroke color
        var weakest = abs(contrast)
        for (f in fracs) {
            val d = (f * (sz - 1)).toInt()
            val pts = intArrayOf(
                bestNear(g, w, x + d, y + d, bg, contrast),
                bestNear(g, w, x + sz - 1 - d, y + d, bg, contrast),
                bestNear(g, w, x + d, y + sz - 1 - d, bg, contrast),
                bestNear(g, w, x + sz - 1 - d, y + sz - 1 - d, bg, contrast)
            )
            for (v in pts) {
                if (v < 0) return 0
                if (v < weakest) weakest = v
            }
        }
        return weakest
    }

    // strongest contrast in the same direction within one pixel, or -1 if it has the wrong sign
    private fun bestNear(g: IntArray, w: Int, cx: Int, cy: Int, bg: Int, sign: Int): Int {
        var best = -1
        for (dy in -1..1) for (dx in -1..1) {
            val d = px(g, w, cx + dx, cy + dy) - bg
            val v = if (sign > 0) d else -d
            if (v > best) best = v
        }
        return best
    }
}
