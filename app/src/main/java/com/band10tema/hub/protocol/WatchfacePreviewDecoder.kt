package com.band10tema.hub.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class DecodedPreview(
    val width: Int,
    val height: Int,
    val argbPixels: IntArray,
)

/**
 * Pure-JVM decoder for Xiaomi Smart Band 10 watchface `.bin` / `.face` preview images.
 *
 * Supports:
 * - Native `5AA521E0` (`E0 21 A5 5A`) RLE32 BGRA (mode nibble `0x04`)
 * - Native `5AA521E0` (`E0 21 A5 5A`) RLE8 256-color palette-indexed (mode nibble `0x01`)
 * - Raw BGRA (`w * h * 4`)
 * - Raw RGB565 (`w * h * 2`)
 */
object WatchfacePreviewDecoder {
    private const val MAGIC_B0 = 0xE0.toByte()
    private const val MAGIC_B1 = 0x21.toByte()
    private const val MAGIC_B2 = 0xA5.toByte()
    private const val MAGIC_B3 = 0x5A.toByte()

    private fun uint16Le(buf: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 2 > buf.size) return 0
        return ByteBuffer.wrap(buf, offset, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
    }

    private fun uint32Le(buf: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 4 > buf.size) return 0
        return ByteBuffer.wrap(buf, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int
    }

    /**
     * Checks if the primary preview blob contains raw PNG bytes (used as an Android fallback).
     */
    fun extractEmbeddedPngBytes(bytes: ByteArray): ByteArray? {
        if (bytes.size < 0x80 || bytes[0] != 0x5A.toByte() || bytes[1] != 0xA5.toByte()) return null
        val offsets = listOf(uint32Le(bytes, 0x20), uint32Le(bytes, 0xAC))
        for (off in offsets) {
            if (off <= 0 || off + 12 >= bytes.size) continue
            val bodyLen = uint32Le(bytes, off + 8)
            val start = off + 12
            if (bodyLen > 8 && start + bodyLen <= bytes.size) {
                if (bytes[start] == 0x89.toByte() &&
                    bytes[start + 1] == 0x50.toByte() &&
                    bytes[start + 2] == 0x4E.toByte() &&
                    bytes[start + 3] == 0x47.toByte()
                ) {
                    return bytes.copyOfRange(start, start + bodyLen)
                }
            }
        }
        return null
    }

    fun decodePreviewFromBin(bytes: ByteArray): DecodedPreview? {
        if (bytes.size < 0x80 || bytes[0] != 0x5A.toByte() || bytes[1] != 0xA5.toByte()) return null

        val candidateOffsets = linkedSetOf<Int>()
        val pOff = uint32Le(bytes, 0x20)
        if (pOff > 0) candidateOffsets.add(pOff)
        if (bytes.size >= 0xB0) {
            val mainImgOff = uint32Le(bytes, 0xAC)
            if (mainImgOff > 0) candidateOffsets.add(mainImgOff)
        }

        for (off in candidateOffsets) {
            tryDecodeSingleImageAt(bytes, off)?.let { return it }
        }

        // Fallback: scan MAIN single-image table at 0xAC (cnt2 = vals[5], off2 = vals[6])
        if (bytes.size >= 0x104) {
            val cnt2 = uint32Le(bytes, 0xAC + 5 * 4)
            val off2 = uint32Le(bytes, 0xAC + 6 * 4)
            if (cnt2 in 1..256 && off2 > 0 && off2.toLong() + cnt2.toLong() * 16L <= bytes.size.toLong()) {
                for (i in 0 until cnt2) {
                    val imgOff = uint32Le(bytes, off2 + i * 16 + 8)
                    val w = uint16Le(bytes, imgOff + 4)
                    val h = uint16Le(bytes, imgOff + 6)
                    if (w >= 100 && h >= 200) {
                        tryDecodeSingleImageAt(bytes, imgOff)?.let { return it }
                    }
                }
            }
        }
        return null
    }

    fun tryDecodeSingleImageAt(bytes: ByteArray, offset: Int): DecodedPreview? {
        if (offset <= 0 || offset + 12 >= bytes.size) return null
        val w = uint16Le(bytes, offset + 4)
        val h = uint16Le(bytes, offset + 6)
        val bodyLen = uint32Le(bytes, offset + 8)
        if (w !in 16..600 || h !in 16..1000 || bodyLen <= 0) return null
        val start = offset + 12
        val end = start + bodyLen
        if (end > bytes.size) return null
        val pixels = decodeImageBody(w, h, bytes, start, bodyLen) ?: return null
        return DecodedPreview(w, h, pixels)
    }

    fun decodeImageBody(w: Int, h: Int, src: ByteArray, start: Int, len: Int): IntArray? {
        val end = start + len
        if (len <= 0 || end > src.size) return null

        // Check native Band 10 `5AA521E0` RLE compression header
        if (len >= 8 &&
            src[start] == MAGIC_B0 &&
            src[start + 1] == MAGIC_B1 &&
            src[start + 2] == MAGIC_B2 &&
            src[start + 3] == MAGIC_B3
        ) {
            val mode = src[start + 4].toInt() and 0x0F
            return when (mode) {
                0x04 -> decodeRle32Bgra(w, h, src, start + 8, end)
                0x01 -> decodeRle8Indexed(w, h, src, start + 8, end)
                else -> null
            }
        }

        val pixelCount = w * h
        // Raw BGRA fallback
        if (len == pixelCount * 4) {
            val out = IntArray(pixelCount)
            var p = start
            for (i in 0 until pixelCount) {
                val b = src[p++].toInt() and 0xFF
                val g = src[p++].toInt() and 0xFF
                val r = src[p++].toInt() and 0xFF
                val a = src[p++].toInt() and 0xFF
                out[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            return out
        }

        // Raw RGB565 fallback
        if (len == pixelCount * 2) {
            val out = IntArray(pixelCount)
            var p = start
            for (i in 0 until pixelCount) {
                val lo = src[p++].toInt() and 0xFF
                val hi = src[p++].toInt() and 0xFF
                val v = lo or (hi shl 8)
                val r = ((v ushr 11) and 0x1F) * 255 / 31
                val g = ((v ushr 5) and 0x3F) * 255 / 63
                val b = (v and 0x1F) * 255 / 31
                out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            return out
        }
        return null
    }

    fun decodeRle32Bgra(w: Int, h: Int, src: ByteArray, dataStart: Int, dataEnd: Int): IntArray? {
        val totalPixels = w * h
        val out = IntArray(totalPixels)
        var pos = dataStart
        var outIdx = 0

        while (pos < dataEnd && outIdx < totalPixels) {
            val c = src[pos++].toInt() and 0xFF
            if ((c and 0x80) != 0) {
                val n = c and 0x7F
                if (n == 0) continue
                if (pos + n * 4 > dataEnd) return null
                for (k in 0 until n) {
                    if (outIdx >= totalPixels) break
                    val b = src[pos++].toInt() and 0xFF
                    val g = src[pos++].toInt() and 0xFF
                    val r = src[pos++].toInt() and 0xFF
                    val a = src[pos++].toInt() and 0xFF
                    out[outIdx++] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            } else {
                val n = c
                if (n == 0) continue
                if (pos + 4 > dataEnd) return null
                val b = src[pos++].toInt() and 0xFF
                val g = src[pos++].toInt() and 0xFF
                val r = src[pos++].toInt() and 0xFF
                val a = src[pos++].toInt() and 0xFF
                val argb = (a shl 24) or (r shl 16) or (g shl 8) or b
                val endPx = minOf(outIdx + n, totalPixels)
                while (outIdx < endPx) {
                    out[outIdx++] = argb
                }
            }
        }
        return if (outIdx == totalPixels) out else null
    }

    fun decodeRle8Indexed(w: Int, h: Int, src: ByteArray, dataStart: Int, dataEnd: Int): IntArray? {
        val totalPixels = w * h
        val expectedBytes = 1024 + totalPixels
        val raw = ByteArray(expectedBytes)
        var pos = dataStart
        var outPos = 0

        while (pos < dataEnd && outPos < expectedBytes) {
            val c = src[pos++].toInt() and 0xFF
            if ((c and 0x80) != 0) {
                val n = c and 0x7F
                if (n == 0) continue
                val copyLen = minOf(n, dataEnd - pos, expectedBytes - outPos)
                if (copyLen <= 0) return null
                System.arraycopy(src, pos, raw, outPos, copyLen)
                pos += copyLen
                outPos += copyLen
            } else {
                val n = c
                if (n == 0) continue
                if (pos >= dataEnd) return null
                val v = src[pos++]
                val endPos = minOf(outPos + n, expectedBytes)
                while (outPos < endPos) {
                    raw[outPos++] = v
                }
            }
        }
        if (outPos < expectedBytes) return null

        val pixels = IntArray(totalPixels)
        for (i in 0 until totalPixels) {
            val idx = raw[1024 + i].toInt() and 0xFF
            val p = idx * 4
            val b = raw[p].toInt() and 0xFF
            val g = raw[p + 1].toInt() and 0xFF
            val r = raw[p + 2].toInt() and 0xFF
            val a = raw[p + 3].toInt() and 0xFF
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return pixels
    }
}
