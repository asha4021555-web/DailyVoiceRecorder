package com.dailyvoice.recorder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar

object AlarmSchedule {
    private const val PREFS = "daily_schedule"
    private const val START_ENABLED = "start_enabled"
    private const val STOP_ENABLED = "stop_enabled"
    private const val START_MINUTE = "start_minute"
    private const val STOP_MINUTE = "stop_minute"
    const val ACTION_START = "com.dailyvoice.recorder.SCHEDULE_START"
    const val ACTION_STOP = "com.dailyvoice.recorder.SCHEDULE_STOP"
    private const val REQUEST_START = 701
    private const val REQUEST_STOP = 702

    fun scheduleAll(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        schedule(context, true, prefs.getBoolean(START_ENABLED, false), prefs.getInt(START_MINUTE, 420))
        schedule(context, false, prefs.getBoolean(STOP_ENABLED, false), prefs.getInt(STOP_MINUTE, 1380))
    }

    fun schedule(context: Context, isStart: Boolean, enabled: Boolean, minuteOfDay: Int) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val request = if (isStart) REQUEST_START else REQUEST_STOP
        val action = if (isStart) ACTION_START else ACTION_STOP
        val pending = PendingIntent.getBroadcast(
            context, request, Intent(context, ScheduleReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        manager.cancel(pending)
        if (!enabled) return
        val now = Calendar.getInstance()
        val next = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, minuteOfDay / 60)
            set(Calendar.MINUTE, minuteOfDay % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now.timeInMillis) add(Calendar.DAY_OF_YEAR, 1)
        }
        if (Build.VERSION.SDK_INT >= 31 && !manager.canScheduleExactAlarms()) {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.timeInMillis, pending)
        } else {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.timeInMillis, pending)
        }
    }
}
