package com.rinnai.g56scheduler.scheduler

import com.rinnai.g56scheduler.data.ScheduleRule
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

object ScheduleCalculator {

    private val DATE_TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm")

    /**
     * Computes next wall-clock epoch millis strictly after [nowMillis].
     * ISO dayOfWeek: 1 = Monday .. 7 = Sunday; empty list = one-shot next occurrence.
     */
    fun nextTriggerMillis(
        rule: ScheduleRule,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long? {
        if (!rule.enabled) return null
        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zoneId)
        val validDays = rule.daysOfWeek.filter { it in 1..7 }.toSet()

        for (dayOffset in 0..7) {
            val candidateDate = now.toLocalDate().plusDays(dayOffset.toLong())
            if (validDays.isNotEmpty() && candidateDate.dayOfWeek.value !in validDays) {
                continue
            }
            val candidate = candidateDate.atTime(rule.hour.coerceIn(0, 23), rule.minute.coerceIn(0, 59))
                .atZone(zoneId)
            val candidateMillis = candidate.toInstant().toEpochMilli()
            // Require at least 1s ahead to prevent firing twice inside the same triggered minute
            if (candidateMillis > nowMillis + 1_000L) {
                return candidateMillis
            }
            if (validDays.isEmpty() && dayOffset == 0) {
                // One-shot missed today -> schedule tomorrow
                continue
            }
        }
        return null
    }

    fun formatDays(daysOfWeek: List<Int>): String {
        val sorted = daysOfWeek.filter { it in 1..7 }.distinct().sorted()
        if (sorted.isEmpty()) return "仅一次"
        if (sorted.size == 7) return "每天"
        if (sorted == listOf(1, 2, 3, 4, 5)) return "工作日 (周一至周五)"
        if (sorted == listOf(6, 7)) return "周末 (周六、周日)"
        val labels = mapOf(1 to "一", 2 to "二", 3 to "三", 4 to "四", 5 to "五", 6 to "六", 7 to "日")
        return "每周" + sorted.joinToString("、") { labels[it].orEmpty() }
    }

    fun formatTime(hour: Int, minute: Int): String = "%02d:%02d".format(hour, minute)

    fun formatNextRun(rule: ScheduleRule, nowMillis: Long = System.currentTimeMillis()): String {
        if (!rule.enabled) return "已停用"
        val next = nextTriggerMillis(rule, nowMillis) ?: return "未计划"
        val zdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(next), ZoneId.systemDefault())
        return "下次: ${zdt.format(DATE_TIME_FMT)}"
    }
}
