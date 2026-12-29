package com.phoneai.convo.assist

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import android.widget.Toast

class FloatingAssistTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.state = if (PhoneAiVoiceInteractionService.isReady()) {
            Tile.STATE_INACTIVE
        } else {
            Tile.STATE_UNAVAILABLE
        }
        qsTile?.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val launchFloating = Runnable {
            if (!PhoneAiVoiceInteractionService.isReady()) {
                Toast.makeText(
                    this,
                    "请先把 PhoneAI Assistant 设为默认数字助理",
                    Toast.LENGTH_LONG,
                ).show()
                qsTile?.state = Tile.STATE_UNAVAILABLE
                qsTile?.updateTile()
                return@Runnable
            }

            qsTile?.state = Tile.STATE_ACTIVE
            qsTile?.updateTile()
            val scheduled = PhoneAiVoiceInteractionService.showFloatingSession(
                source = "quick_settings_tile",
                delayMillis = 550L,
            )
            Log.i(TAG, "quick settings floating scheduled=$scheduled")
            qsTile?.state = Tile.STATE_INACTIVE
            qsTile?.updateTile()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isLocked) {
            unlockAndRun(launchFloating)
        } else {
            launchFloating.run()
        }
    }

    companion object {
        private const val TAG = "PhoneAI-QSTile"
    }
}
