package com.band10tema.hub.cloud

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale

data class CloudWearableDevice(
    val name: String,
    val model: String,
    val mac: String,
    val authKey: String,
    val region: String,
)

/**
 * Pure-JVM Xiaomi Mi Fitness Cloud cryptography & JSON helper (exact match to huami-token/mi_crypto.py).
 * Uses java.util.Base64 (API 26+) and zero Android framework dependencies so all logic is JVM unit-testable.
 */
object XiaomiCloudCrypto {

    private val HEX_32 = Regex("^[0-9a-fA-F]{32}$")

    fun parseXiaomiJson(raw: String): String {
        val trimmed = raw.trim()
        val prefix = "&&&START&&&"
        return if (trimmed.startsWith(prefix)) trimmed.substring(prefix.length).trim() else trimmed
    }

    class Rc4(key: ByteArray) {
        private val s = IntArray(256) { it }
        private var i = 0
        private var j = 0

        init {
            var k = 0
            for (idx in 0 until 256) {
                k = (k + s[idx] + (key[idx % key.size].toInt() and 0xFF)) and 0xFF
                val tmp = s[idx]
                s[idx] = s[k]
                s[k] = tmp
            }
        }

        fun crypt(data: ByteArray): ByteArray {
            val out = ByteArray(data.size)
            for (idx in data.indices) {
                i = (i + 1) and 0xFF
                j = (j + s[i]) and 0xFF
                val tmp = s[i]
                s[i] = s[j]
                s[j] = tmp
                val k = s[(s[i] + s[j]) and 0xFF]
                out[idx] = ((data[idx].toInt() and 0xFF) xor k).toByte()
            }
            return out
        }
    }

    fun makeRc4Drop1024(keyB64: String): Rc4 {
        val keyBytes = Base64.getDecoder().decode(keyB64)
        val rc4 = Rc4(keyBytes)
        rc4.crypt(ByteArray(1024))
        return rc4
    }

    fun deriveRc4Key(ssecurityB64: String, nonceB64: String): String {
        val sBytes = Base64.getDecoder().decode(ssecurityB64)
        val nBytes = Base64.getDecoder().decode(nonceB64)
        val combined = ByteArray(sBytes.size + nBytes.size)
        System.arraycopy(sBytes, 0, combined, 0, sBytes.size)
        System.arraycopy(nBytes, 0, combined, sBytes.size, nBytes.size)
        val digest = MessageDigest.getInstance("SHA-256").digest(combined)
        return Base64.getEncoder().encodeToString(digest)
    }

    fun generateNonce(timeDiffMs: Long = 0L): String {
        val rand = ByteArray(8)
        SecureRandom().nextBytes(rand)
        val timeMin = ((System.currentTimeMillis() + timeDiffMs) / 60_000L).toInt()
        val buf = ByteBuffer.allocate(12).put(rand).putInt(timeMin).array()
        return Base64.getEncoder().encodeToString(buf)
    }

    fun md5UpperHex(text: String): String {
        val d = MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
        val chars = "0123456789ABCDEF"
        val sb = StringBuilder(d.size * 2)
        for (b in d) {
            val v = b.toInt() and 0xFF
            sb.append(chars[v ushr 4])
            sb.append(chars[v and 0x0F])
        }
        return sb.toString()
    }

    fun generateDeviceId(seed: String): String {
        return "an_" + md5UpperHex(seed).lowercase(Locale.ROOT)
    }

    fun sha1Sign(method: String, urlPath: String, params: Map<String, String>, rc4KeyB64: String): String {
        val parts = mutableListOf<String>()
        if (method.isNotEmpty()) parts.add(method.uppercase(Locale.ROOT))
        if (urlPath.isNotEmpty()) parts.add(urlPath)
        for (k in params.keys.sorted()) {
            parts.add("$k=${params[k]}")
        }
        parts.add(rc4KeyB64)
        val digest = MessageDigest.getInstance("SHA-1").digest(parts.joinToString("&").toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(digest)
    }

    fun clientSign(nonceStr: String, ssecurityB64: String): String {
        val raw = "nonce=$nonceStr&$ssecurityB64"
        val digest = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(digest)
    }

    /**
     * Exact match to huami-token/mi_crypto.py mi_encrypt_params (reusing ONE RC4 state across sorted keys).
     */
    fun miEncryptParams(
        method: String,
        signingPath: String,
        params: Map<String, String>,
        nonceB64: String,
        ssecurityB64: String,
    ): Map<String, String> {
        val rc4KeyB64 = deriveRc4Key(ssecurityB64, nonceB64)
        val plain = linkedMapOf<String, String>()
        for (k in params.keys.sorted()) {
            plain[k] = params[k] ?: ""
        }
        val rc4Hash = sha1Sign(method, signingPath, plain, rc4KeyB64)
        plain["rc4_hash__"] = rc4Hash

        val rc4 = makeRc4Drop1024(rc4KeyB64)
        val encrypted = linkedMapOf<String, String>()
        for (k in plain.keys.sorted()) {
            val encBytes = rc4.crypt((plain[k] ?: "").toByteArray(Charsets.UTF_8))
            encrypted[k] = Base64.getEncoder().encodeToString(encBytes)
        }
        val sig = sha1Sign(method, signingPath, encrypted, rc4KeyB64)
        encrypted["signature"] = sig
        encrypted["_nonce"] = nonceB64
        return encrypted
    }

    fun miDecryptResponse(bodyB64: String, nonceB64: String, ssecurityB64: String): String {
        val rc4KeyB64 = deriveRc4Key(ssecurityB64, nonceB64)
        val rc4 = makeRc4Drop1024(rc4KeyB64)
        val raw = Base64.getDecoder().decode(bodyB64.trim())
        return String(rc4.crypt(raw), Charsets.UTF_8)
    }

    /**
     * Extract bound wearables & 32-hex auth/encrypt keys from `/app/v1/source/get_source_list` JSON.
     */
    @Suppress("UNCHECKED_CAST")
    fun extractWearablesFromSourceList(jsonText: String, region: String): List<CloudWearableDevice> {
        val root = MiniJson.parse(jsonText) as? Map<String, Any?> ?: return emptyList()
        val result = root["result"] as? Map<String, Any?> ?: return emptyList()
        val list = result["list"] as? List<Any?> ?: return emptyList()

        val keyNames = listOf("encrypt_key", "encryptKey", "auth_key", "authKey", "token")
        val out = mutableListOf<CloudWearableDevice>()

        for (entry in list) {
            val src = entry as? Map<String, Any?> ?: continue
            val detailRaw = src["detail"]
            val detail: Map<String, Any?> = when (detailRaw) {
                is Map<*, *> -> detailRaw as Map<String, Any?>
                is String -> (MiniJson.parse(detailRaw) as? Map<String, Any?>) ?: emptyMap()
                else -> emptyMap()
            }

            var foundKey = ""
            for (kn in keyNames) {
                val cand = (detail[kn] ?: src[kn])?.toString()?.trim()?.removePrefix("0x")?.removePrefix("0X").orEmpty()
                if (HEX_32.matches(cand)) {
                    foundKey = cand.lowercase(Locale.ROOT)
                    break
                }
            }
            if (foundKey.isEmpty()) continue

            val name = (src["name"] ?: detail["name"] ?: src["model"] ?: "Xiaomi Band").toString().trim()
            val model = (src["model"] ?: detail["model"] ?: "").toString().trim()
            val mac = (detail["mac"] ?: detail["bt_mac"] ?: src["mac"] ?: detail["did"] ?: src["did"] ?: "").toString().trim()
            out.add(
                CloudWearableDevice(
                    name = name.ifBlank { model.ifBlank { "Xiaomi Band" } },
                    model = model,
                    mac = mac,
                    authKey = foundKey,
                    region = region.uppercase(Locale.ROOT),
                )
            )
        }
        return out
    }
}

/**
 * Tiny pure-Kotlin RFC 8259 JSON parser (supports objects, arrays, strings, numbers, booleans, null).
 * Avoids android.jar stubbed `org.json.JSONObject` issues during JVM unit testing.
 */
object MiniJson {
    fun parse(input: String): Any? {
        val p = Parser(input)
        val res = p.parseValue()
        return res
    }

    private class Parser(private val s: String) {
        private var pos = 0

        private fun skipWs() {
            while (pos < s.length && (s[pos] == ' ' || s[pos] == '\n' || s[pos] == '\r' || s[pos] == '\t')) {
                pos++
            }
        }

        fun parseValue(): Any? {
            skipWs()
            if (pos >= s.length) return null
            return when (s[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { pos = (pos + 4).coerceAtMost(s.length); true }
                'f' -> { pos = (pos + 5).coerceAtMost(s.length); false }
                'n' -> { pos = (pos + 4).coerceAtMost(s.length); null }
                else -> parseNumber()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            val map = linkedMapOf<String, Any?>()
            pos++ // '{'
            skipWs()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return map
            }
            while (pos < s.length) {
                skipWs()
                if (pos >= s.length || s[pos] != '"') break
                val key = parseString()
                skipWs()
                if (pos < s.length && s[pos] == ':') pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                } else if (pos < s.length && s[pos] == '}') {
                    pos++
                    break
                } else {
                    break
                }
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            val list = mutableListOf<Any?>()
            pos++ // '['
            skipWs()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return list
            }
            while (pos < s.length) {
                list.add(parseValue())
                skipWs()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                } else if (pos < s.length && s[pos] == ']') {
                    pos++
                    break
                } else {
                    break
                }
            }
            return list
        }

        private fun parseString(): String {
            val sb = StringBuilder()
            pos++ // '"'
            while (pos < s.length) {
                val c = s[pos++]
                if (c == '"') return sb.toString()
                if (c == '\\' && pos < s.length) {
                    val esc = s[pos++]
                    when (esc) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 <= s.length) {
                                val code = s.substring(pos, pos + 4).toIntOrNull(16)
                                if (code != null) sb.append(code.toChar())
                                pos += 4
                            }
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(c)
                }
            }
            return sb.toString()
        }

        private fun parseNumber(): Number {
            val start = pos
            while (pos < s.length && s[pos] in "-+0123456789.eE") pos++
            val tok = s.substring(start, pos)
            return if (tok.contains('.') || tok.contains('e') || tok.contains('E')) {
                tok.toDoubleOrNull() ?: 0.0
            } else {
                tok.toLongOrNull() ?: 0L
            }
        }
    }
}
