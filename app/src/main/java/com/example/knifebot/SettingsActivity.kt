package com.example.knifebot

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView

class SettingsActivity : Activity() {
    private lateinit var root: LinearLayout

    private fun dp(v: Int) = UiKit.dp(this, v)

    private fun applyOverlay() {
        OverlayService.instance?.applyLayout()
    }

    private fun section(title: String, hint: String): LinearLayout {
        val card = UiKit.card(this)
        card.addView(UiKit.txt(this, title, 18f, UiKit.TEXT, true))
        val h = UiKit.txt(this, hint, 13f, UiKit.MUTED)
        h.setPadding(0, 0, 0, dp(6))
        card.addView(h)
        root.addView(card)
        return card
    }

    private fun sl(card: LinearLayout, name: String, min: Int, max: Int, value: Int, suffix: String, set: (Int) -> Unit) {
        UiKit.slider(this, card, name, min, max, value, suffix,
            { set(it); applyOverlay() },
            { Settings.save(this) })
    }

    private fun sw(card: LinearLayout, label: String, on: Boolean, set: (Boolean) -> Unit) {
        UiKit.switchRow(this, card, label, on) { set(it); Settings.save(this) }
    }

    private fun words(card: LinearLayout, label: String, value: String, set: (String) -> Unit) {
        UiKit.edit(this, card, label, value) { set(it) }
    }

    // 0 = top left, 1 = top right, 2 = bottom left, 3 = bottom right
    private fun place(corner: Int) {
        val dm = resources.displayMetrics
        val w = dp(Settings.btnDp * 7 + 20)
        val h = dp(Settings.btnDp + 12)
        val margin = dp(12)
        Settings.overlayX = if (corner % 2 == 0) margin else dm.widthPixels - w - margin
        Settings.overlayY = if (corner < 2) margin + dp(24) else dm.heightPixels - h - margin - dp(48)
        Settings.save(this)
        applyOverlay()
    }

    private fun confirmReset() {
        AlertDialog.Builder(this)
            .setTitle("Reset everything?")
            .setMessage("Every setting and the tuner go back to the start.")
            .setPositiveButton("Reset") { _, _ ->
                Settings.resetAll(this)
                Tuner.reset(this)
                applyOverlay()
                recreate()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = UiKit.BG
        window.navigationBarColor = UiKit.BG
        if (OverlayService.instance == null) Settings.load(this)
        val s = Settings
        val dm = resources.displayMetrics

        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(18), dp(40), dp(18), dp(24))
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(UiKit.BG)
        scroll.addView(root)
        setContentView(scroll)

        root.addView(UiKit.txt(this, "Settings", 28f, UiKit.TEXT, true))
        val sub = UiKit.txt(this, "Changes save by themselves and reach the overlay right away.", 14f, UiKit.MUTED)
        sub.setPadding(0, 0, 0, dp(16))
        root.addView(sub)

        val throwing = section("Throwing", "When the bot is allowed to tap.")
        sl(throwing, "Safety gap", 3, 60, s.gapDeg, " deg") { s.gapDeg = it }
        sl(throwing, "Lookahead", -45, 45, s.lookaheadDeg, " deg") { s.lookaheadDeg = it }
        sl(throwing, "Cooldown after a tap", 100, 2100, s.cooldownMs, " ms") { s.cooldownMs = it }
        sl(throwing, "Force a tap if none in (0 = off)", 0, 30, s.forceTapSec, " sec") { s.forceTapSec = it }
        sw(throwing, "Tap Claim on reward screens", s.claimOn) { s.claimOn = it }
        sw(throwing, "Strict app lock (also brings the game back from the home screen)", s.lockStrict) { s.lockStrict = it }
        sl(throwing, "Check speed (lower is faster)", 10, 200, s.frameMs, " ms") { s.frameMs = it }
        sl(throwing, "Knife brightness", 0, 255, s.brightness, "") { s.brightness = it }
        sw(throwing, "Knives are dark", s.knifeIsDark) { s.knifeIsDark = it }

        val area = section("Area the bot watches",
            "The red ring must run through the knife handles. The easiest way to line it up is the MENU on the overlay while your game is on screen. In the MENU you can also drag the blue circle to move the spot the bot taps.")
        sl(area, "Ring X", 0, dm.widthPixels, s.centerX, "") { s.centerX = it }
        sl(area, "Ring Y", 0, dm.heightPixels, s.centerY, "") { s.centerY = it }
        sl(area, "Ring size", 50, 1200, s.radius, "") { s.radius = it }
        sl(area, "Tap X (where you throw)", 0, dm.widthPixels, s.tapX.toInt(), "") { s.tapX = it.toFloat() }
        sl(area, "Tap Y (where you throw)", 0, dm.heightPixels, s.tapY.toInt(), "") { s.tapY = it.toFloat() }

        val zone = section("Zone and speed",
            "The bot only throws when the landing spot is clear. Anything that is a different color from the target counts as an obstacle, and that includes knives sticking out past the edge.")
        sw(zone, "Match the target color (otherwise use brightness)", s.colorMode) { s.colorMode = it }
        sl(zone, "Color difference that counts as an obstacle", 10, 200, s.colorTol, "") { s.colorTol = it }
        sl(zone, "Zone width (how far in and out from the ring)", 0, 80, s.zoneWidth, " px") { s.zoneWidth = it }
        sl(zone, "Landing angle (where the knife hits)", 0, 359, s.landDeg, " deg") { s.landDeg = it }
        sw(zone, "Measure the target speed", s.autoSpeed) { s.autoSpeed = it }
        sl(zone, "Flight time of the knife", 0, 600, s.flightMs, " ms") { s.flightMs = it }
        sl(zone, "Fastest speed to believe", 200, 2000, s.maxSpeedDps, " deg/s") { s.maxSpeedDps = it }

        val popups = section("Popups", "Closes ads and offers. Separate words with commas.")
        sw(popups, "Close popups", s.popupOn) { s.popupOn = it }
        sw(popups, "Look for drawn X buttons in the corners", s.xIconOn) { s.xIconOn = it }
        sl(popups, "Wait before closing an ad", 0, 30, s.adWaitSec, " sec") { s.adWaitSec = it }
        sw(popups, "Wait for ad countdowns to end", s.adCountdown) { s.adCountdown = it }
        sl(popups, "Popup scan every", 500, 5000, s.popupEveryMs, " ms") { s.popupEveryMs = it }
        words(popups, "Words to tap", s.closeWords) { s.closeWords = it }
        words(popups, "Never tap these words", s.blockedWords) { s.blockedWords = it }

        val tune = section("Auto-tune", "Learns the best gap, lookahead and cooldown. Separate words with commas.")
        sw(tune, "Auto-tune", s.tuneOn) { s.tuneOn = it }
        sw(tune, "Auto restart after game over", s.autoRestart) { s.autoRestart = it }
        words(tune, "Words that mean game over", s.overWords) { s.overWords = it }
        words(tune, "Retry button words", s.restartWords) { s.restartWords = it }
        val status = UiKit.txt(this, Tuner.status, 13f, UiKit.GREEN)
        status.setPadding(0, dp(10), 0, dp(6))
        tune.addView(status)
        tune.addView(UiKit.pill(this, "Reset tuning", UiKit.RED) {
            Tuner.reset(this)
            status.text = Tuner.status
        })

        val look = section("Overlay size and place", "Drag MOVE on the overlay to put it anywhere, or pick a corner.")
        sl(look, "Button size", 36, 120, s.btnDp, " dp") { s.btnDp = it }
        sl(look, "Menu width", 200, 420, s.panelWDp, " dp") { s.panelWDp = it }
        sl(look, "Menu height", 150, 600, s.panelHDp, " dp") { s.panelHDp = it }
        sl(look, "Opacity", 30, 100, s.alphaPct, " %") { s.alphaPct = it }
        val top = LinearLayout(this)
        top.addView(UiKit.halfButton(this, "Top left", UiKit.BLUE) { place(0) })
        top.addView(UiKit.halfButton(this, "Top right", UiKit.BLUE) { place(1) })
        val bottom = LinearLayout(this)
        bottom.addView(UiKit.halfButton(this, "Bottom left", UiKit.BLUE) { place(2) })
        bottom.addView(UiKit.halfButton(this, "Bottom right", UiKit.BLUE) { place(3) })
        look.addView(top)
        look.addView(bottom)

        root.addView(UiKit.button(this, "Save settings", UiKit.GREEN) {
            Settings.save(this)
            android.widget.Toast.makeText(this, "Settings saved", android.widget.Toast.LENGTH_SHORT).show()
        })
        root.addView(UiKit.button(this, "Reset everything to defaults", UiKit.RED) { confirmReset() })
        root.addView(UiKit.button(this, "Back to home", UiKit.BLUE) { finish() })
    }

    override fun onPause() {
        super.onPause()
        Settings.save(this)
    }
}
