package com.example.knifebot

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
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
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

// The Ad guard's own screen reader, for use with no bot running. It reads the screen once a second and
// hands the text and any drawn X to the guard. When a bot is running, the bot does this job instead.
class AdGuardService : Service() {
    companion object {
        var instance: AdGuardService? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private val scale = 0.5f
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var started = false
    private var busy = false
    private var lastX = 0L

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (started || i == null) return START_NOT_STICKY
        started = true
        instance = this

        val ch = NotificationChannel("guard", "Ad guard", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        val note = Notification.Builder(this, "guard").setContentTitle("Ad guard is reading the screen")
            .setSmallIcon(android.R.drawable.ic_media_play).build()
        startForeground(3, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        Settings.load(this)
        AdGuard.init(this)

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
        display = projection!!.createVirtualDisplay("guard", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, handler)
        handler.postDelayed(loop, 1000)
        return START_NOT_STICKY
    }

    private fun toBitmap(img: Image): Bitmap {
        val p = img.planes[0]
        val full = Bitmap.createBitmap(p.rowStride / p.pixelStride, img.height, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(p.buffer)
        return Bitmap.createBitmap(full, 0, 0, img.width, img.height)
    }

    private val loop = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            if (!busy && Settings.popupOn) {
                val img = reader?.acquireLatestImage()
                if (img != null) {
                    try {
                        if (Settings.xIconOn && now - lastX > 1500) {
                            lastX = now
                            XFinder.scan(img, scale) { x, y ->
                                handler.post { AdGuard.onX(x, y, SystemClock.uptimeMillis()) }
                            }
                        }
                        val bmp = toBitmap(img)
                        busy = true
                        recognizer.process(InputImage.fromBitmap(bmp, 0))
                            .addOnSuccessListener { res ->
                                val seen = ArrayList<Triple<String, Float, Float>>()
                                for (block in res.textBlocks) for (line in block.lines) {
                                    val b = line.boundingBox ?: continue
                                    seen.add(Triple(line.text, b.centerX() / scale, b.centerY() / scale))
                                }
                                val dm = resources.displayMetrics
                                AdGuard.onScreen(TapService.instance, seen, dm.widthPixels.toFloat(),
                                    dm.heightPixels.toFloat(), SystemClock.uptimeMillis())
                                busy = false
                            }
                            .addOnFailureListener { busy = false }
                    } finally {
                        img.close()
                    }
                }
            }
            handler.postDelayed(this, Settings.popupEveryMs.toLong().coerceAtLeast(500L))
        }
    }

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        recognizer.close()
        display?.release(); reader?.close(); projection?.stop()
        super.onDestroy()
    }
}
