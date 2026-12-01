package com.gxy.bingtalk.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.gxy.bingtalk.service.KeepAliveService
import com.gxy.bingtalk.utils.AlarmScheduler

/**
 * 开机自启广播接收器：重启后自动拉起保活服务并恢复未过期的定时打卡闹钟
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            KeepAliveService.start(context)
            val now = System.currentTimeMillis()
            val amTime = AlarmScheduler.getSavedTime(context, "am")
            if (amTime > now) {
                AlarmScheduler.schedule(context, "am", amTime)
            }
            val pmTime = AlarmScheduler.getSavedTime(context, "pm")
            if (pmTime > now) {
                AlarmScheduler.schedule(context, "pm", pmTime)
            }
        }
    }
}
