package com.example.knifebot

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build

class App : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // the error screen runs in its own process, so it must not catch its own crashes
        if (Build.VERSION.SDK_INT >= 28 && Application.getProcessName().endsWith(":crash")) return
        Thread.setDefaultUncaughtExceptionHandler { _, e ->
            try {
                this@App.startActivity(Intent(this@App, CrashActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("trace", android.util.Log.getStackTraceString(e)))
            } catch (_: Throwable) {}
            Thread.sleep(500)
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }
}
