package com.zhang.coloroshelper.clock

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object HolidayDbHelper {
    data class SyncResult(
        val success: Boolean,
        val message: String,
        val count: Int = 0
    )

    private const val CLOCK_PKG = "com.coloros.alarmclock"
    private val CANDIDATE_DB_PATHS = listOf(
        "/data/user_de/0/$CLOCK_PKG/databases/alarms.db",
        "/data/data/$CLOCK_PKG/databases/alarms.db"
    )

    fun queryClockDbStatus(context: Context): String {
        // 1. Primary (Zero-Root): ask ClockHolidayHook inside com.coloros.alarmclock
        val hookReply = sendClockCommand(
            context = context,
            action = HolidayData.ACTION_QUERY_HOLIDAY,
            extras = null
        )
        if (hookReply != null) {
            return hookReply.second
        }

        // 2. Fallback (Root su -mm / su): direct SQLite inspect
        val dbPath = findClockDbPath()
            ?: return "未连接到时钟进程（请确认已在 LSPosed 中勾选「时钟」并打开一次时钟），且 Root 未找到数据库"
        val tmpFile = File(context.cacheDir, "alarms_inspect.db")
        tmpFile.delete()
        val copyOut = runSu("cp '$dbPath' '${tmpFile.absolutePath}' && chmod 666 '${tmpFile.absolutePath}'")
        if (!tmpFile.exists() || tmpFile.length() == 0L) {
            return "读取数据库失败 ($dbPath): $copyOut"
        }
        return runCatching {
            val db = SQLiteDatabase.openDatabase(
                tmpFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            )
            db.use {
                val sb = StringBuilder("数据库(Root直连): $dbPath\n年份统计 (年: 条数):")
                it.rawQuery(
                    "SELECT year, count(*) FROM alarm_holiday GROUP BY year ORDER BY year",
                    null
                ).use { c ->
                    var any = false
                    while (c.moveToNext()) {
                        any = true
                        sb.append("\n  ${c.getString(0)}年: ${c.getInt(1)} 条")
                    }
                    if (!any) sb.append("\n  (alarm_holiday 表为空)")
                }
                sb.toString()
            }
        }.getOrElse { "解析数据库失败: ${it.message}" }.also {
            tmpFile.delete()
        }
    }

    fun syncHolidays(
        context: Context,
        years: List<Int> = HolidayData.getTargetSyncYears()
    ): SyncResult {
        val entries = mutableListOf<HolidayData.HolidayEntry>()
        val sourceNotes = mutableListOf<String>()

        for (year in years) {
            val online = HolidayData.fetchOnlineYear(year)
            if (online.isNotEmpty()) {
                entries.addAll(online)
                sourceNotes.add("${year}年(在线 ${online.size} 条)")
            } else if (year == 2026) {
                val builtin = HolidayData.getBuiltin2026Entries()
                entries.addAll(builtin)
                sourceNotes.add("2026年(内置 ${builtin.size} 条)")
            } else {
                sourceNotes.add("${year}年(暂无数据)")
            }
        }

        val dedupedEntries = entries.distinctBy { it.year to it.yearDayZeroBased }
        if (dedupedEntries.isEmpty()) {
            return SyncResult(false, "未能获取任何节假日数据，请检查网络或稍后重试")
        }

        // 1. Primary (Zero-Root): push directly to ClockHolidayHook via Broadcast -> ContentResolver
        val json = HolidayData.toJsonArrayString(dedupedEntries)
        val hookReply = sendClockCommand(
            context = context,
            action = HolidayData.ACTION_SYNC_HOLIDAY,
            extras = mapOf(HolidayData.EXTRA_HOLIDAYS_JSON to json)
        )
        if (hookReply != null) {
            return SyncResult(
                success = hookReply.first,
                message = "${hookReply.second} (${sourceNotes.joinToString(", ")})",
                count = if (hookReply.first) dedupedEntries.size else 0
            )
        }

        // 2. Fallback (Root su -mm / su): write SQLite directly
        val dbPath = findClockDbPath()
            ?: return SyncResult(false, "未连接到时钟进程且 Root 未找到数据库（请先在 LSPosed 勾选时钟并打开一次时钟）")

        val owner = runSu("stat -c '%u:%g' '$dbPath'").trim().ifEmpty { "10177:10177" }
        val tmpFile = File(context.cacheDir, "alarms_sync.db")
        tmpFile.delete()

        runSu("am force-stop $CLOCK_PKG")
        runSu("cp '$dbPath' '${tmpFile.absolutePath}' && chmod 666 '${tmpFile.absolutePath}'")
        if (!tmpFile.exists() || tmpFile.length() == 0L) {
            return SyncResult(false, "复制时钟数据库失败 ($dbPath)")
        }

        val writeErr = runCatching {
            val db = SQLiteDatabase.openDatabase(
                tmpFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE
            )
            db.use {
                it.beginTransaction()
                try {
                    val yearsToReplace = dedupedEntries.map { e -> e.year }.distinct()
                    for (y in yearsToReplace) {
                        it.delete("alarm_holiday", "year = ?", arrayOf(y))
                    }
                    for (e in dedupedEntries) {
                        val cv = ContentValues().apply {
                            put("year", e.year)
                            put("year_day", e.yearDayZeroBased)
                            put("location", "3")
                            put("color_type", e.colorType)
                            put("sign_title", e.signTitle)
                        }
                        it.insertOrThrow("alarm_holiday", null, cv)
                    }
                    it.setTransactionSuccessful()
                } finally {
                    it.endTransaction()
                }
            }
            null
        }.getOrElse { it.message ?: "unknown sqlite error" }

        if (writeErr != null) {
            tmpFile.delete()
            return SyncResult(false, "写入 SQLite 失败: $writeErr")
        }

        val restoreCmd = """
            cp '${tmpFile.absolutePath}' '$dbPath' &&
            rm -f '${dbPath}-journal' '${dbPath}-wal' '${dbPath}-shm' &&
            chown $owner '$dbPath' &&
            chmod 660 '$dbPath'
        """.trimIndent().replace("\n", " ")
        val restoreOut = runSu(restoreCmd)
        tmpFile.delete()

        if (restoreOut.contains("Permission denied", ignoreCase = true) ||
            restoreOut.contains("Read-only", ignoreCase = true)
        ) {
            return SyncResult(false, "写回时钟数据库失败: $restoreOut")
        }

        return SyncResult(
            true,
            "Root 同步成功！已写入 ${dedupedEntries.size} 条记录 (${sourceNotes.joinToString(", ")})",
            dedupedEntries.size
        )
    }

    private fun sendClockCommand(
        context: Context,
        action: String,
        extras: Map<String, String>?
    ): Pair<Boolean, String>? {
        val reqId = UUID.randomUUID().toString()
        val latch = CountDownLatch(1)
        var resultPair: Pair<Boolean, String>? = null

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.getStringExtra(HolidayData.EXTRA_REQUEST_ID) != reqId) return
                val ok = intent.getBooleanExtra(HolidayData.EXTRA_SUCCESS, false)
                val msg = intent.getStringExtra(HolidayData.EXTRA_MESSAGE) ?: ""
                resultPair = ok to msg
                latch.countDown()
            }
        }

        val filter = IntentFilter(HolidayData.ACTION_HOLIDAY_RESULT)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }

        return try {
            val intent = Intent(action).apply {
                setPackage(CLOCK_PKG)
                putExtra(HolidayData.EXTRA_REQUEST_ID, reqId)
                extras?.forEach { (k, v) -> putExtra(k, v) }
            }
            context.sendBroadcast(intent)
            latch.await(3500, TimeUnit.MILLISECONDS)
            resultPair
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    private fun findClockDbPath(): String? {
        for (p in CANDIDATE_DB_PATHS) {
            val check = runSu("[ -f '$p' ] && echo OK").trim()
            if (check == "OK") return p
        }
        return null
    }

    private fun runSu(cmd: String): String {
        for (suCmd in listOf(arrayOf("su", "-mm", "-c", cmd), arrayOf("su", "-c", cmd))) {
            val res = runCatching {
                val proc = ProcessBuilder(*suCmd).redirectErrorStream(true).start()
                val out = proc.inputStream.bufferedReader().use { it.readText() }
                val code = proc.waitFor()
                code to out
            }.getOrNull()
            if (res != null && res.first == 0) return res.second
        }
        return "su failed"
    }
}
