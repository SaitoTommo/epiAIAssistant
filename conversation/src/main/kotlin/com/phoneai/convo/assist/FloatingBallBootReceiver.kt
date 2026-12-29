package com.phoneai.convo.assist

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.phoneai.convo.llm.AppSettings

class FloatingBallBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val settings = AppSettings(context)
        val overlayGranted = FloatingBallController.canDrawOverlays(context)
        FloatingBallTrace.info(
            "boot receiver action=${intent?.action} enabled=${settings.floatingBallEnabled} " +
                "peeked=${settings.floatingBallPeeked} overlay=$overlayGranted",
        )
        if (!settings.floatingBallEnabled || !overlayGranted) {
            FloatingBallTrace.info("boot receiver ignored")
            return
        }
        FloatingBallController.start(context)
    }
}
