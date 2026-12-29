package com.example.knifebot

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout

// The fold button: shrinks the whole overlay bar to one small button and brings it back.
// While it is small the button can still be dragged anywhere.
object OverlayFold {
    // Tap = fold or unfold. Drag = move the overlay.
    fun wire(c: Context, fold: View, root: View, lp: WindowManager.LayoutParams, wm: WindowManager,
             onToggle: () -> Unit, onMoved: () -> Unit) {
        val slop = UiKit.dp(c, 8)
        fold.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0
            var sy = 0
            var tx = 0f
            var ty = 0f
            var dragging = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = lp.x; sy = lp.y; tx = e.rawX; ty = e.rawY; dragging = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - tx
                        val dy = e.rawY - ty
                        if (!dragging && (Math.abs(dx) > slop || Math.abs(dy) > slop)) dragging = true
                        if (dragging) {
                            lp.x = sx + dx.toInt()
                            lp.y = sy + dy.toInt()
                            try {
                                wm.updateViewLayout(root, lp)
                            } catch (ex: Exception) {
                            }
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (dragging) onMoved() else onToggle()
                    }
                }
                return true
            }
        })
    }

    // Shows only the fold button when folded, every button when not.
    fun apply(row: LinearLayout, fold: View, folded: Boolean) {
        for (i in 0 until row.childCount) {
            val v = row.getChildAt(i)
            if (v !== fold) v.visibility = if (folded) View.GONE else View.VISIBLE
        }
    }
}
