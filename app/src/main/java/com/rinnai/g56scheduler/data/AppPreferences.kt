package com.rinnai.g56scheduler.data

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.rinnai.g56scheduler.rinnai.G56LiveStatus

class AppPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    @Synchronized
    fun getSession(): AccountSession {
        val raw = prefs.getString(KEY_SESSION, null) ?: return AccountSession()
        return runCatching { gson.fromJson(raw, AccountSession::class.java) }.getOrNull()
            ?: AccountSession()
    }

    @Synchronized
    fun saveSession(session: AccountSession) {
        prefs.edit().putString(KEY_SESSION, gson.toJson(session)).apply()
    }

    @Synchronized
    fun clearSession() {
        prefs.edit()
            .remove(KEY_SESSION)
            .remove(KEY_CACHED_STATUS)
            .apply()
    }

    @Synchronized
    fun getCachedStatus(): G56LiveStatus? {
        val raw = prefs.getString(KEY_CACHED_STATUS, null) ?: return null
        return runCatching { gson.fromJson(raw, G56LiveStatus::class.java) }.getOrNull()
    }

    @Synchronized
    fun saveCachedStatus(status: G56LiveStatus) {
        prefs.edit().putString(KEY_CACHED_STATUS, gson.toJson(status)).apply()
    }

    @Synchronized
    fun getRules(): List<ScheduleRule> {
        val raw = prefs.getString(KEY_RULES, null) ?: return emptyList()
        val type = object : TypeToken<List<ScheduleRule>>() {}.type
        return runCatching { gson.fromJson<List<ScheduleRule>>(raw, type) }.getOrNull().orEmpty()
    }

    @Synchronized
    fun saveRules(rules: List<ScheduleRule>) {
        prefs.edit().putString(KEY_RULES, gson.toJson(rules)).apply()
    }

    @Synchronized
    fun upsertRule(rule: ScheduleRule) {
        val current = getRules().toMutableList()
        val idx = current.indexOfFirst { it.id == rule.id }
        if (idx >= 0) {
            current[idx] = rule
        } else {
            current.add(rule)
        }
        val sorted = current.sortedWith(compareBy<ScheduleRule> { it.hour }.thenBy { it.minute })
        saveRules(sorted)
    }

    @Synchronized
    fun deleteRule(ruleId: String) {
        val current = getRules().filterNot { it.id == ruleId }
        saveRules(current)
    }

    @Synchronized
    fun getLogs(): List<ExecutionLog> {
        val raw = prefs.getString(KEY_LOGS, null) ?: return emptyList()
        val type = object : TypeToken<List<ExecutionLog>>() {}.type
        return runCatching { gson.fromJson<List<ExecutionLog>>(raw, type) }.getOrNull().orEmpty()
    }

    @Synchronized
    fun appendLog(log: ExecutionLog) {
        val next = (listOf(log) + getLogs()).take(MAX_LOGS)
        prefs.edit().putString(KEY_LOGS, gson.toJson(next)).apply()
    }

    @Synchronized
    fun clearLogs() {
        prefs.edit().remove(KEY_LOGS).apply()
    }

    companion object {
        private const val PREFS_NAME = "rinnai_g56_scheduler_prefs"
        private const val KEY_SESSION = "session_v1"
        private const val KEY_CACHED_STATUS = "cached_status_v1"
        private const val KEY_RULES = "schedule_rules_v1"
        private const val KEY_LOGS = "execution_logs_v1"
        private const val MAX_LOGS = 80
    }
}
