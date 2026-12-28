package com.example.knifebot

object PopupCloser {
    private val closeList = WordList { Settings.closeWords }
    private val blockList = WordList { Settings.blockedWords }

    // every way an X close button can be read by text recognition
    private val xGlyphs = setOf(
        "x", "\u00D7", "\u2715", "\u2716", "\u2717", "\u2718", "\u2573", "\u2A09", "\u2A2F",
        "\u274C", "\u274E", "\u2297", "\u24CD", "\u24E7"
    )
    private const val ARROWS = ">\u00BB\u203A\u25B6\u25B8\u25BA\u23E9\u23ED\u279C\u27A4|"
    private val coreWords = setOf("close", "skip", "dismiss", "cancel")

    fun isXGlyph(raw: String): Boolean {
        val t = raw.trim().trim('[', ']', '(', ')', ' ').lowercase()
        return t in xGlyphs
    }

    // ">>", "> >", "»", "skip >>" parts and similar double arrow buttons
    fun isDoubleArrow(raw: String): Boolean {
        val t = raw.replace(" ", "")
        if (t.isEmpty() || t.length > 6) return false
        if (!t.all { it in ARROWS }) return false
        val n = t.count { it != '|' }
        return n >= 2 || t.contains('\u00BB') || t.contains('\u23E9') || t.contains('\u23ED')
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
