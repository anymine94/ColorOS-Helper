package com.zhang.coloroshelper.display

data class ScreenState(
    val committedId: Int,
    val committedName: String,
    val baseId: Int,
    val overrideId: Int?,
    val isForcedOuter: Boolean,
    val isForcedInner: Boolean,
    val summary: String
)

object ScreenSwitchHelper {

    private val REGEX_COMMITTED = Regex("mCommittedState=Optional\\[DeviceState\\{identifier=(\\d+), name='([^']+)'")
    private val REGEX_BASE = Regex("mBaseState=Optional\\[DeviceState\\{identifier=(\\d+)")
    private val REGEX_OVERRIDE = Regex("mOverrideState=Optional\\[DeviceState\\{identifier=(\\d+)")

    fun queryState(): ScreenState {
        val (code, out) = execSu("dumpsys device_state")
        if (code != 0 && out.isBlank()) {
            val (c2, o2) = execSu("cmd device_state print-state")
            val fallbackId = o2.trim().toIntOrNull() ?: -1
            return ScreenState(
                committedId = fallbackId,
                committedName = stateName(fallbackId),
                baseId = fallbackId,
                overrideId = null,
                isForcedOuter = false,
                isForcedInner = false,
                summary = if (c2 == 0) {
                    "当前状态: ${stateName(fallbackId)} ($fallbackId)"
                } else {
                    "无法读取设备折叠状态（请确认已授予 Root 权限）"
                }
            )
        }

        val cMatch = REGEX_COMMITTED.find(out)
        val bMatch = REGEX_BASE.find(out)
        val oMatch = REGEX_OVERRIDE.find(out)

        val committedId = cMatch?.groupValues?.get(1)?.toIntOrNull() ?: -1
        val committedName = cMatch?.groupValues?.get(2) ?: stateName(committedId)
        val baseId = bMatch?.groupValues?.get(1)?.toIntOrNull() ?: committedId
        val overrideId = oMatch?.groupValues?.get(1)?.toIntOrNull()

        val isForcedOuter = overrideId == 0 || overrideId == 1
        val isForcedInner = overrideId == 2 || overrideId == 3

        val displayDesc = when (committedId) {
            0, 1 -> "外屏 ($committedName)"
            2, 3 -> "内屏 ($committedName)"
            else -> "$committedName ($committedId)"
        }
        val modeDesc = when {
            isForcedOuter -> "强制外屏（展开也用外屏）"
            isForcedInner -> "强制内屏"
            else -> "自动跟随折叠"
        }
        return ScreenState(
            committedId = committedId,
            committedName = committedName,
            baseId = baseId,
            overrideId = overrideId,
            isForcedOuter = isForcedOuter,
            isForcedInner = isForcedInner,
            summary = "当前显示: $displayDesc | 模式: $modeDesc"
        )
    }

    fun forceOuterScreen(): Pair<Boolean, String> {
        val (c1, o1) = execSu("cmd device_state state 1")
        val after1 = queryState()
        if (c1 == 0 && after1.committedId == 1) {
            return true to "已切换至强制外屏模式（展开状态下也将使用外屏）"
        }
        val (c0, o0) = execSu("cmd device_state state 0")
        val after0 = queryState()
        if (c0 == 0 && (after0.committedId == 0 || after0.committedId == 1)) {
            return true to "已切换至强制外屏模式 (CLOSED)"
        }
        val err = o1.ifBlank { o0 }.ifBlank { "exit=$c1/$c0" }
        return false to "切换外屏失败: $err"
    }

    fun forceInnerScreen(): Pair<Boolean, String> {
        val (code, out) = execSu("cmd device_state state 3")
        val after = queryState()
        return if (code == 0 && after.committedId == 3) {
            true to "已切换至强制内屏模式"
        } else {
            false to "切换内屏失败: ${out.ifBlank { "exit=$code" }}"
        }
    }

    fun resetAuto(): Pair<Boolean, String> {
        val (code, out) = execSu("cmd device_state state reset")
        return if (code == 0) {
            true to "已恢复自动内外屏切换"
        } else {
            false to "恢复自动失败: ${out.ifBlank { "exit=$code" }}"
        }
    }

    fun toggleOuterScreen(): Pair<Boolean, String> {
        val current = queryState()
        return if (current.isForcedOuter) {
            resetAuto()
        } else {
            forceOuterScreen()
        }
    }

    private fun stateName(id: Int): String = when (id) {
        0 -> "CLOSED"
        1 -> "TENT"
        2 -> "HALF_OPENED"
        3 -> "OPENED"
        else -> "UNKNOWN"
    }

    private fun execSu(cmd: String): Pair<Int, String> {
        return runCatching {
            val proc = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true)
                .start()
            val output = proc.inputStream.bufferedReader().use { it.readText() }.trim()
            val code = proc.waitFor()
            code to output
        }.getOrElse { err ->
            -1 to (err.message ?: "execSu failed")
        }
    }
}
