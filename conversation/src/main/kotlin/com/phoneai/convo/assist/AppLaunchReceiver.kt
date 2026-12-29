package com.phoneai.convo.assist

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.activity.ComponentActivity
import java.lang.ref.WeakReference

object AppLaunchBridge {
    private const val TAG = "PhoneAI-Convo"
    private var activeActivityRef: WeakReference<ComponentActivity>? = null

    fun attach(activity: ComponentActivity) {
        activeActivityRef = WeakReference(activity)
    }

    fun detach(activity: ComponentActivity) {
        if (activeActivityRef?.get() === activity) {
            activeActivityRef = null
        }
    }

    fun launch(context: Context, intent: Intent): Boolean {
        val activity = activeActivityRef?.get()
        return try {
            if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
                activity.startActivity(intent)
                Log.i(TAG, "AppLaunchBridge launched from active activity intent=$intent")
            } else {
                context.applicationContext.startActivity(intent)
                Log.i(TAG, "AppLaunchBridge launched from app context intent=$intent")
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "AppLaunchBridge launch failed intent=$intent error=${e.message}", e)
            false
        }
    }
}

class AppLaunchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_OPEN_APP) {
            fail("Unexpected action: ${intent?.action}")
            return
        }

        val packageName = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val activityName = intent.getStringExtra(EXTRA_ACTIVITY).orEmpty()
        if (packageName.isBlank()) {
            fail("Missing package name.")
            return
        }

        val launchIntent = if (activityName.isNotBlank()) {
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(ComponentName(packageName, activityName))
        } else {
            context.packageManager.getLaunchIntentForPackage(packageName)
        }

        if (launchIntent == null) {
            fail("No launchable activity found for $packageName.")
            return
        }

        launchIntent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
        )

        val launched = AppLaunchBridge.launch(context, launchIntent)
        if (launched) {
            Log.i(TAG, "AppLaunchReceiver launched package=$packageName activity=$activityName")
            resultCode = Activity.RESULT_OK
            resultData = "launched"
        } else {
            fail("Conversation app could not start the launch intent.")
        }
    }

    private fun fail(message: String) {
        Log.w(TAG, "AppLaunchReceiver failed: $message")
        resultCode = Activity.RESULT_CANCELED
        resultData = message
    }

    companion object {
        private const val TAG = "PhoneAI-Convo"
        const val ACTION_OPEN_APP = "com.phoneai.convo.action.OPEN_APP"
        const val EXTRA_PACKAGE = "package_name"
        const val EXTRA_ACTIVITY = "activity_name"
    }
}
