package com.example.knifebot

import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView

// The smart play menu: reading scores, beating the highest score, waiting at each stage, the last resort exit button.
class SmartActivity : Activity() {
    private lateinit var root: LinearLayout

    private fun dp(v: Int) = UiKit.dp(this, v)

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
        UiKit.slider(this, card, name, min, max, value, suffix, { set(it) }, { Settings.save(this) })
    }

    private fun sw(card: LinearLayout, label: String, on: Boolean, set: (Boolean) -> Unit) {
        UiKit.switchRow(this, card, label, on) { set(it); Settings.save(this) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = UiKit.BG
        window.navigationBarColor = UiKit.BG
        if (OverlayService.instance == null) {
            Settings.load(this)
            Stats.load(this)
        }
        val s = Settings

        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(18), dp(40), dp(18), dp(24))
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(UiKit.BG)
        scroll.addView(root)
        setContentView(scroll)

        root.addView(UiKit.txt(this, "Smart play", 28f, UiKit.TEXT, true))
        val sub = UiKit.txt(this, "Every part has its own switch. Changes save by themselves.", 14f, UiKit.MUTED)
        sub.setPadding(0, 0, 0, dp(16))
        root.addView(sub)

        val read = section("Read the score",
            "Reads the score on the game over screen. If it cannot find one, the number of throws is used.")
        sw(read, "Read the score", s.readScoreOn) { s.readScoreOn = it }

        val beat = section("Beat the highest score",
            "When the score does not pass the highest one, the bot changes gap, flight time, wait, zone width and color difference by small steps. It keeps a change when the score went up, undoes it when it went down, and stops when it sets a new record.")
        sw(beat, "Change settings to beat the highest score", s.beatBestOn) { s.beatBestOn = it }
        sl(beat, "Start changing after", 1, 10, s.beatAfter, " tries") { s.beatAfter = it }

        val wait = section("Wait at each stage",
            "If it is still stuck, every stage starts with a pause. The bot reads the speed and every knife in the zone before it throws. 0 means always wait.")
        sw(wait, "Wait at the start of each stage when stuck", s.stageDelayOn) { s.stageDelayOn = it }
        sl(wait, "Start waiting after more tries", 0, 20, s.stageDelayAfter, " tries") { s.stageDelayAfter = it }
        sl(wait, "Wait time", 300, 4000, s.stageDelayMs, " ms") { s.stageDelayMs = it }

        val last = section("Last resort exit button",
            "When an ad or another app takes over the game, the bot stops throwing. The normal popup closer goes first. If the game is still not back, the bot reads the whole screen and presses the best exit button. After that it tries Back, then reopens the game.")
        sw(last, "Last resort exit button", s.lastResortOn) { s.lastResortOn = it }
        sl(last, "Wait before the last resort", 3, 30, s.lastResortSec, " sec") { s.lastResortSec = it }

        val data = section("Scores and logs", "See them under Scores and runs on the home screen.")
        data.addView(UiKit.pill(this, "Clear scores and logs", UiKit.RED) {
            Stats.clear(this)
            Coach.reset(this)
        })

        root.addView(UiKit.button(this, "Save settings", UiKit.GREEN) {
            Settings.save(this)
            android.widget.Toast.makeText(this, "Settings saved", android.widget.Toast.LENGTH_SHORT).show()
        })
        root.addView(UiKit.button(this, "Back to home", UiKit.BLUE) { finish() })
    }

    override fun onPause() {
        super.onPause()
        Settings.save(this)
    }
}
