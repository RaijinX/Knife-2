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
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

class RingView(c: Context) : View(c) {
    private val p = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 4f; isAntiAlias = true }
    override fun onDraw(cv: Canvas) {
        val s = Settings
        val cx = s.centerX.toFloat(); val cy = s.centerY.toFloat(); val r = s.radius.toFloat()
        val zw = s.zoneWidth.toFloat()
        p.strokeWidth = 4f
        p.color = 0xFFFF0000.toInt()
        cv.drawCircle(cx, cy, r, p)
        if (zw > 0f) {
            p.color = 0xFFFF9800.toInt()
            cv.drawCircle(cx, cy, r + zw, p)
            if (r - zw > 0f) cv.drawCircle(cx, cy, r - zw, p)
        }
        val mid = s.landDeg + s.lookaheadDeg + Vision.leadDeg
        p.color = if (Vision.clear) 0x6600FF00 else 0x66FF0000
        p.strokeWidth = maxOf(12f, 2f * zw)
        cv.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), mid - s.gapDeg, s.gapDeg * 2f, false, p)
        p.strokeWidth = 4f
    }
}

// The round blue marker you drag to choose where the bot taps to throw.
class TapMarker(c: Context, tint: Int = 0x663498DB) : View(c) {
    private val fill = Paint().apply { color = tint; style = Paint.Style.FILL; isAntiAlias = true }
    private val line = Paint().apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 4f; isAntiAlias = true }
    override fun onDraw(cv: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = minOf(cx, cy) - 4f
        cv.drawCircle(cx, cy, r, fill)
        cv.drawCircle(cx, cy, r, line)
        cv.drawLine(cx - r * 0.5f, cy, cx + r * 0.5f, cy, line)
        cv.drawLine(cx, cy - r * 0.5f, cx, cy + r * 0.5f, line)
    }
}

class OverlayService : Service() {
    companion object {
        var instance: OverlayService? = null
    }

    private lateinit var wm: WindowManager
    private lateinit var root: LinearLayout
    private lateinit var rootLp: WindowManager.LayoutParams
    private lateinit var scroll: ScrollView
    private lateinit var panel: LinearLayout
    private lateinit var ring: RingView
    private lateinit var tapMarker: TapMarker
    private lateinit var tapLp: WindowManager.LayoutParams
    private lateinit var statusLabel: TextView
    private lateinit var moveBtn: Button
    private lateinit var goBtn: Button
    private lateinit var menuBtn: Button
    private lateinit var lockBtn: Button
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var started = false
    private var lastTap = 0L
    private var lastPopup = 0L
    private var ocrBusy = false
    private var loopOn = false
    private var lastXScan = 0L
    private var xSeenAt = 0L
    private var xSeenX = -1000f
    private var xSeenY = -1000f
    private var visionLabel: TextView? = null
    private var smartLabel: TextView? = null
    private lateinit var smartBtn: Button
    private var panelMode = 0          // 0 closed, 1 settings menu, 2 smart play menu
    private var gamePkg: String? = null
    private var intrSince = 0L         // when the current interruption began, 0 = none
    private var intrStep = 0
    private var intrNextAt = 0L
    private var lastIntrLog = 0L
    private var exitDone = false
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private val scale = 0.5f   // capture at half size, it is faster
    private val detector = KnifeDetector(scale)
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private fun dp(v: Int) = UiKit.dp(this, v)

    private fun menuIsOpen() = ::scroll.isInitialized && scroll.visibility == View.VISIBLE && panelMode == 1

    // Anything that needs the game over screen or the popups read.
    private fun watchScreen() = Settings.tuneOn || Settings.readScoreOn || Settings.beatBestOn || Settings.stageDelayOn

    private fun beginRun() {
        Stats.startRun(this)
        val svc = TapService.instance
        var pkg: String? = AppLock.lockedPkg
        if (pkg == null && svc != null) {
            val c = svc.currentPkg
            if (c != null && !svc.isHome(c)) pkg = c
        }
        gamePkg = pkg
        intrSince = 0L
        intrStep = 0
        Coach.stageStart(SystemClock.uptimeMillis())
    }

    private fun endRun() {
        Stats.endRun(this)
        intrSince = 0L
        intrStep = 0
        gamePkg = null
    }

    // TapService tells us every time another screen comes to the front.
    fun onWindowChanged(pkg: String, cls: String) {
        if (!running) return
        val svc = TapService.instance ?: return
        val game = gamePkg
        if (game == null) {
            if (!svc.isHome(pkg)) gamePkg = pkg
            return
        }
        if (pkg == game) {
            if (PopupCloser.isAdClass(cls)) markInterrupted("Ad or offer screen opened", true) else clearInterrupt()
        } else if (!svc.isHome(pkg)) {
            markInterrupted("Switched to another app: $pkg", true)
        }
    }

    // resolve = true: the game is not on screen, so the bot stops throwing and, as a last resort, presses an exit button.
    private fun markInterrupted(text: String, resolve: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (resolve) {
            AdWatch.signal(now)
            if (intrSince != 0L) return
            intrSince = now
            intrStep = 0
            intrNextAt = 0L
            lastIntrLog = now
            Stats.onInterrupt(text, this)
        } else if (now - lastIntrLog > 3000) {
            lastIntrLog = now
            Stats.onInterrupt(text, this)
        }
    }

    private fun clearInterrupt() {
        if (intrSince == 0L) return
        val now = SystemClock.uptimeMillis()
        val secs = (now - intrSince) / 1000
        intrSince = 0L
        intrStep = 0
        Stats.log("Back in the game after $secs s", this)
        Coach.stageStart(now)
    }

    // Reads the whole screen and presses the exit button, whatever it is. Each try goes one step further:
    // screen reader labels, then the text and drawn X on the picture, then Back, then reopening the game.
    private fun lastResort(img: Image, now: Long) {
        intrStep++
        intrNextAt = now + 2500
        val svc = TapService.instance
        when {
            intrStep <= 3 -> {
                val label = svc?.tapExitButton()
                if (label != null) {
                    Stats.log("Last resort: pressed $label", this)
                    return
                }
                exitDone = false
                if (!ocrBusy) {
                    ocrBusy = true
                    val bmp = toBitmap(img)
                    recognizer.process(InputImage.fromBitmap(bmp, 0))
                        .addOnSuccessListener { res ->
                            var bestRank = 99
                            var bx = 0f
                            var by = 0f
                            var bl = ""
                            for (block in res.textBlocks) for (line in block.lines) {
                                val box = line.boundingBox ?: continue
                                val rk = PopupCloser.exitRank(line.text)
                                if (rk < bestRank) {
                                    bestRank = rk
                                    bx = box.centerX() / scale
                                    by = box.centerY() / scale
                                    bl = line.text
                                }
                            }
                            if (bestRank < 99 && !exitDone) {
                                exitDone = true
                                TapService.instance?.tap(bx, by)
                                Stats.log("Last resort: tapped '$bl' on the screen", this@OverlayService)
                            }
                            ocrBusy = false
                        }
                        .addOnFailureListener { ocrBusy = false }
                }
                XFinder.scan(img, scale) { x, y ->
                    handler.post {
                        if (!exitDone) {
                            exitDone = true
                            TapService.instance?.tap(x, y)
                            Stats.log("Last resort: tapped a drawn X", this@OverlayService)
                        }
                    }
                }
            }
            intrStep == 4 -> {
                svc?.pressBack()
                Stats.log("Last resort: pressed Back", this)
            }
            intrStep == 5 -> {
                val g = gamePkg
                if (g != null) svc?.launch(g)
                Stats.log("Last resort: reopened the game", this)
            }
            else -> {
                Stats.log("Last resort: gave up, back to throwing", this)
                clearInterrupt()
            }
        }
    }

    private fun startLoop() {
        if (loopOn) return
        loopOn = true
        handler.post(loop)
    }

    // Runs while the bot is on, and also while the menu is open so the live readout works.
    private val loop = object : Runnable {
        override fun run() {
            if (!running && !menuIsOpen()) { loopOn = false; return }
            val now = SystemClock.uptimeMillis()
            val img = reader?.acquireLatestImage()
            if (img != null) {
                try {
                    detector.update(img)
                    val clear = detector.gapIsClear()
                    if (running) {
                        if (detector.consumeStageChange()) Coach.stageStart(now)
                        if (intrSince != 0L && now - intrSince > Settings.lastResortSec * 1000L) {
                            if (Settings.lastResortOn) {
                                if (now >= intrNextAt && !AdWatch.countingDown(now)) lastResort(img, now)
                            } else {
                                clearInterrupt()
                            }
                        }
                        if ((Settings.popupOn || watchScreen()) && now - lastPopup > Settings.popupEveryMs) {
                            lastPopup = now
                            scanPopup(img)
                        }
                        if (Settings.popupOn && Settings.xIconOn && now - lastXScan > 1200) {
                            lastXScan = now
                            scanXIcon(img)
                        }
                        val away = intrSince != 0L || AdWatch.holding(now)   // the game is not on screen or an ad is being waited out, so do not throw
                        val forced = !away && Settings.forceTapSec > 0 && now - lastTap > Settings.forceTapSec * 1000L
                        val normal = !away && clear && now >= Coach.holdUntil && now > Tuner.pauseUntil &&
                            now - lastTap > Settings.cooldownMs
                        if (forced || normal) {
                            TapService.instance?.tap(Settings.tapX, Settings.tapY)
                            Tuner.onTap()
                            Stats.onTap(this@OverlayService)
                            lastTap = now
                        }
                    }
                } finally {
                    img.close()
                }
            }
            handler.postDelayed(this, Settings.frameMs.toLong())
        }
    }

    private fun scanXIcon(img: Image) {
        XFinder.scan(img, scale) { x, y -> handler.post { onXFound(x, y) } }
    }

    // A drawn X must be seen twice in the same place, 0.3 to 4 seconds apart, before we tap it.
    private fun onXFound(x: Float, y: Float) {
        if (!running || !Settings.popupOn || !Settings.xIconOn) return
        val now = SystemClock.uptimeMillis()
        val near = Math.abs(x - xSeenX) < 40f && Math.abs(y - xSeenY) < 40f
        val age = now - xSeenAt
        if (near && age in 300L..4000L) {
            AdWatch.signal(now)
            if (!AdWatch.ready(now)) return
            TapService.instance?.tap(x, y)
            xSeenAt = 0L
            xSeenX = -1000f
            xSeenY = -1000f
            lastXScan = now + 2000
        } else if (!near || age > 4000) {
            xSeenX = x; xSeenY = y; xSeenAt = now
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (::scroll.isInitialized && scroll.visibility == View.VISIBLE && panelMode == 2) {
                smartLabel?.text = smartSummary()
            }
            if (menuIsOpen()) {
                ring.invalidate()
                visionLabel?.text = "Speed " + Vision.speedDps.toInt() + " deg/s | Look-ahead " +
                    Vision.leadDeg.toInt() + " deg | Zone " + (if (Vision.clear) "clear" else "blocked")
            }
            handler.postDelayed(this, 250)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (started || i == null) return START_NOT_STICKY
        started = true
        instance = this

        val ch = NotificationChannel("kb", "Cash Bot", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        val note = Notification.Builder(this, "kb").setContentTitle("Cash Bot running")
            .setSmallIcon(android.R.drawable.ic_media_play).build()
        startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        Settings.load(this)
        Tuner.load(this)
        Stats.load(this)
        Coach.load(this)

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
        val dm = resources.displayMetrics
        val w = (dm.widthPixels * scale).toInt()
        val h = (dm.heightPixels * scale).toInt()
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        display = projection!!.createVirtualDisplay("kb", w, h, dm.densityDpi,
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

    // Reads the screen text: closes popups, spots the game over screen, taps Retry.
    private fun scanPopup(img: Image) {
        val nodeSvc = TapService.instance
        if (Settings.popupOn && nodeSvc != null && nodeSvc.hasCloseNode()) {
            val t = SystemClock.uptimeMillis()
            AdWatch.signal(t)
            // the wait: only press it once the time is up and no countdown is running
            if (AdWatch.ready(t)) {
                nodeSvc.closePopupByNodes()
                markInterrupted("Closed a popup (screen reader)", false)
                return
            }
        }
        if (ocrBusy) return
        ocrBusy = true
        val bmp = toBitmap(img)
        val screenW = resources.displayMetrics.widthPixels
        recognizer.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { res ->
                val now = SystemClock.uptimeMillis()
                if (watchScreen() && Tuner.isGameOver(res.text)) {
                    val read = if (Settings.readScoreOn) ScoreReader.parse(res.text) else null
                    Tuner.onLoss(now, this@OverlayService, read)
                }
                var tapped = false
                val seen = ArrayList<Triple<String, Float, Float>>()
                for (block in res.textBlocks) for (line in block.lines) {
                    val lb = line.boundingBox ?: continue
                    seen.add(Triple(line.text, lb.centerX() / scale, lb.centerY() / scale))
                }
                if (Settings.popupOn) {
                    val dmv = resources.displayMetrics
                    AdWatch.scan(seen, dmv.widthPixels.toFloat(), dmv.heightPixels.toFloat(), now)
                }
                for (block in res.textBlocks) for (line in block.lines) {
                    val box = line.boundingBox ?: continue
                    val cx = box.centerX() / scale
                    val cy = box.centerY() / scale
                    // a lone X counts anywhere, as long as it is small
                    val lone = PopupCloser.isXGlyph(line.text) && box.width() / scale < screenW * 0.2f
                    val closeCand = Settings.popupOn && (PopupCloser.isCloseText(line.text) || lone)
                    val close = closeCand && adReady(now)
                    val again = watchScreen() && Settings.autoRestart && Tuner.isRestart(line.text)
                    if (!tapped && (close || again)) {
                        TapService.instance?.tap(cx, cy)
                        tapped = true
                        if (again && !close) {
                            Stats.onRestart(this@OverlayService)
                            Coach.stageStart(now)
                        } else {
                            markInterrupted("Closed: " + line.text.take(20), false)
                        }
                    }
                }
                val adNote = AdWatch.describe(now)
                statusLabel.text = Tuner.status + "\n" + Coach.status + (if (adNote.isEmpty()) "" else "\n" + adNote)
                ocrBusy = false
            }
            .addOnFailureListener { ocrBusy = false }
    }

    // An ad or pop-up button was seen: true once the wait and any countdown are over.
    private fun adReady(now: Long): Boolean {
        AdWatch.signal(now)
        return AdWatch.ready(now)
    }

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

    // Button size, menu size and opacity, straight from Settings.
    private fun sizeViews() {
        val b = dp(Settings.btnDp)
        for (v in listOf(moveBtn, goBtn, menuBtn, lockBtn, smartBtn)) {
            val lp = LinearLayout.LayoutParams(b, b)
            lp.setMargins(dp(2), dp(2), dp(2), dp(2))
            v.layoutParams = lp
            v.textSize = (Settings.btnDp / 5f).coerceIn(8f, 22f)
        }
        scroll.layoutParams = LinearLayout.LayoutParams(dp(Settings.panelWDp), dp(Settings.panelHDp))
        root.alpha = Settings.alphaPct / 100f
    }

    // Shows LOCK or LOCKED on the overlay button. The home screen calls this too.
    fun refreshLock() {
        if (!::lockBtn.isInitialized) return
        lockBtn.text = if (AppLock.isOn) "LOCKED" else "LOCK"
        lockBtn.background = UiKit.rounded(if (AppLock.isOn) 0xFFF39C12.toInt() else UiKit.GREY, 10, this)
    }

    // Called by the Settings page and the menu whenever a layout value changes.
    fun applyLayout() {
        if (!::root.isInitialized) return
        sizeViews()
        rootLp.x = Settings.overlayX
        rootLp.y = Settings.overlayY
        try {
            wm.updateViewLayout(root, rootLp)
        } catch (e: Exception) {
        }
        detector.resetHistory()
        placeTapMarker()
        ring.invalidate()
    }

    // Puts the blue marker on the throw spot.
    private fun placeTapMarker() {
        if (!::tapMarker.isInitialized) return
        val half = dp(28)
        tapLp.x = Settings.tapX.toInt() - half
        tapLp.y = Settings.tapY.toInt() - half
        try {
            wm.updateViewLayout(tapMarker, tapLp)
        } catch (e: Exception) {
        }
    }

    // The menu is rebuilt every time it opens, so the sliders show the current values.
    private fun buildPanel() {
        panel.removeAllViews()
        val s = Settings
        val dm = resources.displayMetrics

        fun sl(name: String, min: Int, max: Int, v: Int, suffix: String, set: (Int) -> Unit) {
            UiKit.slider(this, panel, name, min, max, v, suffix,
                { set(it); applyLayout() },
                { Settings.save(this) })
        }

        fun sw(label: String, on: Boolean, set: (Boolean) -> Unit) {
            UiKit.switchRow(this, panel, label, on) { set(it); Settings.save(this) }
        }

        panel.addView(UiKit.txt(this, "Area the bot watches", 16f, UiKit.TEXT, true))
        val tapHint = UiKit.txt(this, "Drag the blue circle to move the spot the bot taps to throw.", 13f, UiKit.MUTED)
        tapHint.setPadding(0, 0, 0, dp(6))
        panel.addView(tapHint)
        sl("Ring X", 0, dm.widthPixels, s.centerX, "") { s.centerX = it }
        sl("Ring Y", 0, dm.heightPixels, s.centerY, "") { s.centerY = it }
        sl("Ring size", 50, 1200, s.radius, "") { s.radius = it }
        sl("Tap X", 0, dm.widthPixels, s.tapX.toInt(), "") { s.tapX = it.toFloat() }
        sl("Tap Y", 0, dm.heightPixels, s.tapY.toInt(), "") { s.tapY = it.toFloat() }
        sl("Knife brightness", 0, 255, s.brightness, "") { s.brightness = it }
        sw("Knives are dark", s.knifeIsDark) { s.knifeIsDark = it }

        panel.addView(UiKit.txt(this, "Throwing", 16f, UiKit.TEXT, true))
        sl("Safety gap", 3, 60, s.gapDeg, " deg") { s.gapDeg = it }
        sl("Lookahead", -45, 45, s.lookaheadDeg, " deg") { s.lookaheadDeg = it }
        sl("Cooldown", 100, 2100, s.cooldownMs, " ms") { s.cooldownMs = it }
        sl("Force tap after", 0, 30, s.forceTapSec, " sec") { s.forceTapSec = it }
        sw("Close popups", s.popupOn) { s.popupOn = it }
        sl("Wait before closing an ad", 0, 30, s.adWaitSec, " sec") { s.adWaitSec = it }
        sw("Wait for ad countdowns", s.adCountdown) { s.adCountdown = it }
        sw("Auto-tune", s.tuneOn) { s.tuneOn = it }
        sw("Auto restart after game over", s.autoRestart) { s.autoRestart = it }

        panel.addView(UiKit.txt(this, "Zone and speed", 16f, UiKit.TEXT, true))
        sw("Match target color", s.colorMode) { s.colorMode = it }
        sl("Color difference", 10, 200, s.colorTol, "") { s.colorTol = it }
        sl("Zone width", 0, 80, s.zoneWidth, " px") { s.zoneWidth = it }
        sl("Landing angle", 0, 359, s.landDeg, " deg") { s.landDeg = it }
        sw("Measure target speed", s.autoSpeed) { s.autoSpeed = it }
        sl("Flight time", 0, 600, s.flightMs, " ms") { s.flightMs = it }
        visionLabel = UiKit.txt(this, "Reading...", 13f, UiKit.GREEN)
        visionLabel!!.setPadding(0, dp(6), 0, dp(6))
        panel.addView(visionLabel)

        panel.addView(UiKit.txt(this, "Overlay size and place", 16f, UiKit.TEXT, true))
        sl("Button size", 36, 120, s.btnDp, " dp") { s.btnDp = it }
        sl("Menu width", 200, 420, s.panelWDp, " dp") { s.panelWDp = it }
        sl("Menu height", 150, 600, s.panelHDp, " dp") { s.panelHDp = it }
        sl("Opacity", 30, 100, s.alphaPct, " %") { s.alphaPct = it }

        statusLabel.setPadding(0, dp(10), 0, dp(6))
        panel.addView(statusLabel)
        panel.addView(UiKit.pill(this, "Save settings", UiKit.GREEN) {
            Settings.save(this)
            Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
        })
        panel.addView(UiKit.pill(this, "Reset tuning", UiKit.RED) {
            Tuner.reset(this)
            statusLabel.text = Tuner.status
        })
        panel.addView(UiKit.pill(this, "All settings...", UiKit.BLUE) {
            startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        })
    }

    private fun smartSummary(): String {
        val last = if (Stats.lastScores.isEmpty()) "none yet" else Stats.lastScores.joinToString(", ")
        return "Highest score: " + Stats.highScore + "\nLast 5: " + last + "\n" + Coach.status
    }

    // The smart play menu: scores, and the switches for the features that read scores and change settings.
    private fun buildSmartPanel() {
        panel.removeAllViews()
        val s = Settings

        fun sl(name: String, min: Int, max: Int, v: Int, suffix: String, set: (Int) -> Unit) {
            UiKit.slider(this, panel, name, min, max, v, suffix, { set(it) }, { Settings.save(this) })
        }

        fun sw(label: String, on: Boolean, set: (Boolean) -> Unit) {
            UiKit.switchRow(this, panel, label, on) { set(it); Settings.save(this) }
        }

        panel.addView(UiKit.txt(this, "Smart play", 16f, UiKit.TEXT, true))
        smartLabel = UiKit.txt(this, smartSummary(), 13f, UiKit.GREEN)
        smartLabel!!.setPadding(0, dp(4), 0, dp(6))
        panel.addView(smartLabel)

        sw("Read the score", s.readScoreOn) { s.readScoreOn = it }
        sw("Change settings to beat the highest score", s.beatBestOn) { s.beatBestOn = it }
        sl("Start changing after", 1, 10, s.beatAfter, " tries") { s.beatAfter = it }
        sw("Wait at the start of each stage when stuck", s.stageDelayOn) { s.stageDelayOn = it }
        sl("Start waiting after more tries", 0, 20, s.stageDelayAfter, " tries") { s.stageDelayAfter = it }
        sl("Wait time", 300, 4000, s.stageDelayMs, " ms") { s.stageDelayMs = it }
        sw("Last resort exit button after an interruption", s.lastResortOn) { s.lastResortOn = it }
        sl("Wait before the last resort", 3, 30, s.lastResortSec, " sec") { s.lastResortSec = it }

        panel.addView(UiKit.pill(this, "Save settings", UiKit.GREEN) {
            Settings.save(this)
            Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
        })
        panel.addView(UiKit.pill(this, "Clear scores and logs", UiKit.RED) {
            Stats.clear(this)
            Coach.reset(this)
            smartLabel?.text = smartSummary()
        })
        panel.addView(UiKit.pill(this, "All smart settings...", UiKit.BLUE) {
            startActivity(Intent(this, SmartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        })
    }

    private fun buildOverlay() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        // the calibration ring, shown only while the menu is open
        ring = RingView(this)
        ring.visibility = View.GONE
        wm.addView(ring, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT))

        // the tap spot marker, shown only while the menu is open, and it can be dragged
        tapMarker = TapMarker(this)
        tapMarker.visibility = View.GONE
        val ms = dp(56)
        tapLp = WindowManager.LayoutParams(ms, ms,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        tapLp.gravity = Gravity.TOP or Gravity.START
        wm.addView(tapMarker, tapLp)
        placeTapMarker()
        tapMarker.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f
            var sy = 0f
            var tx = 0f
            var ty = 0f
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                val dm = resources.displayMetrics
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = Settings.tapX; sy = Settings.tapY; tx = e.rawX; ty = e.rawY
                    }
                    MotionEvent.ACTION_MOVE -> {
                        Settings.tapX = (sx + e.rawX - tx).coerceIn(0f, dm.widthPixels.toFloat())
                        Settings.tapY = (sy + e.rawY - ty).coerceIn(0f, dm.heightPixels.toFloat())
                        placeTapMarker()
                    }
                    MotionEvent.ACTION_UP -> {
                        Settings.save(this@OverlayService)
                        if (menuIsOpen()) buildPanel()   // so the Tap X and Tap Y sliders show the new spot
                    }
                }
                return true
            }
        })

        statusLabel = UiKit.txt(this, Tuner.status, 13f, UiKit.GREEN)

        moveBtn = smallButton("MOVE", UiKit.BLUE)
        goBtn = smallButton("GO", UiKit.GREEN)
        menuBtn = smallButton("MENU", UiKit.PURPLE)
        lockBtn = smallButton("LOCK", UiKit.GREY)
        smartBtn = smallButton("SMART", 0xFFE67E22.toInt())
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.addView(moveBtn)
        row.addView(goBtn)
        row.addView(menuBtn)
        row.addView(lockBtn)
        row.addView(smartBtn)

        panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(dp(10), dp(10), dp(10), dp(10))
        scroll = ScrollView(this)
        scroll.visibility = View.GONE
        scroll.background = UiKit.rounded(0xEE1B222B.toInt(), 12, this)
        scroll.addView(panel)

        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.background = UiKit.rounded(0xDD10141B.toInt(), 14, this)
        root.setPadding(dp(4), dp(4), dp(4), dp(4))
        root.addView(row)
        root.addView(scroll)
        sizeViews()

        goBtn.setOnClickListener {
            running = !running
            goBtn.text = if (running) "STOP" else "GO"
            goBtn.background = UiKit.rounded(if (running) UiKit.RED else UiKit.GREEN, 10, this)
            if (running) {
                lastTap = SystemClock.uptimeMillis()   // the 5 second timer starts when you press GO
                beginRun()
                startLoop()
            } else {
                endRun()
            }
        }

        menuBtn.setOnClickListener {
            val open = !(scroll.visibility == View.VISIBLE && panelMode == 1)
            if (open) {
                panelMode = 1
                buildPanel()
                startLoop()
            } else {
                panelMode = 0
            }
            scroll.visibility = if (open) View.VISIBLE else View.GONE
            ring.visibility = if (open) View.VISIBLE else View.GONE
            tapMarker.visibility = if (open) View.VISIBLE else View.GONE
        }

        smartBtn.setOnClickListener {
            val open = !(scroll.visibility == View.VISIBLE && panelMode == 2)
            if (open) {
                panelMode = 2
                buildSmartPanel()
            } else {
                panelMode = 0
            }
            scroll.visibility = if (open) View.VISIBLE else View.GONE
            ring.visibility = View.GONE
            tapMarker.visibility = View.GONE
        }

        // LOCK: stay on the app that is open now. Tap again to unlock.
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

        // drag the whole overlay by the MOVE button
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
                        Settings.save(this@OverlayService)
                    }
                }
                return true
            }
        })

        wm.addView(root, rootLp)
        handler.post(ticker)
    }

    override fun onDestroy() {
        running = false
        Stats.endRun(this)
        instance = null
        AppLock.unlock()
        handler.removeCallbacksAndMessages(null)
        recognizer.close()
        display?.release(); reader?.close(); projection?.stop()
        if (::root.isInitialized) wm.removeView(root)
        if (::ring.isInitialized) wm.removeView(ring)
        if (::tapMarker.isInitialized) wm.removeView(tapMarker)
        super.onDestroy()
    }
}
