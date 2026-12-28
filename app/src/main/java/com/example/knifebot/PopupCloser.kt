package com.example.knifebot

object PopupCloser {
    private val closeList = WordList { Settings.closeWords }
    private val blockList = WordList { Settings.blockedWords }

    // every way an X close button can be read by text recognition
    private val xGlyphs = setOf(
        "x", "\u00D7", "\u2715", "\u2716", "\u2717", "\u2718", "\u2573", "\u2A09", "\u2A2F",
        "\u274C", "\u274E", "\u2297", "\u24CD", "\u24E7"
    )
    private const val ARROWS_ONLY = ">\u00BB\u203A\u25B6\u25B8\u25BA\u25B7\u23E9\u23ED\u23F5\u279C\u27A4"
    private const val BARS = "|\u2502\u2503\u23F8"
    private val coreWords = setOf("close", "skip", "dismiss", "cancel")

    fun isXGlyph(raw: String): Boolean {
        val t = raw.trim().trim('[', ']', '(', ')', ' ').lowercase()
        return t in xGlyphs
    }

    // Skip-style arrows in any mix: >>  >|  |>  >>|  |>>  \u00BB  \u25B6\u25B6  \u23ED ...
    // Text recognition often reads the bar as I, l, 1 or !, so those count as a bar next to an arrow.
    fun isDoubleArrow(raw: String): Boolean {
        val t = raw.replace(" ", "")
        if (t.isEmpty() || t.length > 6) return false
        val arrows = t.count { it in ARROWS_ONLY }
        if (arrows == 0) return false
        val ok = t.all { it in ARROWS_ONLY || it in BARS || it in "Iil1!" }
        if (!ok) return false
        if (t.contains('\u00BB') || t.contains('\u23E9') || t.contains('\u23ED')) return true
        val bars = t.count { it in BARS || it in "Iil1!" }
        return arrows >= 2 || (arrows == 1 && bars >= 1)
    }

    fun isBlocked(raw: String): Boolean {
        val t = raw.trim().lowercase()
        val parts = t.split(" ", ",", ".", "!")
        return blockList.items().any { if (it.contains(' ')) t.contains(it) else it in parts }
    }

    fun isCloseText(raw: String): Boolean {
        val t = raw.trim().lowercase()
        if (t.isEmpty() || t.length > 25) return false
        if (isBlocked(t)) return false
        if (isXGlyph(t) || isDoubleArrow(t)) return true
        if (t in closeList.items()) return true
        val words = t.split(" ", ",", ".", "!", ">", "\u00BB", "|").filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        if (words.size <= 4 && words[0] in coreWords) return true
        return words.size <= 3 && words.any { it in coreWords }
    }
}
