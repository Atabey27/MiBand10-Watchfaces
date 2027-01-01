package com.band10tema.hub.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class ParsedWatchface(
    val id: String,
    val name: String,
    val sizeBytes: Int,
    val md5Hex: String,
    val previewWidth: Int,
    val previewHeight: Int,
    val bytes: ByteArray,
    val fileName: String,
)

object WatchfaceParser {
    private val ID_REGEX = Regex("^[a-zA-Z0-9_-]{2,32}$")

    private fun readNullTerminatedAscii(buf: ByteArray, offset: Int, maxLen: Int = 64): String? {
        if (offset < 0 || offset >= buf.size) return null
        val end = minOf(buf.size, offset + maxLen)
        var i = offset
        while (i < end && buf[i] != 0.toByte()) i++
        if (i == offset) return null
        return String(buf, offset, i - offset, Charsets.UTF_8).trim()
    }

    private fun uint16Le(buf: ByteArray, offset: Int): Int {
        if (offset + 2 > buf.size) return 0
        return ByteBuffer.wrap(buf, offset, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
    }

    private fun uint32Le(buf: ByteArray, offset: Int): Int {
        if (offset + 4 > buf.size) return 0
        return ByteBuffer.wrap(buf, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int
    }

    fun parse(bytes: ByteArray, fileName: String): Result<ParsedWatchface> {
        if (bytes.size < 0x80) {
            return Result.failure(IllegalArgumentException("Dosya çok küçük — geçerli bir Mi Band 10 teması değil."))
        }
        if (bytes[0] != 0x5A.toByte() || bytes[1] != 0xA5.toByte()) {
            return Result.failure(IllegalArgumentException("Geçersiz başlık (0x5AA5 bulunamadı). Yalnızca Mi Band 10 .bin / .face dosyaları desteklenir."))
        }

        val id = readNullTerminatedAscii(bytes, 0x28, 32)
            ?: return Result.failure(IllegalArgumentException("Tema ID alanı okunamadı (offset 0x28)."))

        if (!ID_REGEX.matches(id)) {
            return Result.failure(IllegalArgumentException("Tema ID sayısal değil: '$id'"))
        }

        val localizedMarker = bytes[0x68] == 0xFF.toByte() &&
            bytes[0x69] == 0xFF.toByte() &&
            bytes[0x6A] == 0xFF.toByte() &&
            bytes[0x6B] == 0xFF.toByte()

        val rawName = if (localizedMarker) {
            fileName.substringBeforeLast('.')
        } else {
            readNullTerminatedAscii(bytes, 0x68, 64) ?: fileName.substringBeforeLast('.')
        }

        var pw = 0
        var ph = 0
        val previewOffset = uint32Le(bytes, 0x20)
        if (previewOffset > 0 && previewOffset + 12 <= bytes.size) {
            pw = uint16Le(bytes, previewOffset + 4)
            ph = uint16Le(bytes, previewOffset + 6)
        }

        val md5Hex = XiaomiCrypto.toHex(XiaomiCrypto.md5(bytes))
        return Result.success(
            ParsedWatchface(
                id = id,
                name = rawName.ifBlank { fileName.substringBeforeLast('.') },
                sizeBytes = bytes.size,
                md5Hex = md5Hex,
                previewWidth = pw,
                previewHeight = ph,
                bytes = bytes,
                fileName = fileName,
            )
        )
    }
}
