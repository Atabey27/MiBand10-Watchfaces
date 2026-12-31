package com.band10tema.hub.protocol

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Gadgetbridge-compatible Xiaomi BLE V1 characteristic framing (`00000051` / `00000052`):
 * - Single command: `[0x00, 0x00, 0x02, encFlag]` (+ optional 2-byte LE encryptedIndex) + payload
 * - Chunked start:  `[0x00, 0x00, 0x00, encFlag, numChunksLo, numChunksHi]`
 * - Data chunk:     `[chunkSeqLo, chunkSeqHi]` (1-indexed) + slice
 * - ACK packets:    `{0,0,3,0}` (single ACK), `{0,0,1,1}` (chunk start ACK), `{0,0,1,0}` (chunk end ACK)
 */
object BleV1Codec {
    val PAYLOAD_ACK = byteArrayOf(0x00, 0x00, 0x03, 0x00)
    val CHUNK_START_ACK = byteArrayOf(0x00, 0x00, 0x01, 0x01)
    val CHUNK_END_ACK = byteArrayOf(0x00, 0x00, 0x01, 0x00)

    fun encodeSingle(payload: ByteArray, encrypted: Boolean, encryptedIndex: Int = 0): ByteArray {
        val headerSize = if (encrypted) 6 else 4
        val buf = ByteBuffer.allocate(headerSize + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0)
        buf.put(2) // command
        buf.put(if (encrypted) 1 else 2)
        if (encrypted) {
            buf.putShort(encryptedIndex.toShort())
        }
        buf.put(payload)
        return buf.array()
    }

    fun encodeChunked(payload: ByteArray, encrypted: Boolean, maxWriteSize: Int): Pair<ByteArray, List<ByteArray>> {
        val sliceLen = (maxWriteSize - 2).coerceAtLeast(16)
        val numChunks = ((payload.size + sliceLen - 1) / sliceLen).coerceAtLeast(1)
        val start = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(0)
            .put(0)
            .put(if (encrypted) 1 else 0)
            .putShort(numChunks.toShort())
            .array()

        val chunks = ArrayList<ByteArray>(numChunks)
        for (i in 0 until numChunks) {
            val from = i * sliceLen
            val to = minOf(from + sliceLen, payload.size)
            val chunk = ByteArray(2 + (to - from))
            ByteBuffer.wrap(chunk, 0, 2).order(ByteOrder.LITTLE_ENDIAN).putShort((i + 1).toShort())
            System.arraycopy(payload, from, chunk, 2, to - from)
            chunks.add(chunk)
        }
        return start to chunks
    }

    sealed class DecodedFrame {
        data class SingleCommand(val encrypted: Boolean, val encryptedIndex: Int, val payload: ByteArray) : DecodedFrame()
        data class ChunkStart(val encrypted: Boolean, val numChunks: Int) : DecodedFrame()
        data class ChunkData(val seq: Int, val bytes: ByteArray) : DecodedFrame()
        data object Ack : DecodedFrame()
        data object ChunkStartAck : DecodedFrame()
        data object ChunkEndAck : DecodedFrame()
        data object Ignored : DecodedFrame()
    }

    fun decodeFrame(data: ByteArray): DecodedFrame {
        if (data.size < 3) return DecodedFrame.Ignored
        val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val seq = bb.short.toInt() and 0xFFFF
        if (seq == 0 && data.size >= 4) {
            val cmd = bb.get().toInt() and 0xFF
            val sub = bb.get().toInt() and 0xFF
            return when (cmd) {
                0 -> {
                    val count = if (data.size >= 6) bb.short.toInt() and 0xFFFF else 0
                    DecodedFrame.ChunkStart(encrypted = sub == 1, numChunks = count)
                }
                1 -> if (sub == 1) DecodedFrame.ChunkStartAck else DecodedFrame.ChunkEndAck
                2 -> {
                    val enc = sub == 1
                    if (enc && data.size >= 6) {
                        val encIdx = bb.short.toInt() and 0xFFFF
                        DecodedFrame.SingleCommand(true, encIdx, data.copyOfRange(6, data.size))
                    } else {
                        DecodedFrame.SingleCommand(false, 0, data.copyOfRange(4, data.size))
                    }
                }
                3 -> DecodedFrame.Ack
                else -> DecodedFrame.Ignored
            }
        }
        return DecodedFrame.ChunkData(seq = seq, bytes = data.copyOfRange(2, data.size))
    }
}

class BleV1Reassembler {
    private var expectedChunks = 0
    private var encrypted = false
    private val chunks = linkedMapOf<Int, ByteArray>()

    fun onStart(numChunks: Int, isEncrypted: Boolean) {
        expectedChunks = numChunks
        encrypted = isEncrypted
        chunks.clear()
    }

    /**
     * Returns `(isEncrypted, assembledPayload)` once all expected chunks have arrived.
     */
    fun onChunk(seq: Int, bytes: ByteArray): Pair<Boolean, ByteArray>? {
        if (expectedChunks <= 0) return null
        chunks[seq] = bytes
        if (chunks.size < expectedChunks) return null
        val out = ByteArrayOutputStream()
        for (i in 1..expectedChunks) {
            val part = chunks[i] ?: return null
            out.write(part)
        }
        val enc = encrypted
        reset()
        return enc to out.toByteArray()
    }

    fun reset() {
        expectedChunks = 0
        encrypted = false
        chunks.clear()
    }
}
