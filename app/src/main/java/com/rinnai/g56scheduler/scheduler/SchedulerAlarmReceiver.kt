package com.rinnai.g56scheduler.scheduler

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.core.content.ContextCompat

class SchedulerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ruleId = intent.getStringExtra(SchedulerManager.EXTRA_RULE_ID) ?: return
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = pm?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "RinnaiG56Scheduler:AlarmWakeLock"
        )?.apply {
            acquire(15_000L)
        }
        try {
            val serviceIntent = RuleExecutionService.buildExecuteIntent(
                context = context,
                ruleId = ruleId,
                triggerSource = "定时触发"
            )
            ContextCompat.startForegroundService(context, serviceIntent)
        } finally {
            if (wakeLock?.isHeld == true) {
                runCatching { wakeLock.release() }
            }
        }
    }
}
