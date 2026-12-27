package com.example.knifebot

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.cos
import kotlin.math.sin

// A small picture for the "line up the ring" step.
class RingDemoView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(cv: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) * 0.34f

        p.style = Paint.Style.FILL
        p.color = 0xFF6D4C41.toInt()
        cv.drawCircle(cx, cy, r * 0.8f, p)

        p.style = Paint.Style.STROKE
        p.strokeWidth = 6f
        p.color = 0xFFEEEEEE.toInt()
        for (deg in intArrayOf(15, 140, 200, 305)) {
            val a = Math.toRadians(deg.toDouble())
            cv.drawLine(
                (cx + cos(a) * r * 0.8f).toFloat(), (cy + sin(a) * r * 0.8f).toFloat(),
                (cx + cos(a) * r * 1.2f).toFloat(), (cy + sin(a) * r * 1.2f).toFloat(), p
            )
        }

        p.strokeWidth = 4f
        p.color = 0xFFFF0000.toInt()
        cv.drawCircle(cx, cy, r, p)

        p.strokeWidth = 14f
        p.color = UiKit.GREEN
        cv.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), 65f, 50f, false, p)

        p.style = Paint.Style.FILL
        p.textSize = 30f
        p.color = UiKit.TEXT
        val label = "next knife lands here"
        cv.drawText(label, cx - p.measureText(label) / 2f, cy + r + 52f, p)
    }
}

class TutorialActivity : Activity() {
    private class Page(val title: String, val body: String, val diagram: Boolean = false)

    private val pages = listOf(
        Page("Welcome",
            "Knife Bot plays knife throwing games for you.\n\n" +
            "It watches the screen, finds a clear gap in the spinning target, and taps to throw. " +
            "It can also close popups and tune itself as it plays.\n\n" +
            "This tour takes about a minute. You can open it again any time from the home screen."),
        Page("Allow two things",
            "On the home screen, the Setup card has two dots.\n\n" +
            "1. Tap Allow next to Draw over other apps and switch it on.\n" +
            "2. Tap Turn on next to Accessibility, find Knife Bot in the list, and switch it on.\n\n" +
            "Android shows a warning for the second one. The app uses it only to tap the screen for you.\n\n" +
            "Come back to the app. When both dots are green, you are ready."),
        Page("Start the overlay",
            "Tap the big Start bot button.\n\n" +
            "Android asks to record your screen. Tap Start now. The bot needs this to see the game.\n\n" +
            "Three buttons now float over every app: MOVE, GO and MENU."),
        Page("Open your game",
            "Press the Home button and open your knife game. Start a level.\n\n" +
            "The floating buttons stay on top. Drag the MOVE button to put them somewhere that does not cover the target."),
        Page("Line up the ring",
            "Tap MENU. A red ring and a green arc appear on the screen.\n\n" +
            "Use Ring X, Ring Y and Ring size until the red ring runs through the handles of the knives stuck in the target.\n\n" +
            "The green arc at the bottom is where your next knife lands. The bot only taps when that arc is clear of knives.",
            true),
        Page("Set the tap spot",
            "Still in the menu:\n\n" +
            "\u2022 Set Tap X and Tap Y to the spot where you tap to throw a knife.\n" +
            "\u2022 Set Knife brightness so only knives are brighter than the background at the ring.\n" +
            "\u2022 If your knives are darker than the background, switch on Knives are dark."),
        Page("Press GO",
            "Close the menu by tapping MENU again, then tap GO. The bot starts playing.\n\n" +
            "Tap STOP any time to pause it.\n\n" +
            "To shut everything down, open Knife Bot and tap Stop bot."),
        Page("Popups and auto-tune",
            "Close popups taps buttons that say Skip, Close or No thanks. It never taps the words on the blocked list, like Buy or Install.\n\n" +
            "Auto-tune watches for the game over screen and slowly adjusts the safety gap, lookahead and cooldown. It remembers what it learns.\n\n" +
            "Auto restart taps Retry or Play again after a loss."),
        Page("Make it yours",
            "Open Settings from the home screen to change:\n\n" +
            "\u2022 Speed, safety gap and cooldown\n" +
            "\u2022 The area the bot watches\n" +
            "\u2022 The word lists for popups and game over\n" +
            "\u2022 The overlay size, opacity and corner\n\n" +
            "Everything saves by itself. Reset to defaults is at the bottom of Settings."),
        Page("If something goes wrong",
            "\u2022 Taps too early or too late: change Cooldown or Lookahead.\n" +
            "\u2022 Hits other knives: raise Safety gap.\n" +
            "\u2022 Taps the wrong place: set Tap X and Tap Y again.\n" +
            "\u2022 Nothing happens: check that both dots on the home screen are green and the overlay says STOP, not GO.\n" +
            "\u2022 A popup stays open: its X may be too small to read. Close it yourself.\n\n" +
            "Some games ban bots. Use it at your own risk.")
    )

    private var index = 0
    private lateinit var counterView: TextView
    private lateinit var titleView: TextView
    private lateinit var bodyView: TextView
    private lateinit var diagramView: RingDemoView
    private lateinit var backBtn: Button
    private lateinit var nextBtn: Button

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = UiKit.BG
        window.navigationBarColor = UiKit.BG
        val pad = UiKit.dp(this, 22)

        counterView = UiKit.txt(this, "", 13f, UiKit.MUTED)
        titleView = UiKit.txt(this, "", 26f, UiKit.TEXT, true)
        titleView.setPadding(0, UiKit.dp(this, 4), 0, UiKit.dp(this, 8))
        bodyView = UiKit.txt(this, "", 17f, UiKit.TEXT)
        bodyView.setLineSpacing(0f, 1.25f)
        bodyView.setPadding(0, UiKit.dp(this, 12), 0, 0)
        diagramView = RingDemoView(this)

        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(pad, pad * 2, pad, pad)
        content.addView(counterView)
        content.addView(titleView)
        content.addView(diagramView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiKit.dp(this, 210)))
        content.addView(bodyView)

        val scroll = ScrollView(this)
        scroll.addView(content)

        backBtn = UiKit.halfButton(this, "Back", UiKit.GREY) {
            if (index > 0) { index--; show() }
        }
        nextBtn = UiKit.halfButton(this, "Next", UiKit.GREEN) {
            if (index < pages.size - 1) { index++; show() } else finish()
        }
        val nav = LinearLayout(this)
        nav.setPadding(pad, 0, pad, pad)
        nav.addView(backBtn)
        nav.addView(nextBtn)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(UiKit.BG)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(nav)
        setContentView(root)
        show()
    }

    private fun show() {
        val p = pages[index]
        counterView.text = "Step ${index + 1} of ${pages.size}"
        titleView.text = p.title
        bodyView.text = p.body
        diagramView.visibility = if (p.diagram) View.VISIBLE else View.GONE
        backBtn.visibility = if (index == 0) View.INVISIBLE else View.VISIBLE
        nextBtn.text = if (index == pages.size - 1) "Done" else "Next"
    }
}
