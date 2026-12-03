package com.xeq.app.tile

import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.xeq.app.XeqApp
import com.xeq.app.service.XeqService

/** Quick Settings tile: on/off without opening the app. */
class XeqTile : TileService() {

    override fun onStartListening() {
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        val app = applicationContext as XeqApp
        val enabled = !app.state.value.enabled
        app.update { it.copy(enabled = enabled) }

        val intent = Intent(this, XeqService::class.java).apply { action = XeqService.ACTION_TOGGLE }
        try {
            startService(intent)
        } catch (_: Throwable) {
        }
        updateTile()
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val enabled = (applicationContext as XeqApp).state.value.enabled
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Xeq"
        tile.updateTile()
    }
}
