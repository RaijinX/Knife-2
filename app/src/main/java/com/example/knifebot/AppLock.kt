package com.example.knifebot

import android.content.Context
import android.content.Intent

// Keeps the screen on one app. TapService watches for app switches and brings the locked app back.
object AppLock {
    @Volatile
    var lockedPkg: String? = null

    val isOn: Boolean
        get() = lockedPkg != null

    fun lockTo(pkg: String) {
        lockedPkg = pkg
    }

    fun unlock() {
        lockedPkg = null
    }

    fun labelOf(ctx: Context, pkg: String): String {
        return try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
    }

    // Every app with a launcher icon except this one, sorted by name. Pairs of (package, name).
    fun installedApps(ctx: Context): List<Pair<String, String>> {
        val pm = ctx.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(main, 0)
            .map { Pair(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.first != ctx.packageName }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
    }
}
