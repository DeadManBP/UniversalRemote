package com.deadmanbp.universalremote

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class UniversalRemoteTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            label = "TV Remote"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = "Open Universal Remote"
            }
            state = Tile.STATE_INACTIVE
            icon = Icon.createWithResource(this@UniversalRemoteTileService, R.drawable.ic_qs_tv_remote)
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        unlockAndRun {
            val launch = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pendingLaunch = PendingIntent.getActivity(
                this,
                0,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pendingLaunch)
        }
    }
}
