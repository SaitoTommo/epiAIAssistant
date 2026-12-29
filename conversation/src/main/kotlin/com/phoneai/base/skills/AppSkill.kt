package com.phoneai.base.skills

import android.app.ActivityManager
import android.app.Activity
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AppSkill(private val context: Context) {
    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager
    private val mainHandler = Handler(Looper.getMainLooper())

    fun listInstalledApps(query: String, includeSystem: Boolean, limit: Int): JsonObject {
        val normalizedQuery = query.trim()
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val rows = queryLaunchableActivities(launcherIntent)
            .mapNotNull { info ->
                val activity = info.activityInfo ?: return@mapNotNull null
                val packageName = activity.packageName ?: return@mapNotNull null
                val label = runCatching {
                    activity.loadLabel(packageManager)?.toString()
                }.getOrNull().orEmpty()
                val appInfo = runCatching { getApplicationInfo(packageName) }.getOrNull()
                val isSystem = appInfo?.let { it.flags and ApplicationInfo.FLAG_SYSTEM != 0 } ?: false
                if (!includeSystem && isSystem) return@mapNotNull null
                if (normalizedQuery.isNotBlank()) {
                    val haystack = "$label $packageName ${activity.name}".lowercase()
                    if (!haystack.contains(normalizedQuery.lowercase())) return@mapNotNull null
                }
                AppRow(
                    label = label.ifBlank { packageName },
                    packageName = packageName,
                    activityName = activity.name.orEmpty(),
                    isSystem = isSystem,
                )
            }
            .distinctBy { it.packageName }
            .sortedWith(compareBy<AppRow> { it.isSystem }.thenBy { it.label.lowercase() })
            .take(limit.coerceIn(1, 200))

        return buildJsonObject {
            put("count", rows.size)
            put("query", normalizedQuery)
            put("raw_query", query)
            put("include_system", includeSystem)
            putJsonArray("apps") {
                rows.forEach { row ->
                    add(buildJsonObject {
                        put("label", row.label)
                        put("package_name", row.packageName)
                        put("activity_name", row.activityName)
                        put("is_system", row.isSystem)
                    })
                }
            }
        }
    }

    fun listForegroundApps(windowMinutes: Int): JsonObject {
        val safeWindow = windowMinutes.coerceIn(1, 60)
        val usageAccess = hasUsageStatsAccess()
        val candidates = linkedMapOf<String, ForegroundRow>()
        if (usageAccess) {
            val end = System.currentTimeMillis()
            val start = end - safeWindow * 60_000L
            val events = usageStatsManager().queryEvents(start, end)
            val event = UsageEvents.Event()
            var lastSeen: ForegroundRow? = null
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val packageName = event.packageName ?: continue
                val className = event.className ?: ""
                when {
                    isForegroundEvent(event.eventType) -> {
                        val row = describePackage(
                            packageName = packageName,
                            className = className,
                            source = "usage_events",
                            confidence = "foreground",
                            lastSeenAt = event.timeStamp,
                        )
                        candidates[packageName] = row
                        lastSeen = row
                    }
                    isBackgroundEvent(event.eventType) -> {
                        candidates.remove(packageName)
                    }
                }
            }
            if (candidates.isEmpty() && lastSeen != null) {
                candidates[lastSeen.packageName] = lastSeen.copy(confidence = "recent_foreground")
            }
        }

        runningForegroundProcesses().forEach { row ->
            candidates.putIfAbsent(row.packageName, row)
        }

        return buildJsonObject {
            put("usage_access_granted", usageAccess)
            put("window_minutes", safeWindow)
            put("count", candidates.size)
            if (!usageAccess) {
                put("needs_usage_access", true)
                put("settings_action", Settings.ACTION_USAGE_ACCESS_SETTINGS)
                put("note", "Android requires Usage Access to identify other foreground apps reliably.")
            }
            putJsonArray("apps") {
                candidates.values
                    .sortedByDescending { it.lastSeenAt }
                    .forEach { row ->
                        add(buildJsonObject {
                            put("label", row.label)
                            put("package_name", row.packageName)
                            put("class_name", row.className)
                            put("is_system", row.isSystem)
                            put("source", row.source)
                            put("confidence", row.confidence)
                            put("last_seen_at", row.lastSeenAt)
                        })
                    }
            }
        }
    }

    fun openApp(packageName: String): JsonObject {
        val label = labelForPackage(packageName)
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            ?: return buildJsonObject {
                put("success", false)
                put("package_name", packageName)
                put("error", "No launchable activity found for this package.")
            }
        val component = launchIntent.component
        val result = requestConversationLaunch(packageName, component?.className.orEmpty())
        return buildJsonObject {
            put("success", result.success)
            put("package_name", packageName)
            put("label", label)
            put("activity_name", component?.className.orEmpty())
            put("launch_requested_via", "conversation_foreground_receiver")
            put(
                "visible_behavior",
                if (result.success) {
                    "PhoneAI Assistant asks Android to bring the target app to the foreground."
                } else {
                    "No visible app switch was confirmed."
                },
            )
            put(
                "invisible_behavior",
                "PhoneAI sends a signature-protected ordered command to the foreground Assistant app, because Base's background MCP service cannot reliably launch activities directly on modern Android.",
            )
            if (!result.success) {
                put("error", result.message)
            }
        }
    }

    private fun requestConversationLaunch(packageName: String, activityName: String): LaunchResult {
        val command = Intent(ACTION_CONVERSATION_OPEN_APP)
            .setClassName(CONVERSATION_PACKAGE, CONVERSATION_APP_LAUNCH_RECEIVER)
            .putExtra(EXTRA_PACKAGE, packageName)
            .putExtra(EXTRA_ACTIVITY, activityName)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)

        val latch = CountDownLatch(1)
        var result = LaunchResult(false, "No response from PhoneAI Assistant.")
        val callback = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                result = LaunchResult(
                    success = resultCode == Activity.RESULT_OK,
                    message = resultData ?: if (resultCode == Activity.RESULT_OK) "launched" else "launch failed",
                )
                latch.countDown()
            }
        }

        return try {
            appContext.sendOrderedBroadcast(
                command,
                null,
                callback,
                mainHandler,
                Activity.RESULT_CANCELED,
                "No receiver handled the launch command.",
                Bundle.EMPTY,
            )
            if (!latch.await(2, TimeUnit.SECONDS)) {
                LaunchResult(false, "Timed out waiting for PhoneAI Assistant to launch the app.")
            } else {
                result
            }
        } catch (e: Exception) {
            LaunchResult(false, e.message ?: "launch command failed")
        }
    }

    fun closeApp(packageName: String, sendHomeIfRecentForeground: Boolean): JsonObject {
        val exists = runCatching { getApplicationInfo(packageName) }.isSuccess
        if (!exists) {
            return buildJsonObject {
                put("success", false)
                put("package_name", packageName)
                put("error", "Package is not installed or not visible to PhoneAI.")
            }
        }
        val label = labelForPackage(packageName)
        val recentForeground = hasUsageStatsAccess() && isRecentlyForeground(packageName)
        val sentHome = sendHomeIfRecentForeground && recentForeground && launchHome()
        val killRequested = runCatching {
            activityManager().killBackgroundProcesses(packageName)
        }.isSuccess
        if (sentHome) {
            mainHandler.postDelayed({
                runCatching { activityManager().killBackgroundProcesses(packageName) }
            }, 700L)
        }

        return buildJsonObject {
            put("success", killRequested || sentHome)
            put("package_name", packageName)
            put("label", label)
            put("recent_foreground", recentForeground)
            put("sent_home", sentHome)
            put("kill_background_requested", killRequested)
            put("visible_behavior", if (sentHome) "Home screen is shown, moving the target app out of the foreground." else "No foreground UI change unless Android had a killable background process.")
            put("invisible_behavior", "Requested ActivityManager.killBackgroundProcesses; Android may ignore it for foreground, protected, or recently active apps.")
            put("limitation", "A normal third-party app cannot force-stop arbitrary packages. Full force-stop requires system, root, device-owner, or adb privileges.")
        }
    }

    fun openAppSettings(packageName: String): JsonObject {
        return try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.parse("package:$packageName")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
            buildJsonObject {
                put("success", true)
                put("package_name", packageName)
                put("visible_behavior", "System App info page is opened for the package.")
            }
        } catch (e: Exception) {
            buildJsonObject {
                put("success", false)
                put("package_name", packageName)
                put("error", e.message ?: "open settings failed")
            }
        }
    }

    private fun runningForegroundProcesses(): List<ForegroundRow> {
        return activityManager().runningAppProcesses.orEmpty()
            .filter {
                it.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND ||
                    it.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
            }
            .flatMap { process ->
                process.pkgList.orEmpty().map { packageName ->
                    describePackage(
                        packageName = packageName,
                        className = "",
                        source = "running_processes",
                        confidence = "visible_or_foreground_process",
                        lastSeenAt = System.currentTimeMillis(),
                    )
                }
            }
            .filterNot { it.packageName == appContext.packageName }
    }

    private fun describePackage(
        packageName: String,
        className: String,
        source: String,
        confidence: String,
        lastSeenAt: Long,
    ): ForegroundRow {
        val appInfo = runCatching { getApplicationInfo(packageName) }.getOrNull()
        val isSystem = appInfo?.let { it.flags and ApplicationInfo.FLAG_SYSTEM != 0 } ?: false
        return ForegroundRow(
            label = appInfo?.loadLabel(packageManager)?.toString().orEmpty().ifBlank { packageName },
            packageName = packageName,
            className = className,
            isSystem = isSystem,
            source = source,
            confidence = confidence,
            lastSeenAt = lastSeenAt,
        )
    }

    private fun hasUsageStatsAccess(): Boolean {
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps().unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                appContext.packageName,
            )
        } else {
            @Suppress("DEPRECATION")
            appOps().checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                appContext.packageName,
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun isRecentlyForeground(packageName: String): Boolean {
        val end = System.currentTimeMillis()
        val start = end - 2 * 60_000L
        val events = usageStatsManager().queryEvents(start, end)
        val event = UsageEvents.Event()
        var foreground = false
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.packageName != packageName) continue
            when {
                isForegroundEvent(event.eventType) -> foreground = true
                isBackgroundEvent(event.eventType) -> foreground = false
            }
        }
        return foreground
    }

    private fun launchHome(): Boolean {
        return try {
            val home = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(home)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun isForegroundEvent(eventType: Int): Boolean {
        return eventType == UsageEvents.Event.MOVE_TO_FOREGROUND ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && eventType == UsageEvents.Event.ACTIVITY_RESUMED)
    }

    private fun isBackgroundEvent(eventType: Int): Boolean {
        return eventType == UsageEvents.Event.MOVE_TO_BACKGROUND ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && eventType == UsageEvents.Event.ACTIVITY_PAUSED)
    }

    private fun labelForPackage(packageName: String): String =
        runCatching { getApplicationInfo(packageName).loadLabel(packageManager)?.toString() }
            .getOrNull()
            .orEmpty()
            .ifBlank { packageName }

    private fun queryLaunchableActivities(intent: Intent) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(intent, 0)
        }

    private fun getApplicationInfo(packageName: String): ApplicationInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getApplicationInfo(packageName, 0)
        }

    private fun usageStatsManager() = appContext.getSystemService(UsageStatsManager::class.java)
    private fun activityManager() = appContext.getSystemService(ActivityManager::class.java)
    private fun appOps() = appContext.getSystemService(AppOpsManager::class.java)

    private data class LaunchResult(
        val success: Boolean,
        val message: String,
    )

    private data class AppRow(
        val label: String,
        val packageName: String,
        val activityName: String,
        val isSystem: Boolean,
    )

    private data class ForegroundRow(
        val label: String,
        val packageName: String,
        val className: String,
        val isSystem: Boolean,
        val source: String,
        val confidence: String,
        val lastSeenAt: Long,
    )

    private companion object {
        const val CONVERSATION_PACKAGE = "com.phoneai.convo"
        const val CONVERSATION_APP_LAUNCH_RECEIVER = "com.phoneai.convo.assist.AppLaunchReceiver"
        const val ACTION_CONVERSATION_OPEN_APP = "com.phoneai.convo.action.OPEN_APP"
        const val EXTRA_PACKAGE = "package_name"
        const val EXTRA_ACTIVITY = "activity_name"
    }
}
