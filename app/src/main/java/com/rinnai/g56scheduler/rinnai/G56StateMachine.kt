package com.rinnai.g56scheduler.rinnai

import com.rinnai.g56scheduler.data.ScheduleRule

sealed class TransitionAction {
    data class MqttToggle(val key: String, val label: String) : TransitionAction()
    data class MqttSetTemp(val key: String, val tempCelsius: Int, val hexData: String, val label: String) : TransitionAction()
    data class HttpReservation(val enable: Boolean, val presetOneBased: Int?, val label: String) : TransitionAction()
    data class Blocked(val reason: String) : TransitionAction()
    data object Completed : TransitionAction()
}

/**
 * Deterministic read-before-write step planner for Rinnai G56 boilers.
 *
 * Official G56 protocol sends toggle pulses ("31") rather than idempotent on/off states for
 * power/heating/eco/outdoor/rapidHeating, so this planner inspects the verified live state before
 * emitting a single step.
 */
object G56StateMachine {

    fun applyMqttEnlUpdates(status: G56LiveStatus, enlList: List<MqttIncomingEnl>): G56LiveStatus {
        var updated = status
        for (item in enlList) {
            val key = item.id?.trim()?.lowercase() ?: continue
            val value = item.data ?: continue
            updated = when (key) {
                "operationmode" -> updated.copy(operationModeHex = value, updatedAtMillis = System.currentTimeMillis())
                "faultcode" -> updated.copy(faultCode = value, updatedAtMillis = System.currentTimeMillis())
                "heatingburningcontrol" -> updated.copy(heatingBurningControl = value, updatedAtMillis = System.currentTimeMillis())
                "heatingoutwatertempcontrol" -> updated.copy(heatingOutWaterTempControl = value, updatedAtMillis = System.currentTimeMillis())
                "heatingtempsettingnm" -> updated.copy(heatingTempNm = RinnaiCrypto.decodeTempHex(value), updatedAtMillis = System.currentTimeMillis())
                "heatingtempsettinghes" -> updated.copy(heatingTempHes = RinnaiCrypto.decodeTempHex(value), updatedAtMillis = System.currentTimeMillis())
                "roomtempsettingnm" -> updated.copy(roomTempNm = RinnaiCrypto.decodeTempHex(value), updatedAtMillis = System.currentTimeMillis())
                "roomtempsettinghes" -> updated.copy(roomTempHes = RinnaiCrypto.decodeTempHex(value), updatedAtMillis = System.currentTimeMillis())
                "hotwatertempsetting", "heattemp" -> updated.copy(hotWaterTemp = RinnaiCrypto.decodeTempHex(value), updatedAtMillis = System.currentTimeMillis())
                "heatingoutletwatertemp" -> updated.copy(heatingOutletWaterTemp = RinnaiCrypto.decodeTempHex(value), updatedAtMillis = System.currentTimeMillis())
                "hotwateroutletwatertemp" -> updated.copy(hotWaterOutletWaterTemp = RinnaiCrypto.decodeTempHex(value), updatedAtMillis = System.currentTimeMillis())
                "roomtemperature" -> updated.copy(roomTemperature = RinnaiCrypto.decodeTempHex(value), updatedAtMillis = System.currentTimeMillis())
                "heatingreservationmode" -> updated.copy(reservationByteStr = value, updatedAtMillis = System.currentTimeMillis())
                else -> updated
            }
        }
        return updated
    }

    fun nextStep(current: G56LiveStatus, rule: ScheduleRule): TransitionAction {
        if (!current.online) {
            return TransitionAction.Blocked("设备当前离线，无法下发控制指令")
        }
        if (current.hasFault) {
            return TransitionAction.Blocked("设备存在故障码 ${current.faultCode}，已安全中止切换")
        }

        val target = G56TargetMode.fromCode(rule.targetModeCode)
        val resAction = TriStateAction.fromCode(rule.reservationActionCode)
        val rapidAction = TriStateAction.fromCode(rule.rapidHeatingActionCode)

        // 1. Optional reservation toggle first when disabling so boiler exits scheduled override
        if (resAction == TriStateAction.DISABLE && current.reservationScheduleEnabled) {
            return TransitionAction.HttpReservation(
                enable = false,
                presetOneBased = null,
                label = "关闭原厂采暖预约开关"
            )
        }

        // 2. Power off target
        if (target == G56TargetMode.POWER_OFF) {
            if (current.powerOn) {
                return TransitionAction.MqttToggle("power", "关闭电源")
            }
            if (resAction == TriStateAction.ENABLE && needsReservationUpdate(current, enable = true, preset = rule.reservationPreset)) {
                return TransitionAction.HttpReservation(
                    enable = true,
                    presetOneBased = rule.reservationPreset,
                    label = "开启原厂采暖预约开关"
                )
            }
            return TransitionAction.Completed
        }

        // 3. Ensure power is ON for all non-off targets
        if (!current.powerOn) {
            return TransitionAction.MqttToggle("power", "打开电源")
        }

        // 4. Enable reservation if requested (after power is on, or alongside heating targets)
        if (resAction == TriStateAction.ENABLE && needsReservationUpdate(current, enable = true, preset = rule.reservationPreset)) {
            return TransitionAction.HttpReservation(
                enable = true,
                presetOneBased = rule.reservationPreset,
                label = "开启原厂采暖预约开关"
            )
        }

        // 5. Reach target base heating mode safely without blind double toggles
        when (target) {
            G56TargetMode.HOT_WATER_ONLY -> {
                if (current.outdoorOn) {
                    return TransitionAction.MqttToggle("outdoorMode", "退出外出模式")
                }
                if (current.ecoOn) {
                    return TransitionAction.MqttToggle("energySavingMode", "退出节能模式")
                }
                if (current.heatingOn) {
                    return TransitionAction.MqttToggle("summerWinter", "关闭采暖（切为仅热水）")
                }
            }

            G56TargetMode.NORMAL_HEATING -> {
                if (!current.heatingOn) {
                    return TransitionAction.MqttToggle("summerWinter", "开启采暖")
                }
                if (current.outdoorOn) {
                    return TransitionAction.MqttToggle("outdoorMode", "退出外出模式（切为普通采暖）")
                }
                if (current.ecoOn) {
                    return TransitionAction.MqttToggle("energySavingMode", "退出节能模式（切为普通采暖）")
                }
            }

            G56TargetMode.ECO_HEATING -> {
                if (!current.heatingOn) {
                    return TransitionAction.MqttToggle("summerWinter", "开启采暖")
                }
                if (current.outdoorOn) {
                    return TransitionAction.MqttToggle("outdoorMode", "退出外出模式")
                }
                if (!current.ecoOn) {
                    return TransitionAction.MqttToggle("energySavingMode", "切换为节能采暖")
                }
            }

            G56TargetMode.OUTDOOR_MODE -> {
                if (!current.heatingOn) {
                    return TransitionAction.MqttToggle("summerWinter", "开启采暖")
                }
                if (current.ecoOn) {
                    return TransitionAction.MqttToggle("energySavingMode", "退出节能模式")
                }
                if (!current.outdoorOn) {
                    return TransitionAction.MqttToggle("outdoorMode", "切换为外出模式")
                }
            }

            G56TargetMode.POWER_OFF -> Unit
        }

        // 6. Optional Rapid Heating toggle (only applies to heating-active modes)
        if (target.supportsRapidHeating()) {
            when (rapidAction) {
                TriStateAction.ENABLE -> if (!current.rapidHeatingOn) {
                    return TransitionAction.MqttToggle("rapidHeating", "开启快速采暖")
                }
                TriStateAction.DISABLE -> if (current.rapidHeatingOn) {
                    return TransitionAction.MqttToggle("rapidHeating", "关闭快速采暖")
                }
                TriStateAction.KEEP -> Unit
            }
        }

        // 7. Optional heating water / room temperature update
        val desiredHeatTemp = rule.targetHeatingTemp
        if (desiredHeatTemp != null && target.supportsHeatingTemp()) {
            val spec = current.currentHeatingTempSpec()
            val isEco = target == G56TargetMode.ECO_HEATING
            val allowed = spec.allowedTemps(isEco)
            val clamped = nearestAllowedTemp(desiredHeatTemp, allowed)
            val tempKey = if (isEco) spec.keyHes else spec.keyNm
            val existing = if (spec.keyNm.startsWith("room")) {
                if (isEco) current.roomTempHes else current.roomTempNm
            } else {
                if (isEco) current.heatingTempHes else current.heatingTempNm
            }
            if (existing != clamped) {
                return TransitionAction.MqttSetTemp(
                    key = tempKey,
                    tempCelsius = clamped,
                    hexData = RinnaiCrypto.encodeTempHex(clamped),
                    label = "设置${if (isEco) "节能" else "普通"}${spec.controlLabel}温度 ${clamped}℃"
                )
            }
        }

        // 8. Optional domestic hot water temperature update
        val desiredWaterTemp = rule.targetWaterTemp
        if (desiredWaterTemp != null) {
            val clamped = nearestAllowedTemp(desiredWaterTemp, ProductIds.VALID_DHW_TEMPS)
            if (current.hotWaterTemp != clamped) {
                return TransitionAction.MqttSetTemp(
                    key = "hotWaterTempSetting",
                    tempCelsius = clamped,
                    hexData = RinnaiCrypto.encodeTempHex(clamped),
                    label = "设置生活热水温度 ${clamped}℃"
                )
            }
        }

        return TransitionAction.Completed
    }

    private fun needsReservationUpdate(
        current: G56LiveStatus,
        enable: Boolean,
        preset: Int?
    ): Boolean {
        if (current.reservationByteStr.isNullOrBlank()) return false
        if (current.reservationScheduleEnabled != enable) return true
        return preset != null && preset in 1..5 && current.reservationPreset != preset
    }

    fun nearestAllowedTemp(requested: Int, allowed: List<Int>): Int {
        if (allowed.isEmpty()) return requested
        return allowed.minBy { kotlin.math.abs(it - requested) }
    }
}
