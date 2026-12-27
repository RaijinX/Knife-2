package com.example.knifebot

object PopupCloser {
    private val closeList = WordList { Settings.closeWords }
    private val blockList = WordList { Settings.blockedWords }
    private val xGlyphs = setOf("x", "X", "\u00D7", "\u2715", "\u2716", "\u2717")

    fun isXGlyph(raw: String) = raw.trim() in xGlyphs

    fun isBlocked(raw: String): Boolean {
        val t = raw.trim().lowercase()
        val parts = t.split(" ", ",", ".", "!")
        return blockList.items().any { if (it.contains(' ')) t.contains(it) else it in parts }
    }

    fun isCloseText(raw: String): Boolean {
        val t = raw.trim().lowercase()
        if (t.isEmpty() || t.length > 20) return false
        if (isBlocked(t)) return false
        return t in closeList.items() || t.startsWith("skip") || t.startsWith("close")
    }
}
