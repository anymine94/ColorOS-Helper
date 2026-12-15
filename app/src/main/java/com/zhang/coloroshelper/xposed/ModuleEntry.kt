package com.zhang.coloroshelper.xposed

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage

class ModuleEntry : IXposedHookLoadPackage {
    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        when (lpparam.packageName) {
            "android" -> {
                XposedBridge.log("ColorOSHelper: loaded in android (system_server)")
                PowerKeyLegacyHook.init(lpparam)
            }
            "com.coloros.alarmclock" -> {
                XposedBridge.log("ColorOSHelper: loaded in com.coloros.alarmclock")
                ClockHolidayHook.init(lpparam)
            }
            "com.android.providers.telephony" -> {
                XposedBridge.log("ColorOSHelper: loaded in com.android.providers.telephony")
                Cve202510184GuardHook.init(lpparam)
            }
        }
    }
}
