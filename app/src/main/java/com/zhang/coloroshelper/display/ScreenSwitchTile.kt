package com.zhang.coloroshelper.display

import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import kotlin.concurrent.thread

class ScreenSwitchTile : TileService() {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        thread {
            val (_, msg) = ScreenSwitchHelper.toggleOuterScreen()
            val s = ScreenSwitchHelper.queryState()
            mainHandler.post {
                applyState(s)
                Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshTile() {
        thread {
            val s = ScreenSwitchHelper.queryState()
            mainHandler.post { applyState(s) }
        }
    }

    private fun applyState(s: ScreenState) {
        val tile = qsTile ?: return
        tile.state = if (s.isForcedOuter) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "内外屏切换"
        tile.subtitle = when {
            s.isForcedOuter -> "强制外屏"
            s.isForcedInner -> "强制内屏"
            s.committedId == 0 || s.committedId == 1 -> "自动(外屏)"
            s.committedId == 2 || s.committedId == 3 -> "自动(内屏)"
            else -> "未知"
        }
        tile.updateTile()
    }
}
