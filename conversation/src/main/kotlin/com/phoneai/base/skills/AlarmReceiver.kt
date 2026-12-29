package com.phoneai.base.skills

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.phoneai.base.BaseEventLog
import com.phoneai.convo.MainActivity

/**
 * Fires when an AlarmManager-scheduled alarm or timer triggers.
 */
class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val kind = intent.getStringExtra(EXTRA_KIND) ?: KIND_ALARM
        val skill = AlarmSkill(context)

        if (kind == KIND_TIMER) {
            handleTimer(context, intent, skill)
            return
        }

        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID) ?: ""
        val entry = alarmId.takeIf { it.isNotBlank() }?.let { skill.getAlarm(it) }
        if (entry != null && !entry.enabled) {
            BaseEventLog.add("Alarm fired but ignored because disabled: id=$alarmId")
            return
        }
        val label = entry?.label ?: intent.getStringExtra(EXTRA_LABEL) ?: "闹钟"
        val soundUri = (entry?.let { skill.effectiveRingtoneUri(it) }
            ?: intent.getStringExtra(EXTRA_RINGTONE_URI))
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val notifId = alarmId.hashCode() and Int.MAX_VALUE
        Log.i(TAG, "alarm fired: id=$alarmId label=$label")
        BaseEventLog.add("Alarm fired: id=$alarmId label=$label")
        if (entry != null) {
            skill.handleAlarmFired(entry)
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "$CHANNEL_ID.${soundUri.toString().hashCode() and Int.MAX_VALUE}"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val channel = NotificationChannel(channelId, "闹钟", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(soundUri, attrs)
                enableVibration(true)
            }
            nm.createNotificationChannel(channel)
        }

        val tapPi = notificationTapIntent(context, notifId)
        val notif = NotificationCompat.Builder(context, channelId)
            .setContentTitle("闹钟")
            .setContentText(label)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setSound(soundUri)
            .setFullScreenIntent(tapPi, false)
            .build()
        nm.notify(notifId, notif)
    }

    private fun handleTimer(context: Context, intent: Intent, skill: AlarmSkill) {
        val timerId = intent.getStringExtra(EXTRA_TIMER_ID) ?: ""
        val entry = timerId.takeIf { it.isNotBlank() }?.let { skill.getTimer(it) }
        if (entry != null && !entry.enabled) {
            BaseEventLog.add("Timer fired but ignored because disabled: id=$timerId")
            return
        }
        val label = entry?.label ?: intent.getStringExtra(EXTRA_LABEL) ?: "倒计时"
        val soundUri = (entry?.let { skill.effectiveTimerRingtoneUri(it) }
            ?: intent.getStringExtra(EXTRA_RINGTONE_URI))
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val notifId = ("timer:$timerId").hashCode() and Int.MAX_VALUE
        BaseEventLog.add("Timer fired: id=$timerId label=$label")
        if (entry != null) {
            skill.handleTimerFired(entry)
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "$TIMER_CHANNEL_ID.${soundUri.toString().hashCode() and Int.MAX_VALUE}"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val channel = NotificationChannel(channelId, "倒计时", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(soundUri, attrs)
                enableVibration(true)
            }
            nm.createNotificationChannel(channel)
        }

        val tapPi = notificationTapIntent(context, notifId)
        val notif = NotificationCompat.Builder(context, channelId)
            .setContentTitle("倒计时结束")
            .setContentText(label)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setSound(soundUri)
            .setFullScreenIntent(tapPi, false)
            .build()
        nm.notify(notifId, notif)
    }

    private fun notificationTapIntent(context: Context, requestCode: Int): PendingIntent {
        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            tapIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    companion object {
        const val EXTRA_KIND = "phoneai.alarm.kind"
        const val KIND_ALARM = "alarm"
        const val KIND_TIMER = "timer"
        const val EXTRA_LABEL = "phoneai.alarm.label"
        const val EXTRA_ALARM_ID = "phoneai.alarm.id"
        const val EXTRA_TIMER_ID = "phoneai.timer.id"
        const val EXTRA_RINGTONE_URI = "phoneai.alarm.ringtone_uri"
        private const val CHANNEL_ID = "phoneai_alarm"
        private const val TIMER_CHANNEL_ID = "phoneai_timer"
        private const val TAG = "PhoneAI-Convo"
    }
}
