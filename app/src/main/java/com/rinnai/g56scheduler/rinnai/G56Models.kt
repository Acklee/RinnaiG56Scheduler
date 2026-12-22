package com.rinnai.g56scheduler.rinnai

import com.google.gson.annotations.SerializedName

data class RinnaiBean<T>(
    val success: Boolean = false,
    val data: T? = null,
    val message: String? = null,
    val code: Int? = null
)

data class LoginData(
    val id: String? = null,
    val token: String? = null,
    val nickName: String? = null,
    val identityLevel: String? = null
)

data class DeviceListData(
    val list: List<DeviceItem> = emptyList()
)

data class DeviceItem(
    val id: String? = null,
    val classID: String? = null,
    val name: String? = null,
    val mac: String? = null,
    val authCode: String? = null,
    val online: String? = null,
    val share: Boolean = false,
    val bindShare: Boolean = false,
    val parameter: ProcessParameterData? = null,
    val parameterMap: Map<String, Any?>? = null
) {
    fun isG56Series(): Boolean = classID == ProductIds.G56 || classID == ProductIds.G56_ZR

    fun isDeviceOnline(): Boolean = online == "1" || online == "01" || online.equals("true", ignoreCase = true)
}

data class ProcessParameterData(
    val power: String? = null,
    val operationMode: String? = null,
    val faultCode: String? = null,
    val online: Boolean? = null,
    val burningState: String? = null,
    val burningStateCH: String? = null,
    val burningStateDHW: String? = null,
    val heatingTempSetting: String? = null,
    val heatingTempSettingNM: String? = null,
    val heatingTempSettingHES: String? = null,
    val hotWaterTempSetting: String? = null,
    val roomTempSetting: String? = null,
    val roomTempSettingNM: String? = null,
    val roomTempSettingHES: String? = null,
    val roomTemperature: String? = null,
    val heatingBurningControl: String? = null,
    val heatingOutWaterTempControl: String? = null,
    val heatingReservationMode: String? = null,
    val heatingOutletWaterTemp: String? = null,
    val hotWaterOutletWaterTemp: String? = null,
    val returnWaterTemp: String? = null,
    val ecoMode: String? = null,
    val rapidHeating: String? = null,
    val outdoorMode: String? = null
)

data class ScheduleInfoData(
    val byteStr: String? = null,
    val heatingReservationMode: String? = null,
    val hotWaterReservationMode: String? = null,
    val mac: String? = null,
    val type: String? = null
)

data class MqttEnl(
    val id: String,
    val data: String
)

data class MqttBean(
    val ptn: String,
    val code: String,
    val id: String,
    val sum: String,
    val enl: List<MqttEnl>
) {
    companion object {
        fun command(
            authCode: String,
            classId: String,
            key: String,
            value: String
        ): MqttBean {
            val padded = if (value.length == 1) "0$value" else value
            return MqttBean(
                ptn = "J00",
                code = authCode,
                id = classId,
                sum = "1",
                enl = listOf(MqttEnl(id = key, data = padded))
            )
        }

        fun query(classId: String): MqttBean = MqttBean(
            ptn = "J00",
            code = "",
            id = classId,
            sum = "0",
            enl = emptyList()
        )
    }
}

data class MqttIncomingBean(
    val ptn: String? = null,
    val online: String? = null,
    val enl: List<MqttIncomingEnl>? = null
)

data class MqttIncomingEnl(
    val id: String? = null,
    val data: String? = null
)

data class EpochPayload(
    @SerializedName("ptn") val ptn: String = "JA4",
    @SerializedName("epoch") val epoch: Long
)

object ProductIds {
    const val G56 = "0F06000C"
    const val G56_ZR = "0F06001B"
    const val SCHEDULE_TYPE_G56 = "G56_HEAT_OVEN"

    val VALID_DHW_TEMPS = (35..47).toList() + listOf(50, 55, 60)

    val RESERVATION_PRESET_NAMES = listOf(
        1 to "标准型",
        2 to "上班族",
        3 to "节能型",
        4 to "自定义1",
        5 to "自定义2"
    )
}

enum class G56TargetMode(
    val code: String,
    val displayName: String,
    val shortDescription: String
) {
    NORMAL_HEATING("NORMAL_HEATING", "普通采暖", "开机 + 采暖开（常规供暖）"),
    ECO_HEATING("ECO_HEATING", "节能采暖", "开机 + 采暖开 + 节能模式"),
    OUTDOOR_MODE("OUTDOOR_MODE", "外出模式", "开机 + 采暖开 + 外出防冻"),
    HOT_WATER_ONLY("HOT_WATER_ONLY", "仅热水（关采暖）", "开机 + 采暖关闭（夏季模式）"),
    POWER_OFF("POWER_OFF", "关机", "关闭设备电源");

    fun supportsHeatingTemp(): Boolean = this == NORMAL_HEATING || this == ECO_HEATING
    fun supportsRapidHeating(): Boolean =
        this == NORMAL_HEATING || this == ECO_HEATING || this == OUTDOOR_MODE

    companion object {
        fun fromCode(code: String?): G56TargetMode =
            entries.firstOrNull { it.code == code } ?: NORMAL_HEATING
    }
}

enum class TriStateAction(val code: String, val displayName: String) {
    KEEP("KEEP", "保持不变"),
    ENABLE("ENABLE", "开启"),
    DISABLE("DISABLE", "关闭");

    companion object {
        fun fromCode(code: String?): TriStateAction =
            entries.firstOrNull { it.code == code } ?: KEEP
    }
}

data class HeatingTempSpec(
    val minTemp: Int,
    val maxTemp: Int,
    val discreteUpperSteps: List<Int>,
    val keyNm: String,
    val keyHes: String,
    val controlLabel: String
) {
    fun allowedTemps(isEco: Boolean): List<Int> {
        return if (keyNm.startsWith("room")) {
            val top = if (isEco) 25 else 35
            (5..top).toList()
        } else if (discreteUpperSteps.isEmpty()) {
            val top = if (isEco) 49 else maxTemp
            (minTemp..top).toList()
        } else {
            // Radiator mode: 1C steps up to 60C, then discrete 5C jumps
            val baseMax = minOf(60, if (isEco) 70 else maxTemp)
            val base = (minTemp..baseMax).toList()
            val extra = discreteUpperSteps.filter { it <= (if (isEco) 70 else maxTemp) }
            base + extra
        }
    }
}

data class G56LiveStatus(
    val mac: String,
    val name: String,
    val classId: String,
    val authCode: String,
    val online: Boolean,
    val operationModeHex: String,
    val faultCode: String,
    val heatingBurningControl: String,
    val heatingOutWaterTempControl: String,
    val heatingTempNm: Int?,
    val heatingTempHes: Int?,
    val roomTempNm: Int?,
    val roomTempHes: Int?,
    val hotWaterTemp: Int?,
    val heatingOutletWaterTemp: Int?,
    val hotWaterOutletWaterTemp: Int?,
    val roomTemperature: Int?,
    val reservationByteStr: String?,
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    val opBits: Int
        get() = operationModeHex.trim().toIntOrNull(16) ?: 0

    fun hasBit(bit: Int): Boolean = ((opBits ushr bit) and 1) == 1

    val powerOn: Boolean
        get() = operationModeHex.trim() != "0" && operationModeHex.trim() != "00" && hasBit(0)

    val heatingOn: Boolean
        get() = powerOn && hasBit(1)

    val ecoOn: Boolean
        get() = powerOn && hasBit(3)

    val outdoorOn: Boolean
        get() = powerOn && hasBit(4)

    val reservationActiveInMode: Boolean
        get() = powerOn && hasBit(5)

    val rapidHeatingOn: Boolean
        get() = powerOn && hasBit(6)

    val hasFault: Boolean
        get() = faultCode.isNotBlank() && faultCode != "0" && faultCode != "00"

    val isRoomTempControl: Boolean
        get() = heatingBurningControl == "30"

    val reservationScheduleEnabled: Boolean
        get() = RinnaiCrypto.isReservationEnabled(reservationByteStr)

    val reservationPreset: Int?
        get() = RinnaiCrypto.parseReservationPreset(reservationByteStr)

    fun describeOperationMode(): String {
        if (!online) return "设备离线"
        if (hasFault) return "故障 ($faultCode)"
        if (!powerOn) return "已关机"
        if (!heatingOn) {
            return if (opBits == 5) {
                "开机 · 仅热水（采暖待机/关闭）"
            } else {
                "开机 · 仅热水（冬季采暖关）"
            }
        }
        val base = when {
            outdoorOn -> "外出模式"
            ecoOn -> "节能采暖"
            reservationActiveInMode -> "原厂采暖预约运行中"
            else -> "普通采暖"
        }
        return if (rapidHeatingOn) "$base + 快速采暖" else base
    }

    fun currentHeatingTempSpec(): HeatingTempSpec {
        if (isRoomTempControl) {
            return HeatingTempSpec(
                minTemp = 5,
                maxTemp = 35,
                discreteUpperSteps = emptyList(),
                keyNm = "roomTempSettingNM",
                keyHes = "roomTempSettingHES",
                controlLabel = "室内温控"
            )
        }
        return when (heatingOutWaterTempControl) {
            "32" -> HeatingTempSpec(45, 60, emptyList(), "heatingTempSettingNM", "heatingTempSettingHES", "地暖出水")
            "30" -> HeatingTempSpec(45, 85, listOf(65, 70, 75, 80, 85), "heatingTempSettingNM", "heatingTempSettingHES", "暖气片出水")
            "33" -> HeatingTempSpec(40, 85, listOf(65, 70, 75, 80, 85), "heatingTempSettingNM", "heatingTempSettingHES", "暖气片出水")
            else -> HeatingTempSpec(40, 60, emptyList(), "heatingTempSettingNM", "heatingTempSettingHES", "地暖出水")
        }
    }

    fun activeHeatingTargetTemp(): Int? {
        return if (isRoomTempControl) {
            if (ecoOn) roomTempHes else roomTempNm
        } else {
            if (ecoOn) heatingTempHes else heatingTempNm
        }
    }

    companion object {
        fun fromDevice(device: DeviceItem, scheduleByteStr: String? = null): G56LiveStatus {
            val p = device.parameter
            val map = device.parameterMap.orEmpty()
            fun str(v: String?, vararg keys: String): String? {
                if (!v.isNullOrBlank()) return v
                for (k in keys) {
                    val found = map.entries.firstOrNull { it.key.equals(k, ignoreCase = true) }?.value
                    if (found != null && found.toString().isNotBlank()) return found.toString()
                }
                return null
            }

            val online = device.isDeviceOnline() || p?.online == true
            val opHex = str(p?.operationMode, "operationMode") ?: "0"
            val fault = str(p?.faultCode, "faultCode") ?: "0"
            val burnCtrl = str(p?.heatingBurningControl, "heatingBurningControl") ?: "31"
            val outWaterCtrl = str(p?.heatingOutWaterTempControl, "heatingOutWaterTempControl") ?: "31"
            val sched = scheduleByteStr ?: str(p?.heatingReservationMode, "heatingReservationMode")

            return G56LiveStatus(
                mac = device.mac.orEmpty(),
                name = device.name ?: "林内G56",
                classId = device.classID ?: ProductIds.G56,
                authCode = device.authCode.orEmpty(),
                online = online,
                operationModeHex = opHex,
                faultCode = fault,
                heatingBurningControl = burnCtrl,
                heatingOutWaterTempControl = outWaterCtrl,
                heatingTempNm = RinnaiCrypto.decodeTempHex(str(p?.heatingTempSettingNM, "heatingTempSettingNM", "heatingTempSetting")),
                heatingTempHes = RinnaiCrypto.decodeTempHex(str(p?.heatingTempSettingHES, "heatingTempSettingHES")),
                roomTempNm = RinnaiCrypto.decodeTempHex(str(p?.roomTempSettingNM, "roomTempSettingNM", "roomTempSetting")),
                roomTempHes = RinnaiCrypto.decodeTempHex(str(p?.roomTempSettingHES, "roomTempSettingHES")),
                hotWaterTemp = RinnaiCrypto.decodeTempHex(str(p?.hotWaterTempSetting, "hotWaterTempSetting", "heatTemp")),
                heatingOutletWaterTemp = RinnaiCrypto.decodeTempHex(str(p?.heatingOutletWaterTemp, "heatingOutletWaterTemp")),
                hotWaterOutletWaterTemp = RinnaiCrypto.decodeTempHex(str(p?.hotWaterOutletWaterTemp, "hotWaterOutletWaterTemp")),
                roomTemperature = RinnaiCrypto.decodeTempHex(str(p?.roomTemperature, "roomTemperature")),
                reservationByteStr = sched
            )
        }
    }
}
