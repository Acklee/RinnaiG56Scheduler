package com.rinnai.g56scheduler

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.rinnai.g56scheduler.scheduler.SchedulerManager

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        SchedulerManager(this).rescheduleAll()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val serviceChannel = NotificationChannel(
                CHANNEL_SERVICE,
                getString(R.string.channel_service_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "定时切换壁挂炉模式时的后台执行状态"
            }
            val resultChannel = NotificationChannel(
                CHANNEL_RESULT,
                getString(R.string.channel_result_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "定时任务执行成功或异常通知"
            }
            nm.createNotificationChannel(serviceChannel)
            nm.createNotificationChannel(resultChannel)
        }
    }

    companion object {
        const val CHANNEL_SERVICE = "g56_execution_service"
        const val CHANNEL_RESULT = "g56_execution_result"
    }
}
