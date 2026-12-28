package com.example.knifebot

// Waits before an ad or pop-up is closed. The wait starts when the ad is first seen, and it lasts until the
// set time has passed AND any countdown on the screen (Skip in 5, Reward in 0:12, a timer, a number in a corner)
// is over. Both bots use it. The wait never lasts more than 40 seconds.
object AdWatch {
    private var since = 0L          // when this ad was first seen, 0 = no ad
    private var lastSeen = 0L
    private var lastCountdown = 0L

    private val keyword = Regex("(?i)\\b(skip|close|reward|continue|resume|ends?|ad|video|wait|unlock|claim)\\b")
    private val timer = Regex("\\b\\d{1,2}:\\d{2}\\b")
    private val secs = Regex("(?i)\\b\\d{1,3}\\s*(s|sec|secs|seconds)\\b")
    private val inN = Regex("(?i)\\b(in|after|wait|left|remaining)\\s*\\d{1,3}\\b")
    private val keyNum = Regex("(?i)\\b(skip|close|reward|continue)\\W{0,3}\\d{1,3}\\b")
    private val loneDigit = Regex("\\d{1,2}")

    private fun expire(now: Long) {
        if (since != 0L && now - lastSeen > 4000) {
            since = 0L
            lastCountdown = 0L
        }
    }

    // Something that looks like an ad or pop-up is on screen.
    fun signal(now: Long) {
        expire(now)
        if (since == 0L) since = now
        lastSeen = now
    }

    // Reads the text lines of a screen read, as (text, x, y) in screen pixels, looking for countdowns.
    fun scan(lines: List<Triple<String, Float, Float>>, w: Float, h: Float, now: Long) {
        expire(now)
        for (l in lines) {
            val t = l.first.trim()
            if (t.isEmpty()) continue
            val withWords = keyword.containsMatchIn(t) &&
                (timer.containsMatchIn(t) || secs.containsMatchIn(t) || inN.containsMatchIn(t) || keyNum.containsMatchIn(t))
            if (withWords) {
                signal(now)
                lastCountdown = now
            } else if (since != 0L) {
                val pure = timer.matches(t) || secs.matches(t)
                val corner = loneDigit.matches(t) && l.third < h * 0.25f && (l.second < w * 0.25f || l.second > w * 0.75f)
                if (pure || corner) {
                    lastCountdown = now
                    lastSeen = now
                }
            }
        }
    }

    fun countingDown(now: Long): Boolean {
        expire(now)
        return Settings.adCountdown && since != 0L && now - lastCountdown < 1200
    }

    // True when it is time to close the ad: the wait is over and no countdown is running.
    fun ready(now: Long): Boolean {
        expire(now)
        if (since == 0L) return true
        if (now - since > 40000) return true
        return now - since >= Settings.adWaitSec * 1000L && !countingDown(now)
    }

    // An ad is on screen and it is not time to close it yet.
    fun holding(now: Long): Boolean {
        expire(now)
        return since != 0L && !ready(now)
    }

    fun describe(now: Long): String {
        if (!holding(now)) return ""
        if (countingDown(now)) return "Ad countdown running, waiting for it to end"
        val left = ((Settings.adWaitSec * 1000L - (now - since)) / 1000L + 1).coerceAtLeast(1)
        return "Ad or pop-up seen, waiting $left s"
    }
}
