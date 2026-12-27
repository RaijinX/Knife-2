package com.example.knifebot

import android.content.Context

// A list of words separated by commas. It re-reads only when the text changes.
class WordList(private val source: () -> String) {
    private var csv = "\u0000"
    private var words: Set<String> = emptySet()

    fun items(): Set<String> {
        val now = source()
        if (now != csv) {
            csv = now
            words = now.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        }
        return words
    }
}

object Settings {
    private const val FILE = "settings"

    // throwing
    var cooldownMs = 0         // wait after a tap while the knife flies
    var frameMs = 0            // how often to check the screen
    var centerX = 0            // target center, in screen pixels
    var centerY = 0
    var radius = 0             // ring around the target, where stuck knives show
    var brightness = 0         // pixel brightness that counts as a knife
    var knifeIsDark = false    // on if knives are darker than the background
    var gapDeg = 0             // safety gap, degrees each side of the landing spot
    var lookaheadDeg = 0       // shifts the check to where the target will be
    var tapX = 0f              // where the throw tap goes
    var tapY = 0f

    // popups and auto-tune
    var popupOn = true
    var popupEveryMs = 0
    var tuneOn = true
    var autoRestart = true

    // word lists, separated by commas
    var closeWords = ""
    var blockedWords = ""
    var overWords = ""
    var restartWords = ""

    // overlay size and place
    var btnDp = 0
    var panelWDp = 0
    var panelHDp = 0
    var alphaPct = 0
    var overlayX = 0
    var overlayY = 0

    init { applyDefaults() }

    fun applyDefaults() {
        cooldownMs = 600
        frameMs = 30
        centerX = 540
        centerY = 800
        radius = 300
        brightness = 200
        knifeIsDark = false
        gapDeg = 25
        lookaheadDeg = 0
        tapX = 540f
        tapY = 2000f
        popupOn = true
        popupEveryMs = 1000
        tuneOn = true
        autoRestart = true
        closeWords = "close, skip, skip ad, no thanks, not now, maybe later, dismiss, later"
        blockedWords = "buy, install, purchase, subscribe, download, claim, get, open, upgrade, shop, pay, free"
        overWords = "game over, you lose, you lost, failed, try again"
        restartWords = "retry, try again, play again, restart"
        btnDp = 64
        panelWDp = 280
        panelHDp = 320
        alphaPct = 100
        overlayX = 20
        overlayY = 200
    }

    // The first time, the ring and tap spot are placed to suit this screen.
    private fun screenDefaults(ctx: Context) {
        val dm = ctx.resources.displayMetrics
        centerX = dm.widthPixels / 2
        centerY = dm.heightPixels * 35 / 100
        tapX = dm.widthPixels / 2f
        tapY = dm.heightPixels * 0.85f
    }

    fun load(ctx: Context): Boolean {
        val sp = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (!sp.getBoolean("saved", false)) {
            screenDefaults(ctx)
            return false
        }
        cooldownMs = sp.getInt("cooldownMs", cooldownMs)
        frameMs = sp.getInt("frameMs", frameMs)
        centerX = sp.getInt("centerX", centerX)
        centerY = sp.getInt("centerY", centerY)
        radius = sp.getInt("radius", radius)
        brightness = sp.getInt("brightness", brightness)
        knifeIsDark = sp.getBoolean("knifeIsDark", knifeIsDark)
        gapDeg = sp.getInt("gapDeg", gapDeg)
        lookaheadDeg = sp.getInt("lookaheadDeg", lookaheadDeg)
        tapX = sp.getFloat("tapX", tapX)
        tapY = sp.getFloat("tapY", tapY)
        popupOn = sp.getBoolean("popupOn", popupOn)
        popupEveryMs = sp.getInt("popupEveryMs", popupEveryMs)
        tuneOn = sp.getBoolean("tuneOn", tuneOn)
        autoRestart = sp.getBoolean("autoRestart", autoRestart)
        closeWords = sp.getString("closeWords", closeWords) ?: closeWords
        blockedWords = sp.getString("blockedWords", blockedWords) ?: blockedWords
        overWords = sp.getString("overWords", overWords) ?: overWords
        restartWords = sp.getString("restartWords", restartWords) ?: restartWords
        btnDp = sp.getInt("btnDp", btnDp)
        panelWDp = sp.getInt("panelWDp", panelWDp)
        panelHDp = sp.getInt("panelHDp", panelHDp)
        alphaPct = sp.getInt("alphaPct", alphaPct)
        overlayX = sp.getInt("overlayX", overlayX)
        overlayY = sp.getInt("overlayY", overlayY)
        return true
    }

    fun save(ctx: Context) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean("saved", true)
            .putInt("cooldownMs", cooldownMs)
            .putInt("frameMs", frameMs)
            .putInt("centerX", centerX)
            .putInt("centerY", centerY)
            .putInt("radius", radius)
            .putInt("brightness", brightness)
            .putBoolean("knifeIsDark", knifeIsDark)
            .putInt("gapDeg", gapDeg)
            .putInt("lookaheadDeg", lookaheadDeg)
            .putFloat("tapX", tapX)
            .putFloat("tapY", tapY)
            .putBoolean("popupOn", popupOn)
            .putInt("popupEveryMs", popupEveryMs)
            .putBoolean("tuneOn", tuneOn)
            .putBoolean("autoRestart", autoRestart)
            .putString("closeWords", closeWords)
            .putString("blockedWords", blockedWords)
            .putString("overWords", overWords)
            .putString("restartWords", restartWords)
            .putInt("btnDp", btnDp)
            .putInt("panelWDp", panelWDp)
            .putInt("panelHDp", panelHDp)
            .putInt("alphaPct", alphaPct)
            .putInt("overlayX", overlayX)
            .putInt("overlayY", overlayY)
            .apply()
    }

    fun resetAll(ctx: Context) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().clear().apply()
        applyDefaults()
        screenDefaults(ctx)
    }
}
