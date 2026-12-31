package com.band10tema.hub.protocol

import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class AuthKeys(
    val decryptionKey: ByteArray,
    val encryptionKey: ByteArray,
    val decryptionNonce: ByteArray,
    val encryptionNonce: ByteArray,
)

object XiaomiCrypto {
    private val MIWEAR_AUTH_BYTES = "miwear-auth".toByteArray(Charsets.US_ASCII)

    fun parseAuthKeyHex(raw: String): ByteArray? {
        val cleaned = raw.trim().replace("\\s+".toRegex(), "").removePrefix("0x").removePrefix("0X")
        if (cleaned.length != 32) return null
        val out = ByteArray(16)
        for (i in 0 until 16) {
            val hi = Character.digit(cleaned[i * 2], 16)
            val lo = Character.digit(cleaned[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    fun toHex(bytes: ByteArray): String {
        val chars = "0123456789abcdef"
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(chars[v ushr 4])
            sb.append(chars[v and 0x0F])
        }
        return sb.toString()
    }

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /**
     * Exact match to Gadgetbridge XiaomiAuthService.computeAuthStep3Hmac:
     * 64-byte HKDF-style expansion using HMAC-SHA256 and label "miwear-auth".
     */
    fun computeAuthKeyMaterial(
        secretKey: ByteArray,
        phoneNonce: ByteArray,
        watchNonce: ByteArray,
    ): AuthKeys {
        require(secretKey.size == 16) { "AuthKey must be 16 bytes" }
        val nonces = ByteArray(phoneNonce.size + watchNonce.size)
        System.arraycopy(phoneNonce, 0, nonces, 0, phoneNonce.size)
        System.arraycopy(watchNonce, 0, nonces, phoneNonce.size, watchNonce.size)

        val prk = hmacSha256(nonces, secretKey)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(prk, "HmacSHA256"))

        val output = ByteArray(64)
        var tmp = ByteArray(0)
        var counter: Byte = 1
        var offset = 0
        while (offset < output.size) {
            mac.update(tmp)
            mac.update(MIWEAR_AUTH_BYTES)
            mac.update(counter)
            tmp = mac.doFinal()
            var j = 0
            while (j < tmp.size && offset < output.size) {
                output[offset] = tmp[j]
                offset++
                j++
            }
            counter++
        }

        return AuthKeys(
            decryptionKey = output.copyOfRange(0, 16),
            encryptionKey = output.copyOfRange(16, 32),
            decryptionNonce = output.copyOfRange(32, 36),
            encryptionNonce = output.copyOfRange(36, 40),
        )
    }

    /**
     * Pure RFC 3610 AES-CCM encrypt with empty AAD and configurable MAC length (default 4 bytes / 32-bit).
     * Exact wire match to BouncyCastle CCMBlockCipher used by Gadgetbridge.
     */
    fun aesCcmEncrypt(
        key: ByteArray,
        nonce: ByteArray,
        plaintext: ByteArray,
        macBytes: Int = 4,
    ): ByteArray {
        require(key.size == 16) { "AES-128 key required" }
        require(nonce.size in 7..13) { "CCM nonce must be 7..13 bytes" }
        require(macBytes in 4..16 && macBytes % 2 == 0) { "Invalid CCM MAC size: $macBytes" }

        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))

        val tag = computeCcmMac(cipher, nonce, plaintext, macBytes)
        val s0 = cipher.doFinal(buildCcmCounterBlock(nonce, 0))
        val out = ByteArray(plaintext.size + macBytes)

        var pos = 0
        var blockIdx = 1
        while (pos < plaintext.size) {
            val stream = cipher.doFinal(buildCcmCounterBlock(nonce, blockIdx))
            val take = minOf(16, plaintext.size - pos)
            for (i in 0 until take) {
                out[pos + i] = (plaintext[pos + i].toInt() xor stream[i].toInt()).toByte()
            }
            pos += take
            blockIdx++
        }
        for (i in 0 until macBytes) {
            out[plaintext.size + i] = (tag[i].toInt() xor s0[i].toInt()).toByte()
        }
        return out
    }

    /**
     * Pure RFC 3610 AES-CCM decrypt with empty AAD.
     * Throws GeneralSecurityException on MAC mismatch when checkMac is true.
     */
    fun aesCcmDecrypt(
        key: ByteArray,
        nonce: ByteArray,
        encryptedPayload: ByteArray,
        macBytes: Int = 4,
        checkMac: Boolean = true,
    ): ByteArray {
        require(key.size == 16) { "AES-128 key required" }
        require(nonce.size in 7..13) { "CCM nonce must be 7..13 bytes" }
        if (encryptedPayload.size < macBytes) {
            throw GeneralSecurityException("AES-CCM ciphertext too short")
        }

        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))

        val ctLen = encryptedPayload.size - macBytes
        val plaintext = ByteArray(ctLen)
        var pos = 0
        var blockIdx = 1
        while (pos < ctLen) {
            val stream = cipher.doFinal(buildCcmCounterBlock(nonce, blockIdx))
            val take = minOf(16, ctLen - pos)
            for (i in 0 until take) {
                plaintext[pos + i] = (encryptedPayload[pos + i].toInt() xor stream[i].toInt()).toByte()
            }
            pos += take
            blockIdx++
        }

        if (checkMac) {
            val expectedTag = computeCcmMac(cipher, nonce, plaintext, macBytes)
            val s0 = cipher.doFinal(buildCcmCounterBlock(nonce, 0))
            val calcEncTag = ByteArray(macBytes) { i -> (expectedTag[i].toInt() xor s0[i].toInt()).toByte() }
            val gotEncTag = encryptedPayload.copyOfRange(ctLen, encryptedPayload.size)
            if (!MessageDigest.isEqual(calcEncTag, gotEncTag)) {
                throw GeneralSecurityException("AES-CCM MAC verification failed")
            }
        }
        return plaintext
    }

    private fun computeCcmMac(
        ecbCipher: Cipher,
        nonce: ByteArray,
        plaintext: ByteArray,
        macBytes: Int,
    ): ByteArray {
        val q = 15 - nonce.size
        val b0 = ByteArray(16)
        b0[0] = ((((macBytes - 2) / 2) shl 3) or (q - 1)).toByte()
        System.arraycopy(nonce, 0, b0, 1, nonce.size)
        var remLen = plaintext.size
        for (i in 0 until q) {
            b0[15 - i] = (remLen and 0xFF).toByte()
            remLen = remLen ushr 8
        }

        var x = ecbCipher.doFinal(b0)
        val block = ByteArray(16)
        var pos = 0
        while (pos < plaintext.size) {
            val take = minOf(16, plaintext.size - pos)
            for (i in 0 until 16) {
                val p = if (i < take) plaintext[pos + i].toInt() else 0
                block[i] = (x[i].toInt() xor p).toByte()
            }
            x = ecbCipher.doFinal(block)
            pos += take
        }
        return x.copyOfRange(0, macBytes)
    }

    private fun buildCcmCounterBlock(nonce: ByteArray, counter: Int): ByteArray {
        val q = 15 - nonce.size
        val a = ByteArray(16)
        a[0] = (q - 1).toByte()
        System.arraycopy(nonce, 0, a, 1, nonce.size)
        var c = counter
        for (i in 0 until q) {
            a[15 - i] = (c and 0xFF).toByte()
            c = c ushr 8
        }
        return a
    }

    /**
     * SPPv2 AES/CTR/NoPadding (Xiaomi uses encryptionKey as both key and IV for TX,
     * and decryptionKey as both key and IV for RX).
     */
    fun aesCtrCrypt(encrypt: Boolean, key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(
            if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            IvParameterSpec(iv),
        )
        return cipher.doFinal(data)
    }

    /**
     * Exact match to Gadgetbridge XiaomiSppPacketV2.calculatePayloadChecksum (CRC-16/ARC).
     */
    fun crc16Arc(data: ByteArray): Int {
        var crc = 0
        for (b in data) {
            val bv = b.toInt()
            for (j in 0 until 8) {
                crc = crc shl 1
                if ((((crc shr 16) and 1) xor ((bv shr j) and 1)) == 1) {
                    crc = crc xor 0x8005
                }
            }
        }
        return Integer.reverse(crc) ushr 16
    }

    fun md5(data: ByteArray): ByteArray {
        return MessageDigest.getInstance("MD5").digest(data)
    }

    fun crc32(data: ByteArray): Int {
        val crc = CRC32()
        crc.update(data)
        return crc.value.toInt()
    }
}
