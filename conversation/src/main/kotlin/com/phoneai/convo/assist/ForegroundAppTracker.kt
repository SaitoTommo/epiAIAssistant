package com.phoneai.convo.assist

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent

class ForegroundAppTrackerService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "foreground tracker accessibility service connected")
        ForegroundAppTracker.attachService(this)
        ForegroundAppTracker.setEnabled(this, true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            return
        }
        val packageName = event.packageName?.toString().orEmpty()
        if (packageName.isBlank() || ForegroundAppTracker.shouldIgnorePackage(this, packageName)) {
            return
        }
        val className = event.className?.toString().orEmpty()
        ForegroundAppTracker.save(this, packageName, className)
        ForegroundAppTracker.onTrackedPackageForeground(packageName)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        ForegroundAppTracker.detachService(this)
        ForegroundAppTracker.setEnabled(this, false)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PhoneAI-FgTracker"
    }
}

object ForegroundAppTracker {
    private const val TAG = "PhoneAI-FgTracker"
    private const val PREFS = "foreground_app_tracker"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PACKAGE = "package"
    private const val KEY_CLASS = "class"
    private const val KEY_AT = "at"
    private const val MAX_AGE_MS = 10 * 60 * 1000L
    private const val SHOW_AFTER_FOREGROUND_EVENT_MS = 250L
    private const val RESTORE_FALLBACK_SHOW_MS = 3_000L
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var activeService: ForegroundAppTrackerService? = null
    private var pendingAssist: PendingAssist? = null

    fun attachService(service: ForegroundAppTrackerService) {
        activeService = service
    }

    fun detachService(service: ForegroundAppTrackerService) {
        if (activeService === service) activeService = null
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.prefs().edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun save(context: Context, packageName: String, className: String) {
        context.prefs().edit()
            .putString(KEY_PACKAGE, packageName)
            .putString(KEY_CLASS, className)
            .putLong(KEY_AT, System.currentTimeMillis())
            .apply()
        Log.i(TAG, "tracked foreground package=$packageName class=$className")
    }

    fun launchLastTrackedApp(context: Context): Boolean {
        val prefs = context.prefs()
        val packageName = prefs.getString(KEY_PACKAGE, null).orEmpty()
        val className = prefs.getString(KEY_CLASS, null).orEmpty()
        val at = prefs.getLong(KEY_AT, 0L)
        val age = System.currentTimeMillis() - at
        if (packageName.isBlank() || age > MAX_AGE_MS || shouldIgnorePackage(context, packageName)) {
            Log.i(TAG, "no restorable foreground package package=$packageName class=$className age=$age")
            return false
        }

        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent == null) {
            Log.i(TAG, "tracked package has no launch intent package=$packageName class=$className age=$age")
            return false
        }

        return try {
            launchIntent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
            )
            Log.i(TAG, "restoring foreground package=$packageName class=$className age=$age intent=$launchIntent")
            context.startActivity(launchIntent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "failed restoring package=$packageName class=$className: ${e.message}", e)
            false
        }
    }

    fun performBackToPreviousApp(reason: String, delayMillis: Long = 0L): Boolean {
        val service = activeService ?: run {
            Log.i(TAG, "global back unavailable; accessibility service not active reason=$reason")
            return false
        }
        val action = Runnable {
            val result = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            Log.i(TAG, "global back result=$result reason=$reason")
        }
        return if (delayMillis > 0L) {
            mainHandler.postDelayed(action, delayMillis)
        } else {
            action.run()
            true
        }
    }

    fun restorePreviousAppThenShowAssist(context: Context, reason: String, source: String): Boolean {
        val target = lastTrackedTarget(context) ?: run {
            Log.i(TAG, "restore assist unavailable; no tracked package reason=$reason")
            return false
        }
        if (shouldIgnorePackage(context, target.packageName)) {
            Log.i(TAG, "restore assist unavailable; ignored package=${target.packageName} reason=$reason")
            return false
        }

        cancelPendingAssist()
        val fallback = Runnable {
            val pending = pendingAssist
            if (pending?.targetPackage != target.packageName || pending.source != source) return@Runnable
            pendingAssist = null
            Log.i(TAG, "restore assist fallback show target=${target.packageName} source=$source")
            PhoneAiVoiceInteractionService.showFloatingSession(
                source = "${source}_fallback",
                delayMillis = 0L,
            )
        }
        pendingAssist = PendingAssist(target.packageName, source, fallback)
        mainHandler.postDelayed(fallback, RESTORE_FALLBACK_SHOW_MS)

        val restoreStarted = launchTrackedActivity(context, target) ||
            performBackToPreviousApp(reason = reason, delayMillis = 120L)
        if (!restoreStarted) {
            cancelPendingAssist()
            return false
        }
        Log.i(TAG, "restore assist waiting target=${target.packageName} class=${target.className} source=$source")
        return true
    }

    fun onTrackedPackageForeground(packageName: String) {
        val pending = pendingAssist ?: return
        if (pending.targetPackage != packageName) return
        pendingAssist = null
        mainHandler.removeCallbacks(pending.fallback)
        Log.i(TAG, "restore assist target foreground package=$packageName source=${pending.source}")
        PhoneAiVoiceInteractionService.showFloatingSession(
            source = "${pending.source}_foreground_event",
            delayMillis = SHOW_AFTER_FOREGROUND_EVENT_MS,
        )
    }

    private fun cancelPendingAssist() {
        pendingAssist?.let { mainHandler.removeCallbacks(it.fallback) }
        pendingAssist = null
    }

    fun shouldIgnorePackage(context: Context, packageName: String): Boolean {
        return packageName == context.packageName ||
            packageName == "com.motorola.mykey" ||
            packageName == "com.motorola.launcher3" ||
            packageName == "com.android.launcher3" ||
            packageName == "com.android.systemui"
    }

    private fun Context.prefs() = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun lastTrackedTarget(context: Context): TrackedTarget? {
        val prefs = context.prefs()
        val packageName = prefs.getString(KEY_PACKAGE, null).orEmpty()
        val className = prefs.getString(KEY_CLASS, null).orEmpty()
        val age = System.currentTimeMillis() - prefs.getLong(KEY_AT, 0L)
        return if (packageName.isNotBlank() && age <= MAX_AGE_MS) {
            TrackedTarget(packageName, className, age)
        } else {
            null
        }
    }

    private fun launchTrackedActivity(context: Context, target: TrackedTarget): Boolean {
        val explicitIntent = if (target.className.contains('.')) {
            Intent().setClassName(target.packageName, target.className)
        } else {
            null
        }
        val intents = listOfNotNull(
            explicitIntent,
            context.packageManager.getLaunchIntentForPackage(target.packageName),
        )
        for (intent in intents) {
            try {
                intent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
                intent.categories?.clear()
                Log.i(TAG, "restore startActivity target=$target intent=$intent")
                context.startActivity(intent)
                return true
            } catch (e: Exception) {
                Log.w(TAG, "restore startActivity failed target=$target intent=$intent: ${e.message}", e)
            }
        }
        return false
    }

    private data class PendingAssist(
        val targetPackage: String,
        val source: String,
        val fallback: Runnable,
    )

    private data class TrackedTarget(
        val packageName: String,
        val className: String,
        val ageMs: Long,
    )
}
