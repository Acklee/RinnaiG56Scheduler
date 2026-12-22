package com.rinnai.g56scheduler.rinnai

import com.rinnai.g56scheduler.data.ScheduleRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class G56StateMachineTest {

    private fun status(
        opHex: String = "3",
        online: Boolean = true,
        faultCode: String = "0",
        burnCtrl: String = "31",
        outCtrl: String = "31",
        heatNm: Int? = 45,
        heatHes: Int? = 42,
        roomNm: Int? = 22,
        roomHes: Int? = 18,
        water: Int? = 42,
        resByteStr: String? = "00010000FF0000FF0000FF0000FF0000FF"
    ) = G56LiveStatus(
        mac = "AABBCCDDEEFF",
        name = "客厅G56",
        classId = ProductIds.G56,
        authCode = "AUTH123",
        online = online,
        operationModeHex = opHex,
        faultCode = faultCode,
        heatingBurningControl = burnCtrl,
        heatingOutWaterTempControl = outCtrl,
        heatingTempNm = heatNm,
        heatingTempHes = heatHes,
        roomTempNm = roomNm,
        roomTempHes = roomHes,
        hotWaterTemp = water,
        heatingOutletWaterTemp = 40,
        hotWaterOutletWaterTemp = 41,
        roomTemperature = 21,
        reservationByteStr = resByteStr
    )

    @Test
    fun decodesAllDocumentedOperationModeHexStates() {
        val off = status("0")
        assertFalse(off.powerOn)
        assertFalse(off.heatingOn)

        val summer = status("1")
        assertTrue(summer.powerOn)
        assertFalse(summer.heatingOn)

        val normal = status("3")
        assertTrue(normal.powerOn)
        assertTrue(normal.heatingOn)
        assertFalse(normal.ecoOn)
        assertFalse(normal.outdoorOn)
        assertFalse(normal.rapidHeatingOn)

        val ecoRapid = status("4B")
        assertTrue(ecoRapid.powerOn)
        assertTrue(ecoRapid.heatingOn)
        assertTrue(ecoRapid.ecoOn)
        assertTrue(ecoRapid.rapidHeatingOn)

        val outdoor = status("13")
        assertTrue(outdoor.outdoorOn)
        assertFalse(outdoor.ecoOn)

        val resActive = status("23")
        assertTrue(resActive.reservationActiveInMode)
        assertTrue(resActive.heatingOn)
    }

    @Test
    fun transitionsSafelyWithoutBlindToggle() {
        val ruleEco = ScheduleRule(
            name = "切节能",
            hour = 9,
            minute = 0,
            targetModeCode = G56TargetMode.ECO_HEATING.code,
            rapidHeatingActionCode = TriStateAction.DISABLE.code,
            targetHeatingTemp = 43,
            targetWaterTemp = 40
        )

        // Already at target -> Completed
        val alreadyDone = status(opHex = "B", heatHes = 43, water = 40)
        assertEquals(TransitionAction.Completed, G56StateMachine.nextStep(alreadyDone, ruleEco))

        // From OFF -> power first
        val fromOff = status(opHex = "0")
        assertEquals(TransitionAction.MqttToggle("power", "打开电源"), G56StateMachine.nextStep(fromOff, ruleEco))

        // From OUTDOOR -> exit outdoor before entering eco
        val fromOutdoor = status(opHex = "13")
        assertEquals(
            TransitionAction.MqttToggle("outdoorMode", "退出外出模式"),
            G56StateMachine.nextStep(fromOutdoor, ruleEco)
        )

        // From NORMAL + RAPID -> enter eco, then disable rapid, then set temps
        val fromNormalRapid = status(opHex = "43")
        assertEquals(
            TransitionAction.MqttToggle("energySavingMode", "切换为节能采暖"),
            G56StateMachine.nextStep(fromNormalRapid, ruleEco)
        )
        val afterEco = status(opHex = "4B")
        assertEquals(
            TransitionAction.MqttToggle("rapidHeating", "关闭快速采暖"),
            G56StateMachine.nextStep(afterEco, ruleEco)
        )
        val afterRapidOff = status(opHex = "B", heatHes = 42, water = 42)
        val setHeatStep = G56StateMachine.nextStep(afterRapidOff, ruleEco) as TransitionAction.MqttSetTemp
        assertEquals("heatingTempSettingHES", setHeatStep.key)
        assertEquals("2b", setHeatStep.hexData)

        val afterHeatTemp = status(opHex = "B", heatHes = 43, water = 42)
        val setWaterStep = G56StateMachine.nextStep(afterHeatTemp, ruleEco) as TransitionAction.MqttSetTemp
        assertEquals("hotWaterTempSetting", setWaterStep.key)
        assertEquals("28", setWaterStep.hexData)
    }

    @Test
    fun roomControlUsesRoomRegistersAndClampsUpperBounds() {
        val ruleRoom = ScheduleRule(
            name = "室温节能",
            hour = 22,
            minute = 0,
            targetModeCode = G56TargetMode.ECO_HEATING.code,
            targetHeatingTemp = 30 // HES room limit is 25C
        )
        val st = status(opHex = "B", burnCtrl = "30", roomHes = 20)
        val step = G56StateMachine.nextStep(st, ruleRoom) as TransitionAction.MqttSetTemp
        assertEquals("roomTempSettingHES", step.key)
        assertEquals(25, step.tempCelsius)
    }

    @Test
    fun switchingToHotWaterOnlyExitsEcoAndHeating() {
        val ruleSummer = ScheduleRule(
            name = "仅热水",
            hour = 23,
            minute = 0,
            targetModeCode = G56TargetMode.HOT_WATER_ONLY.code,
            reservationActionCode = TriStateAction.DISABLE.code
        )
        val stWithRes = status(opHex = "B", resByteStr = "01010000FF0000FF0000FF0000FF0000FF")
        val s1 = G56StateMachine.nextStep(stWithRes, ruleSummer)
        assertTrue(s1 is TransitionAction.HttpReservation && !s1.enable)

        val s2 = G56StateMachine.nextStep(status(opHex = "B"), ruleSummer)
        assertEquals(TransitionAction.MqttToggle("energySavingMode", "退出节能模式"), s2)

        val s3 = G56StateMachine.nextStep(status(opHex = "3"), ruleSummer)
        assertEquals(TransitionAction.MqttToggle("summerWinter", "关闭采暖（切为仅热水）"), s3)

        assertEquals(TransitionAction.Completed, G56StateMachine.nextStep(status(opHex = "1"), ruleSummer))
    }

    @Test
    fun blocksWhenOfflineOrFaulty() {
        val rule = ScheduleRule(name = "普通采暖", hour = 7, minute = 0)
        assertTrue(G56StateMachine.nextStep(status(online = false), rule) is TransitionAction.Blocked)
        assertTrue(G56StateMachine.nextStep(status(faultCode = "11"), rule) is TransitionAction.Blocked)
    }

    @Test
    fun appliesMqttTelemetryUpdates() {
        val initial = status(opHex = "1", heatNm = 45)
        val updated = G56StateMachine.applyMqttEnlUpdates(
            initial,
            listOf(
                MqttIncomingEnl("operationMode", "4B"),
                MqttIncomingEnl("heatingTempSettingHES", "2E")
            )
        )
        assertEquals("4B", updated.operationModeHex)
        assertTrue(updated.ecoOn)
        assertTrue(updated.rapidHeatingOn)
        assertEquals(46, updated.heatingTempHes)
    }
}
