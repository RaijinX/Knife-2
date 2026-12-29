package com.example.knifebot

import android.media.Image
import java.util.concurrent.Executors
import kotlin.math.abs

// Finds a drawn X close button (two crossing strokes). Text recognition cannot read these, so we look for the shape.
// It looks in the screen corners and inside your tap zones. It finds small and big X buttons, white ones,
// and faint see-through ones (a second, stricter pass with a lower contrast).
object XFinder {
    private val pool = Executors.newSingleThreadExecutor()
    @Volatile private var busy = false

    private const val MIN_STRONG = 60
    private const val MIN_FAINT = 26
    // X sizes as a fraction of the capture width: small buttons up to big ones
    private val sizeFracs = floatArrayOf(0.014f, 0.019f, 0.026f, 0.037f, 0.052f, 0.07f, 0.093f, 0.13f, 0.17f, 0.21f)
    private val fracs = floatArrayOf(0.2f, 0.35f, 0.65f, 0.8f)

    private class Region(val x0: Int, val y0: Int, val w: Int, val h: Int, val g: IntArray, val sizes: IntArray)

    fun scan(img: Image, scale: Float, onFound: (Float, Float) -> Unit) {
        if (busy) return
        val iw = img.width
        val ih = img.height
        val p = img.planes[0]
        val buf = p.buffer
        val rs = p.rowStride
        val ps = p.pixelStride

        val boxes = ArrayList<IntArray>()   // x0, y0, w, h
        val sw = iw / scale
        val sh = ih / scale
        if (!AdZones.only()) {
            val rw = (iw * 0.3f).toInt()
            val rh = (ih * 0.2f).toInt().coerceAtLeast(40)
            boxes.add(intArrayOf(0, 0, rw, rh))
            boxes.add(intArrayOf(iw - rw, 0, rw, rh))
            boxes.add(intArrayOf(0, ih - rh, rw, rh))
            boxes.add(intArrayOf(iw - rw, ih - rh, rw, rh))
        }
        val zoneBoxes = ArrayList<IntArray>()
        if (AdZones.on()) {
            for (z in AdZones.list) {
                val r = AdZones.rect(z, sw, sh)
                val x0 = (r.left * scale).toInt().coerceIn(0, iw - 1)
                val y0 = (r.top * scale).toInt().coerceIn(0, ih - 1)
                val x1 = (r.right * scale).toInt().coerceIn(x0 + 1, iw)
                val y1 = (r.bottom * scale).toInt().coerceIn(y0 + 1, ih)
                zoneBoxes.add(intArrayOf(x0, y0, x1 - x0, y1 - y0))
            }
        }
        if (boxes.isEmpty() && zoneBoxes.isEmpty()) return

        val regions = ArrayList<Region>()
        val cornerSizes = IntArray(sizeFracs.size) { (sizeFracs[it] * iw).toInt().coerceAtLeast(8) }
        fun grab(b: IntArray, sizes: IntArray) {
            val w = b[2]
            val h = b[3]
            if (w < 16 || h < 16) return
            val g = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                val idx = (b[1] + y) * rs + (b[0] + x) * ps
                g[y * w + x] = buf.get(idx + 1).toInt() and 0xFF   // green channel
            }
            regions.add(Region(b[0], b[1], w, h, g, sizes))
        }
        for (b in boxes) grab(b, cornerSizes)
        for (b in zoneBoxes) {
            val side = minOf(b[2], b[3])
            grab(b, floatArrayOf(0.3f, 0.42f, 0.55f, 0.7f, 0.85f).map { (it * side).toInt().coerceAtLeast(10) }.toIntArray())
        }
        if (regions.isEmpty()) return

        busy = true
        pool.execute {
            try {
                var best: Triple<Int, Float, Float>? = null
                for (r in regions) {
                    val hit = findIn(r, 3, 25, 30, MIN_STRONG) ?: findIn(r, 3, 12, 14, MIN_FAINT) ?: continue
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
    private fun findIn(r: Region, m: Int, outTol: Int, gapTol: Int, minC: Int): Triple<Int, Float, Float>? {
        val g = r.g
        val w = r.w
        val h = r.h
        var bestScore = 0
        var bx = 0f
        var by = 0f
        for (sz in r.sizes) {
            // very small X buttons are only trusted when they are bright and sharp
            if (sz < 16 && minC < 100) continue
            val minCe = if (sz < 16) 100 else minC
            val full = sz + 2 * m
            if (full >= w || full >= h) continue
            val step = maxOf(2, sz / 10)
            val tol = maxOf(1, sz / 12)
            var y = 0
            while (y + full < h) {
                var x = 0
                while (x + full < w) {
                    val s = score(g, w, x + m, y + m, sz, m, outTol, gapTol, minCe, tol)
                    if (s > bestScore) {
                        bestScore = s
                        bx = r.x0 + x + m + sz / 2f
                        by = r.y0 + y + m + sz / 2f
                    }
                    x += step
                }
                y += step
            }
        }
        return if (bestScore >= minOf(minC, 90)) Triple(bestScore, bx, by) else null
    }

    private fun px(g: IntArray, w: Int, x: Int, y: Int) = g[y * w + x]

    // square with top-left (x, y) and side sz
    private fun score(g: IntArray, w: Int, x: Int, y: Int, sz: Int, m: Int, outTol: Int, gapTol: Int, minC: Int, tol: Int): Int {
        val mid = sz / 2
        val outs = intArrayOf(
            px(g, w, x + mid, y - m), px(g, w, x + mid, y + sz + m - 1),
            px(g, w, x - m, y + mid), px(g, w, x + sz + m - 1, y + mid)
        )
        val bg = (outs[0] + outs[1] + outs[2] + outs[3]) / 4
        for (o in outs) if (abs(o - bg) > outTol) return 0
        val c = px(g, w, x + mid, y + mid)
        val contrast = c - bg
        if (abs(contrast) < minC) return 0
        // the gaps between the strokes must look like the background
        val gaps = intArrayOf(
            px(g, w, x + mid, y + sz / 5), px(g, w, x + mid, y + sz - 1 - sz / 5),
            px(g, w, x + sz / 5, y + mid), px(g, w, x + sz - 1 - sz / 5, y + mid)
        )
        for (q in gaps) if (abs(q - bg) > gapTol) return 0
        // both diagonals must carry the stroke color
        var weakest = abs(contrast)
        for (f in fracs) {
            val d = (f * (sz - 1)).toInt()
            val pts = intArrayOf(
                bestNear(g, w, x + d, y + d, bg, contrast, tol),
                bestNear(g, w, x + sz - 1 - d, y + d, bg, contrast, tol),
                bestNear(g, w, x + d, y + sz - 1 - d, bg, contrast, tol),
                bestNear(g, w, x + sz - 1 - d, y + sz - 1 - d, bg, contrast, tol)
            )
            for (v in pts) {
                if (v < minC * 4 / 5) return 0
                if (v < weakest) weakest = v
            }
        }
        return weakest
    }

    // strongest contrast in the same direction nearby, or -1 if it has the wrong sign
    private fun bestNear(g: IntArray, w: Int, cx: Int, cy: Int, bg: Int, sign: Int, tol: Int): Int {
        var best = -1
        for (dy in -tol..tol) for (dx in -tol..tol) {
            val xx = cx + dx
            val yy = cy + dy
            if (xx < 0 || yy < 0 || xx >= w || yy * w + xx >= g.size) continue
            val d = px(g, w, xx, yy) - bg
            val v = if (sign > 0) d else -d
            if (v > best) best = v
        }
        return best
    }
}
