package com.example.knifebot

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.*
import android.widget.*
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

// Two lines on the screen while the Paint menu is open: where the picture starts and where the color circles start.
class PaintGuide(c: Context) : View(c) {
    private val line = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 4f; isAntiAlias = true }
    private val label = Paint().apply { isAntiAlias = true; textSize = 30f }
    override fun onDraw(cv: Canvas) {
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        val ct = h * PaintSettings.canvasPct / 100f
        val pt = h * PaintSettings.palettePct / 100f
        line.color = PaintUi.TEAL
        cv.drawLine(0f, ct, w, ct, line)
        label.color = PaintUi.TEAL
        cv.drawText("Picture starts here", 16f, ct - 8f, label)
        line.color = PaintUi.PINK
        cv.drawLine(0f, pt, w, pt, line)
        label.color = PaintUi.PINK
        cv.drawText("Color circles start here", 16f, pt - 8f, label)
    }
}

// Dots on the screen for every number the bot reads: pink on the color circles, teal on the picture, gold for the color it is painting.
// Only dots, no digits, so the bot does not read its own overlay.
class PaintReads(c: Context) : View(c) {
    val dots = ArrayList<FloatArray>()   // x, y, kind (0 color circle, 1 picture, 2 current color)
    private val p = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
    override fun onDraw(cv: Canvas) {
        for (d in dots) {
            p.color = when (d[2].toInt()) { 0 -> PaintUi.PINK; 2 -> PaintUi.GOLD; else -> PaintUi.TEAL }
            cv.drawCircle(d[0], d[1] - 20f, if (d[2].toInt() == 2) 11f else 7f, p)
        }
    }
}

// The Paint bot. It reads the numbers on the color circles and on the picture, taps a color, then taps every
// region that has the same number. When the picture is done it waits for a new one, or picks one for you.
class PaintService : Service() {
    companion object {
        var instance: PaintService? = null
    }

    private class Tok(val num: Int, val x: Float, val y: Float)

    private lateinit var wm: WindowManager
    private lateinit var root: LinearLayout
    private lateinit var rootLp: WindowManager.LayoutParams
    private lateinit var scroll: ScrollView
    private lateinit var panel: LinearLayout
    private lateinit var guide: PaintGuide
    private lateinit var picMarker: TapMarker
    private lateinit var picLp: WindowManager.LayoutParams
    private lateinit var statusLabel: TextView
    private lateinit var foldBtn: Button
    private lateinit var rowView: LinearLayout
    private lateinit var moveBtn: Button
    private lateinit var goBtn: Button
    private lateinit var menuBtn: Button
    private lateinit var lockBtn: Button
    private lateinit var pauseBtn: Button
    private lateinit var adsBtn: Button
    private var adsLabel: TextView? = null
    private var panelMode = 0          // 0 closed, 1 paint menu, 3 ad guard menu
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var started = false
    private var loopOn = false
    private var busy = false
    private var nextAt = 0L
    private var cs = 1f
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val digits = Regex("\\d{1,2}")
    private val nextList = WordList { PaintSettings.nextWords }

    private lateinit var reads: PaintReads

    // what the bot is doing. Color first: pick a color circle, then find and tap every number like it on the picture.
    private var phase = 0               // 0 scroll the colors to the start, 1 pick the next color, 2 paint the picked color, 3 final check
    private val doneColors = HashSet<Int>()
    private var curColor = -1           // the color being painted
    private var curX = 0f               // where its circle is
    private var curY = 0f
    private var stop = -1               // -1 = the whole picture, 0 to 7 = a section, zoomed in
    private var stopReady = false
    private var checks = 0              // clear reads in a row
    private var missing = 0             // reads in a row where the color's circle was gone
    private var startReset = false
    private var finalLoops = 0
    private var zoomLevel = 0
    private var zoomCx = 0f
    private var zoomCy = 0f
    private var palSteps = 0            // scrolls of the color list
    private var palSig = ""
    private var noPaint = 0
    private var sinceTaps = 0
    private var runTaps = 0
    private var lastNext = 0L
    private var lastPick = 0L
    private var lastXScan = 0L
    private var readInfo = ""
    private val tried = HashMap<Int, Int>()
    private var needMask = 0            // the sections this color still has to be checked in
    private val forced = HashMap<Int, Int>()   // colors the final sweep found missing, and where
    private val missed = HashMap<Int, Int>()
    private var sweepStop = -1
    private var sweepReady = false
    private var sweepDone = false
    private var curBmp: Bitmap? = null

    private fun dp(v: Int) = UiKit.dp(this, v)

    private fun menuOpen() = ::scroll.isInitialized && scroll.visibility == View.VISIBLE

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (started || i == null) return START_NOT_STICKY
        started = true
        instance = this

        val ch = NotificationChannel("paint", "Cash Bot Paint", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        val note = Notification.Builder(this, "paint").setContentTitle("Paint bot running")
            .setSmallIcon(android.R.drawable.ic_media_play).build()
        startForeground(2, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        Settings.load(this)
        PaintSettings.load(this)

        @Suppress("DEPRECATION")
        val data = i.getParcelableExtra<Intent>("data")
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        projection = mpm.getMediaProjection(i.getIntExtra("code", 0), data)
        projection!!.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, handler)
        cs = (PaintSettings.capPct / 100f).coerceIn(0.5f, 1f)
        val dm = resources.displayMetrics
        val w = (dm.widthPixels * cs).toInt()
        val h = (dm.heightPixels * cs).toInt()
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        display = projection!!.createVirtualDisplay("paint", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, handler)

        buildOverlay()
        return START_NOT_STICKY
    }

    private fun toBitmap(img: Image): Bitmap {
        val p = img.planes[0]
        val full = Bitmap.createBitmap(p.rowStride / p.pixelStride, img.height, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(p.buffer)
        return Bitmap.createBitmap(full, 0, 0, img.width, img.height)
    }

    private fun setStatus(msg: String) {
        if (!::statusLabel.isInitialized) return
        val head = if (curColor > 0) "Color $curColor | " else ""
        statusLabel.text = head + "painted $runTaps | pictures ${PaintSettings.pictures}\n$msg" + readInfo
    }

    // ---- the loop -------------------------------------------------------------------------------

    private fun startLoop() {
        if (loopOn) return
        loopOn = true
        handler.post(loop)
    }

    private val loop = object : Runnable {
        override fun run() {
            if (!running) { loopOn = false; return }
            val now = SystemClock.uptimeMillis()
            // while the menu is open its numbers would be read as part of the picture, so wait
            if (!busy && now >= nextAt && !menuOpen()) {
                val img = reader?.acquireLatestImage()
                if (img != null) {
                    try {
                        if (Settings.popupOn && Settings.xIconOn && now - lastXScan > 1500) {
                            lastXScan = now
                            XFinder.scan(img, cs) { x, y -> handler.post { onXFound(x, y) } }
                        }
                        val bmp = toBitmap(img)
                        busy = true
                        recognizer.process(InputImage.fromBitmap(bmp, 0))
                            .addOnSuccessListener { res ->
                                val later = try {
                                    analyze(res, bmp)
                                } catch (e: Exception) {
                                    false
                                }
                                if (!later) busy = false
                            }
                            .addOnFailureListener { busy = false }
                    } finally {
                        img.close()
                    }
                }
            }
            handler.postDelayed(this, 120)
        }
    }

    // The Ad guard decides what to do with a drawn X.
    private fun onXFound(x: Float, y: Float) {
        if (!running) return
        AdGuard.onX(x, y, SystemClock.uptimeMillis())
    }

    private fun key(t: Tok) = key(t.x, t.y)
    private fun key(x: Float, y: Float) = (x / 24f).toInt() * 10000 + (y / 24f).toInt()

    private fun newPicture() {
        phase = 0
        doneColors.clear()
        curColor = -1
        stop = -1
        stopReady = false
        checks = 0
        missing = 0
        startReset = false
        finalLoops = 0
        zoomLevel = 0
        palSteps = 0
        palSig = ""
        sinceTaps = 0
        tried.clear()
        needMask = 0
        forced.clear()
        missed.clear()
        sweepStop = -1
        sweepReady = false
        sweepDone = false
    }

    private fun canvasRect(): RectF {
        val dm = resources.displayMetrics
        val h = dm.heightPixels.toFloat()
        return RectF(0f, h * PaintSettings.canvasPct / 100f, dm.widthPixels.toFloat(), h * PaintSettings.palettePct / 100f)
    }

    // 8 sections, 4 across and 2 down, taken in a snake so the view never jumps far.
    private fun secRect(i: Int): RectF {
        val r = canvasRect()
        val row = i / 4
        val k = i % 4
        val col = if (row % 2 == 0) k else 3 - k
        val w = r.width() / 4f
        val h = r.height() / 2f
        return RectF(r.left + col * w, r.top + row * h, r.left + (col + 1) * w, r.top + (row + 1) * h)
    }

    private fun sectionOf(x: Float, y: Float): Int {
        for (i in 0 until 8) if (secRect(i).contains(x, y)) return i
        return 0
    }

    private fun zoomIn(times: Int) {
        val r = canvasRect()
        val cx = zoomCx
        val cy = zoomCy
        for (k in 0 until times) {
            handler.postDelayed({
                TapService.instance?.pinch(cx, cy, r.width() * 0.3f, r.width() * 0.62f, 350)
            }, k * 850L)
        }
    }

    private fun zoomOut(times: Int) {
        val r = canvasRect()
        val cx = zoomCx
        val cy = zoomCy
        for (k in 0 until times) {
            handler.postDelayed({
                TapService.instance?.pinch(cx, cy, r.width() * 0.62f, r.width() * 0.3f, 350)
            }, k * 850L)
        }
    }

    // ---- reading the screen and deciding ---------------------------------------------------------

    // Returns true when a second, sharper read of the picture is running and will finish the work.
    private fun analyze(res: Text, bmp: Bitmap): Boolean {
        val now = SystemClock.uptimeMillis()
        val svc = TapService.instance
        if (svc == null) {
            nextAt = now + 1000
            return false
        }
        val h = resources.displayMetrics.heightPixels.toFloat()
        val palTop = h * PaintSettings.palettePct / 100f
        val canTop = h * PaintSettings.canvasPct / 100f
        curBmp = bmp
        var pal = ArrayList<Tok>()
        val can = ArrayList<Tok>()
        val lines = AdGuard.readLines(res, cs)
        for (block in res.textBlocks) for (line in block.lines) for (el in line.elements) {
            val t = el.text.trim()
            if (!digits.matches(t)) continue
            val b = el.boundingBox ?: continue
            val tok = Tok(t.toInt(), b.centerX() / cs, b.centerY() / cs)
            if (tok.y >= palTop) pal.add(tok) else if (tok.y >= canTop) can.add(tok)
        }
        // The color circles are one row. Numbers from a banner ad under them are not in that row, so they are dropped.
        pal = paletteRow(pal, h)
        // everything about ads and pop-ups is the Ad guard's job. While it works, or while you paused, the bot waits.
        val dmw = resources.displayMetrics
        AdGuard.onScreen(svc, lines, dmw.widthPixels.toFloat(), dmw.heightPixels.toFloat(), now)
        if (AdGuard.paused(now)) {
            nextAt = now + 500
            val d = AdGuard.describe(now)
            setStatus(if (d.isEmpty()) "Paused" else d)
            return false
        }
        if (pal.isEmpty() && can.isEmpty()) {
            notPainting(svc, lines, now)
            return false
        }
        noPaint = 0
        if (PaintSettings.sharpRead) {
            return sharpen(bmp, svc, pal, can, now)
        }
        decide(svc, pal, can, now)
        return false
    }

    // Keeps only the row with the most numbers: that is the row of color circles.
    private fun paletteRow(all: ArrayList<Tok>, h: Float): ArrayList<Tok> {
        if (all.size < 2) return all
        val tol = h * 0.025f
        var best = ArrayList<Tok>()
        for (t in all) {
            val row = ArrayList<Tok>()
            for (u in all) if (Math.abs(u.y - t.y) < tol) row.add(u)
            if (row.size > best.size) best = row
        }
        return best
    }

    // Reads the picture again, enlarged, because small numbers are often missed at normal size.
    private fun sharpen(bmp: Bitmap, svc: TapService, pal: List<Tok>, can: List<Tok>, now: Long): Boolean {
        val r = canvasRect()
        val x0 = (r.left * cs).toInt().coerceIn(0, bmp.width - 1)
        val y0 = (r.top * cs).toInt().coerceIn(0, bmp.height - 1)
        val x1 = (r.right * cs).toInt().coerceIn(x0 + 1, bmp.width)
        val y1 = (r.bottom * cs).toInt().coerceIn(y0 + 1, bmp.height)
        val cw = x1 - x0
        val ch = y1 - y0
        val up = minOf(2f, 3000f / maxOf(cw, ch))
        if (cw < 20 || ch < 20 || up < 1.2f) {
            decide(svc, pal, can, now)
            return false
        }
        val big = try {
            Bitmap.createScaledBitmap(Bitmap.createBitmap(bmp, x0, y0, cw, ch), (cw * up).toInt(), (ch * up).toInt(), true)
        } catch (e: Exception) {
            decide(svc, pal, can, now)
            return false
        }
        val h = resources.displayMetrics.heightPixels.toFloat()
        val palTop = h * PaintSettings.palettePct / 100f
        val canTop = h * PaintSettings.canvasPct / 100f
        recognizer.process(InputImage.fromBitmap(big, 0))
            .addOnSuccessListener { res2 ->
                try {
                    val merged = ArrayList<Tok>(can)
                    for (block in res2.textBlocks) for (line in block.lines) for (el in line.elements) {
                        val t = el.text.trim()
                        if (!digits.matches(t)) continue
                        val b = el.boundingBox ?: continue
                        val sx = (b.centerX() / up + x0) / cs
                        val sy = (b.centerY() / up + y0) / cs
                        if (sy < canTop || sy >= palTop) continue
                        val n = t.toInt()
                        if (merged.none { it.num == n && Math.abs(it.x - sx) < 18f && Math.abs(it.y - sy) < 18f }) {
                            merged.add(Tok(n, sx, sy))
                        }
                    }
                    decide(svc, pal, merged, SystemClock.uptimeMillis())
                } finally {
                    busy = false
                }
            }
            .addOnFailureListener {
                try {
                    decide(svc, pal, can, SystemClock.uptimeMillis())
                } finally {
                    busy = false
                }
            }
        return true
    }

    private fun decide(svc: TapService, pal: List<Tok>, can: List<Tok>, now: Long) {
        readInfo = "\nReads: ${pal.map { it.num }.distinct().size} colors, ${can.size} numbers"
        if (PaintSettings.showReads && ::reads.isInitialized) {
            reads.dots.clear()
            for (t in pal) reads.dots.add(floatArrayOf(t.x, t.y, 0f))
            for (t in can) reads.dots.add(floatArrayOf(t.x, t.y, if (t.num == curColor) 2f else 1f))
            reads.invalidate()
        }
        paint(svc, pal, can, now)
    }

    // No color circles on the screen: the picture is finished, or an ad or menu is showing.
    private fun notPainting(svc: TapService, lines: List<Triple<String, Float, Float>>, now: Long) {
        noPaint++
        nextAt = now + 600
        if (noPaint < 3) return
        if (sinceTaps >= 20) {
            PaintSettings.pictures++
            PaintSettings.save(this)
            newPicture()
            Toast.makeText(this, "Picture finished", Toast.LENGTH_SHORT).show()
        }
        // a Next or Continue button after the picture
        for (l in lines) {
            val t = l.first.trim().lowercase()
            if (t.isEmpty() || t.length > 20 || PopupCloser.isBlocked(t)) continue
            if (nextList.items().any { t.contains(it) } && now - lastNext > 3000) {
                lastNext = now
                svc.tap(l.second, l.third)
                setStatus("Tapped " + l.first.take(20))
                return
            }
        }
        if (PaintSettings.autoPick) {
            if (noPaint >= 6 && now - lastPick > 5000) {
                lastPick = now
                svc.tap(PaintSettings.picX, PaintSettings.picY)
                setStatus("Picking the next picture")
            } else {
                setStatus("Picture done. Picking the next one.")
            }
        } else {
            setStatus("No colors on screen. Pick a new picture, the bot starts by itself.")
        }
    }

    private fun paint(svc: TapService, pal: List<Tok>, can: List<Tok>, now: Long) {
        when (phase) {
            0 -> startPalette(svc, pal, now)
            1 -> pickColor(svc, pal, now)
            2 -> scanColor(svc, pal, can, now)
            else -> finalCheck(svc, pal, can, now)
        }
    }

    private fun sigOf(pal: List<Tok>) = pal.map { it.num }.sorted().joinToString(",")

    // Drags the color list. dir 1 shows the colors further right, -1 shows the ones before.
    private fun swipePalette(svc: TapService, pal: List<Tok>, dir: Int) {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val y = if (pal.isNotEmpty()) pal.map { it.y }.average().toFloat()
        else dm.heightPixels * (PaintSettings.palettePct + 100) / 200f
        val dist = w * PaintSettings.palScrollPct / 100f
        svc.swipe(w / 2 + dir * dist / 2, y, w / 2 - dir * dist / 2, y, 300)
    }

    // Step 0: make sure the picture is zoomed out and the color list is at its first color.
    private fun startPalette(svc: TapService, pal: List<Tok>, now: Long) {
        if (!startReset) {
            startReset = true
            if (PaintSettings.zoomSections && PaintSettings.zoomSteps > 0) {
                val r = canvasRect()
                zoomCx = r.centerX()
                zoomCy = r.centerY()
                zoomOut(PaintSettings.zoomSteps + 1)
                zoomLevel = 0
                nextAt = now + 850L * (PaintSettings.zoomSteps + 1) + 300
                setStatus("Zooming the picture out")
                return
            }
        }
        val sig = sigOf(pal)
        if ((palSteps > 0 && sig == palSig) || palSteps >= minOf(PaintSettings.palMax, 8) || pal.isEmpty()) {
            phase = 1
            palSteps = 0
            palSig = ""
            nextAt = now + 200
            setStatus("Starting with the first color")
            return
        }
        palSig = sig
        palSteps++
        swipePalette(svc, pal, -1)
        nextAt = now + 800
        setStatus("Scrolling the colors back to the start")
    }

    // Step 1: pick the next color circle that has not been done. Scroll the list when none is left in view.
    private fun pickColor(svc: TapService, pal: List<Tok>, now: Long) {
        val undone = pal.filter { it.num !in doneColors }.sortedBy { it.x }
        if (undone.isNotEmpty()) {
            val t = undone.first()
            curColor = t.num
            curX = t.x
            curY = t.y
            svc.tap(t.x, t.y)                  // the color first
            phase = 2
            stop = -1
            stopReady = false
            checks = 0
            missing = 0
            palSteps = 0
            palSig = ""
            tried.clear()
            nextAt = now + 450
            setStatus("Picked color ${t.num}")
            return
        }
        val sig = sigOf(pal)
        if ((palSteps > 0 && sig == palSig) || palSteps >= PaintSettings.palMax) {
            phase = 3
            checks = 0
            palSteps = 0
            palSig = ""
            curColor = -1
            sweepStop = -1
            sweepReady = false
            sweepDone = false
            missed.clear()
            nextAt = now + 300
            setStatus("Every color is done. Sweeping the whole picture.")
            return
        }
        palSig = sig
        palSteps++
        swipePalette(svc, pal, 1)
        nextAt = now + 800
        setStatus("Looking for the next color")
    }

    // Step 2: with the color picked, the game lights up the regions that take it (a gray checkerboard). Tap those,
    // and any printed number like it. First the whole picture, then the sections it noticed something in, zoomed in.
    private fun scanColor(svc: TapService, pal: List<Tok>, can: List<Tok>, now: Long) {
        val mine = pal.firstOrNull { it.num == curColor }
        if (mine != null) {
            curX = mine.x
            curY = mine.y
            missing = 0
        } else if (pal.isNotEmpty()) {
            missing++
        }
        if (missing >= 2) {
            finishColor(now, "its circle is gone, so it is used up")
            return
        }
        if (!stopReady) {
            stopReady = true
            checks = 0
            tried.clear()
            if (stop < 0) {
                needMask = if (PaintSettings.fullTour) 0xFF else (forced[curColor] ?: 0)
            } else {
                val rect = secRect(stop)
                zoomCx = rect.centerX()
                zoomCy = rect.centerY()
                zoomLevel = PaintSettings.zoomSteps
                zoomIn(zoomLevel)
                nextAt = now + 850L * zoomLevel + 450
                setStatus("Zooming in on section ${stop + 1} of 8")
                return
            }
        }
        val zoomed = stop >= 0
        val bmp = curBmp
        val all = if (bmp != null) Highlight.find(bmp, cs, canvasRect(), 1, !zoomed) else emptyList()
        val blobs = all.filter { it.blocks >= (if (zoomed) 1 else 2) }
        val tokenHits = can.filter { it.num == curColor }
        if (!zoomed) {
            for (b in all) needMask = needMask or (1 shl sectionOf(b.x, b.y))
            for (t in tokenHits) needMask = needMask or (1 shl sectionOf(t.x, t.y))
        }
        val pts = ArrayList<FloatArray>()
        for (b in blobs) if ((tried[key(b.x, b.y)] ?: 0) < 3) pts.add(floatArrayOf(b.x, b.y))
        for (t in tokenHits) if ((tried[key(t)] ?: 0) < 3 && all.none { it.has(t.x, t.y) }) pts.add(floatArrayOf(t.x, t.y))
        if (PaintSettings.showReads && ::reads.isInitialized) {
            for (p in pts) reads.dots.add(floatArrayOf(p[0], p[1], 2f))
            reads.invalidate()
        }
        if (pts.isNotEmpty()) {
            checks = 0
            svc.tap(curX, curY)                // pick the color again, in case the game changed it
            val targets = pts.sortedWith(compareBy({ (it[1] / 60f).toInt() }, { it[0] })).take(PaintSettings.maxTaps)
            var delay = 260L
            for (t in targets) {
                val x = t[0]
                val y = t[1]
                handler.postDelayed({ TapService.instance?.tap(x, y) }, delay)
                delay += PaintSettings.tapGapMs
                tried[key(x, y)] = (tried[key(x, y)] ?: 0) + 1
            }
            runTaps += targets.size
            sinceTaps += targets.size
            PaintSettings.totalTaps += targets.size
            nextAt = now + delay + PaintSettings.scanMs
            setStatus("Painting color $curColor: ${targets.size} regions" + (if (zoomed) " (section ${stop + 1})" else ""))
            return
        }
        checks++
        if (checks < PaintSettings.checkMax) {
            nextAt = now + 700
            setStatus("Double-checking color $curColor")
            return
        }
        nextStop(now)
    }

    // This view has nothing left for the color: zoom out and go to the next section that needs a look, or finish the color.
    private fun nextStop(now: Long) {
        val canZoom = PaintSettings.zoomSections && PaintSettings.zoomSteps > 0
        var nxt = stop + 1
        while (nxt <= 7 && ((needMask shr nxt) and 1) == 0) nxt++
        if (!canZoom || nxt > 7) {
            finishColor(now, "nothing more to paint")
            return
        }
        var wait = 250L
        if (zoomLevel > 0) {
            zoomOut(zoomLevel + 1)
            wait = 850L * (zoomLevel + 1) + 400
            zoomLevel = 0
        }
        stop = nxt
        stopReady = false
        checks = 0
        nextAt = now + wait
        setStatus("Next: section ${stop + 1} of 8")
    }

    private fun finishColor(now: Long, why: String) {
        var wait = 300L
        if (zoomLevel > 0) {
            zoomOut(zoomLevel + 1)
            wait = 850L * (zoomLevel + 1) + 400
            zoomLevel = 0
        }
        doneColors.add(curColor)
        forced.remove(curColor)
        setStatus("Color $curColor done: $why")
        phase = 1
        stop = -1
        stopReady = false
        checks = 0
        missing = 0
        palSteps = 0
        palSig = ""
        tried.clear()
        nextAt = now + wait
    }

    // Step 3: every color is done. Sweep the whole picture, zoomed in section by section. A number still printed
    // somewhere is a region that was missed, so that color is painted again, only in those sections.
    private fun finalCheck(svc: TapService, pal: List<Tok>, can: List<Tok>, now: Long) {
        if (sweepDone) {
            nextAt = now + 1500
            setStatus("All colors painted. Waiting for the picture to finish.")
            return
        }
        val canZoom = PaintSettings.zoomSections && PaintSettings.zoomSteps > 0
        if (sweepStop >= 0 && !sweepReady) {
            val rect = secRect(sweepStop)
            zoomCx = rect.centerX()
            zoomCy = rect.centerY()
            zoomLevel = PaintSettings.zoomSteps
            zoomIn(zoomLevel)
            sweepReady = true
            nextAt = now + 850L * zoomLevel + 450
            setStatus("Final sweep: section ${sweepStop + 1} of 8")
            return
        }
        // read what is printed here
        val here = if (sweepStop < 0) 0xFF else (1 shl sweepStop)
        for (t in can) {
            val bit = if (sweepStop < 0) (1 shl sectionOf(t.x, t.y)) else here
            missed[t.num] = (missed[t.num] ?: 0) or bit
        }
        // on to the next section
        var wait = 250L
        if (zoomLevel > 0) {
            zoomOut(zoomLevel + 1)
            wait = 850L * (zoomLevel + 1) + 400
            zoomLevel = 0
        }
        if (canZoom && sweepStop < 7) {
            sweepStop++
            sweepReady = false
            nextAt = now + wait
            return
        }
        // the sweep is over
        sweepStop = -1
        sweepReady = false
        if (missed.isNotEmpty() && finalLoops < 2) {
            finalLoops++
            for ((n, mask) in missed) {
                doneColors.remove(n)
                forced[n] = mask
            }
            val list = missed.keys.sorted().joinToString(", ")
            missed.clear()
            phase = 0
            startReset = true
            palSteps = 0
            palSig = ""
            checks = 0
            tried.clear()
            nextAt = now + wait
            setStatus("Numbers $list were missed, painting those colors again")
            return
        }
        missed.clear()
        sweepDone = true
        nextAt = now + wait
        setStatus("All colors painted. Waiting for the picture to finish.")
    }

    // ---- the overlay ----------------------------------------------------------------------------

    private fun smallButton(label: String, color: Int): Button {
        val bt = Button(this)
        bt.text = label
        bt.isAllCaps = false
        bt.setTextColor(Color.WHITE)
        bt.background = UiKit.rounded(color, 10, this)
        bt.stateListAnimator = null
        bt.minWidth = 0
        bt.minHeight = 0
        bt.minimumWidth = 0
        bt.minimumHeight = 0
        bt.setPadding(0, 0, 0, 0)
        return bt
    }

    private fun sizeViews() {
        val b = dp(Settings.btnDp)
        for (v in listOf(foldBtn, moveBtn, goBtn, pauseBtn, menuBtn, lockBtn, adsBtn)) {
            val lp = LinearLayout.LayoutParams(b, b)
            lp.setMargins(dp(2), dp(2), dp(2), dp(2))
            v.layoutParams = lp
            v.textSize = (Settings.btnDp / 5f).coerceIn(8f, 22f)
        }
        scroll.layoutParams = LinearLayout.LayoutParams(dp(Settings.panelWDp), dp(Settings.panelHDp))
        root.alpha = Settings.alphaPct / 100f
    }

    fun refreshLock() {
        if (!::lockBtn.isInitialized) return
        lockBtn.text = if (AppLock.isOn) "LOCKED" else "LOCK"
        lockBtn.background = UiKit.rounded(if (AppLock.isOn) PaintUi.GOLD else PaintUi.GREY, 10, this)
    }

    private fun placePicMarker() {
        if (!::picMarker.isInitialized) return
        val half = dp(28)
        picLp.x = PaintSettings.picX.toInt() - half
        picLp.y = PaintSettings.picY.toInt() - half
        try {
            wm.updateViewLayout(picMarker, picLp)
        } catch (e: Exception) {
        }
    }

    private fun buildPanel() {
        panel.removeAllViews()
        val s = PaintSettings

        fun sl(name: String, min: Int, max: Int, v: Int, suffix: String, set: (Int) -> Unit) {
            UiKit.slider(this, panel, name, min, max, v, suffix,
                { set(it); guide.invalidate() }, { s.save(this); Settings.save(this) }, PaintUi.PINK)
        }

        fun sw(label: String, on: Boolean, set: (Boolean) -> Unit) {
            UiKit.switchRow(this, panel, label, on) { set(it); s.save(this); Settings.save(this) }
        }

        panel.addView(UiKit.txt(this, "Screen layout", 16f, UiKit.TEXT, true))
        val hint = UiKit.txt(this, "Put the teal line at the top of the picture and the pink line above the color circles.", 13f, PaintUi.MUTED)
        hint.setPadding(0, 0, 0, dp(4))
        panel.addView(hint)
        sl("Picture starts at", 0, 50, s.canvasPct, " %") { s.canvasPct = it }
        sl("Color circles start at", 50, 98, s.palettePct, " %") { s.palettePct = it }

        panel.addView(UiKit.txt(this, "Speed", 16f, UiKit.TEXT, true))
        sl("Read the screen every", 200, 3000, s.scanMs, " ms") { s.scanMs = it }
        sl("Time between taps", 20, 300, s.tapGapMs, " ms") { s.tapGapMs = it }
        sl("Regions per read", 1, 40, s.maxTaps, "") { s.maxTaps = it }

        panel.addView(UiKit.txt(this, "Colors and zoom", 16f, UiKit.TEXT, true))
        val zhint = UiKit.txt(this, "It picks a color circle first, then finds its number on the picture, zooming into 8 sections.", 13f, PaintUi.MUTED)
        panel.addView(zhint)
        sw("Zoom in and out to find numbers", s.zoomSections) { s.zoomSections = it }
        sl("Zoom steps", 1, 2, s.zoomSteps, "") { s.zoomSteps = it }
        sl("Clear checks before moving on", 1, 4, s.checkMax, "") { s.checkMax = it }
        sw("Zoom into every section for every color (slow)", s.fullTour) { s.fullTour = it }
        sw("Read small numbers sharper (slower)", s.sharpRead) { s.sharpRead = it }
        sw("Show a dot on every number it reads", s.showReads) {
            s.showReads = it
            if (::reads.isInitialized) {
                reads.dots.clear()
                reads.visibility = if (it) View.VISIBLE else View.GONE
                reads.invalidate()
            }
        }
        sl("Color list scroll distance", 20, 80, s.palScrollPct, " %") { s.palScrollPct = it }
        sl("Color list scrolls before it stops", 1, 20, s.palMax, "") { s.palMax = it }

        panel.addView(UiKit.txt(this, "After a picture", 16f, UiKit.TEXT, true))
        val pickHint = UiKit.txt(this, "Drag the pink circle onto the picture to choose. With the switch off, you pick the next picture yourself.", 13f, PaintUi.MUTED)
        panel.addView(pickHint)
        sw("Pick the next picture by itself", s.autoPick) { s.autoPick = it }

        val adHint = UiKit.txt(this, "Ads and pop-ups: use the ADS button.", 13f, PaintUi.MUTED)
        adHint.setPadding(0, dp(8), 0, 0)
        panel.addView(adHint)

        statusLabel.setPadding(0, dp(10), 0, dp(6))
        panel.addView(statusLabel)
        panel.addView(UiKit.pill(this, "Save settings", PaintUi.TEAL) {
            s.save(this)
            Settings.save(this)
            Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
        })
        panel.addView(UiKit.pill(this, "All paint settings...", PaintUi.VIOLET) {
            startActivity(Intent(this, PaintActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        })
    }

    // The Ad guard menu: all the ad and pop-up settings.
    private fun buildAdsPanel() {
        panel.removeAllViews()
        panel.addView(UiKit.txt(this, "Ad guard", 16f, UiKit.TEXT, true))
        adsLabel = UiKit.txt(this, AdGuardUi.status(), 13f, PaintUi.TEAL)
        adsLabel!!.setPadding(0, dp(4), 0, dp(6))
        panel.addView(adsLabel)
        AdGuardUi.controls(this, panel, PaintUi.PINK) { }
        panel.addView(UiKit.pill(this, "Ad guard screen...", PaintUi.VIOLET) {
            startActivity(Intent(this, AdGuardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        })
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (::scroll.isInitialized && scroll.visibility == View.VISIBLE && panelMode == 3) {
                adsLabel?.text = AdGuardUi.status()
            }
            refreshFoldColor()
            if (::pauseBtn.isInitialized) {
                pauseBtn.text = if (AdGuard.manualPause) "RESUME" else "PAUSE"
                pauseBtn.background = UiKit.rounded(if (AdGuard.manualPause) PaintUi.RED else PaintUi.GOLD, 10, this@PaintService)
            }
            handler.postDelayed(this, 300)
        }
    }

    // Folded: only one small button is left on the screen. Tap it to open the bar again.
    private fun applyFold() {
        val f = Settings.folded
        OverlayFold.apply(rowView, foldBtn, f)
        foldBtn.text = if (f) "+" else "\u2013"
        if (f) {
            panelMode = 0
            scroll.visibility = View.GONE
            guide.visibility = View.GONE
            picMarker.visibility = View.GONE
        }
        refreshFoldColor()
    }

    private fun refreshFoldColor() {
        if (!::foldBtn.isInitialized) return
        val c = if (AdGuard.manualPause) PaintUi.RED else if (running) PaintUi.PINK else PaintUi.GREY
        foldBtn.background = UiKit.rounded(c, 10, this)
    }

    private fun buildOverlay() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val full = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        guide = PaintGuide(this)
        guide.visibility = View.GONE
        wm.addView(guide, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            full or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT))

        reads = PaintReads(this)
        reads.visibility = if (PaintSettings.showReads) View.VISIBLE else View.GONE
        wm.addView(reads, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            full or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT))

        // the pink circle that marks the picture to choose next
        picMarker = TapMarker(this, 0x66FF4DA6)
        picMarker.visibility = View.GONE
        val ms = dp(56)
        picLp = WindowManager.LayoutParams(ms, ms,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, full, PixelFormat.TRANSLUCENT)
        picLp.gravity = Gravity.TOP or Gravity.START
        wm.addView(picMarker, picLp)
        placePicMarker()
        picMarker.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f
            var sy = 0f
            var tx = 0f
            var ty = 0f
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                val dm = resources.displayMetrics
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = PaintSettings.picX; sy = PaintSettings.picY; tx = e.rawX; ty = e.rawY
                    }
                    MotionEvent.ACTION_MOVE -> {
                        PaintSettings.picX = (sx + e.rawX - tx).coerceIn(0f, dm.widthPixels.toFloat())
                        PaintSettings.picY = (sy + e.rawY - ty).coerceIn(0f, dm.heightPixels.toFloat())
                        placePicMarker()
                    }
                    MotionEvent.ACTION_UP -> PaintSettings.save(this@PaintService)
                }
                return true
            }
        })

        statusLabel = UiKit.txt(this, "Ready", 13f, PaintUi.TEAL)

        foldBtn = smallButton("\u2013", PaintUi.GREY)
        moveBtn = smallButton("MOVE", PaintUi.TEAL)
        goBtn = smallButton("GO", PaintUi.PINK)
        menuBtn = smallButton("MENU", PaintUi.VIOLET)
        lockBtn = smallButton("LOCK", PaintUi.GREY)
        pauseBtn = smallButton("PAUSE", PaintUi.GOLD)
        adsBtn = smallButton("ADS", PaintUi.TEAL)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        rowView = row
        row.addView(foldBtn)
        row.addView(moveBtn)
        row.addView(goBtn)
        row.addView(pauseBtn)
        row.addView(menuBtn)
        row.addView(lockBtn)
        row.addView(adsBtn)

        panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(dp(10), dp(10), dp(10), dp(10))
        scroll = ScrollView(this)
        scroll.visibility = View.GONE
        scroll.background = UiKit.rounded(0xEE2A1B4D.toInt(), 12, this)
        scroll.addView(panel)

        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.background = UiKit.outlined(0xE61A1033.toInt(), 18, this)
        root.setPadding(dp(4), dp(4), dp(4), dp(4))
        root.addView(row)
        root.addView(scroll)
        sizeViews()

        goBtn.setOnClickListener {
            running = !running
            goBtn.text = if (running) "STOP" else "GO"
            goBtn.background = UiKit.rounded(if (running) PaintUi.RED else PaintUi.PINK, 10, this)
            if (running) {
                val svc = TapService.instance
                var pkg: String? = AppLock.lockedPkg
                if (pkg == null && svc != null) {
                    val c = svc.currentPkg
                    if (c != null && !svc.isHome(c)) pkg = c
                }
                AdGuard.setGame(pkg)     // the Ad guard watches this game
                runTaps = 0
                noPaint = 0
                nextAt = 0L
                newPicture()
                setStatus("Reading the screen")
                startLoop()
            } else {
                AdGuard.setGame(null)
                PaintSettings.save(this)
            }
        }

        pauseBtn.setOnClickListener {
            AdGuard.togglePause()
            pauseBtn.text = if (AdGuard.manualPause) "RESUME" else "PAUSE"
            Toast.makeText(this, if (AdGuard.manualPause) "Bot paused" else "Bot resumed", Toast.LENGTH_SHORT).show()
        }

        menuBtn.setOnClickListener {
            val open = !(scroll.visibility == View.VISIBLE && panelMode == 1)
            if (open) {
                panelMode = 1
                buildPanel()
            } else {
                panelMode = 0
            }
            scroll.visibility = if (open) View.VISIBLE else View.GONE
            guide.visibility = if (open) View.VISIBLE else View.GONE
            picMarker.visibility = if (open) View.VISIBLE else View.GONE
            if (open) guide.invalidate()
        }

        adsBtn.setOnClickListener {
            val open = !(scroll.visibility == View.VISIBLE && panelMode == 3)
            if (open) {
                panelMode = 3
                buildAdsPanel()
            } else {
                panelMode = 0
            }
            scroll.visibility = if (open) View.VISIBLE else View.GONE
            guide.visibility = View.GONE
            picMarker.visibility = View.GONE
        }

        lockBtn.setOnClickListener {
            if (AppLock.isOn) {
                AppLock.unlock()
                Toast.makeText(this, "App lock off", Toast.LENGTH_SHORT).show()
            } else {
                val pkg = TapService.instance?.lockablePackage()
                if (pkg == null) {
                    Toast.makeText(this, "Open your game first, then tap LOCK", Toast.LENGTH_LONG).show()
                } else {
                    AppLock.lockTo(pkg)
                    Toast.makeText(this, "Locked to " + AppLock.labelOf(this, pkg), Toast.LENGTH_SHORT).show()
                }
            }
            refreshLock()
        }
        refreshLock()

        rootLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
        rootLp.gravity = Gravity.TOP or Gravity.START
        rootLp.x = Settings.overlayX
        rootLp.y = Settings.overlayY

        moveBtn.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0
            var sy = 0
            var tx = 0f
            var ty = 0f
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = rootLp.x; sy = rootLp.y; tx = e.rawX; ty = e.rawY
                    }
                    MotionEvent.ACTION_MOVE -> {
                        rootLp.x = sx + (e.rawX - tx).toInt()
                        rootLp.y = sy + (e.rawY - ty).toInt()
                        wm.updateViewLayout(root, rootLp)
                    }
                    MotionEvent.ACTION_UP -> {
                        Settings.overlayX = rootLp.x
                        Settings.overlayY = rootLp.y
                        Settings.save(this@PaintService)
                    }
                }
                return true
            }
        })

        OverlayFold.wire(this, foldBtn, root, rootLp, wm, {
            Settings.folded = !Settings.folded
            Settings.save(this)
            applyFold()
        }, {
            Settings.overlayX = rootLp.x
            Settings.overlayY = rootLp.y
            Settings.save(this)
        })
        wm.addView(root, rootLp)
        applyFold()
        handler.post(ticker)
    }

    override fun onDestroy() {
        running = false
        instance = null
        PaintSettings.save(this)
        AppLock.unlock()
        handler.removeCallbacksAndMessages(null)
        recognizer.close()
        display?.release(); reader?.close(); projection?.stop()
        if (::root.isInitialized) wm.removeView(root)
        if (::guide.isInitialized) wm.removeView(guide)
        if (::reads.isInitialized) wm.removeView(reads)
        if (::picMarker.isInitialized) wm.removeView(picMarker)
        super.onDestroy()
    }
}
