package com.example.util

import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.pow

object TotpGenerator {
    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun normalizeBase32(secret: String): String {
        return secret.uppercase()
            .replace(Regex("[\\s\\-_]"), "")
            .replace(Regex("=+$"), "")
            .replace(Regex("[^A-Z2-7]"), "")
    }

    fun decodeBase32(secret: String): ByteArray {
        val clean = normalizeBase32(secret)
        require(clean.length >= 8) { "Invalid Base32 secret" }
        val bits = StringBuilder(clean.length * 5)
        for (ch in clean) {
            val idx = BASE32_ALPHABET.indexOf(ch)
            require(idx >= 0) { "Invalid Base32 char: $ch" }
            bits.append(idx.toString(2).padStart(5, '0'))
        }
        val out = ByteArray(bits.length / 8)
        for (i in out.indices) {
            out[i] = bits.substring(i * 8, i * 8 + 8).toInt(2).toByte()
        }
        return out
    }

    fun generateCode(
        secret: String,
        timestampMs: Long = System.currentTimeMillis(),
        stepSeconds: Int = 30,
        digits: Int = 6
    ): String {
        val keyBytes = decodeBase32(secret)
        val counter = (timestampMs / 1000L) / stepSeconds
        val msg = ByteBuffer.allocate(8).putLong(counter).array()

        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(keyBytes, "HmacSHA1"))
        val hmac = mac.doFinal(msg)

        val offset = hmac[hmac.size - 1].toInt() and 0x0f
        val binary = ((hmac[offset].toInt() and 0x7f) shl 24) or
            ((hmac[offset + 1].toInt() and 0xff) shl 16) or
            ((hmac[offset + 2].toInt() and 0xff) shl 8) or
            (hmac[offset + 3].toInt() and 0xff)

        val otp = binary % 10.0.pow(digits).toInt()
        return otp.toString().padStart(digits, '0')
    }

    fun remainingSeconds(
        timestampMs: Long = System.currentTimeMillis(),
        stepSeconds: Int = 30
    ): Int {
        val elapsed = ((timestampMs / 1000L) % stepSeconds).toInt()
        return stepSeconds - elapsed
    }
}
