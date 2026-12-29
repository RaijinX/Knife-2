package com.example.knifebot

import android.graphics.Bitmap
import android.graphics.RectF

// Color by number games light up the regions that take the color you picked: they show a gray checkerboard
// there. This finds those patches on the screen, so the Paint bot can tap them without reading tiny numbers.
object Highlight {
    class Blob(val x: Float, val y: Float, val blocks: Int,
               private val cells: HashSet<Int>, private val size: Float, private val ox: Float, private val oy: Float,
               private val gw: Int, private val cs: Float) {
        // is this screen point inside the patch?
        fun has(px: Float, py: Float): Boolean {
            val bx = ((px * cs - ox) / size).toInt()
            val by = ((py * cs - oy) / size).toInt()
            return cells.contains(by * gw + bx)
        }
    }

    // bmp is the screen capture, scaled by cs. rect is the area to search in screen pixels.
    // flat = also accept blurred, evenly gray patches (the checkerboard looks like that when the picture is small).
    fun find(bmp: Bitmap, cs: Float, rect: RectF, minBlocks: Int, flat: Boolean): List<Blob> {
        val x0 = (rect.left * cs).toInt().coerceIn(0, bmp.width - 1)
        val y0 = (rect.top * cs).toInt().coerceIn(0, bmp.height - 1)
        val x1 = (rect.right * cs).toInt().coerceIn(x0 + 1, bmp.width)
        val y1 = (rect.bottom * cs).toInt().coerceIn(y0 + 1, bmp.height)
        val w = x1 - x0
        val h = y1 - y0
        if (w < 40 || h < 40) return emptyList()
        val px = IntArray(w * h)
        try {
            bmp.getPixels(px, 0, w, x0, y0, w, h)
        } catch (e: Exception) {
            return emptyList()
        }
        val b = (bmp.width * 0.011f).toInt().coerceAtLeast(7)
        val gw = w / b
        val gh = h / b
        if (gw < 2 || gh < 2) return emptyList()
        val hit = BooleanArray(gw * gh)
        for (gy in 0 until gh) for (gx in 0 until gw) {
            var dark = 0
            var light = 0
            var other = 0
            var sum = 0
            var sum2 = 0
            val total = b * b
            for (yy in 0 until b) {
                val row = (gy * b + yy) * w + gx * b
                for (xx in 0 until b) {
                    val c = px[row + xx]
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val bl = c and 0xFF
                    val mx = maxOf(r, maxOf(g, bl))
                    val mn = minOf(r, minOf(g, bl))
                    val gray = (r + g + bl) / 3
                    if (mx - mn < 16 && gray in 150..238) {
                        if (gray <= 200) dark++ else light++
                        sum += gray
                        sum2 += gray * gray
                    } else {
                        other++
                    }
                }
            }
            val g = dark + light
            val frac = g.toFloat() / total
            var ok = frac >= 0.6f && dark >= total * 0.12f && light >= total * 0.12f
            if (!ok && flat && frac >= 0.9f && g > 0) {
                val mean = sum.toFloat() / g
                val variance = sum2.toFloat() / g - mean * mean
                ok = mean in 175f..228f && variance < 150f
            }
            hit[gy * gw + gx] = ok
        }
        // group touching blocks into patches
        val seen = BooleanArray(gw * gh)
        val out = ArrayList<Blob>()
        for (start in hit.indices) {
            if (!hit[start] || seen[start]) continue
            val stack = ArrayList<Int>()
            val cells = HashSet<Int>()
            stack.add(start)
            seen[start] = true
            var sx = 0f
            var sy = 0f
            while (stack.isNotEmpty()) {
                val cur = stack.removeAt(stack.size - 1)
                cells.add(cur)
                val cx = cur % gw
                val cy = cur / gw
                sx += cx
                sy += cy
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = cx + dx
                    val ny = cy + dy
                    if (nx < 0 || ny < 0 || nx >= gw || ny >= gh) continue
                    val ni = ny * gw + nx
                    if (hit[ni] && !seen[ni]) {
                        seen[ni] = true
                        stack.add(ni)
                    }
                }
            }
            if (cells.size < minBlocks) continue
            // tap the block closest to the middle of the patch, so thin curved regions are still hit
            val mx = sx / cells.size
            val my = sy / cells.size
            var best = -1
            var bd = Float.MAX_VALUE
            for (c in cells) {
                val dx = c % gw - mx
                val dy = c / gw - my
                val d = dx * dx + dy * dy
                if (d < bd) {
                    bd = d
                    best = c
                }
            }
            val bx = best % gw
            val by = best / gw
            val sxp = (x0 + bx * b + b / 2f) / cs
            val syp = (y0 + by * b + b / 2f) / cs
            out.add(Blob(sxp, syp, cells.size, cells, b.toFloat(), x0.toFloat(), y0.toFloat(), gw, cs))
        }
        out.sortByDescending { it.blocks }
        return out
    }
}
