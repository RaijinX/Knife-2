package com.example.knifebot

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged

object UiKit {
    val BG = 0xFF101418.toInt()
    val CARD = 0xFF1B222B.toInt()
    val TEXT = 0xFFFFFFFF.toInt()
    val MUTED = 0xFF9AA7B4.toInt()
    val GREEN = 0xFF2ECC71.toInt()
    val RED = 0xFFE74C3C.toInt()
    val BLUE = 0xFF3498DB.toInt()
    val PURPLE = 0xFF8E44AD.toInt()
    val GREY = 0xFF55606B.toInt()

    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()

    fun rounded(color: Int, radiusDp: Int, c: Context): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(c, radiusDp).toFloat()
        }

    fun txt(c: Context, s: String, size: Float = 14f, color: Int = TEXT, bold: Boolean = false): TextView =
        TextView(c).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    // A rounded box with a thin light edge, the look of every card.
    fun outlined(fill: Int, radiusDp: Int, c: Context): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(c, radiusDp).toFloat()
            setStroke(dp(c, 1), 0x22FFFFFF)
        }

    fun gradient(c: Context, from: Int, to: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(from, to)).apply {
            cornerRadius = dp(c, radiusDp).toFloat()
        }

    fun card(c: Context, fill: Int = CARD): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        background = outlined(fill, 20, c)
        val p = dp(c, 16)
        setPadding(p, p, p, p)
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(c, 12) }
    }

    private fun styled(c: Context, label: String, color: Int, size: Float, padV: Int): Button =
        Button(c).apply {
            text = label
            isAllCaps = false
            textSize = size
            setTextColor(Color.WHITE)
            background = rounded(color, 16, c)
            stateListAnimator = null
            setPadding(dp(c, 16), dp(c, padV), dp(c, 16), dp(c, padV))
        }

    fun button(c: Context, label: String, color: Int, onClick: () -> Unit): Button =
        styled(c, label, color, 17f, 14).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(c, 12) }
            setOnClickListener { onClick() }
        }

    fun halfButton(c: Context, label: String, color: Int, onClick: () -> Unit): Button =
        styled(c, label, color, 15f, 12).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                setMargins(dp(c, 4), 0, dp(c, 4), dp(c, 8))
            }
            setOnClickListener { onClick() }
        }

    fun pill(c: Context, label: String, color: Int, onClick: () -> Unit): Button =
        styled(c, label, color, 14f, 8).apply {
            setOnClickListener { onClick() }
        }

    fun slider(
        c: Context, parent: LinearLayout, name: String, min: Int, max: Int, initial: Int,
        suffix: String, onChange: (Int) -> Unit, onDone: () -> Unit, tintColor: Int = GREEN
    ) {
        val label = txt(c, "$name: $initial$suffix", 14f)
        label.setPadding(0, dp(c, 8), 0, 0)
        val bar = SeekBar(c)
        bar.max = max - min
        bar.progress = (initial - min).coerceIn(0, max - min)
        val tint = ColorStateList.valueOf(tintColor)
        bar.progressTintList = tint
        bar.thumbTintList = tint
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) {
                val value = v + min
                label.text = "$name: $value$suffix"
                if (fromUser) onChange(value)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) { onDone() }
        })
        parent.addView(label)
        parent.addView(bar)
    }

    fun switchRow(c: Context, parent: LinearLayout, label: String, on: Boolean, onChange: (Boolean) -> Unit) {
        val sw = Switch(c)
        sw.text = label
        sw.textSize = 15f
        sw.setTextColor(TEXT)
        sw.isChecked = on
        sw.setPadding(0, dp(c, 8), 0, dp(c, 8))
        sw.setOnCheckedChangeListener { _, v -> onChange(v) }
        parent.addView(sw)
    }

    fun edit(c: Context, parent: LinearLayout, label: String, value: String, onChange: (String) -> Unit) {
        val title = txt(c, label, 14f)
        title.setPadding(0, dp(c, 10), 0, dp(c, 4))
        parent.addView(title)
        val field = EditText(c)
        field.setText(value)
        field.setTextColor(TEXT)
        field.textSize = 14f
        field.background = rounded(0xFF263140.toInt(), 10, c)
        field.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10))
        field.minLines = 2
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        field.doAfterTextChanged { onChange(it?.toString() ?: "") }
        parent.addView(field)
    }
}
