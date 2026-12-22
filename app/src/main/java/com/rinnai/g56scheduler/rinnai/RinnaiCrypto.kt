package com.rinnai.g56scheduler.rinnai

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

object RinnaiCrypto {

    private val HEX_UPPER = charArrayOf(
        '0', '1', '2', '3', '4', '5', '6', '7',
        '8', '9', 'A', 'B', 'C', 'D', 'E', 'F'
    )

    /**
     * Matches `Lcom/bugull/xingxing/uikit/util/MD5;->encodeMD5`:
     * standard MD5 encoded as UPPERCASE hexadecimal.
     */
    fun md5UpperHex(input: String): String {
        val digest = MessageDigest.getInstance("MD5")
            .digest(input.toByteArray(StandardCharsets.UTF_8))
        val out = CharArray(digest.size * 2)
        for (i in digest.indices) {
            val b = digest[i].toInt() and 0xFF
            out[i * 2] = HEX_UPPER[b ushr 4]
            out[i * 2 + 1] = HEX_UPPER[b and 0x0F]
        }
        return String(out)
    }

    /**
     * Matches `ExKt.getTemp`: parses optional signed hex string (e.g. "28" -> 40).
     */
    fun decodeTempHex(raw: String?): Int? {
        if (raw.isNullOrBlank() || raw == "--") return null
        val trimmed = raw.trim()
        val negative = trimmed.startsWith("-")
        val body = if (negative) trimmed.substring(1) else trimmed
        if (body.isEmpty()) return null
        val parsed = body.toIntOrNull(16) ?: return null
        return if (negative) -parsed else parsed
    }

    /**
     * Matches `ExKt.toTemp` + `MQTTBean.postData` 2-char zero-padding:
     * converts integer temperature into hex string (at least 2 chars, e.g. 42 -> "2a", 8 -> "08").
     */
    fun encodeTempHex(celsius: Int): String {
        val raw = Integer.toString(celsius, 16)
        return if (raw.length == 1) "0$raw" else raw
    }

    /**
     * Matches `DataPusherKt.toSchedule` & `DataPusher.heatingReservationSetting`:
     * G56_HEAT_OVEN stores compact uppercase/hex pairs without spaces:
     * [2 chars enable "01"/"00"] + [2 chars preset "01".."05"] + [5 * 6 chars 24h bitmaps].
     */
    fun buildReservationByteStr(
        currentByteStr: String?,
        enable: Boolean,
        presetOneBased: Int? = null
    ): String? {
        val clean = currentByteStr?.replace(" ", "")?.trim().orEmpty()
        if (clean.length < 4) return null
        val prefix = if (enable) "01" else "00"
        val rest = clean.substring(2)
        val updatedRest = if (presetOneBased != null && presetOneBased in 1..5 && rest.length >= 2) {
            String.format(Locale.US, "%02d", presetOneBased) + rest.substring(2)
        } else {
            rest
        }
        return prefix + updatedRest
    }

    fun isReservationEnabled(byteStr: String?): Boolean {
        val clean = byteStr?.replace(" ", "")?.trim().orEmpty()
        return clean.startsWith("01")
    }

    fun parseReservationPreset(byteStr: String?): Int? {
        val clean = byteStr?.replace(" ", "")?.trim().orEmpty()
        if (clean.length < 4) return null
        val idx = clean.substring(2, 4).toIntOrNull() ?: return null
        return if (idx in 1..5) idx else null
    }
}
