package com.nox.snapask

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

class QsTile : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val prefs = Prefs(this)
        val next = !prefs.bubbleEnabled
        prefs.bubbleEnabled = next
        val svc = SnapService.instance
        if (svc != null) {
            svc.applyBubbleVisibility()
        } else if (next) {
            val reenabled = RootShell.enableA11yNoRoot(this)
            if (!reenabled) {
                Toast.makeText(this, "请先在「框题搜」中开启无障碍服务", Toast.LENGTH_SHORT).show()
            }
        }
        syncTile()
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val enabled = Prefs(this).bubbleEnabled && SnapService.instance != null
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_label)
        tile.updateTile()
    }
}
