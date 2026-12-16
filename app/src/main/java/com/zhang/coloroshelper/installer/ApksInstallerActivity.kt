package com.zhang.coloroshelper.installer

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.zhang.coloroshelper.R
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import kotlin.concurrent.thread

class ApksInstallerActivity : AppCompatActivity() {

    private lateinit var btnPickApksFile: Button
    private lateinit var tvBundleInfo: TextView
    private lateinit var containerSplits: LinearLayout
    private lateinit var swRootSilentInstall: MaterialSwitch
    private lateinit var progressInstall: LinearProgressIndicator
    private lateinit var tvInstallStatus: TextView
    private lateinit var btnStartInstall: Button
    private lateinit var btnLaunchInstalledApp: Button

    @Volatile
    private var currentBundle: ParsedBundle? = null

    @Volatile
    private var installInProgress = false

    @Volatile
    private var installedPackageName: String? = null

    private var uiReceiverRegistered = false

    private val pickFilesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (!uris.isNullOrEmpty()) {
            parseSelectedUris(uris)
        }
    }

    private val uiUpdateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != InstallResultReceiver.ACTION_INSTALL_UI_UPDATE) return
            val success = intent.getBooleanExtra(InstallResultReceiver.EXTRA_SUCCESS, false)
            val message = intent.getStringExtra(InstallResultReceiver.EXTRA_MESSAGE).orEmpty()
            val pkg = intent.getStringExtra(InstallResultReceiver.EXTRA_PACKAGE_NAME)
                ?: currentBundle?.packageName
            onInstallFinished(success, message, pkg)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_apks_installer)

        btnPickApksFile = findViewById(R.id.btnPickApksFile)
        tvBundleInfo = findViewById(R.id.tvBundleInfo)
        containerSplits = findViewById(R.id.containerSplits)
        swRootSilentInstall = findViewById(R.id.swRootSilentInstall)
        progressInstall = findViewById(R.id.progressInstall)
        tvInstallStatus = findViewById(R.id.tvInstallStatus)
        btnStartInstall = findViewById(R.id.btnStartInstall)
        btnLaunchInstalledApp = findViewById(R.id.btnLaunchInstalledApp)

        btnPickApksFile.setOnClickListener {
            if (installInProgress) return@setOnClickListener
            pickFilesLauncher.launch(arrayOf("*/*"))
        }

        btnStartInstall.setOnClickListener {
            startInstall()
        }

        btnLaunchInstalledApp.setOnClickListener {
            val pkg = installedPackageName ?: currentBundle?.packageName ?: return@setOnClickListener
            val launch = packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                startActivity(launch)
            } else {
                Toast.makeText(this, "该应用没有可启动的桌面入口 ($pkg)", Toast.LENGTH_SHORT).show()
            }
        }

        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        if (!uiReceiverRegistered) {
            registerReceiver(
                uiUpdateReceiver,
                IntentFilter(InstallResultReceiver.ACTION_INSTALL_UI_UPDATE),
                Context.RECEIVER_NOT_EXPORTED
            )
            uiReceiverRegistered = true
        }
    }

    override fun onStop() {
        super.onStop()
        if (uiReceiverRegistered) {
            runCatching { unregisterReceiver(uiUpdateReceiver) }
            uiReceiverRegistered = false
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!installInProgress) {
            currentBundle?.stageDir?.let { dir ->
                runCatching { dir.deleteRecursively() }
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val uris = mutableListOf<Uri>()
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                intent.data?.let { uris.add(it) }
            }
            Intent.ACTION_SEND -> {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let { uris.add(it) }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let {
                    uris.addAll(it)
                }
            }
        }
        if (uris.isNotEmpty()) {
            parseSelectedUris(uris)
        }
    }

    private fun parseSelectedUris(uris: List<Uri>) {
        if (installInProgress) return
        btnPickApksFile.isEnabled = false
        btnStartInstall.isEnabled = false
        btnLaunchInstalledApp.visibility = View.GONE
        progressInstall.visibility = View.VISIBLE
        progressInstall.isIndeterminate = true
        tvInstallStatus.text = "状态: 正在解析安装包分包..."
        containerSplits.removeAllViews()

        thread {
            val result = runCatching { ApksBundleParser.parseUris(this, uris) }
            runOnUiThread {
                btnPickApksFile.isEnabled = true
                progressInstall.visibility = View.GONE
                result.onSuccess { bundle ->
                    currentBundle = bundle
                    installedPackageName = null
                    renderParsedBundle(bundle)
                    tvInstallStatus.text = "状态: 解析完成，共 ${bundle.items.size} 个分包，点击「开始安装」即可"
                }.onFailure { err ->
                    currentBundle = null
                    tvBundleInfo.text = "解析失败: ${err.message}"
                    tvInstallStatus.text = "状态: 解析失败"
                    btnStartInstall.isEnabled = false
                    Toast.makeText(this, "解析失败: ${err.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun renderParsedBundle(bundle: ParsedBundle) {
        val totalSize = bundle.items.sumOf { it.sizeBytes }
        val infoLines = buildString {
            appendLine("文件: ${bundle.displayName}")
            appendLine("应用名称: ${bundle.appLabel ?: "未知"}")
            appendLine("包名: ${bundle.packageName ?: "未知"}")
            appendLine("版本: ${bundle.versionName ?: "未知"}")
            appendLine("总大小: ${formatSize(totalSize)}")
            append("分包数量: ${bundle.items.size}")
        }
        tvBundleInfo.text = infoLines

        containerSplits.removeAllViews()
        for (item in bundle.items) {
            val cb = CheckBox(this).apply {
                isChecked = item.selected
                text = "${item.name}  (${formatSize(item.sizeBytes)})"
                textSize = 13f
                setOnCheckedChangeListener { _, checked ->
                    item.selected = checked
                    updateInstallButtonState()
                }
            }
            containerSplits.addView(cb)
        }
        updateInstallButtonState()
    }

    private fun updateInstallButtonState() {
        val selectedCount = currentBundle?.items?.count { it.selected } ?: 0
        btnStartInstall.isEnabled = !installInProgress && selectedCount > 0
    }

    private fun startInstall() {
        val bundle = currentBundle ?: return
        val selectedItems = bundle.items.filter { it.selected }
        if (selectedItems.isEmpty()) {
            Toast.makeText(this, "请至少勾选一个 APK 分包", Toast.LENGTH_SHORT).show()
            return
        }

        if (swRootSilentInstall.isChecked) {
            installViaRoot(bundle, selectedItems)
            return
        }

        if (!packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "请先授予「ColorOS 助手」安装未知应用权限", Toast.LENGTH_LONG).show()
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName")
            )
            runCatching { startActivity(settingsIntent) }
            return
        }

        installViaPackageInstaller(bundle, selectedItems)
    }

    private fun installViaPackageInstaller(bundle: ParsedBundle, selectedItems: List<SplitApkItem>) {
        installInProgress = true
        btnPickApksFile.isEnabled = false
        btnStartInstall.isEnabled = false
        btnLaunchInstalledApp.visibility = View.GONE
        progressInstall.visibility = View.VISIBLE
        progressInstall.isIndeterminate = false
        progressInstall.max = 100
        progressInstall.progress = 0
        tvInstallStatus.text = "状态: 正在写入 PackageInstaller 会话..."

        thread {
            var session: PackageInstaller.Session? = null
            try {
                val totalBytes = selectedItems.sumOf { it.sizeBytes }.coerceAtLeast(1L)
                val installer = packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL
                ).apply {
                    setSize(totalBytes)
                }
                val sessionId = installer.createSession(params)
                session = installer.openSession(sessionId)

                var writtenBytes = 0L
                val buf = ByteArray(64 * 1024)
                for ((idx, item) in selectedItems.withIndex()) {
                    val splitName = "${idx}_${item.name}"
                    session.openWrite(splitName, 0, item.sizeBytes).use { out ->
                        FileInputStream(item.file).use { input ->
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                writtenBytes += n
                                val pct = ((writtenBytes * 90L) / totalBytes).toInt().coerceIn(0, 95)
                                runOnUiThread {
                                    progressInstall.progress = pct
                                    tvInstallStatus.text = "状态: 正在写入 ${item.name} ($pct%)"
                                }
                            }
                        }
                        session.fsync(out)
                    }
                }

                val callbackIntent = Intent(this, InstallResultReceiver::class.java).apply {
                    action = InstallResultReceiver.ACTION_INSTALL_RESULT
                }
                val pendingIntent = PendingIntent.getBroadcast(
                    this,
                    sessionId,
                    callbackIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )

                runOnUiThread {
                    progressInstall.isIndeterminate = true
                    tvInstallStatus.text = "状态: 已提交系统安装，请在确认弹窗中点击安装..."
                }
                session.commit(pendingIntent.intentSender)
            } catch (t: Throwable) {
                runCatching { session?.abandon() }
                runOnUiThread {
                    onInstallFinished(false, "写入安装会话失败: ${t.message}", bundle.packageName)
                }
            } finally {
                runCatching { session?.close() }
            }
        }
    }

    private fun installViaRoot(bundle: ParsedBundle, selectedItems: List<SplitApkItem>) {
        installInProgress = true
        btnPickApksFile.isEnabled = false
        btnStartInstall.isEnabled = false
        btnLaunchInstalledApp.visibility = View.GONE
        progressInstall.visibility = View.VISIBLE
        progressInstall.isIndeterminate = true
        tvInstallStatus.text = "状态: 正在通过 Root (pm install-create) 静默安装..."

        thread {
            var sessionId: String? = null
            try {
                val totalSize = selectedItems.sumOf { it.sizeBytes }
                val createOut = execSu("pm install-create -S $totalSize")
                val match = Regex("\\[(\\d+)]").find(createOut)
                    ?: throw IllegalStateException("创建 Root 安装会话失败: $createOut")
                sessionId = match.groupValues[1]

                selectedItems.forEachIndexed { idx, item ->
                    runOnUiThread {
                        tvInstallStatus.text = "状态: Root 写入分包 (${idx + 1}/${selectedItems.size}): ${item.name}"
                    }
                    val safeSplit = "${idx}_${item.name.replace(Regex("[^A-Za-z0-9._-]"), "_")}"
                    val path = shellQuote(item.file.absolutePath)
                    val writeOut = execSu("pm install-write -S ${item.sizeBytes} $sessionId $safeSplit $path")
                    if (!writeOut.contains("Success", ignoreCase = true) && writeOut.isNotBlank()) {
                        throw IllegalStateException("写入分包失败 (${item.name}): $writeOut")
                    }
                }

                runOnUiThread {
                    tvInstallStatus.text = "状态: 正在提交 Root 安装会话 ($sessionId)..."
                }
                val commitOut = execSu("pm install-commit $sessionId")
                val ok = commitOut.contains("Success", ignoreCase = true)
                runOnUiThread {
                    onInstallFinished(
                        ok,
                        if (ok) "Root 静默安装成功" else "Root 安装失败: $commitOut",
                        bundle.packageName
                    )
                }
            } catch (t: Throwable) {
                if (!sessionId.isNullOrBlank()) {
                    runCatching { execSu("pm install-abandon $sessionId") }
                }
                runOnUiThread {
                    onInstallFinished(false, "Root 安装异常: ${t.message}", bundle.packageName)
                }
            }
        }
    }

    private fun onInstallFinished(success: Boolean, message: String, pkgName: String?) {
        installInProgress = false
        btnPickApksFile.isEnabled = true
        progressInstall.visibility = View.GONE
        updateInstallButtonState()
        tvInstallStatus.text = "状态: $message"
        if (success && !pkgName.isNullOrBlank()) {
            installedPackageName = pkgName
            btnLaunchInstalledApp.visibility = View.VISIBLE
        } else {
            btnLaunchInstalledApp.visibility = View.GONE
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun execSu(cmd: String): String {
        val proc = ProcessBuilder("su", "-c", cmd)
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().use { it.readText() }.trim()
        val code = proc.waitFor()
        if (code != 0 && output.isBlank()) {
            throw IllegalStateException("su 命令退出码: $code ($cmd)")
        }
        return output
    }

    private fun shellQuote(s: String): String {
        return "'" + s.replace("'", "'\\''") + "'"
    }

    private fun formatSize(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) {
            String.format(Locale.US, "%.2f MB", mb)
        } else {
            String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        }
    }
}
