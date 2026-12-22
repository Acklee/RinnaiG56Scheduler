package com.rinnai.g56scheduler.rinnai

import com.rinnai.g56scheduler.data.AccountSession
import com.rinnai.g56scheduler.data.AppPreferences
import com.rinnai.g56scheduler.data.ScheduleRule
import java.util.concurrent.atomic.AtomicReference

data class ExecutionOutcome(
    val success: Boolean,
    val summary: String,
    val detail: String,
    val finalStatus: G56LiveStatus?
)

/**
 * Coordinates Rinnai HTTP + MQTTS calls with token auto-refresh and read-after-write verification.
 */
class G56Executor(
    private val prefs: AppPreferences,
    private val http: RinnaiHttpClient = RinnaiHttpClient()
) {

    fun loginAndLoadDevices(phone: String, rawPassword: String): Pair<AccountSession, List<DeviceItem>> {
        val loginRes = http.login(phone, rawPassword)
        val devices = http.getDeviceList(loginRes.token)
        val preferred = pickPreferredDevice(devices, prefs.getSession().selectedMac)
        val session = AccountSession(
            phone = phone.trim(),
            passwordMd5 = loginRes.passwordMd5Upper,
            token = loginRes.token,
            userId = loginRes.userId,
            nickName = loginRes.nickName,
            selectedMac = preferred?.mac.orEmpty(),
            selectedName = preferred?.name ?: preferred?.mac.orEmpty(),
            selectedClassId = preferred?.classID ?: ProductIds.G56,
            selectedAuthCode = preferred?.authCode.orEmpty()
        )
        prefs.saveSession(session)
        return session to sortDevicesForUi(devices)
    }

    fun fetchDevices(): Pair<AccountSession, List<DeviceItem>> {
        val (session, list) = withValidToken { token ->
            http.getDeviceList(token)
        }
        return session to sortDevicesForUi(list)
    }

    fun fetchLiveStatus(macOverride: String? = null): G56LiveStatus {
        val (session, targetMac) = resolveTargetMac(macOverride)
        val (_, status) = withValidToken { token ->
            fetchSingleDeviceStatus(token, targetMac, session)
        }
        prefs.saveCachedStatus(status)
        return status
    }

    fun executeRule(rule: ScheduleRule): ExecutionOutcome {
        val traces = mutableListOf<String>()
        return try {
            val (session, targetMac) = resolveTargetMac(null)
            var activeToken = ensureToken(session)

            var current = withValidToken { token ->
                activeToken = token
                fetchSingleDeviceStatus(token, targetMac, session)
            }.second
            prefs.saveCachedStatus(current)

            val initialDesc = "${current.describeOperationMode()} (op=0x${current.operationModeHex}, 采暖=${current.activeHeatingTargetTemp() ?: "--"}℃, 热水=${current.hotWaterTemp ?: "--"}℃, 预约=${if (current.reservationScheduleEnabled) "开" else "关"})"
            traces += "执行前状态: $initialDesc"

            if (G56StateMachine.nextStep(current, rule) is TransitionAction.Completed) {
                return ExecutionOutcome(
                    success = true,
                    summary = "设备已处于目标状态（${rule.targetMode().displayName}），无需重复发送",
                    detail = traces.joinToString("\n"),
                    finalStatus = current
                )
            }

            val latestMqttState = AtomicReference(current)
            var mqttClient: RinnaiMqttClient? = null
            var mqttAvailable = false

            fun ensureMqtt(): RinnaiMqttClient {
                val existing = mqttClient
                if (existing != null) return existing
                val created = RinnaiMqttClient(
                    phone = session.phone,
                    passwordMd5Upper = session.passwordMd5,
                    deviceMac = current.mac,
                    sendJa4Broadcast = false,
                    onTelemetryUpdate = { enl ->
                        latestMqttState.updateAndGet { prev ->
                            G56StateMachine.applyMqttEnlUpdates(prev, enl)
                        }
                    },
                    onTrace = { msg -> traces += msg }
                )
                created.connect()
                mqttClient = created
                mqttAvailable = true
                return created
            }

            try {
                // First determine if MQTT is needed at all
                val sentSignatures = mutableSetOf<String>()
                for (stepIndex in 1..MAX_STEPS) {
                    val action = G56StateMachine.nextStep(current, rule)
                    when (action) {
                        is TransitionAction.Completed -> {
                            prefs.saveCachedStatus(current)
                            val finalDesc = "${current.describeOperationMode()} (op=0x${current.operationModeHex}, 采暖=${current.activeHeatingTargetTemp() ?: "--"}℃, 热水=${current.hotWaterTemp ?: "--"}℃, 预约=${if (current.reservationScheduleEnabled) "开" else "关"})"
                            traces += "最终状态: $finalDesc"
                            return ExecutionOutcome(
                                success = true,
                                summary = "切换成功：${current.describeOperationMode()}",
                                detail = traces.joinToString("\n"),
                                finalStatus = current
                            )
                        }

                        is TransitionAction.Blocked -> {
                            traces += "中止: ${action.reason}"
                            return ExecutionOutcome(
                                success = false,
                                summary = action.reason,
                                detail = traces.joinToString("\n"),
                                finalStatus = current
                            )
                        }

                        is TransitionAction.HttpReservation -> {
                            val sig = "HTTP:${action.enable}:${action.presetOneBased}"
                            if (!sentSignatures.add(sig)) {
                                traces += "HTTP 预约开关状态未变化，中止避免重复写入"
                                return ExecutionOutcome(
                                    success = false,
                                    summary = "原厂预约开关未生效，请检查设备联网",
                                    detail = traces.joinToString("\n"),
                                    finalStatus = current
                                )
                            }
                            traces += "步骤 $stepIndex: ${action.label}"
                            withValidToken { token ->
                                activeToken = token
                                val info = http.getScheduleInfo(token, current.mac, ProductIds.SCHEDULE_TYPE_G56)
                                val baseStr = info?.byteStr ?: current.reservationByteStr
                                val nextStr = RinnaiCrypto.buildReservationByteStr(
                                    currentByteStr = baseStr,
                                    enable = action.enable,
                                    presetOneBased = action.presetOneBased
                                ) ?: throw RinnaiApiException("原厂预约数据为空，请先在林内智家内保存一次预约")
                                http.saveScheduleHour(token, current.mac, nextStr, ProductIds.SCHEDULE_TYPE_G56)
                                current = current.copy(reservationByteStr = nextStr)
                                latestMqttState.set(current)
                            }
                            Thread.sleep(1500)
                            current = withValidToken { token ->
                                fetchSingleDeviceStatus(token, current.mac, session)
                            }.second
                            latestMqttState.set(current)
                        }

                        is TransitionAction.MqttToggle -> {
                            val sig = "TOGGLE:${action.key}:${current.operationModeHex}"
                            if (!sentSignatures.add(sig)) {
                                val hint = if (current.reservationActiveInMode) {
                                    "状态保持为 0x${current.operationModeHex}（可能受原厂采暖预约接管影响，建议规则中勾选关闭预约）"
                                } else {
                                    "设备状态未变化 (op=0x${current.operationModeHex})，已阻止重复翻转脉冲"
                                }
                                traces += "安全停止: $hint"
                                return ExecutionOutcome(
                                    success = false,
                                    summary = hint,
                                    detail = traces.joinToString("\n"),
                                    finalStatus = current
                                )
                            }
                            traces += "步骤 $stepIndex: ${action.label} (${action.key}=31)"
                            latestMqttState.set(current)
                            val mqtt = ensureMqtt()
                            mqtt.sendCommand(current.authCode, current.classId, action.key, "31")
                            current = awaitStateChange(
                                previous = current,
                                activeToken = activeToken,
                                session = session,
                                mqtt = mqtt,
                                latestMqttRef = latestMqttState
                            )
                            traces += "回执状态: ${current.describeOperationMode()} (op=0x${current.operationModeHex})"
                        }

                        is TransitionAction.MqttSetTemp -> {
                            val sig = "TEMP:${action.key}:${action.hexData}"
                            if (!sentSignatures.add(sig)) {
                                traces += "温度指令已发送但读数尚未变更 (${action.key}=${action.tempCelsius}℃)"
                                return ExecutionOutcome(
                                    success = false,
                                    summary = "温度设定未确认变更 (${action.tempCelsius}℃)",
                                    detail = traces.joinToString("\n"),
                                    finalStatus = current
                                )
                            }
                            traces += "步骤 $stepIndex: ${action.label} (${action.key}=${action.hexData})"
                            latestMqttState.set(current)
                            val mqtt = ensureMqtt()
                            mqtt.sendCommand(current.authCode, current.classId, action.key, action.hexData)
                            current = awaitStateChange(
                                previous = current,
                                activeToken = activeToken,
                                session = session,
                                mqtt = mqtt,
                                latestMqttRef = latestMqttState
                            )
                            traces += "回执温度: 采暖=${current.activeHeatingTargetTemp() ?: "--"}℃, 热水=${current.hotWaterTemp ?: "--"}℃"
                        }
                    }
                }

                prefs.saveCachedStatus(current)
                ExecutionOutcome(
                    success = false,
                    summary = "超过最大执行步骤限制 ($MAX_STEPS)，当前状态：${current.describeOperationMode()}",
                    detail = traces.joinToString("\n"),
                    finalStatus = current
                )
            } finally {
                if (mqttAvailable) {
                    mqttClient?.close()
                }
            }
        } catch (e: Exception) {
            traces += "异常: ${e.message ?: e.javaClass.simpleName}"
            ExecutionOutcome(
                success = false,
                summary = e.message ?: "执行失败",
                detail = traces.joinToString("\n"),
                finalStatus = null
            )
        }
    }

    private fun awaitStateChange(
        previous: G56LiveStatus,
        activeToken: String,
        session: AccountSession,
        mqtt: RinnaiMqttClient,
        latestMqttRef: AtomicReference<G56LiveStatus>
    ): G56LiveStatus {
        val deadline = System.currentTimeMillis() + 6_500L
        var queriedMqtt = false
        var polledHttp = false

        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(450)
            val mqttNow = latestMqttRef.get()
            if (mqttNow != previous && mqttNow.updatedAtMillis > previous.updatedAtMillis) {
                return mqttNow
            }
            val elapsed = 6_500L - (deadline - System.currentTimeMillis())
            if (!queriedMqtt && elapsed >= 1_800L) {
                queriedMqtt = true
                runCatching { mqtt.requestSnapshot(previous.classId) }
            }
            if (!polledHttp && elapsed >= 3_800L) {
                polledHttp = true
                val httpSnapshot = runCatching { fetchSingleDeviceStatus(activeToken, previous.mac, session) }.getOrNull()
                if (httpSnapshot != null && hasRelevantDiff(previous, httpSnapshot)) {
                    latestMqttRef.set(httpSnapshot)
                    return httpSnapshot
                }
            }
        }

        // Final HTTP read at timeout
        val finalHttp = runCatching { fetchSingleDeviceStatus(activeToken, previous.mac, session) }.getOrNull()
        val mqttLatest = latestMqttRef.get()
        return if (finalHttp != null && hasRelevantDiff(previous, finalHttp)) {
            finalHttp
        } else if (mqttLatest != previous) {
            mqttLatest
        } else {
            finalHttp ?: previous
        }
    }

    private fun hasRelevantDiff(a: G56LiveStatus, b: G56LiveStatus): Boolean {
        return a.operationModeHex != b.operationModeHex ||
            a.heatingTempNm != b.heatingTempNm ||
            a.heatingTempHes != b.heatingTempHes ||
            a.roomTempNm != b.roomTempNm ||
            a.roomTempHes != b.roomTempHes ||
            a.hotWaterTemp != b.hotWaterTemp ||
            a.reservationScheduleEnabled != b.reservationScheduleEnabled
    }

    private fun fetchSingleDeviceStatus(
        token: String,
        targetMac: String,
        session: AccountSession
    ): G56LiveStatus {
        val list = http.getDeviceList(token)
        val rawDevice = list.firstOrNull { it.mac.equals(targetMac, ignoreCase = true) }
            ?: throw RinnaiApiException("未找到设备 $targetMac")

        if (rawDevice.authCode != null && rawDevice.authCode != session.selectedAuthCode) {
            prefs.saveSession(
                session.copy(
                    selectedAuthCode = rawDevice.authCode,
                    selectedName = rawDevice.name ?: session.selectedName,
                    selectedClassId = rawDevice.classID ?: session.selectedClassId
                )
            )
        }

        val liveParamMap = rawDevice.id?.takeIf { it.isNotBlank() }?.let { devId ->
            try {
                http.getProcessParameterMap(token, devId)
            } catch (e: RinnaiApiException) {
                if (e.isAuthError || (rawDevice.isDeviceOnline() && rawDevice.parameter == null && rawDevice.parameterMap.isNullOrEmpty())) {
                    throw e
                }
                null
            }
        }

        val mergedMap = buildMap<String, Any?> {
            rawDevice.parameterMap?.let { putAll(it) }
            liveParamMap?.let { putAll(it) }
        }.takeIf { it.isNotEmpty() }

        val device = rawDevice.copy(parameterMap = mergedMap)

        val schedByteStr = runCatching {
            http.getScheduleInfo(token, targetMac, ProductIds.SCHEDULE_TYPE_G56)?.byteStr
        }.getOrNull()

        return G56LiveStatus.fromDevice(device, schedByteStr)
    }

    private fun resolveTargetMac(macOverride: String?): Pair<AccountSession, String> {
        val session = prefs.getSession()
        if (!session.hasCredentials()) {
            throw RinnaiApiException("请先登录林内智家账号", isAuthError = true)
        }
        val mac = macOverride?.takeIf { it.isNotBlank() } ?: session.selectedMac
        if (mac.isBlank()) {
            throw RinnaiApiException("请先选择要控制的 G56 设备")
        }
        return session to mac
    }

    private fun ensureToken(session: AccountSession): String {
        if (session.token.isNotBlank()) return session.token
        val refreshed = http.loginWithMd5(session.phone, session.passwordMd5)
        prefs.saveSession(session.copy(token = refreshed.token, userId = refreshed.userId, nickName = refreshed.nickName))
        return refreshed.token
    }

    private fun <T> withValidToken(block: (String) -> T): Pair<AccountSession, T> {
        val session = prefs.getSession()
        if (!session.hasCredentials()) {
            throw RinnaiApiException("未登录账号", isAuthError = true)
        }
        val firstToken = ensureToken(session)
        return try {
            val freshSession = prefs.getSession()
            freshSession to block(firstToken)
        } catch (e: RinnaiApiException) {
            if (!e.isAuthError) throw e
            val loginRes = http.loginWithMd5(session.phone, session.passwordMd5)
            val updated = session.copy(
                token = loginRes.token,
                userId = loginRes.userId,
                nickName = loginRes.nickName
            )
            prefs.saveSession(updated)
            updated to block(loginRes.token)
        }
    }

    companion object {
        private const val MAX_STEPS = 10

        fun sortDevicesForUi(devices: List<DeviceItem>): List<DeviceItem> {
            return devices.sortedWith(
                compareByDescending<DeviceItem> { it.isG56Series() }
                    .thenByDescending { it.isDeviceOnline() }
                    .thenBy { it.name.orEmpty() }
            )
        }

        fun pickPreferredDevice(devices: List<DeviceItem>, currentSelectedMac: String): DeviceItem? {
            if (currentSelectedMac.isNotBlank()) {
                devices.firstOrNull { it.mac.equals(currentSelectedMac, ignoreCase = true) }?.let { return it }
            }
            return devices.firstOrNull { it.isG56Series() } ?: devices.firstOrNull()
        }
    }
}
