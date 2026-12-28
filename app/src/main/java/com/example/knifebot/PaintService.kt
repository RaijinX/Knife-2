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
    private lateinit var moveBtn: Button
    private lateinit var goBtn: Button
    private lateinit var menuBtn: Button
    private lateinit var lockBtn: Button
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

    // what the bot is doing
    private var current = -1
    private var miss = 0
    private var zoomLevel = 0
    private var panIndex = 0
    private var noPaint = 0
    private var sinceTaps = 0
    private var runTaps = 0
    private var popups = 0
    private var lastClose = 0L
    private var lastNext = 0L
    private var lastPick = 0L
    private var lastXScan = 0L
    private var xSeenAt = 0L
    private var xSeenX = -1000f
    private var xSeenY = -1000f
    private val exhausted = HashSet<Int>()
    private val tried = HashMap<Int, Int>()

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
        val color = if (current >= 0) "Color $current | " else ""
        statusLabel.text = color + "painted $runTaps | pictures ${PaintSettings.pictures}\n$msg"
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
                                try {
                                    analyze(res)
                                } finally {
                                    busy = false
                                }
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

    // A drawn X must be seen twice in the same place before it is tapped, like in the first bot.
    private fun onXFound(x: Float, y: Float) {
        if (!running || !Settings.popupOn || !Settings.xIconOn) return
        val now = SystemClock.uptimeMillis()
        val near = Math.abs(x - xSeenX) < 40f && Math.abs(y - xSeenY) < 40f
        val age = now - xSeenAt
        if (near && age in 300L..4000L) {
            TapService.instance?.tap(x, y)
            popups++
            xSeenAt = 0L
            xSeenX = -1000f
            xSeenY = -1000f
            lastXScan = now + 2000
        } else if (!near || age > 4000L) {
            xSeenX = x; xSeenY = y; xSeenAt = now
        }
    }

    private fun key(t: Tok) = (t.x / 24f).toInt() * 10000 + (t.y / 24f).toInt()

    private fun newPicture() {
        current = -1
        miss = 0
        zoomLevel = 0
        panIndex = 0
        exhausted.clear()
        tried.clear()
    }

    private fun canvasRect(): RectF {
        val dm = resources.displayMetrics
        val h = dm.heightPixels.toFloat()
        return RectF(0f, h * PaintSettings.canvasPct / 100f, dm.widthPixels.toFloat(), h * PaintSettings.palettePct / 100f)
    }

    private fun zoomIn(svc: TapService) {
        val r = canvasRect()
        svc.pinch(r.centerX(), r.centerY(), r.width() * 0.25f, r.width() * 0.7f, 350)
    }

    private fun zoomOut(times: Int) {
        val r = canvasRect()
        for (k in 0 until times) {
            handler.postDelayed({
                TapService.instance?.pinch(r.centerX(), r.centerY(), r.width() * 0.7f, r.width() * 0.25f, 350)
            }, k * 750L)
        }
    }

    // Moves a zoomed picture in a snake pattern: three drags sideways, one down, then back the other way.
    private fun pan(svc: TapService, index: Int) {
        val r = canvasRect()
        val frac = PaintSettings.panPct / 100f
        val row = index / 4
        val step = index % 4
        if (step < 3) {
            val dx = r.width() * frac
            val x1 = if (row % 2 == 0) r.right - r.width() * 0.15f else r.left + r.width() * 0.15f
            val x2 = if (row % 2 == 0) x1 - dx else x1 + dx
            svc.swipe(x1, r.centerY(), x2, r.centerY(), 300)
        } else {
            val y1 = r.bottom - r.height() * 0.15f
            svc.swipe(r.centerX(), y1, r.centerX(), y1 - r.height() * frac, 300)
        }
    }

    // ---- reading the screen and deciding ---------------------------------------------------------

    private fun analyze(res: Text) {
        val now = SystemClock.uptimeMillis()
        val svc = TapService.instance
        if (svc == null) {
            nextAt = now + 1000
            return
        }
        // pop-ups first, with the same stopper as the first bot
        if (Settings.popupOn && svc.closePopupByNodes()) {
            popups++
            nextAt = now + 800
            setStatus("Closed a popup")
            return
        }
        val h = resources.displayMetrics.heightPixels.toFloat()
        val palTop = h * PaintSettings.palettePct / 100f
        val canTop = h * PaintSettings.canvasPct / 100f
        val pal = ArrayList<Tok>()
        val can = ArrayList<Tok>()
        val lines = ArrayList<Triple<String, Float, Float>>()
        for (block in res.textBlocks) for (line in block.lines) {
            val lb = line.boundingBox
            if (lb != null) lines.add(Triple(line.text, lb.centerX() / cs, lb.centerY() / cs))
            for (el in line.elements) {
                val t = el.text.trim()
                if (!digits.matches(t)) continue
                val b = el.boundingBox ?: continue
                val tok = Tok(t.toInt(), b.centerX() / cs, b.centerY() / cs)
                if (tok.y >= palTop) pal.add(tok) else if (tok.y >= canTop) can.add(tok)
            }
        }
        if (Settings.popupOn) {
            for (l in lines) {
                if (PopupCloser.isCloseText(l.first) && now - lastClose > 1200) {
                    lastClose = now
                    svc.tap(l.second, l.third)
                    popups++
                    nextAt = now + 800
                    setStatus("Closed: " + l.first.take(20))
                    return
                }
            }
        }

        if (pal.isEmpty()) {
            notPainting(svc, lines, now)
            return
        }
        noPaint = 0
        paint(svc, pal, can, now)
    }

    // No color circles on the screen: the picture is finished, or an ad or menu is showing.
    private fun notPainting(svc: TapService, lines: List<Triple<String, Float, Float>>, now: Long) {
        noPaint++
        nextAt = now + 600
        if (noPaint < 3) return
        if (sinceTaps >= 20) {
            sinceTaps = 0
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
        val nums = pal.map { it.num }.distinct().sorted()
        if (current !in nums || current in exhausted) {
            val next = nums.firstOrNull { it !in exhausted }
            if (next == null) {
                // every visible color was tried and nothing was found: start over from the full picture
                exhausted.clear()
                tried.clear()
                if (zoomLevel > 0) zoomOut(zoomLevel)
                nextAt = now + 800L * zoomLevel + 2500
                zoomLevel = 0
                panIndex = 0
                setStatus("Cannot find the numbers. Trying again.")
                return
            }
            current = next
            miss = 0
            panIndex = 0
            if (zoomLevel > 0) {
                // each color starts from the full picture
                zoomOut(zoomLevel)
                nextAt = now + 800L * zoomLevel + 400
                zoomLevel = 0
                return
            }
        }
        val ptok = pal.first { it.num == current }
        val targets = can.filter { it.num == current && (tried[key(it)] ?: 0) < 3 }
            .sortedWith(compareBy({ (it.y / 60f).toInt() }, { it.x }))
            .take(PaintSettings.maxTaps)

        if (targets.isNotEmpty()) {
            miss = 0
            svc.tap(ptok.x, ptok.y)             // pick the color again, in case the game changed it
            var delay = 260L
            for (t in targets) {
                val x = t.x
                val y = t.y
                handler.postDelayed({ TapService.instance?.tap(x, y) }, delay)
                delay += PaintSettings.tapGapMs
                tried[key(t)] = (tried[key(t)] ?: 0) + 1
            }
            runTaps += targets.size
            sinceTaps += targets.size
            PaintSettings.totalTaps += targets.size
            nextAt = now + delay + PaintSettings.scanMs
            setStatus("Painting color $current")
            return
        }

        // none of this color on screen: wait, zoom in, then drag around, then give up on this color
        miss++
        if (miss == 1) {
            nextAt = now + PaintSettings.scanMs
            setStatus("Looking for color $current")
        } else if (miss == 2 && zoomLevel < 2) {
            zoomIn(svc)
            zoomLevel++
            miss = 1
            nextAt = now + 900
            setStatus("Zooming in")
        } else if (panIndex < PaintSettings.panMax) {
            pan(svc, panIndex)
            panIndex++
            nextAt = now + 800
            setStatus("Moving the picture")
        } else {
            exhausted.add(current)
            miss = 0
            panIndex = 0
            if (zoomLevel > 0) {
                zoomOut(zoomLevel)
                nextAt = now + 800L * zoomLevel + 400
                zoomLevel = 0
            }
            setStatus("Color $current not found, trying the next")
        }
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
        for (v in listOf(moveBtn, goBtn, menuBtn, lockBtn)) {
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
                { set(it); guide.invalidate() }, { s.save(this) }, PaintUi.PINK)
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

        panel.addView(UiKit.txt(this, "Zoom and drag", 16f, UiKit.TEXT, true))
        sl("Drag distance", 20, 70, s.panPct, " %") { s.panPct = it }
        sl("Drags before giving up", 1, 20, s.panMax, "") { s.panMax = it }

        panel.addView(UiKit.txt(this, "After a picture", 16f, UiKit.TEXT, true))
        val pickHint = UiKit.txt(this, "Drag the pink circle onto the picture to choose. With the switch off, you pick the next picture yourself.", 13f, PaintUi.MUTED)
        panel.addView(pickHint)
        sw("Pick the next picture by itself", s.autoPick) { s.autoPick = it }

        panel.addView(UiKit.txt(this, "Pop-ups", 16f, UiKit.TEXT, true))
        sw("Close popups", Settings.popupOn) { Settings.popupOn = it }
        sw("Look for drawn X buttons", Settings.xIconOn) { Settings.xIconOn = it }

        statusLabel.setPadding(0, dp(10), 0, dp(6))
        panel.addView(statusLabel)
        panel.addView(UiKit.pill(this, "All paint settings...", PaintUi.VIOLET) {
            startActivity(Intent(this, PaintActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        })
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

        moveBtn = smallButton("MOVE", PaintUi.TEAL)
        goBtn = smallButton("GO", PaintUi.PINK)
        menuBtn = smallButton("MENU", PaintUi.VIOLET)
        lockBtn = smallButton("LOCK", PaintUi.GREY)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.addView(moveBtn)
        row.addView(goBtn)
        row.addView(menuBtn)
        row.addView(lockBtn)

        panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(dp(10), dp(10), dp(10), dp(10))
        scroll = ScrollView(this)
        scroll.visibility = View.GONE
        scroll.background = UiKit.rounded(0xEE2A1B4D.toInt(), 12, this)
        scroll.addView(panel)

        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.background = UiKit.rounded(0xDD1A1033.toInt(), 14, this)
        root.setPadding(dp(4), dp(4), dp(4), dp(4))
        root.addView(row)
        root.addView(scroll)
        sizeViews()

        goBtn.setOnClickListener {
            running = !running
            goBtn.text = if (running) "STOP" else "GO"
            goBtn.background = UiKit.rounded(if (running) PaintUi.RED else PaintUi.PINK, 10, this)
            if (running) {
                runTaps = 0
                popups = 0
                noPaint = 0
                nextAt = 0L
                newPicture()
                setStatus("Reading the screen")
                startLoop()
            } else {
                PaintSettings.save(this)
            }
        }

        menuBtn.setOnClickListener {
            val open = scroll.visibility == View.GONE
            if (open) buildPanel()
            scroll.visibility = if (open) View.VISIBLE else View.GONE
            guide.visibility = if (open) View.VISIBLE else View.GONE
            picMarker.visibility = if (open) View.VISIBLE else View.GONE
            if (open) guide.invalidate()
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

        wm.addView(root, rootLp)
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
        if (::picMarker.isInitialized) wm.removeView(picMarker)
        super.onDestroy()
    }
}
