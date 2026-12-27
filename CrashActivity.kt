package com.example.knifebot

import android.app.Activity
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView

class CrashActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val msg = "Knife Bot crashed. Press and hold the text below, choose Select all, then Copy, and send it to Claude.\n\n" +
            (intent.getStringExtra("trace") ?: "No error text was saved.")
        val tv = TextView(this).apply {
            text = msg; textSize = 12f; setTextIsSelectable(true); setPadding(30, 80, 30, 30)
        }
        setContentView(ScrollView(this).apply { addView(tv) })
    }
}
