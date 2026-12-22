package com.rinnai.g56scheduler.rinnai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RinnaiCryptoTest {

    @Test
    fun md5UpperHex_matchesApkUppercaseOutput() {
        assertEquals("E10ADC3949BA59ABBE56E057F20F883E", RinnaiCrypto.md5UpperHex("123456"))
        assertEquals("D41D8CD98F00B204E9800998ECF8427E", RinnaiCrypto.md5UpperHex(""))
    }

    @Test
    fun tempHexEncodeAndDecode_roundTrips() {
        assertEquals("08", RinnaiCrypto.encodeTempHex(8))
        assertEquals("28", RinnaiCrypto.encodeTempHex(40))
        assertEquals("3c", RinnaiCrypto.encodeTempHex(60))

        assertEquals(40, RinnaiCrypto.decodeTempHex("28"))
        assertEquals(60, RinnaiCrypto.decodeTempHex("3C"))
        assertEquals(-5, RinnaiCrypto.decodeTempHex("-05"))
        assertNull(RinnaiCrypto.decodeTempHex("--"))
        assertNull(RinnaiCrypto.decodeTempHex(null))
    }

    @Test
    fun buildReservationByteStr_preservesBitmapsAndFlipsSwitch() {
        val sample = "01 02 0000FF 00FF00 FF0000 0F0F0F F0F0F0"
        val turnedOff = RinnaiCrypto.buildReservationByteStr(sample, enable = false)
        assertEquals("00020000FF00FF00FF00000F0F0FF0F0F0", turnedOff)
        assertFalse(RinnaiCrypto.isReservationEnabled(turnedOff))
        assertEquals(2, RinnaiCrypto.parseReservationPreset(turnedOff))

        val turnedOnNewPreset = RinnaiCrypto.buildReservationByteStr(turnedOff, enable = true, presetOneBased = 4)
        assertEquals("01040000FF00FF00FF00000F0F0FF0F0F0", turnedOnNewPreset)
        assertTrue(RinnaiCrypto.isReservationEnabled(turnedOnNewPreset))
        assertEquals(4, RinnaiCrypto.parseReservationPreset(turnedOnNewPreset))
    }
}
