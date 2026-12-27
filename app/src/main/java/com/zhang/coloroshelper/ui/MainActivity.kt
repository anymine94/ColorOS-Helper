package com.zhang.coloroshelper.ui

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch
import com.zhang.coloroshelper.R
import com.zhang.coloroshelper.clock.HolidayDbHelper
import com.zhang.coloroshelper.config.Prefs
import com.zhang.coloroshelper.display.ScreenSwitchHelper
import com.zhang.coloroshelper.display.ScreenSwitchTile
import com.zhang.coloroshelper.installer.ApksInstallerActivity
import com.zhang.coloroshelper.quick.CircleTile
import com.zhang.coloroshelper.quick.CircleTriggerEngine
import com.zhang.coloroshelper.quick.QuickPrefs
import com.zhang.coloroshelper.quick.QuickSettingsActivity
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.io.File
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var tvHolidayDbStatus: TextView
    private lateinit var btnSyncHolidays: Button
    private lateinit var tvCveLogStatus: TextView
    private lateinit var tvScreenSwitchStatus: TextView

    @Volatile
    private var xposedService: XposedService? = null

    companion object {
        private const val CVE_LOG_PATH =
            "/storage/emulated/0/Android/data/com.android.providers.telephony/files/yuu.log"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val swClockHoliday = findViewById<MaterialSwitch>(R.id.swClockHoliday)
        val swCveGuard = findViewById<MaterialSwitch>(R.id.swCveGuard)
        val btnRefreshDb = findViewById<Button>(R.id.btnRefreshDb)
        val btnOpenClock = findViewById<Button>(R.id.btnOpenClock)
        val btnViewCveLog = findViewById<Button>(R.id.btnViewCveLog)
        val btnOpenQuickAssistant = findViewById<Button>(R.id.btnOpenQuickAssistant)
        val btnTestCircleSearch = findViewById<Button>(R.id.btnTestCircleSearch)
        val btnAddCircleTile = findViewById<Button>(R.id.btnAddCircleTile)
        val btnOpenApksInstaller = findViewById<Button>(R.id.btnOpenApksInstaller)
        val swCircleLauncherIcon = findViewById<MaterialSwitch>(R.id.swCircleLauncherIcon)

        tvHolidayDbStatus = findViewById(R.id.tvHolidayDbStatus)
        btnSyncHolidays = findViewById(R.id.btnSyncHolidays)
        tvCveLogStatus = findViewById(R.id.tvCveLogStatus)
        tvScreenSwitchStatus = findViewById(R.id.tvScreenSwitchStatus)

        val btnToggleOuterScreen = findViewById<Button>(R.id.btnToggleOuterScreen)
        val btnForceOuter = findViewById<Button>(R.id.btnForceOuter)
        val btnForceInner = findViewById<Button>(R.id.btnForceInner)
        val btnResetScreenAuto = findViewById<Button>(R.id.btnResetScreenAuto)
        val btnAddScreenSwitchTile = findViewById<Button>(R.id.btnAddScreenSwitchTile)

        val prefs = Prefs.getAppPrefs(this)
        swClockHoliday.isChecked = prefs.getBoolean(Prefs.KEY_CLOCK_HOLIDAY, true)
        swClockHoliday.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(Prefs.KEY_CLOCK_HOLIDAY, checked).apply()
            syncSettingsToRemote()
        }

        swCveGuard.isChecked = prefs.getBoolean(Prefs.KEY_CVE_10184_GUARD, true)
        swCveGuard.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(Prefs.KEY_CVE_10184_GUARD, checked).apply()
            syncSettingsToRemote()
        }

        btnRefreshDb.setOnClickListener { refreshHolidayDbStatus() }
        btnSyncHolidays.setOnClickListener { syncHolidaysNow() }
        btnOpenClock.setOnClickListener {
            val launch = packageManager.getLaunchIntentForPackage("com.coloros.alarmclock")
            if (launch != null) {
                startActivity(launch)
            } else {
                Toast.makeText(this, "未找到系统时钟", Toast.LENGTH_SHORT).show()
            }
        }
        btnViewCveLog.setOnClickListener { refreshCveLog() }

        btnOpenQuickAssistant.setOnClickListener {
            startActivity(Intent(this, QuickSettingsActivity::class.java))
        }
        btnTestCircleSearch.setOnClickListener {
            val res = CircleTriggerEngine.trigger(
                this,
                QuickPrefs.vibrate(this),
                QuickPrefs.allowMictsFallback(this)
            )
            Toast.makeText(this, "圈搜结果 [${res.mode}]: ${res.detail}", Toast.LENGTH_SHORT).show()
        }
        btnAddCircleTile.setOnClickListener { addCircleTile() }
        btnOpenApksInstaller.setOnClickListener {
            startActivity(Intent(this, ApksInstallerActivity::class.java))
        }

        val circleAlias = ComponentName(this, "com.zhang.coloroshelper.quick.CircleLauncherAlias")
        swCircleLauncherIcon.isChecked =
            packageManager.getComponentEnabledSetting(circleAlias) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        swCircleLauncherIcon.setOnCheckedChangeListener { _, checked ->
            packageManager.setComponentEnabledSetting(
                circleAlias,
                if (checked) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
            Toast.makeText(
                this,
                if (checked) "已恢复独立「圈定即搜」桌面/侧边栏图标" else "已隐藏独立「圈定即搜」图标，仅保留 ColorOS 助手",
                Toast.LENGTH_SHORT
            ).show()
        }

        registerXposedService()
        refreshHolidayDbStatus()
        refreshCveLog()
        refreshScreenState()

        btnToggleOuterScreen.setOnClickListener { runScreenSwitch { ScreenSwitchHelper.toggleOuterScreen() } }
        btnForceOuter.setOnClickListener { runScreenSwitch { ScreenSwitchHelper.forceOuterScreen() } }
        btnForceInner.setOnClickListener { runScreenSwitch { ScreenSwitchHelper.forceInnerScreen() } }
        btnResetScreenAuto.setOnClickListener { runScreenSwitch { ScreenSwitchHelper.resetAuto() } }
        btnAddScreenSwitchTile.setOnClickListener { addScreenSwitchTile() }
    }

    override fun onResume() {
        super.onResume()
        refreshScreenState()
    }

    private fun refreshScreenState() {
        thread {
            val state = ScreenSwitchHelper.queryState()
            runOnUiThread {
                tvScreenSwitchStatus.text = state.summary
            }
        }
    }

    private fun runScreenSwitch(action: () -> Pair<Boolean, String>) {
        thread {
            val (_, msg) = action()
            val state = ScreenSwitchHelper.queryState()
            runOnUiThread {
                tvScreenSwitchStatus.text = state.summary
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun addScreenSwitchTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            val s = getSystemService(StatusBarManager::class.java)
            if (s != null) {
                runCatching {
                    s.requestAddTileService(
                        ComponentName(this, ScreenSwitchTile::class.java),
                        "内外屏切换",
                        Icon.createWithResource(this, R.drawable.ic_screen_switch),
                        mainExecutor
                    ) { r ->
                        Toast.makeText(this, "磁贴添加结果代码: $r", Toast.LENGTH_SHORT).show()
                    }
                    return
                }
            }
        }
        Toast.makeText(this, "请下拉状态栏，在编辑磁贴中手动添加「内外屏切换」", Toast.LENGTH_LONG).show()
    }

    private fun registerXposedService() {
        runCatching {
            XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
                override fun onServiceBind(service: XposedService) {
                    xposedService = service
                    syncSettingsToRemote()
                }

                override fun onServiceDied(service: XposedService) {
                    xposedService = null
                }
            })
        }
    }

    private fun syncSettingsToRemote() {
        val svc = xposedService ?: return
        runCatching {
            val local = Prefs.getAppPrefs(this)
            svc.getRemotePreferences(Prefs.PREFS_NAME)?.edit()
                ?.putBoolean(Prefs.KEY_CLOCK_HOLIDAY, local.getBoolean(Prefs.KEY_CLOCK_HOLIDAY, true))
                ?.putBoolean(Prefs.KEY_CVE_10184_GUARD, local.getBoolean(Prefs.KEY_CVE_10184_GUARD, true))
                ?.apply()
        }
    }

    private fun addCircleTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            val s = getSystemService(StatusBarManager::class.java)
            if (s != null) {
                runCatching {
                    s.requestAddTileService(
                        ComponentName(this, CircleTile::class.java),
                        "圈定即搜",
                        Icon.createWithResource(this, R.drawable.ic_search),
                        mainExecutor
                    ) { r ->
                        Toast.makeText(this, "磁贴添加结果代码: $r", Toast.LENGTH_SHORT).show()
                    }
                    return
                }
            }
        }
        Toast.makeText(this, "请下拉状态栏，在编辑磁贴中手动添加「圈定即搜」", Toast.LENGTH_LONG).show()
    }

    private fun refreshHolidayDbStatus() {
        tvHolidayDbStatus.text = "正在查询时钟节假日数据库..."
        thread {
            val status = HolidayDbHelper.queryClockDbStatus(this)
            runOnUiThread {
                tvHolidayDbStatus.text = status
            }
        }
    }

    private fun syncHolidaysNow() {
        btnSyncHolidays.isEnabled = false
        tvHolidayDbStatus.text = "正在自动拉取最新及补全缺失年份的节假日数据..."
        thread {
            val res = HolidayDbHelper.syncHolidays(this)
            val dbStatus = HolidayDbHelper.queryClockDbStatus(this)
            runOnUiThread {
                btnSyncHolidays.isEnabled = true
                tvHolidayDbStatus.text = "${res.message}\n\n$dbStatus"
                Toast.makeText(this, res.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun refreshCveLog() {
        tvCveLogStatus.text = "日志路径: $CVE_LOG_PATH\n正在读取拦截日志..."
        thread {
            val content = runCatching {
                val f = File(CVE_LOG_PATH)
                if (f.exists() && f.canRead()) {
                    f.readLines().takeLast(10).joinToString("\n")
                } else {
                    val proc = ProcessBuilder("su", "-c", "tail -n 10 '$CVE_LOG_PATH' 2>/dev/null")
                        .redirectErrorStream(true)
                        .start()
                    val out = proc.inputStream.bufferedReader().use { it.readText() }.trim()
                    proc.waitFor()
                    out
                }
            }.getOrDefault("")
            runOnUiThread {
                tvCveLogStatus.text = if (content.isBlank()) {
                    "日志路径: $CVE_LOG_PATH\n状态: 暂无拦截记录"
                } else {
                    "日志路径: $CVE_LOG_PATH\n最近拦截记录:\n$content"
                }
            }
        }
    }
}
