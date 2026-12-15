package com.zhang.coloroshelper.config

import android.content.Context
import android.content.SharedPreferences
import de.robv.android.xposed.XSharedPreferences

object Prefs {
    const val MODULE_PKG = "com.zhang.coloroshelper"
    const val PREFS_NAME = "settings"
    const val KEY_CLOCK_HOLIDAY = "enable_clock_holiday"
    const val KEY_CVE_10184_GUARD = "enable_cve_2025_10184_guard"

    @Volatile
    private var xPrefs: XSharedPreferences? = null

    private fun getXPrefs(): XSharedPreferences {
        var prefs = xPrefs
        if (prefs == null) {
            prefs = XSharedPreferences(MODULE_PKG, PREFS_NAME).apply {
                makeWorldReadable()
            }
            xPrefs = prefs
        } else {
            prefs.reload()
        }
        return prefs
    }

    @Suppress("DEPRECATION")
    fun getAppPrefs(context: Context): SharedPreferences {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_WORLD_READABLE)
        } catch (_: SecurityException) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    fun enableClockHoliday(): Boolean =
        runCatching { getXPrefs().getBoolean(KEY_CLOCK_HOLIDAY, true) }.getOrDefault(true)

    fun enableCve10184Guard(): Boolean =
        runCatching { getXPrefs().getBoolean(KEY_CVE_10184_GUARD, true) }.getOrDefault(true)
}
