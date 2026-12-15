package com.zhang.coloroshelper.xposed

import android.content.ContentValues
import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.widget.Toast
import com.zhang.coloroshelper.config.Prefs
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Cve202510184GuardHook {
    private const val TAG = "ColorOSHelper[CVE-10184]"
    private const val RATE_LIMIT_MS = 5000L

    private val TARGET_PROVIDERS = listOf(
        "com.android.providers.telephony.PushMessageProvider",
        "com.android.providers.telephony.PushShopProvider",
        "com.android.providers.telephony.ServiceNumberProvider"
    )

    @Volatile
    private var lastNotifyTime = 0L

    fun init(lpparam: XC_LoadPackage.LoadPackageParam) {
        val cl = lpparam.classLoader
        XposedBridge.log("$TAG: initializing CVE-2025-10184 guard in ${lpparam.packageName}")

        for (className in TARGET_PROVIDERS) {
            val providerCls = runCatching {
                XposedHelpers.findClass(className, cl)
            }.onFailure {
                XposedBridge.log("$TAG: $className not found: ${it.message}")
            }.getOrNull() ?: continue

            hookProviderMethod(
                providerCls,
                "update",
                Uri::class.java,
                ContentValues::class.java,
                String::class.java,
                Array<String>::class.java,
                blockResult = 0
            )
            hookProviderMethod(
                providerCls,
                "delete",
                Uri::class.java,
                String::class.java,
                Array<String>::class.java,
                blockResult = 0
            )
            hookProviderMethod(
                providerCls,
                "insert",
                Uri::class.java,
                ContentValues::class.java,
                blockResult = null
            )
            hookProviderMethod(
                providerCls,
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

    private fun hookProviderMethod(
        providerCls: Class<*>,
        methodName: String,
        vararg paramTypes: Class<*>,
        blockResult: Any?
    ) {
        runCatching {
            XposedHelpers.findAndHookMethod(
                providerCls,
                methodName,
                *paramTypes,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!Prefs.enableCve10184Guard()) return
                        val provider = param.thisObject ?: return
                        val context = runCatching {
                            XposedHelpers.callMethod(provider, "getContext") as? Context
                        }.getOrNull() ?: return

                        if (isSystemCaller(context)) return

                        val uid = Binder.getCallingUid()
                        val pkgName = runCatching {
                            context.packageManager.getPackagesForUid(uid)?.joinToString(",")
                        }.getOrNull() ?: "uid:$uid"
                        val uriStr = (param.args.getOrNull(0) as? Uri)?.toString() ?: "null"
                        val extra = if (methodName == "update" || methodName == "insert") {
                            "values=${param.args.getOrNull(1)}"
                        } else {
                            "selection=${param.args.getOrNull(1)}"
                        }

                        XposedBridge.log("$TAG: BLOCKED $pkgName -> ${providerCls.simpleName}.$methodName uri=$uriStr $extra")
                        param.result = blockResult
                        notifyUser(context, pkgName)
                        logAttempt(context, pkgName, "${providerCls.simpleName}.$methodName", uriStr, extra)
                    }
                }
            )
            XposedBridge.log("$TAG: hooked ${providerCls.simpleName}.$methodName")
        }.onFailure {
            XposedBridge.log("$TAG: hook ${providerCls.simpleName}.$methodName skipped: ${it.message}")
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

    private fun notifyUser(context: Context, packageName: String) {
        val now = System.currentTimeMillis()
        if (now - lastNotifyTime < RATE_LIMIT_MS) return
        lastNotifyTime = now
        val message = "$packageName 利用短信漏洞 (已拦截)"
        Handler(Looper.getMainLooper()).post {
            runCatching {
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    @Synchronized
    private fun logAttempt(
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
            val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            val time = formatter.format(Date())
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
        }.onFailure {
            XposedBridge.log("$TAG: logAttempt error: ${it.message}")
        }
    }
}
