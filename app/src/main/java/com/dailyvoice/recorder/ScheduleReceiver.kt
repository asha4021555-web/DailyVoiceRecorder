package com.dailyvoice.recorder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val start = intent?.action == AlarmSchedule.ACTION_START
        val prefs = context.getSharedPreferences("daily_schedule", Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(if (start) "start_enabled" else "stop_enabled", false)
        if (!enabled) return
        val minute = prefs.getInt(if (start) "start_minute" else "stop_minute", if (start) 420 else 1380)
        AlarmSchedule.schedule(context, start, true, minute)
        if (!start) {
            context.startService(Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_STOP))
            return
        }
        if (Build.VERSION.SDK_INT >= 34) {
            showTapToStartNotification(context)
        } else {
            try {
                val service = Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_START)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(service)
                else context.startService(service)
            } catch (_: Exception) {
                showTapToStartNotification(context)
            }
        }
    }

    private fun showTapToStartNotification(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channelId = "schedule_start"
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(
                channelId, "تنبيه موعد التسجيل", NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "اضغط لبدء التسجيل في الموعد المحدد" })
        }
        val open = PendingIntent.getActivity(
            context, 703,
            Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_START_FROM_SCHEDULE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, channelId)
            else @Suppress("DEPRECATION") Notification.Builder(context)
        manager.notify(703, builder.setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("حان موعد التسجيل")
            .setContentText("اضغط هنا لفتح DayVoice وبدء التسجيل")
            .setContentIntent(open).setAutoCancel(true).build())
    }
}

class ScheduleBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> AlarmSchedule.scheduleAll(context)
        }
    }
}
