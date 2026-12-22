package com.rinnai.g56scheduler.scheduler

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.rinnai.g56scheduler.App
import com.rinnai.g56scheduler.R
import com.rinnai.g56scheduler.data.AppPreferences
import com.rinnai.g56scheduler.data.ExecutionLog
import com.rinnai.g56scheduler.rinnai.G56Executor
import com.rinnai.g56scheduler.ui.MainActivity
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class RuleExecutionService : Service() {

    private val worker = Executors.newSingleThreadExecutor()
    private val activeTasks = AtomicInteger(0)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafely("正在连接林内云端执行定时切换...")

        val ruleId = intent?.getStringExtra(EXTRA_RULE_ID)
        val triggerSource = intent?.getStringExtra(EXTRA_TRIGGER_SOURCE) ?: "定时触发"
        if (ruleId.isNullOrBlank()) {
            if (activeTasks.get() == 0) stopSelf(startId)
            return START_NOT_STICKY
        }

        activeTasks.incrementAndGet()
        worker.execute {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            val wakeLock = pm?.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "RinnaiG56Scheduler:ExecWakeLock"
            )?.apply {
                acquire(60_000L)
            }
            try {
                handleExecution(ruleId, triggerSource)
            } finally {
                if (wakeLock?.isHeld == true) {
                    runCatching { wakeLock.release() }
                }
                if (activeTasks.decrementAndGet() <= 0) {
                    stopSelf(startId)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun handleExecution(ruleId: String, triggerSource: String) {
        val prefs = AppPreferences(applicationContext)
        val rule = prefs.getRules().firstOrNull { it.id == ruleId }
        if (rule == null) {
            prefs.appendLog(
                ExecutionLog(
                    triggerSource = triggerSource,
                    ruleName = "未知规则",
                    success = false,
                    summary = "规则不存在或已被删除",
                    detail = "ruleId=$ruleId"
                )
            )
            return
        }

        // Reschedule next occurrence immediately before network run if recurring
        val scheduler = SchedulerManager(applicationContext)
        if (triggerSource == "定时触发") {
            val now = System.currentTimeMillis()
            val updated = if (rule.daysOfWeek.isEmpty()) {
                rule.copy(enabled = false, lastTriggeredAtMillis = now)
            } else {
                rule.copy(lastTriggeredAtMillis = now)
            }
            prefs.upsertRule(updated)
            if (updated.enabled) {
                scheduler.scheduleRule(updated)
            } else {
                scheduler.cancelRule(updated.id)
            }
        }

        updateForegroundNotification("正在执行：${rule.name} -> ${rule.targetMode().displayName}")
        val executor = G56Executor(prefs)
        val outcome = executor.executeRule(rule)

        prefs.appendLog(
            ExecutionLog(
                triggerSource = triggerSource,
                ruleName = "${ScheduleCalculator.formatTime(rule.hour, rule.minute)} · ${rule.name}",
                success = outcome.success,
                summary = outcome.summary,
                detail = outcome.detail
            )
        )

        postResultNotification(
            title = if (outcome.success) {
                "G56切换完成 · ${rule.name}"
            } else {
                "G56切换提示 · ${rule.name}"
            },
            body = outcome.summary
        )

        sendBroadcast(Intent(ACTION_EXECUTION_FINISHED).setPackage(packageName))
    }

    private fun startForegroundSafely(contentText: String) {
        val notification = buildForegroundNotification(contentText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIF_FOREGROUND_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_FOREGROUND_ID, notification)
        }
    }

    private fun updateForegroundNotification(contentText: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIF_FOREGROUND_ID, buildForegroundNotification(contentText))
    }

    private fun buildForegroundNotification(contentText: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, App.CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_launcher_boiler)
            .setContentTitle("林内G56定时助手运行中")
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .build()
    }

    private fun postResultNotification(title: String, body: String) {
        if (!SchedulerManager(this).hasNotificationPermission()) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val openAppIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, App.CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_launcher_boiler)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)
            .build()
        nm.notify((System.currentTimeMillis() % 100000).toInt() + 2000, notif)
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val ACTION_EXECUTION_FINISHED = "com.rinnai.g56scheduler.EXECUTION_FINISHED"
        private const val EXTRA_RULE_ID = "rule_id"
        private const val EXTRA_TRIGGER_SOURCE = "trigger_source"
        private const val NOTIF_FOREGROUND_ID = 1001

        fun buildExecuteIntent(context: Context, ruleId: String, triggerSource: String): Intent {
            return Intent(context, RuleExecutionService::class.java).apply {
                putExtra(EXTRA_RULE_ID, ruleId)
                putExtra(EXTRA_TRIGGER_SOURCE, triggerSource)
            }
        }
    }
}
