package com.example.knifebot

// Pulls the score out of the text on the game over screen.
object ScoreReader {
    private val num = Regex("\\d+")
    private val onlyNum = Regex("\\d{1,7}")

    fun parse(text: String): Int? {
        val lines = text.lines().map { it.trim() }
        for (i in lines.indices) {
            val l = lines[i].lowercase()
            val at = l.indexOf("score")
            if (at < 0) continue
            if (l.contains("best") || l.contains("high") || l.contains("top")) continue
            val same = num.find(l, at)
            if (same != null) return same.value.toIntOrNull()
            if (i + 1 < lines.size && lines[i + 1].matches(onlyNum)) return lines[i + 1].toIntOrNull()
            if (i > 0 && lines[i - 1].matches(onlyNum)) return lines[i - 1].toIntOrNull()
        }
        return null
    }
}
