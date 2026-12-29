package com.phoneai.convo.accumulation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.phoneai.convo.llm.AppSettings

class DailyDistillReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_RUN_DAILY_DISTILL) return
        if (!AppSettings(context).accumulationEnabled) {
            Log.i(TAG, "alarm fired while accumulation is disabled — ignored")
            return
        }
        if (AccumulationManager.isRunning) {
            Log.i(TAG, "daily distill alarm skipped: a run is already in progress")
            return
        }
        DailyDistillScheduler.checkSoon(context)
    }

    companion object {
        private const val TAG = "PhoneAI-Distill"
        const val ACTION_RUN_DAILY_DISTILL = "com.phoneai.convo.action.RUN_DAILY_DISTILL"
    }
}
