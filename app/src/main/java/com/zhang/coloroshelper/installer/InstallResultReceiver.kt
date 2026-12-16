package com.zhang.coloroshelper.installer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller

class InstallResultReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_INSTALL_RESULT = "com.zhang.coloroshelper.ACTION_INSTALL_RESULT"
        const val ACTION_INSTALL_UI_UPDATE = "com.zhang.coloroshelper.ACTION_INSTALL_UI_UPDATE"
        const val EXTRA_SUCCESS = "extra_success"
        const val EXTRA_MESSAGE = "extra_message"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val statusMsg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val pkgName = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME)

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmIntent = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            if (confirmIntent != null) {
                confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(confirmIntent) }
            }
            return
        }

        val success = status == PackageInstaller.STATUS_SUCCESS
        val message = when (status) {
            PackageInstaller.STATUS_SUCCESS -> "安装成功"
            PackageInstaller.STATUS_FAILURE_ABORTED -> "用户取消安装"
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "安装冲突（签名不一致或与已安装应用冲突）"
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "设备不兼容（ABI 架构或系统版本不匹配）"
            PackageInstaller.STATUS_FAILURE_INVALID -> "安装包无效或已损坏"
            PackageInstaller.STATUS_FAILURE_STORAGE -> "存储空间不足"
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "安装被系统安全策略拦截"
            else -> if (statusMsg.isNotBlank()) "安装失败 ($status): $statusMsg" else "安装失败 ($status)"
        }

        val uiIntent = Intent(ACTION_INSTALL_UI_UPDATE).apply {
            setPackage(context.packageName)
            putExtra(EXTRA_SUCCESS, success)
            putExtra(EXTRA_MESSAGE, message)
            if (!pkgName.isNullOrBlank()) {
                putExtra(EXTRA_PACKAGE_NAME, pkgName)
            }
        }
        context.sendBroadcast(uiIntent)
    }
}
