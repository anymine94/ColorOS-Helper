package com.zhang.coloroshelper.clock

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

object HolidayData {
    const val ACTION_QUERY_HOLIDAY = "com.zhang.coloroshelper.ACTION_QUERY_HOLIDAY"
    const val ACTION_SYNC_HOLIDAY = "com.zhang.coloroshelper.ACTION_SYNC_HOLIDAY"
    const val ACTION_HOLIDAY_RESULT = "com.zhang.coloroshelper.ACTION_HOLIDAY_RESULT"

    const val EXTRA_REQUEST_ID = "request_id"
    const val EXTRA_HOLIDAYS_JSON = "holidays_json"
    const val EXTRA_SUCCESS = "success"
    const val EXTRA_MESSAGE = "message"

    data class HolidayEntry(
        val year: String,
        val yearDayZeroBased: String,
        val colorType: Int, // 1 = 休 (rest/holiday), 2 = 班 (makeup workday)
        val signTitle: String
    )

    private val CHINA_TZ = TimeZone.getTimeZone("Asia/Shanghai")

    fun getTargetSyncYears(): List<Int> {
        val currentYear = Calendar.getInstance(CHINA_TZ, Locale.CHINA).get(Calendar.YEAR)
        val startYear = minOf(2026, currentYear)
        return (startYear..(currentYear + 1)).toList()
    }

    // Built-in 2026 China State Council official holiday & makeup workday schedule
    // Format: yyyy-MM-dd -> isOffDay (true=休/color_type=1, false=班/color_type=2)
    val BUILTIN_2026: List<Pair<String, Boolean>> = listOf(
        // 元旦: 1月1日-3日放假调休，1月4日(周日)上班
        "2026-01-01" to true,
        "2026-01-02" to true,
        "2026-01-03" to true,
        "2026-01-04" to false,
        // 春节: 2月15日-23日放假调休，2月14日(周六)、2月28日(周六)上班
        "2026-02-14" to false,
        "2026-02-15" to true,
        "2026-02-16" to true,
        "2026-02-17" to true,
        "2026-02-18" to true,
        "2026-02-19" to true,
        "2026-02-20" to true,
        "2026-02-21" to true,
        "2026-02-22" to true,
        "2026-02-23" to true,
        "2026-02-28" to false,
        // 清明节: 4月4日-6日放假
        "2026-04-04" to true,
        "2026-04-05" to true,
        "2026-04-06" to true,
        // 劳动节: 5月1日-5日放假调休，5月9日(周六)上班
        "2026-05-01" to true,
        "2026-05-02" to true,
        "2026-05-03" to true,
        "2026-05-04" to true,
        "2026-05-05" to true,
        "2026-05-09" to false,
        // 端午节: 6月19日-21日放假
        "2026-06-19" to true,
        "2026-06-20" to true,
        "2026-06-21" to true,
        // 中秋节: 9月25日-27日放假
        "2026-09-25" to true,
        "2026-09-26" to true,
        "2026-09-27" to true,
        // 国庆节: 10月1日-7日放假调休，9月20日(周日)、10月10日(周六)上班
        "2026-09-20" to false,
        "2026-10-01" to true,
        "2026-10-02" to true,
        "2026-10-03" to true,
        "2026-10-04" to true,
        "2026-10-05" to true,
        "2026-10-06" to true,
        "2026-10-07" to true,
        "2026-10-10" to false
    )

    fun getBuiltin2026Entries(): List<HolidayEntry> =
        BUILTIN_2026.mapNotNull { (d, off) -> toHolidayEntry(d, off) }

    fun toHolidayEntry(dateStr: String, isOffDay: Boolean): HolidayEntry? {
        val parts = dateStr.split("-")
        if (parts.size != 3) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        val cal = Calendar.getInstance(CHINA_TZ, Locale.CHINA).apply {
            clear()
            set(y, m - 1, d, 12, 0, 0)
        }
        // ColorOS Clock AnalyzeDaySignHelper (Lx5/a;.e) uses 0-based Time.yearDay
        val yearDayZeroBased = (cal.get(Calendar.DAY_OF_YEAR) - 1).toString()
        return HolidayEntry(
            year = y.toString(),
            yearDayZeroBased = yearDayZeroBased,
            colorType = if (isOffDay) 1 else 2,
            signTitle = if (isOffDay) "休" else "班"
        )
    }

    fun toJsonArrayString(entries: List<HolidayEntry>): String {
        val arr = JSONArray()
        for (e in entries) {
            arr.put(
                JSONObject().apply {
                    put("year", e.year)
                    put("year_day", e.yearDayZeroBased)
                    put("color_type", e.colorType)
                    put("sign_title", e.signTitle)
                }
            )
        }
        return arr.toString()
    }

    fun fromJsonArrayString(json: String): List<HolidayEntry> {
        val arr = JSONArray(json)
        val out = ArrayList<HolidayEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            out.add(
                HolidayEntry(
                    year = obj.getString("year"),
                    yearDayZeroBased = obj.getString("year_day"),
                    colorType = obj.getInt("color_type"),
                    signTitle = obj.getString("sign_title")
                )
            )
        }
        return out
    }

    fun fetchOnlineYear(year: Int): List<HolidayEntry> {
        val urls = listOf(
            "https://cdn.jsdelivr.net/gh/NateScarlet/holiday-cn@master/$year.json",
            "https://raw.githubusercontent.com/NateScarlet/holiday-cn/master/$year.json"
        )
        for (urlStr in urls) {
            runCatching {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 6000
                    requestMethod = "GET"
                }
                if (conn.responseCode == 200) {
                    val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    val root = JSONObject(body)
                    val days = root.optJSONArray("days") ?: return@runCatching
                    val list = mutableListOf<HolidayEntry>()
                    for (i in 0 until days.length()) {
                        val item = days.getJSONObject(i)
                        val date = item.optString("date")
                        val isOff = item.optBoolean("isOffDay", true)
                        toHolidayEntry(date, isOff)?.let { list.add(it) }
                    }
                    if (list.isNotEmpty()) return list
                }
            }
        }
        return emptyList()
    }
}
