package com.zhang.coloroshelper.xposed

import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import com.zhang.coloroshelper.config.Prefs
import com.zhang.coloroshelper.quick.PowerActionReceiver
import com.zhang.coloroshelper.quick.QuickPrefs
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.io.File
import java.io.FileWriter
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Unified Modern Xposed API 101 entry point for ColorOS 助手:
 * 1. android (system_server): Safe PowerKey double-press hook (default OFF, preserves SOS/long-press).
 * 2. com.coloros.alarmclock: CN holiday/workday unlock + dynamic auto-sync bridge.
 * 3. com.android.providers.telephony: CVE-2025-10184 SMS vulnerability guard.
 */
class ModernModuleEntry : XposedModule() {

    companion object {
        private const val TAG = "ColorOSHelper[Modern]"
        private const val CLOCK_PKG = "com.coloros.alarmclock"
        private const val TELEPHONY_PKG = "com.android.providers.telephony"
        const val ACTION_UPDATE_POWER_CFG = "com.zhang.coloroshelper.ACTION_UPDATE_POWER_CFG"
        const val GLOBAL_KEY_POWER_DOUBLE = "coloros_helper_power_double"

        private val CN_REGION_PROPS = setOf(
            "persist.sys.oplus.region",
            "persist.sys.oppo.region",
            "persist.sys.oem.region",
            "ro.vendor.oplus.regionmark",
            "ro.boot.regionmark",
            "ro.oplus.pipeline.region"
        )

        private val CVE_PROVIDERS = listOf(
            "com.android.providers.telephony.PushMessageProvider",
            "com.android.providers.telephony.PushShopProvider",
            "com.android.providers.telephony.ServiceNumberProvider"
        )

        @Volatile
        private var lastCveNotifyTime = 0L
        private const val CVE_RATE_LIMIT_MS = 5000L
    }

    @Volatile
    private var processName: String = ""

    @Volatile
    private var quickPrefs: SharedPreferences? = null

    @Volatile
    private var helperPrefs: SharedPreferences? = null

    @Volatile
    private var cachedDoubleEnabled: Boolean? = null

    @Volatile
    private var cfgReceiverRegistered = false

    @Volatile
    private var pwmContext: Context? = null

    @Volatile
    private var loggedDoubleActive = false

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        processName = param.processName
        log(
            Log.INFO,
            TAG,
            "Loaded in $processName | ${getFrameworkName()} ${getFrameworkVersion()} (API ${getApiVersion()})"
        )
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        quickPrefs = runCatching { getRemotePreferences(QuickPrefs.NAME) }.getOrNull()
        hookPowerKey(param.classLoader)
    }

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        when (param.packageName) {
            CLOCK_PKG -> {
                helperPrefs = runCatching { getRemotePreferences(Prefs.PREFS_NAME) }.getOrNull()
                hookClock(param.defaultClassLoader)
            }
            TELEPHONY_PKG -> {
                helperPrefs = runCatching { getRemotePreferences(Prefs.PREFS_NAME) }.getOrNull()
                hookCve10184(param.defaultClassLoader)
            }
        }
    }

    // ==================== 1. PowerKey Double-Press (android) ====================

    private fun ensureConfigReceiver(ctx: Context?) {
        if (cfgReceiverRegistered || ctx == null) return
        synchronized(this) {
            if (cfgReceiverRegistered) return
            cfgReceiverRegistered = true
            runCatching {
                val appCtx = ctx.applicationContext ?: ctx
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        if (intent?.action != ACTION_UPDATE_POWER_CFG) return
                        val enabled = intent.getBooleanExtra("enabled", false)
                        cachedDoubleEnabled = enabled
                        val token = Binder.clearCallingIdentity()
                        try {
                            Settings.Global.putInt(
                                appCtx.contentResolver,
                                GLOBAL_KEY_POWER_DOUBLE,
                                if (enabled) 1 else 0
                            )
                        } catch (_: Throwable) {
                        } finally {
                            Binder.restoreCallingIdentity(token)
                        }
                        log(Log.INFO, TAG, "PowerKey config updated via broadcast: enabled=$enabled")
                    }
                }
                val filter = IntentFilter(ACTION_UPDATE_POWER_CFG)
                if (Build.VERSION.SDK_INT >= 33) {
                    appCtx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    appCtx.registerReceiver(receiver, filter)
                }
                log(Log.INFO, TAG, "Registered PowerKey config receiver in system_server")
            }.onFailure {
                cfgReceiverRegistered = false
                log(Log.WARN, TAG, "Register PowerKey config receiver failed: ${it.message}")
            }
        }
    }

    private fun isDoublePressEnabled(ctx: Context?): Boolean {
        ensureConfigReceiver(ctx)
        if (ctx != null) {
            val g = runCatching {
                Settings.Global.getInt(ctx.contentResolver, GLOBAL_KEY_POWER_DOUBLE, -1)
            }.getOrDefault(-1)
            if (g >= 0) {
                val b = (g == 1)
                cachedDoubleEnabled = b
                return b
            }
        }
        cachedDoubleEnabled?.let { return it }
        val p = quickPrefs ?: runCatching { getRemotePreferences(QuickPrefs.NAME) }.getOrNull()
            ?.also { quickPrefs = it }
        return p?.getBoolean(QuickPrefs.DOUBLE_ENABLED, false) ?: false
    }

    private fun hookPowerKey(cl: ClassLoader) {
        runCatching {
            val pwmCls = Class.forName("com.android.server.policy.PhoneWindowManager", false, cl)
            val mReady = pwmCls.getDeclaredMethod("systemReady").apply { isAccessible = true }
            hook(mReady).intercept { chain ->
                val res = chain.proceed()
                val pwm = chain.thisObject
                val ctx = runCatching {
                    findFieldRecursive(pwm?.javaClass, "mContext")?.apply { isAccessible = true }
                        ?.get(pwm) as? Context
                }.getOrNull()
                if (ctx != null) pwmContext = ctx
                ensureConfigReceiver(ctx)
                res
            }
        }.onFailure {
            log(Log.WARN, TAG, "Hook PhoneWindowManager.systemReady skipped: ${it.message}")
        }

        runCatching {
            val ruleCls = runCatching {
                Class.forName(
                    "com.android.server.policy.SinglePowerKeyMonitor\$OplusPowerKeyRule",
                    false,
                    cl
                )
            }.getOrElse {
                Class.forName(
                    "com.android.server.policy.PhoneWindowManager\$PowerKeyRule",
                    false,
                    cl
                )
            }
            val mMax = ruleCls.getDeclaredMethod("getMaxMultiPressCount").apply { isAccessible = true }
            hook(mMax).setPriority(XposedInterface.PRIORITY_DEFAULT).intercept { chain ->
                val orig = chain.proceed() as Int
                val ctx = getPwmContext(chain.thisObject)
                if (!isDoublePressEnabled(ctx)) return@intercept orig
                if (!isInteractiveAndUnlocked(ctx)) return@intercept orig
                if (!loggedDoubleActive) {
                    loggedDoubleActive = true
                    log(Log.INFO, TAG, "${ruleCls.simpleName}.getMaxMultiPressCount -> 2 (active)")
                }
                maxOf(orig, 2)
            }

            val mMulti = ruleCls.getDeclaredMethod(
                "onMultiPress",
                Long::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }
            hook(mMulti).setPriority(XposedInterface.PRIORITY_DEFAULT).intercept { chain ->
                val count = chain.getArg(1) as Int
                val ctx = getPwmContext(chain.thisObject)
                if (count != 2 || !isDoublePressEnabled(ctx)) {
                    return@intercept chain.proceed()
                }
                if (!isInteractiveAndUnlocked(ctx)) {
                    return@intercept chain.proceed()
                }
                val token = Binder.clearCallingIdentity()
                try {
                    val i = Intent(PowerActionReceiver.ACTION_POWER_DOUBLE_PRESS).apply {
                        setPackage(Prefs.MODULE_PKG)
                        addFlags(Intent.FLAG_RECEIVER_FOREGROUND or Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    }
                    val currentUser = UserHandle::class.java.getField("CURRENT").get(null) as UserHandle
                    ctx!!.javaClass.getMethod("sendBroadcastAsUser", Intent::class.java, UserHandle::class.java)
                        .invoke(ctx, i, currentUser)
                    log(Log.INFO, TAG, "Dispatched power double-press broadcast")
                    null
                } catch (t: Throwable) {
                    log(Log.WARN, TAG, "Power double-press broadcast failed", t)
                    chain.proceed()
                } finally {
                    Binder.restoreCallingIdentity(token)
                }
            }
            log(Log.INFO, TAG, "Hooked ${ruleCls.simpleName} in system_server")
        }.onFailure {
            log(Log.ERROR, TAG, "Hook PowerKeyRule failed", it)
        }
    }

    private fun getPwmContext(powerKeyRule: Any?): Context? {
        pwmContext?.let { return it }
        if (powerKeyRule == null) return null
        var cls: Class<*>? = powerKeyRule.javaClass
        while (cls != null) {
            val found = runCatching {
                val outer = cls!!.getDeclaredField("this\$0").apply { isAccessible = true }.get(powerKeyRule)
                    ?: return@runCatching null
                val directCtx = findFieldRecursive(outer.javaClass, "mContext")?.apply { isAccessible = true }
                    ?.get(outer) as? Context
                if (directCtx != null) return@runCatching directCtx
                val base = findFieldRecursive(outer.javaClass, "mBase")?.apply { isAccessible = true }
                    ?.get(outer) ?: return@runCatching null
                findFieldRecursive(base.javaClass, "mContext")?.apply { isAccessible = true }
                    ?.get(base) as? Context
            }.getOrNull()
            if (found != null) {
                pwmContext = found
                return found
            }
            cls = cls.superclass
        }
        return null
    }

    private fun findFieldRecursive(cls: Class<*>?, name: String): Field? {
        var cur = cls
        while (cur != null) {
            try {
                return cur.getDeclaredField(name)
            } catch (_: NoSuchFieldException) {
                cur = cur.superclass
            }
        }
        return null
    }

    private fun isInteractiveAndUnlocked(c: Context?): Boolean {
        if (c == null) return false
        return runCatching {
            val pm = c.getSystemService(PowerManager::class.java)
            val km = c.getSystemService(KeyguardManager::class.java)
            pm != null && pm.isInteractive && km != null && !km.isKeyguardLocked
        }.getOrDefault(false)
    }

    // ==================== 2. Clock Holiday Unlock (com.coloros.alarmclock) ====================

    private fun isClockHolidayEnabled(): Boolean {
        val p = helperPrefs ?: runCatching { getRemotePreferences(Prefs.PREFS_NAME) }.getOrNull()
            ?.also { helperPrefs = it }
        return p?.getBoolean(Prefs.KEY_CLOCK_HOLIDAY, true) ?: true
    }

    private fun hookClock(cl: ClassLoader) {
        if (!isClockHolidayEnabled()) {
            log(Log.INFO, TAG, "Clock holiday hook disabled by prefs")
            return
        }
        val isMainProcess = (processName == CLOCK_PKG)
        log(Log.INFO, TAG, "Hooking Clock ($processName)")

        // 1. ApplicationPackageManager.hasSystemFeature("oppo.version.exp") -> false
        runCatching {
            val pmCls = Class.forName("android.app.ApplicationPackageManager", false, cl)
            hookSafe(pmCls.getDeclaredMethod("hasSystemFeature", String::class.java)) { chain ->
                if (chain.getArg(0) == "oppo.version.exp") false else chain.proceed()
            }
            hookSafe(
                pmCls.getDeclaredMethod(
                    "hasSystemFeature",
                    String::class.java,
                    Int::class.javaPrimitiveType
                )
            ) { chain ->
                if (chain.getArg(0) == "oppo.version.exp") false else chain.proceed()
            }
        }

        // 2. SystemProperties.get -> CN / ""
        runCatching {
            val spCls = Class.forName("android.os.SystemProperties", false, cl)
            hookSafe(spCls.getDeclaredMethod("get", String::class.java)) { chain ->
                when (chain.getArg(0) as? String) {
                    in CN_REGION_PROPS -> "CN"
                    "ro.vendor.oplus.exp.version" -> ""
                    else -> chain.proceed()
                }
            }
            hookSafe(spCls.getDeclaredMethod("get", String::class.java, String::class.java)) { chain ->
                when (chain.getArg(0) as? String) {
                    in CN_REGION_PROPS -> "CN"
                    "ro.vendor.oplus.exp.version" -> ""
                    else -> chain.proceed()
                }
            }
        }

        // 3. Oplus Clock CN checks + defeat ART AOT inlining of f7.w.m
        runCatching {
            val cls = Class.forName("l8.b", false, cl)
            hookSafe(cls.getDeclaredMethod("b", ContentResolver::class.java, String::class.java)) { chain ->
                if (chain.getArg(1) == "com.oplus.alarmclock.inner_sales_version") true else chain.proceed()
            }
            log(Log.INFO, TAG, "Hooked l8.b.b")
        }.onFailure {
            log(Log.WARN, TAG, "Hook l8.b.b failed: ${it.message}")
        }
        runCatching {
            val cls = Class.forName("f7.f", false, cl)
            hookSafe(cls.getDeclaredMethod("g", Context::class.java)) { false }
            log(Log.INFO, TAG, "Hooked f7.f.g")
        }.onFailure {
            log(Log.WARN, TAG, "Hook f7.f.g failed: ${it.message}")
        }
        runCatching {
            val cls = Class.forName("f7.w", false, cl)
            forceClockRegionCache(cls)
            hookSafe(cls.getDeclaredMethod("m", Context::class.java)) { false }
            hookSafe(cls.getDeclaredMethod("d")) { "CN" }
            log(Log.INFO, TAG, "Hooked f7.w.m & f7.w.d")
        }.onFailure {
            log(Log.WARN, TAG, "Hook f7.w failed: ${it.message}")
        }
        runCatching {
            val q2Cls = Class.forName("t5.q2", false, cl)
            val s0Cls = Class.forName("t5.s0", false, cl)
            val mV = q2Cls.getDeclaredMethod("V", s0Cls, java.util.Calendar::class.java, String::class.java)
            deoptimize(mV)
            log(Log.INFO, TAG, "Deoptimized t5.q2.V")
            runCatching {
                val mU = q2Cls.getDeclaredMethod("U", s0Cls, String::class.java)
                deoptimize(mU)
                log(Log.INFO, TAG, "Deoptimized t5.q2.U")
            }
        }.onFailure {
            log(Log.WARN, TAG, "Deoptimize t5.q2.V failed: ${it.message}")
        }

        // 4. Main-process-only Application.onCreate -> bridge + auto-sync
        if (isMainProcess) {
            runCatching {
                val m = Application::class.java.getDeclaredMethod("onCreate").apply { isAccessible = true }
                hook(m).intercept { chain ->
                    val res = chain.proceed()
                    val app = chain.thisObject as? Application
                    if (app != null && app.packageName == CLOCK_PKG) {
                        runCatching {
                            forceClockRegionCache(Class.forName("f7.w", false, cl))
                        }
                        ClockHolidayHook.setupBridgeAndAutoPopulate(app)
                    }
                    res
                }
                log(Log.INFO, TAG, "Hooked Clock main Application.onCreate")
            }
        }
    }

    private fun forceClockRegionCache(wCls: Class<*>) {
        runCatching {
            wCls.getDeclaredField("b").apply { isAccessible = true }.setBoolean(null, true)
            wCls.getDeclaredField("c").apply { isAccessible = true }.setBoolean(null, false)
            log(Log.INFO, TAG, "Forced f7.w.b=true, f7.w.c=false")
        }.onFailure {
            log(Log.WARN, TAG, "Force f7.w cache failed: ${it.message}")
        }
    }

    // ==================== 3. CVE-2025-10184 Guard (com.android.providers.telephony) ====================

    private fun isCveGuardEnabled(): Boolean {
        val p = helperPrefs ?: runCatching { getRemotePreferences(Prefs.PREFS_NAME) }.getOrNull()
            ?.also { helperPrefs = it }
        return p?.getBoolean(Prefs.KEY_CVE_10184_GUARD, true) ?: true
    }

    private fun hookCve10184(cl: ClassLoader) {
        log(Log.INFO, TAG, "Hooking CVE-2025-10184 guard in $TELEPHONY_PKG")
        for (className in CVE_PROVIDERS) {
            val cls = runCatching { Class.forName(className, false, cl) }.getOrNull() ?: continue
            hookCveMethod(
                cls,
                "update",
                Uri::class.java,
                ContentValues::class.java,
                String::class.java,
                Array<String>::class.java,
                blockResult = 0
            )
            hookCveMethod(
                cls,
                "delete",
                Uri::class.java,
                String::class.java,
                Array<String>::class.java,
                blockResult = 0
            )
            hookCveMethod(
                cls,
                "insert",
                Uri::class.java,
                ContentValues::class.java,
                blockResult = null
            )
            hookCveMethod(
                cls,
                "query",
                Uri::class.java,
                Array<String>::class.java,
                String::class.java,
                Array<String>::class.java,
                String::class.java,
                blockResult = null
            )
        }
    }

    private fun hookCveMethod(
        cls: Class<*>,
        name: String,
        vararg params: Class<*>,
        blockResult: Any?
    ) {
        runCatching {
            val m = cls.getDeclaredMethod(name, *params).apply { isAccessible = true }
            hook(m).intercept { chain ->
                if (!isCveGuardEnabled()) return@intercept chain.proceed()
                val provider = chain.thisObject ?: return@intercept chain.proceed()
                val context = runCatching {
                    provider.javaClass.getMethod("getContext").invoke(provider) as? Context
                }.getOrNull() ?: return@intercept chain.proceed()

                if (isSystemCaller(context)) return@intercept chain.proceed()

                val uid = Binder.getCallingUid()
                val pkgName = runCatching {
                    context.packageManager.getPackagesForUid(uid)?.joinToString(",")
                }.getOrNull() ?: "uid:$uid"
                val uriStr = (chain.getArg(0) as? Uri)?.toString() ?: "null"
                val extra = if (name == "update" || name == "insert") {
                    "values=${chain.getArg(1)}"
                } else {
                    "selection=${chain.getArg(1)}"
                }

                log(Log.WARN, TAG, "CVE-2025-10184 BLOCKED $pkgName -> ${cls.simpleName}.$name uri=$uriStr $extra")
                notifyCveBlocked(context, pkgName)
                logCveAttempt(context, pkgName, "${cls.simpleName}.$name", uriStr, extra)
                blockResult
            }
            log(Log.INFO, TAG, "Hooked ${cls.simpleName}.$name")
        }
    }

    private fun isSystemCaller(context: Context): Boolean {
        val uid = Binder.getCallingUid()
        if (uid < Process.FIRST_APPLICATION_UID) return true
        return runCatching {
            val pm = context.packageManager
            val packages = pm.getPackagesForUid(uid) ?: return@runCatching false
            for (pkg in packages) {
                val appInfo = pm.getApplicationInfo(pkg, 0)
                if ((appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                    (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                ) {
                    return@runCatching true
                }
            }
            false
        }.getOrDefault(false)
    }

    private fun notifyCveBlocked(context: Context, packageName: String) {
        val now = System.currentTimeMillis()
        if (now - lastCveNotifyTime < CVE_RATE_LIMIT_MS) return
        lastCveNotifyTime = now
        Handler(Looper.getMainLooper()).post {
            runCatching {
                Toast.makeText(context, "$packageName 利用短信漏洞 (已拦截)", Toast.LENGTH_LONG).show()
            }
        }
    }

    @Synchronized
    private fun logCveAttempt(
        context: Context,
        packageName: String,
        op: String,
        uri: String,
        extra: String
    ) {
        runCatching {
            val externalDir = context.getExternalFilesDir(null) ?: return
            if (!externalDir.exists()) externalDir.mkdirs()
            val logFile = File(externalDir, "yuu.log")
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
            FileWriter(logFile, true).use { writer ->
                writer.append(time)
                    .append("  ")
                    .append(packageName)
                    .append(" [")
                    .append(op)
                    .append("], uri:")
                    .append(uri)
                    .append(", ")
                    .append(extra)
                    .append('\n')
            }
        }
    }

    private inline fun hookSafe(m: Method, crossinline fn: (XposedInterface.Chain) -> Any?) {
        runCatching {
            m.isAccessible = true
            hook(m).intercept { chain -> fn(chain) }
        }
    }
}
