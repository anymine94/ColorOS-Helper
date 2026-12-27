package com.zhang.coloroshelper.xposed

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import com.zhang.coloroshelper.clock.HolidayData
import com.zhang.coloroshelper.config.Prefs
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.util.TreeMap
import kotlin.concurrent.thread

object ClockHolidayHook {
    private const val TAG = "ColorOSHelper[Clock]"
    private val HOLIDAY_URI: Uri =
        Uri.parse("content://com.coloros.alarmclock.alarmclock/alarm_holiday")

    private val cnRegionProps = setOf(
        "persist.sys.oplus.region",
        "persist.sys.oppo.region",
        "persist.sys.oem.region",
        "ro.vendor.oplus.regionmark",
        "ro.boot.regionmark",
        "ro.oplus.pipeline.region"
    )

    @Volatile
    private var receiverRegistered = false
    private val syncLock = Any()

    fun init(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (!Prefs.enableClockHoliday()) {
            XposedBridge.log("$TAG: disabled by user prefs")
            return
        }
        val cl = lpparam.classLoader
        val isMainProcess = (lpparam.processName == "com.coloros.alarmclock")
        XposedBridge.log("$TAG: initializing hooks for ${lpparam.processName}")

        // 1. Hide oppo.version.exp system feature
        runCatching {
            val pmClass = XposedHelpers.findClass("android.app.ApplicationPackageManager", cl)
            val hookExp = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val feature = param.args[0] as? String
                    if (feature == "oppo.version.exp") {
                        param.result = false
                    }
                }
            }
            XposedHelpers.findAndHookMethod(pmClass, "hasSystemFeature", String::class.java, hookExp)
            XposedHelpers.findAndHookMethod(
                pmClass,
                "hasSystemFeature",
                String::class.java,
                Int::class.javaPrimitiveType,
                hookExp
            )
        }.onFailure { XposedBridge.log("$TAG: hook ApplicationPackageManager failed: $it") }

        // 2. Spoof SystemProperties region -> CN, exp.version -> ""
        runCatching {
            val spClass = XposedHelpers.findClass("android.os.SystemProperties", cl)
            val spHook = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val key = param.args[0] as? String ?: return
                    when {
                        key in cnRegionProps -> param.result = "CN"
                        key == "ro.vendor.oplus.exp.version" -> param.result = ""
                    }
                }
            }
            XposedHelpers.findAndHookMethod(spClass, "get", String::class.java, spHook)
            XposedHelpers.findAndHookMethod(
                spClass,
                "get",
                String::class.java,
                String::class.java,
                spHook
            )
        }.onFailure { XposedBridge.log("$TAG: hook SystemProperties failed: $it") }

        // 3. Spoof AppFeature helper l8.b.b(ContentResolver, "com.oplus.alarmclock.inner_sales_version") -> true
        runCatching {
            XposedHelpers.findAndHookMethod(
                "l8.b",
                cl,
                "b",
                ContentResolver::class.java,
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (param.args[1] == "com.oplus.alarmclock.inner_sales_version") {
                            param.result = true
                        }
                    }
                }
            )
            XposedBridge.log("$TAG: hooked l8.b.b")
        }.onFailure { XposedBridge.log("$TAG: hook l8.b.b skipped/failed: ${it.message}") }

        // 4. Direct hooks on ColorOS 15 Clock obfuscated region / exp checks
        hookClockMethod(cl, "f7.f", "g", Context::class.java, XC_MethodReplacement.returnConstant(false))
        hookClockMethod(cl, "f7.w", "m", Context::class.java, XC_MethodReplacement.returnConstant(false))
        hookClockMethod(cl, "f7.w", "d", XC_MethodReplacement.returnConstant("CN"))
        runCatching {
            val wCls = XposedHelpers.findClass("f7.w", cl)
            XposedHelpers.setStaticBooleanField(wCls, "b", true)
            XposedHelpers.setStaticBooleanField(wCls, "c", false)
            XposedBridge.log("$TAG: forced f7.w.b=true, f7.w.c=false")
        }.onFailure {
            XposedBridge.log("$TAG: force f7.w cache failed: ${it.message}")
        }

        // 5. Hook Application.onCreate ONLY in main process to register sync bridge & auto-sync
        if (isMainProcess) {
            runCatching {
                XposedHelpers.findAndHookMethod(
                    Application::class.java,
                    "onCreate",
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val app = param.thisObject as? Application ?: return
                            if (app.packageName != "com.coloros.alarmclock") return
                            setupBridgeAndAutoPopulate(app)
                        }
                    }
                )
            }.onFailure { XposedBridge.log("$TAG: hook Application.onCreate failed: $it") }
        }
    }

    internal fun setupBridgeAndAutoPopulate(app: Application) {
        if (!receiverRegistered) {
            receiverRegistered = true
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent == null) return
                    val reqId = intent.getStringExtra(HolidayData.EXTRA_REQUEST_ID) ?: return
                    val action = intent.action ?: return
                    val json = intent.getStringExtra(HolidayData.EXTRA_HOLIDAYS_JSON)
                    thread {
                        val (ok, msg) = when (action) {
                            HolidayData.ACTION_QUERY_HOLIDAY -> queryHolidaysViaResolver(app)
                            HolidayData.ACTION_SYNC_HOLIDAY -> {
                                if (json.isNullOrEmpty()) {
                                    false to "未收到节假日 JSON 数据"
                                } else {
                                    syncHolidaysViaResolver(app, HolidayData.fromJsonArrayString(json))
                                }
                            }
                            else -> false to "未知指令"
                        }
                        val reply = Intent(HolidayData.ACTION_HOLIDAY_RESULT).apply {
                            setPackage(Prefs.MODULE_PKG)
                            putExtra(HolidayData.EXTRA_REQUEST_ID, reqId)
                            putExtra(HolidayData.EXTRA_SUCCESS, ok)
                            putExtra(HolidayData.EXTRA_MESSAGE, msg)
                        }
                        app.sendBroadcast(reply)
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(HolidayData.ACTION_QUERY_HOLIDAY)
                addAction(HolidayData.ACTION_SYNC_HOLIDAY)
            }
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                app.registerReceiver(receiver, filter)
            }
            XposedBridge.log("$TAG: registered holiday bridge BroadcastReceiver (main process)")
        }

        // Auto-check currentYear and currentYear + 1: populate if missing or repair if duplicated
        thread {
            runCatching {
                val targetYears = HolidayData.getTargetSyncYears()
                val toSync = mutableListOf<HolidayData.HolidayEntry>()
                for (year in targetYears) {
                    val yearStr = year.toString()
                    var totalCount = 0
                    val distinctDays = HashSet<String>()
                    app.contentResolver.query(
                        HOLIDAY_URI,
                        arrayOf("year_day"),
                        "year = ?",
                        arrayOf(yearStr),
                        null
                    )?.use { c ->
                        totalCount = c.count
                        while (c.moveToNext()) {
                            c.getString(0)?.let { distinctDays.add(it) }
                        }
                    }
                    val needsSync = (totalCount == 0) || (totalCount > distinctDays.size)
                    if (needsSync) {
                        val online = HolidayData.fetchOnlineYear(year)
                        if (online.isNotEmpty()) {
                            toSync.addAll(online)
                        } else if (year == 2026) {
                            toSync.addAll(HolidayData.getBuiltin2026Entries())
                        }
                    }
                }
                if (toSync.isNotEmpty()) {
                    val (ok, msg) = syncHolidaysViaResolver(app, toSync)
                    XposedBridge.log("$TAG: auto-sync $targetYears -> ok=$ok, $msg")
                }
            }.onFailure {
                XposedBridge.log("$TAG: auto-sync failed: ${it.message}")
            }
        }
    }

    private fun queryHolidaysViaResolver(context: Context): Pair<Boolean, String> {
        return runCatching {
            val counts = TreeMap<String, Int>()
            context.contentResolver.query(
                HOLIDAY_URI,
                arrayOf("year"),
                null,
                null,
                null
            )?.use { c ->
                while (c.moveToNext()) {
                    val y = c.getString(0) ?: continue
                    counts[y] = (counts[y] ?: 0) + 1
                }
            }
            val sb = StringBuilder("时钟进程直连成功 (ContentProvider)\n年份统计 (年: 条数):")
            if (counts.isEmpty()) {
                sb.append("\n  (alarm_holiday 表为空)")
            } else {
                for ((y, cnt) in counts) {
                    sb.append("\n  ${y}年: $cnt 条")
                }
            }
            true to sb.toString()
        }.getOrElse {
            false to "查询时钟 ContentProvider 失败: ${it.message}"
        }
    }

    private fun syncHolidaysViaResolver(
        context: Context,
        entries: List<HolidayData.HolidayEntry>
    ): Pair<Boolean, String> = synchronized(syncLock) {
        val deduped = entries.distinctBy { it.year to it.yearDayZeroBased }
        return@synchronized runCatching {
            val resolver = context.contentResolver
            val yearsToReplace = deduped.map { it.year }.distinct()
            for (y in yearsToReplace) {
                resolver.delete(HOLIDAY_URI, "year = ?", arrayOf(y))
            }
            val valuesArray = deduped.map { e ->
                ContentValues().apply {
                    put("year", e.year)
                    put("year_day", e.yearDayZeroBased)
                    put("location", "3")
                    put("color_type", e.colorType)
                    put("sign_title", e.signTitle)
                }
            }.toTypedArray()
            val inserted = resolver.bulkInsert(HOLIDAY_URI, valuesArray)
            resolver.notifyChange(HOLIDAY_URI, null)
            true to "同步成功！已通过时钟内置接口写入 $inserted 条记录"
        }.getOrElse {
            false to "写入时钟 ContentProvider 失败: ${it.message}"
        }
    }

    private fun hookClockMethod(
        cl: ClassLoader,
        className: String,
        methodName: String,
        vararg paramsAndCallback: Any
    ) {
        runCatching {
            XposedHelpers.findAndHookMethod(className, cl, methodName, *paramsAndCallback)
            XposedBridge.log("$TAG: hooked $className.$methodName")
        }.onFailure {
            XposedBridge.log("$TAG: hook $className.$methodName skipped/failed: ${it.message}")
        }
    }
}
