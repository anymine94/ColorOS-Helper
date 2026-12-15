package com.zhang.coloroshelper.xposed

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.PowerManager
import android.os.UserHandle
import com.zhang.coloroshelper.config.Prefs
import com.zhang.coloroshelper.quick.PowerActionReceiver
import com.zhang.coloroshelper.quick.QuickPrefs
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

object PowerKeyLegacyHook {
    private const val TAG = "ColorOSHelper[PowerKey]"

    @Volatile
    private var xPrefs: XSharedPreferences? = null

    private fun isDoublePressEnabled(): Boolean {
        return runCatching {
            var p = xPrefs
            if (p == null) {
                p = XSharedPreferences(Prefs.MODULE_PKG, QuickPrefs.NAME).apply {
                    makeWorldReadable()
                }
                xPrefs = p
            } else {
                p.reload()
            }
            p.getBoolean(QuickPrefs.DOUBLE_ENABLED, false)
        }.getOrDefault(false)
    }

    private fun getPwmContext(rule: Any?): Context? {
        if (rule == null) return null
        return runCatching {
            val pwm = XposedHelpers.getObjectField(rule, "this\$0")
            XposedHelpers.getObjectField(pwm, "mContext") as? Context
        }.getOrNull()
    }

    private fun isInteractiveAndUnlocked(c: Context?): Boolean {
        if (c == null) return false
        return runCatching {
            val pm = c.getSystemService(PowerManager::class.java)
            val km = c.getSystemService(KeyguardManager::class.java)
            pm != null && pm.isInteractive && km != null && !km.isKeyguardLocked
        }.getOrDefault(false)
    }

    fun init(lpparam: XC_LoadPackage.LoadPackageParam) {
        XposedBridge.log("$TAG: initializing PowerKeyRule hooks in system_server")
        runCatching {
            val ruleCls = XposedHelpers.findClass(
                "com.android.server.policy.PhoneWindowManager\$PowerKeyRule",
                lpparam.classLoader
            )

            XposedHelpers.findAndHookMethod(
                ruleCls,
                "getMaxMultiPressCount",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!isDoublePressEnabled()) return
                        val ctx = getPwmContext(param.thisObject)
                        if (!isInteractiveAndUnlocked(ctx)) return
                        val orig = param.result as Int
                        if (orig < 2) param.result = 2
                    }
                }
            )

            XposedHelpers.findAndHookMethod(
                ruleCls,
                "onMultiPress",
                Long::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val count = param.args[1] as Int
                        if (count != 2 || !isDoublePressEnabled()) return
                        val ctx = getPwmContext(param.thisObject)
                        if (!isInteractiveAndUnlocked(ctx)) return

                        val token = Binder.clearCallingIdentity()
                        try {
                            val i = Intent(PowerActionReceiver.ACTION_POWER_DOUBLE_PRESS).apply {
                                setPackage(Prefs.MODULE_PKG)
                                addFlags(Intent.FLAG_RECEIVER_FOREGROUND or Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                            }
                            val currentUser = UserHandle::class.java.getField("CURRENT").get(null) as UserHandle
                            ctx!!.javaClass.getMethod("sendBroadcastAsUser", Intent::class.java, UserHandle::class.java)
                                .invoke(ctx, i, currentUser)
                            XposedBridge.log("$TAG: dispatched double-press broadcast")
                            param.result = null
                        } catch (t: Throwable) {
                            XposedBridge.log("$TAG: broadcast failed: ${t.message}")
                        } finally {
                            Binder.restoreCallingIdentity(token)
                        }
                    }
                }
            )
            XposedBridge.log("$TAG: hooked PowerKeyRule successfully")
        }.onFailure {
            XposedBridge.log("$TAG: hook PowerKeyRule failed: ${it.message}")
        }
    }
}
