package com.rinnai.g56scheduler.scheduler

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.rinnai.g56scheduler.data.AppPreferences
import com.rinnai.g56scheduler.data.ScheduleRule
import com.rinnai.g56scheduler.ui.MainActivity

class SchedulerManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun canScheduleExactAlarms(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(appContext.packageName)
    }

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun rescheduleAll() {
        val rules = AppPreferences(appContext).getRules()
        for (rule in rules) {
            if (rule.enabled) {
                scheduleRule(rule)
            } else {
                cancelRule(rule.id)
            }
        }
    }

    fun scheduleRule(rule: ScheduleRule) {
        cancelRule(rule.id)
        if (!rule.enabled) return
        val triggerAt = ScheduleCalculator.nextTriggerMillis(rule) ?: return
        val pi = rulePendingIntent(rule.id, PendingIntent.FLAG_UPDATE_CURRENT)

        if (canScheduleExactAlarms()) {
            val showIntent = PendingIntent.getActivity(
                appContext,
                0,
                Intent(appContext, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarmManager.setAlarmClock(
                AlarmManager.AlarmClockInfo(triggerAt, showIntent),
                pi
            )
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    fun cancelRule(ruleId: String) {
        val existing = PendingIntent.getBroadcast(
            appContext,
            requestCodeFor(ruleId),
            alarmIntent(ruleId),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (existing != null) {
            alarmManager.cancel(existing)
            existing.cancel()
        }
    }

    private fun rulePendingIntent(ruleId: String, flags: Int): PendingIntent {
        return PendingIntent.getBroadcast(
            appContext,
            requestCodeFor(ruleId),
            alarmIntent(ruleId),
            flags or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun alarmIntent(ruleId: String): Intent {
        return Intent(appContext, SchedulerAlarmReceiver::class.java).apply {
            action = ACTION_TRIGGER_RULE
            putExtra(EXTRA_RULE_ID, ruleId)
        }
    }

    private fun requestCodeFor(ruleId: String): Int = ruleId.hashCode() and 0x7FFFFFFF

    companion object {
        const val ACTION_TRIGGER_RULE = "com.rinnai.g56scheduler.ACTION_TRIGGER_RULE"
        const val EXTRA_RULE_ID = "extra_rule_id"
    }
}
