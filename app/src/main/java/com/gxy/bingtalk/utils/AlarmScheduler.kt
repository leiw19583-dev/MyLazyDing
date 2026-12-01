package com.gxy.bingtalk.utils

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.gxy.bingtalk.receiver.DingAlarmReceiver

object AlarmScheduler {
    private const val PREF_NAME = "ding_alarm"
    private const val KEY_AM_TIME = "am_target_time"
    private const val KEY_PM_TIME = "pm_target_time"

    private fun getAlarmPendingIntent(
        context: Context,
        type: String,
        targetTimeMillis: Long = 0L
    ): PendingIntent {
        val intent = Intent(context, DingAlarmReceiver::class.java).apply {
            action = DingAlarmReceiver.ACTION_DING_ALARM
            putExtra("alarm_type", type)
            putExtra("target_time", targetTimeMillis)
        }
        return PendingIntent.getBroadcast(
            context, type.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun schedule(context: Context, type: String, targetTimeMillis: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = getAlarmPendingIntent(context, type, targetTimeMillis)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, targetTimeMillis, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, targetTimeMillis, pendingIntent)
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, targetTimeMillis, pendingIntent)
        } else {
            alarmManager.setExact(AlarmManager.RTC_WAKEUP, targetTimeMillis, pendingIntent)
        }

        // 持久化闹钟时间，App 重启后可恢复 UI
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        if (type == "am") {
            prefs.edit().putLong(KEY_AM_TIME, targetTimeMillis).apply()
        } else {
            prefs.edit().putLong(KEY_PM_TIME, targetTimeMillis).apply()
        }
    }

    fun cancel(context: Context, type: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(getAlarmPendingIntent(context, type))

        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        if (type == "am") {
            prefs.edit().remove(KEY_AM_TIME).apply()
        } else {
            prefs.edit().remove(KEY_PM_TIME).apply()
        }
    }

    fun getSavedTime(context: Context, type: String): Long {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return if (type == "am") prefs.getLong(KEY_AM_TIME, 0)
        else prefs.getLong(KEY_PM_TIME, 0)
    }
}
