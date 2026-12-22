package com.rinnai.g56scheduler.data

import com.rinnai.g56scheduler.rinnai.G56TargetMode
import com.rinnai.g56scheduler.rinnai.TriStateAction
import java.util.UUID

data class AccountSession(
    val phone: String = "",
    val passwordMd5: String = "",
    val token: String = "",
    val userId: String = "",
    val nickName: String = "",
    val selectedMac: String = "",
    val selectedName: String = "",
    val selectedClassId: String = "",
    val selectedAuthCode: String = ""
) {
    fun hasCredentials(): Boolean = phone.isNotBlank() && passwordMd5.isNotBlank()
    fun hasSelectedDevice(): Boolean = selectedMac.isNotBlank()
}

/**
 * ISO daysOfWeek: 1 = 周一 .. 7 = 周日. Empty set means "仅执行一次".
 */
data class ScheduleRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val enabled: Boolean = true,
    val hour: Int,
    val minute: Int,
    val daysOfWeek: List<Int> = listOf(1, 2, 3, 4, 5, 6, 7),
    val targetModeCode: String = G56TargetMode.NORMAL_HEATING.code,
    val rapidHeatingActionCode: String = TriStateAction.KEEP.code,
    val reservationActionCode: String = TriStateAction.KEEP.code,
    val reservationPreset: Int? = null,
    val targetHeatingTemp: Int? = null,
    val targetWaterTemp: Int? = null,
    val lastTriggeredAtMillis: Long = 0L
) {
    fun targetMode(): G56TargetMode = G56TargetMode.fromCode(targetModeCode)
    fun rapidAction(): TriStateAction = TriStateAction.fromCode(rapidHeatingActionCode)
    fun reservationAction(): TriStateAction = TriStateAction.fromCode(reservationActionCode)
}

data class ExecutionLog(
    val id: String = UUID.randomUUID().toString(),
    val timestampMillis: Long = System.currentTimeMillis(),
    val triggerSource: String,
    val ruleName: String,
    val success: Boolean,
    val summary: String,
    val detail: String
)
