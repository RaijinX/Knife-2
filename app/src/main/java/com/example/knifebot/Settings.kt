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
    private const val VERSION = 2

    // The words the popup closer taps. Version 2 added skip variants, exit and cancel.
    const val DEFAULT_CLOSE = "close, close ad, skip, skip ad, skip video, skip all, no thanks, no thank you, not now, maybe later, later, dismiss, exit, cancel, not interested"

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

    // detection zone and target speed
    var zoneWidth = 0          // how far the zone reaches each side of the ring, in pixels
    var landDeg = 0            // where the knife lands on the target, 90 = straight down
    var colorMode = true       // spot knives by how different their color is from the background
    var colorTol = 0           // how different a color must be to count as an obstacle
    var autoSpeed = true       // measure how fast the target turns
    var flightMs = 0           // time from the tap until the knife reaches the target
    var maxSpeedDps = 0        // fastest turn speed the bot will believe, degrees per second
    var forceTapSec = 5        // tap anyway after this many seconds without a tap, 0 = off
    var xIconOn = true         // look for drawn X buttons in the screen corners

    var adWaitSec = 5          // wait this long after an ad or pop-up shows up before closing it
    var adCountdown = true     // also wait until a countdown on the screen is over
    var guardAll = false       // the Ad guard works in every app, not only the game
    var adTapGapSec = 3        // seconds between every tap the Ad guard makes, after the first wait
    var zonesOn = true         // use the tap zones you drew
    var zonesOnly = false      // look only inside the zones
    var zoneBlind = true       // as a last try, tap the middle of each zone
    var playSymbolOn = true    // the Play Store skip symbol (arrows or pause and a line next to Google Play)
    var lockStrict = true      // the app lock also brings the game back from the home screen
    var claimOn = true         // tap Claim on reward screens (never Watch for X2)
    var folded = false         // the overlay bar is shrunk to one small button

    // smart play
    var readScoreOn = true     // read the score on the game over screen
    var beatBestOn = true      // change settings by itself when it cannot beat the highest score
    var beatAfter = 2          // failed tries before it starts changing settings
    var stageDelayOn = true    // wait at the start of each stage when stuck
    var stageDelayAfter = 4    // extra failed tries before the stage wait starts, 0 = always
    var stageDelayMs = 1500    // how long to wait at the start of a stage
    var lastResortOn = true    // after an interruption, read the whole screen and press an exit button
    var lastResortSec = 8      // seconds to wait before the last resort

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
        closeWords = DEFAULT_CLOSE
        blockedWords = "buy, install, purchase, subscribe, download, claim, get, open, upgrade, shop, pay, free"
        overWords = "game over, you lose, you lost, failed, try again"
        restartWords = "retry, try again, play again, restart"
        btnDp = 64
        panelWDp = 280
        panelHDp = 320
        alphaPct = 100
        overlayX = 20
        overlayY = 200
        zoneWidth = 24
        landDeg = 90
        colorMode = true
        colorTol = 70
        autoSpeed = true
        flightMs = 150
        maxSpeedDps = 900
        xIconOn = true
        forceTapSec = 5
        readScoreOn = true
        beatBestOn = true
        beatAfter = 2
        stageDelayOn = true
        stageDelayAfter = 4
        stageDelayMs = 1500
        lastResortOn = true
        lastResortSec = 8
        adWaitSec = 5
        adCountdown = true
        guardAll = false
        adTapGapSec = 3
        zonesOn = true
        zonesOnly = false
        zoneBlind = true
        playSymbolOn = true
        lockStrict = true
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
        zoneWidth = sp.getInt("zoneWidth", zoneWidth)
        landDeg = sp.getInt("landDeg", landDeg)
        colorMode = sp.getBoolean("colorMode", colorMode)
        colorTol = sp.getInt("colorTol", colorTol)
        autoSpeed = sp.getBoolean("autoSpeed", autoSpeed)
        flightMs = sp.getInt("flightMs", flightMs)
        maxSpeedDps = sp.getInt("maxSpeedDps", maxSpeedDps)
        xIconOn = sp.getBoolean("xIconOn", xIconOn)
        forceTapSec = sp.getInt("forceTapSec", forceTapSec)
        readScoreOn = sp.getBoolean("readScoreOn", readScoreOn)
        beatBestOn = sp.getBoolean("beatBestOn", beatBestOn)
        beatAfter = sp.getInt("beatAfter", beatAfter)
        stageDelayOn = sp.getBoolean("stageDelayOn", stageDelayOn)
        stageDelayAfter = sp.getInt("stageDelayAfter", stageDelayAfter)
        stageDelayMs = sp.getInt("stageDelayMs", stageDelayMs)
        lastResortOn = sp.getBoolean("lastResortOn", lastResortOn)
        lastResortSec = sp.getInt("lastResortSec", lastResortSec)
        adWaitSec = sp.getInt("adWaitSec", adWaitSec)
        adCountdown = sp.getBoolean("adCountdown", adCountdown)
        guardAll = sp.getBoolean("guardAll", guardAll)
        adTapGapSec = sp.getInt("adTapGapSec", adTapGapSec)
        zonesOn = sp.getBoolean("zonesOn", zonesOn)
        zonesOnly = sp.getBoolean("zonesOnly", zonesOnly)
        zoneBlind = sp.getBoolean("zoneBlind", zoneBlind)
        playSymbolOn = sp.getBoolean("playSymbolOn", playSymbolOn)
        lockStrict = sp.getBoolean("lockStrict", lockStrict)
        folded = sp.getBoolean("folded", folded)
        claimOn = sp.getBoolean("claimOn", claimOn)
        // older saves keep the short word list, so give them the new one once
        if (sp.getInt("ver", 1) < VERSION) closeWords = DEFAULT_CLOSE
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
            .putInt("zoneWidth", zoneWidth)
            .putInt("landDeg", landDeg)
            .putBoolean("colorMode", colorMode)
            .putInt("colorTol", colorTol)
            .putBoolean("autoSpeed", autoSpeed)
            .putInt("flightMs", flightMs)
            .putInt("maxSpeedDps", maxSpeedDps)
            .putBoolean("xIconOn", xIconOn)
            .putInt("forceTapSec", forceTapSec)
            .putBoolean("readScoreOn", readScoreOn)
            .putBoolean("beatBestOn", beatBestOn)
            .putInt("beatAfter", beatAfter)
            .putBoolean("stageDelayOn", stageDelayOn)
            .putInt("stageDelayAfter", stageDelayAfter)
            .putInt("stageDelayMs", stageDelayMs)
            .putBoolean("lastResortOn", lastResortOn)
            .putInt("lastResortSec", lastResortSec)
            .putInt("adWaitSec", adWaitSec)
            .putBoolean("adCountdown", adCountdown)
            .putBoolean("guardAll", guardAll)
            .putInt("adTapGapSec", adTapGapSec)
            .putBoolean("zonesOn", zonesOn)
            .putBoolean("zonesOnly", zonesOnly)
            .putBoolean("zoneBlind", zoneBlind)
            .putBoolean("playSymbolOn", playSymbolOn)
            .putBoolean("lockStrict", lockStrict)
            .putBoolean("folded", folded)
            .putBoolean("claimOn", claimOn)
            .putInt("ver", VERSION)
            .apply()
    }

    fun resetAll(ctx: Context) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().clear().apply()
        applyDefaults()
        screenDefaults(ctx)
    }
}
