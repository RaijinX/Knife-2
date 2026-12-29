package com.example.knifebot

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout

// Tap zones: boxes you place over the places where an ad's exit button shows up. Inside a zone the Ad guard only
// reads for the exit symbols (X, big white or see-through X, double arrows, Play Store skip symbol, skip and close words).
object AdZones {
    class Zone(var x: Float, var y: Float, var s: Float)   // center as a fraction of the screen, side as a fraction of the width

    const val MAX = 8
    val list = ArrayList<Zone>()
    private var loaded = false

    private val starts = arrayOf(
        floatArrayOf(0.88f, 0.07f), floatArrayOf(0.12f, 0.07f), floatArrayOf(0.5f, 0.5f),
        floatArrayOf(0.88f, 0.93f), floatArrayOf(0.12f, 0.93f), floatArrayOf(0.5f, 0.1f),
        floatArrayOf(0.5f, 0.9f), floatArrayOf(0.88f, 0.5f)
    )

    fun load(c: Context) {
        if (loaded) return
        loaded = true
        list.clear()
        val raw = c.getSharedPreferences("adzones", Context.MODE_PRIVATE).getString("zones", "") ?: ""
        for (part in raw.split(";")) {
            val p = part.split(",")
            if (p.size != 3) continue
            val x = p[0].toFloatOrNull() ?: continue
            val y = p[1].toFloatOrNull() ?: continue
            val s = p[2].toFloatOrNull() ?: continue
            if (list.size < MAX) list.add(Zone(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f), s.coerceIn(0.05f, 0.6f)))
        }
    }

    fun save(c: Context) {
        val raw = list.joinToString(";") { "${it.x},${it.y},${it.s}" }
        c.getSharedPreferences("adzones", Context.MODE_PRIVATE).edit().putString("zones", raw).apply()
    }

    fun add(): Boolean {
        if (list.size >= MAX) return false
        val st = starts[list.size % starts.size]
        list.add(Zone(st[0], st[1], 0.16f))
        return true
    }

    fun on() = Settings.zonesOn && list.isNotEmpty()
    fun only() = on() && Settings.zonesOnly

    fun rect(z: Zone, w: Float, h: Float): RectF {
        val half = z.s * w / 2f
        val cx = z.x * w
        val cy = z.y * h
        return RectF(cx - half, cy - half, cx + half, cy + half)
    }

    fun contains(px: Float, py: Float, w: Float, h: Float): Boolean {
        if (!on()) return false
        for (z in list) if (rect(z, w, h).contains(px, py)) return true
        return false
    }
}

// One draggable box on the screen. Drag the box to move it, drag the square in its corner to resize it.
class ZoneView(c: Context, private val zone: AdZones.Zone, private val onMoved: () -> Unit, private val onDone: () -> Unit) : View(c) {
    private val fill = Paint().apply { color = 0x33FFB400; style = Paint.Style.FILL }
    private val edge = Paint().apply { color = 0xFFFFB400.toInt(); style = Paint.Style.STROKE; strokeWidth = 5f; isAntiAlias = true }
    private val grip = Paint().apply { color = 0xFFFFB400.toInt(); style = Paint.Style.FILL }
    private var mode = 0       // 1 move, 2 resize
    private var sx = 0f
    private var sy = 0f
    private var zx = 0f
    private var zy = 0f
    private var zs = 0f

    private fun gripSize() = 36f * resources.displayMetrics.density

    override fun onDraw(cv: Canvas) {
        cv.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        cv.drawRect(3f, 3f, width - 3f, height - 3f, edge)
        val g = gripSize()
        cv.drawRect(width - g, height - g, width.toFloat(), height.toFloat(), grip)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                mode = if (e.x > width - gripSize() && e.y > height - gripSize()) 2 else 1
                sx = e.rawX; sy = e.rawY
                zx = zone.x; zy = zone.y; zs = zone.s
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == 1) {
                    zone.x = (zx + (e.rawX - sx) / w).coerceIn(0f, 1f)
                    zone.y = (zy + (e.rawY - sy) / h).coerceIn(0f, 1f)
                } else if (mode == 2) {
                    zone.s = (zs + (e.rawX - sx) * 2f / w).coerceIn(0.05f, 0.6f)
                }
                onMoved()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onDone()
        }
        return true
    }
}

// Puts the boxes on the screen through the accessibility service, so no extra permission is needed.
object ZoneOverlay {
    private val views = ArrayList<ZoneView>()
    private val lps = ArrayList<WindowManager.LayoutParams>()
    private var wm: WindowManager? = null
    var listener: (() -> Unit)? = null

    val showing: Boolean get() = views.isNotEmpty()

    private fun place(i: Int) {
        val dm = TapService.instance?.resources?.displayMetrics ?: return
        val z = AdZones.list.getOrNull(i) ?: return
        val r = AdZones.rect(z, dm.widthPixels.toFloat(), dm.heightPixels.toFloat())
        val lp = lps[i]
        lp.width = r.width().toInt().coerceAtLeast(40)
        lp.height = lp.width
        lp.x = r.left.toInt()
        lp.y = r.top.toInt()
        try {
            wm?.updateViewLayout(views[i], lp)
        } catch (e: Exception) {
        }
    }

    fun refresh() {
        for (i in views.indices) place(i)
    }

    fun show(): Boolean {
        val svc = TapService.instance ?: return false
        hide()
        val manager = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm = manager
        for (i in AdZones.list.indices) {
            val z = AdZones.list[i]
            val idx = views.size
            val v = ZoneView(svc, z, { place(idx) }, {
                AdZones.save(svc.applicationContext)
                listener?.invoke()
            })
            val lp = WindowManager.LayoutParams(
                100, 100, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT)
            lp.gravity = Gravity.TOP or Gravity.START
            try {
                manager.addView(v, lp)
                views.add(v)
                lps.add(lp)
                zoneOf[v] = z
            } catch (e: Exception) {
            }
        }
        refresh()
        return true
    }

    private val zoneOf = HashMap<View, AdZones.Zone>()

    fun hide() {
        for (v in views) {
            try {
                wm?.removeView(v)
            } catch (e: Exception) {
            }
        }
        views.clear()
        lps.clear()
        zoneOf.clear()
    }

    fun toggle(): Boolean {
        if (showing) {
            hide()
            return false
        }
        return show()
    }
}

// The zone controls, shared by the overlay menus and the Ad guard screen.
object AdZonesUi {
    fun build(c: Context, parent: LinearLayout, tint: Int) {
        val app = c.applicationContext
        val box = LinearLayout(c)
        box.orientation = LinearLayout.VERTICAL
        parent.addView(box)

        fun render() {
            box.removeAllViews()
            box.addView(UiKit.txt(c, "Tap zones", 16f, UiKit.TEXT, true))
            val hint = UiKit.txt(c,
                "Draw a box over the place where an ad's exit button shows up. Inside a box the guard only reads for exit symbols: X (also big, white or see-through), double arrows, the Play Store skip symbol, and words like Skip and Close.",
                13f, UiKit.MUTED)
            hint.setPadding(0, 0, 0, UiKit.dp(c, 4))
            box.addView(hint)
            UiKit.switchRow(c, box, "Use my zones", Settings.zonesOn) { Settings.zonesOn = it; Settings.save(app) }
            UiKit.switchRow(c, box, "Only look inside my zones", Settings.zonesOnly) { Settings.zonesOnly = it; Settings.save(app) }
            UiKit.switchRow(c, box, "Last try: tap the middle of each zone", Settings.zoneBlind) { Settings.zoneBlind = it; Settings.save(app) }

            val row = LinearLayout(c)
            row.orientation = LinearLayout.HORIZONTAL
            row.addView(UiKit.halfButton(c, "Add zone", tint) {
                if (!AdZones.add()) {
                    android.widget.Toast.makeText(c, "Up to ${AdZones.MAX} zones", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    AdZones.save(app)
                    if (ZoneOverlay.showing) ZoneOverlay.show()
                    render()
                }
            })
            row.addView(UiKit.halfButton(c, if (ZoneOverlay.showing) "Hide zones" else "Show zones", UiKit.PURPLE) {
                if (TapService.instance == null) {
                    android.widget.Toast.makeText(c, "Turn on accessibility first (home screen).", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    ZoneOverlay.toggle()
                    render()
                }
            })
            box.addView(row)
            if (ZoneOverlay.showing) {
                box.addView(UiKit.txt(c, "Drag a box to move it. Drag its corner square to resize. Hide the boxes before you start playing.", 12f, UiKit.MUTED))
            }

            for (i in AdZones.list.indices) {
                val z = AdZones.list[i]
                box.addView(UiKit.txt(c, "Zone ${i + 1}", 14f, tint, true).also { it.setPadding(0, UiKit.dp(c, 10), 0, 0) })
                UiKit.slider(c, box, "Size", 5, 60, (z.s * 100).toInt(), " %",
                    { z.s = it / 100f; ZoneOverlay.refresh() }, { AdZones.save(app) }, tint)
                UiKit.slider(c, box, "Across", 0, 100, (z.x * 100).toInt(), " %",
                    { z.x = it / 100f; ZoneOverlay.refresh() }, { AdZones.save(app) }, tint)
                UiKit.slider(c, box, "Down", 0, 100, (z.y * 100).toInt(), " %",
                    { z.y = it / 100f; ZoneOverlay.refresh() }, { AdZones.save(app) }, tint)
                box.addView(UiKit.pill(c, "Remove zone ${i + 1}", UiKit.RED) {
                    AdZones.list.remove(z)
                    AdZones.save(app)
                    if (ZoneOverlay.showing) ZoneOverlay.show()
                    render()
                })
            }
        }
        render()
        ZoneOverlay.listener = { box.post { render() } }
    }
}
