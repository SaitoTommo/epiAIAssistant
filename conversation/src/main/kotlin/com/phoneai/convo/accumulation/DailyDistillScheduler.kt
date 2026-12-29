package com.phoneai.convo.accumulation

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.work.*
import com.phoneai.convo.llm.AppSettings
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Compatibility entry point for boot/activity hooks. WorkManager owns execution;
 * the alarm only requests a check, with a periodic recovery tick as fallback. */
object DailyDistillScheduler {
    const val RETRY_DELAY_MS = 10 * 60 * 1000L
    const val MAX_CONSECUTIVE_FAILURES = 3
    fun canScheduleExact(context: Context): Boolean {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()
    }
    fun computeNextTrigger(hhmm: String, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        DistillSchedulePolicy.next(hhmm, nowMillis, zone)

    fun rescheduleFromSettings(context: Context, reset: Boolean = false) {
        val settings = AppSettings(context)
        val wm = WorkManager.getInstance(context)
        cancel(context)
        if (reset) settings.accumulationNextAt = 0
        if (!settings.accumulationEnabled || settings.accumulationMode == "manual") {
            settings.accumulationNextAt = 0
            wm.cancelUniqueWork("memory-distill-check")
            return
        }
        wm.enqueueUniquePeriodicWork("memory-distill-check", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DistillCheckWorker>(15, TimeUnit.MINUTES).build())
        if (settings.accumulationMode in setOf("daily", "weekly", "combined")) {
            if (settings.accumulationNextAt == 0L) settings.accumulationNextAt = next(settings)
            val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val at = settings.accumulationNextAt.coerceAtLeast(System.currentTimeMillis() + 1000)
            val pending = pending(context, PendingIntent.FLAG_UPDATE_CURRENT)!!
            if (canScheduleExact(context)) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
        checkSoon(context)
    }

    fun checkSoon(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork("memory-distill-due", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<DistillCheckWorker>().build())
    }

    suspend fun checkDue(context: Context) {
        val s = AppSettings(context)
        if (!s.accumulationEnabled || s.accumulationMode == "manual") return
        val timed = s.accumulationMode in setOf("daily", "weekly", "combined") &&
            s.accumulationNextAt > 0 && System.currentTimeMillis() >= s.accumulationNextAt
        val pending = DistillProgressStore.pending(context).size
        val counted = s.accumulationMode in setOf("turns", "combined") && pending >= s.accumulationTurnThreshold
        // After exhausted retries, avoid re-enqueueing the same failure every tick.
        val last = AccumulationRunStore.latest(context)
        val coolingDown = last?.status == DistillRunStatus.FAILED &&
            System.currentTimeMillis() - (last.finishedAt ?: last.startedAt) < 6 * 60 * 60 * 1000L
        val queued = DistillRequests.peek(context)
        if (queued != null) {
            if (!queued.manual && DistillProgressStore.pending(context, queued.recentOnly).isEmpty()) {
                DistillRequests.complete(context, queued)
            } else if (!coolingDown) {
                DistillWorker.resume(context)
            }
        }
        val activeQueued = DistillRequests.peek(context)
        if ((timed || counted) && !coolingDown && pending > 0 && activeQueued?.recentOnly != false) {
            DistillWorker.enqueue(context)
        } else if (!coolingDown && activeQueued == null && s.recentSummaryTurnThreshold > 0) {
            val recentPending = DistillProgressStore.pending(context, recent = true).size
            if (recentPending > 0 && recentPending >= s.recentSummaryTurnThreshold) {
                DistillWorker.enqueue(context, recentOnly = true)
            }
        }
        if (timed) {
            s.accumulationNextAt = next(s)
            rescheduleFromSettings(context)
        }
    }

    private fun next(s: AppSettings): Long = DistillSchedulePolicy.next(s.accumulationTime,
        System.currentTimeMillis(), ZoneId.systemDefault(), if (s.accumulationMode == "daily") null else s.accumulationWeekday)

    fun cancel(context: Context) {
        pending(context, PendingIntent.FLAG_NO_CREATE)?.let {
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(it); it.cancel()
        }
    }
    private fun pending(context: Context, flag: Int): PendingIntent? = PendingIntent.getBroadcast(context, 0,
        Intent(context, DailyDistillReceiver::class.java).apply {
            action = DailyDistillReceiver.ACTION_RUN_DAILY_DISTILL
            data = Uri.parse("phoneai://daily-distill")
        }, flag or PendingIntent.FLAG_IMMUTABLE)
}
