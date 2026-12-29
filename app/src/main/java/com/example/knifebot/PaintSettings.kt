package com.example.knifebot

import android.content.Context

// The look of the Paint bot: purple and pink, so it is easy to tell apart from the first bot.
object PaintUi {
    val BG = 0xFF1A1033.toInt()
    val CARD = 0xFF2A1B4D.toInt()
    val PINK = 0xFFFF4DA6.toInt()
    val TEAL = 0xFF00C2B8.toInt()
    val GOLD = 0xFFFFB400.toInt()
    val VIOLET = 0xFF7B4DFF.toInt()
    val GREY = 0xFF6B5B8F.toInt()
    val RED = 0xFFFF5470.toInt()
    val MUTED = 0xFFB9A9DB.toInt()
}

// Settings for the Paint bot. Pop-up words, overlay size and the app lock are shared with the first bot.
object PaintSettings {
    private const val FILE = "paint"

    var palettePct = 80        // the color circles are below this line, in percent of the screen height
    var canvasPct = 12         // the picture is below this line
    var scanMs = 500           // time between screen reads
    var tapGapMs = 70          // time between taps on the picture
    var maxTaps = 14           // most regions painted from one screen read
    var capPct = 100           // screen capture size, bigger reads small numbers better
    var autoPick = false       // choose the next picture by itself
    var picX = 540f            // where the next picture is chosen
    var picY = 1200f
    var nextWords = "next, continue, new picture, new game, done, great, awesome"
    var zoomSections = true    // zoom in on each section so small numbers can be read
    var zoomSteps = 1          // how many pinch zooms for each section
    var checkMax = 2           // clear reads in a row before a section is left
    var palScrollPct = 50      // how far one scroll moves the color list, percent of the screen width
    var palMax = 10            // scrolls to try before giving up on a color
    var fullTour = false       // zoom into every section for every color (slow), not only where something was seen
    var sharpRead = true       // read the picture a second time, enlarged, so small numbers are found
    var showReads = false      // show a dot on every number the bot reads

    var pictures = 0           // pictures finished, all time
    var totalTaps = 0          // regions painted, all time

    private fun screenDefaults(ctx: Context) {
        val dm = ctx.resources.displayMetrics
        picX = dm.widthPixels / 2f
        picY = dm.heightPixels * 0.5f
    }

    fun load(ctx: Context) {
        val sp = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        pictures = sp.getInt("pictures", 0)
        totalTaps = sp.getInt("totalTaps", 0)
        if (!sp.getBoolean("saved", false)) {
            screenDefaults(ctx)
            return
        }
        palettePct = sp.getInt("palettePct", palettePct)
        canvasPct = sp.getInt("canvasPct", canvasPct)
        scanMs = sp.getInt("scanMs", scanMs)
        tapGapMs = sp.getInt("tapGapMs", tapGapMs)
        maxTaps = sp.getInt("maxTaps", maxTaps)
        capPct = sp.getInt("capPct", capPct)
        autoPick = sp.getBoolean("autoPick", autoPick)
        picX = sp.getFloat("picX", picX)
        picY = sp.getFloat("picY", picY)
        nextWords = sp.getString("nextWords", nextWords) ?: nextWords
        zoomSections = sp.getBoolean("zoomSections", zoomSections)
        zoomSteps = sp.getInt("zoomSteps", zoomSteps)
        checkMax = sp.getInt("checkMax", checkMax)
        palScrollPct = sp.getInt("palScrollPct", palScrollPct)
        palMax = sp.getInt("palMax", palMax)
        sharpRead = sp.getBoolean("sharpRead", sharpRead)
        fullTour = sp.getBoolean("fullTour", fullTour)
        showReads = sp.getBoolean("showReads", showReads)
    }

    fun save(ctx: Context) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean("saved", true)
            .putInt("palettePct", palettePct)
            .putInt("canvasPct", canvasPct)
            .putInt("scanMs", scanMs)
            .putInt("tapGapMs", tapGapMs)
            .putInt("maxTaps", maxTaps)
            .putInt("capPct", capPct)
            .putBoolean("autoPick", autoPick)
            .putFloat("picX", picX)
            .putFloat("picY", picY)
            .putString("nextWords", nextWords)
            .putBoolean("zoomSections", zoomSections)
            .putInt("zoomSteps", zoomSteps)
            .putInt("checkMax", checkMax)
            .putInt("palScrollPct", palScrollPct)
            .putInt("palMax", palMax)
            .putBoolean("sharpRead", sharpRead)
            .putBoolean("fullTour", fullTour)
            .putBoolean("showReads", showReads)
            .putInt("pictures", pictures)
            .putInt("totalTaps", totalTaps)
            .apply()
    }

    fun resetAll(ctx: Context) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().clear().apply()
        palettePct = 80; canvasPct = 12; scanMs = 500; tapGapMs = 70; maxTaps = 14; capPct = 100
        autoPick = false
        nextWords = "next, continue, new picture, new game, done, great, awesome"
        zoomSections = true; zoomSteps = 1; checkMax = 2; palScrollPct = 50; palMax = 10
        sharpRead = true; showReads = false; fullTour = false
        pictures = 0; totalTaps = 0
        screenDefaults(ctx)
    }
}
