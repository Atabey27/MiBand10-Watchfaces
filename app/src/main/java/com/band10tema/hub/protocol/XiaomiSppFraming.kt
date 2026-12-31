package com.band10tema.hub.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque

enum class SppChannel {
    Unknown,
    Version,
    ProtobufCommand,
    Activity,
    Data,
    Authentication,
}

sealed class SppParseResult {
    data object Incomplete : SppParseResult()
    data class Invalid(val skipBytes: Int) : SppParseResult()
    data class Complete<T>(val packet: T, val packetSize: Int) : SppParseResult()
}

/**
 * SPPv1 framing (`BA DC FE ... EF`) — used for initial Version Probe and older bands.
 */
data class SppPacketV1(
    val channel: SppChannel,
    val opCode: Int,
    val frameSerial: Int,
    val dataType: Int,
    val payload: ByteArray,
    val flag: Boolean = true,
    val needsResponse: Boolean = false,
) {
    fun encode(): ByteArray {
        val rawCh = channelToRawTx(channel)
        val buf = ByteBuffer.allocate(11 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(PREAMBLE)
        buf.put((rawCh and 0x0F).toByte())
        buf.put(((if (flag) 0x80 else 0) or (if (needsResponse) 0x40 else 0)).toByte())
        buf.putShort((payload.size + 3).toShort())
        buf.put((opCode and 0xFF).toByte())
        buf.put((frameSerial and 0xFF).toByte())
        buf.put((dataType and 0xFF).toByte())
        buf.put(payload)
        buf.put(EPILOGUE)
        return buf.array()
    }

    companion object {
        val PREAMBLE = byteArrayOf(0xBA.toByte(), 0xDC.toByte(), 0xFE.toByte())
        const val EPILOGUE: Byte = 0xEF.toByte()

        const val DATA_TYPE_PLAIN = 0
        const val DATA_TYPE_ENCRYPTED = 1
        const val DATA_TYPE_AUTH = 2

        const val OPCODE_READ = 0
        const val OPCODE_SEND = 2

        fun channelToRawTx(ch: SppChannel): Int = when (ch) {
            SppChannel.Version -> 0
            SppChannel.ProtobufCommand, SppChannel.Authentication -> 2
            SppChannel.Activity -> 3
            SppChannel.Data -> 5
            SppChannel.Unknown -> 0x0F
        }

        fun rawRxToChannel(raw: Int): SppChannel = when (raw) {
            0 -> SppChannel.Version
            1, 2 -> SppChannel.ProtobufCommand
            3 -> SppChannel.Activity
            5 -> SppChannel.Data
            else -> SppChannel.Unknown
        }

        fun buildVersionProbe(): ByteArray = SppPacketV1(
            channel = SppChannel.Version,
            opCode = OPCODE_READ,
            frameSerial = 0,
            dataType = DATA_TYPE_PLAIN,
            payload = ByteArray(0),
            flag = true,
            needsResponse = true,
        ).encode()

        fun findNextOffset(buffer: ByteArray): Int {
            for (i in 1 until buffer.size) {
                if (buffer[i] == PREAMBLE[0]) return i
            }
            return buffer.size.coerceAtLeast(1)
        }

        fun parse(buffer: ByteArray): SppParseResult {
            if (buffer.size < 11) return SppParseResult.Incomplete
            if (buffer[0] != PREAMBLE[0] || buffer[1] != PREAMBLE[1] || buffer[2] != PREAMBLE[2]) {
                return SppParseResult.Invalid(findNextOffset(buffer))
            }
            val bb = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN)
            bb.position(3)
            val chRaw = bb.get().toInt() and 0x0F
            val flags = bb.get().toInt() and 0xFF
            val payloadPlusHeader = bb.short.toInt() and 0xFFFF
            val payloadLen = payloadPlusHeader - 3
            val totalSize = payloadLen + 11
            if (payloadLen < 0) return SppParseResult.Invalid(findNextOffset(buffer))
            if (buffer.size < totalSize) return SppParseResult.Incomplete
            val opCode = bb.get().toInt() and 0xFF
            val serial = bb.get().toInt() and 0xFF
            val dataType = bb.get().toInt() and 0xFF
            val payload = ByteArray(payloadLen)
            bb.get(payload)
            val ep = bb.get()
            if (ep != EPILOGUE) return SppParseResult.Invalid(findNextOffset(buffer))

            return SppParseResult.Complete(
                SppPacketV1(
                    channel = rawRxToChannel(chRaw),
                    opCode = opCode,
                    frameSerial = serial,
                    dataType = dataType,
                    payload = payload,
                    flag = (flags and 0x80) != 0,
                    needsResponse = (flags and 0x40) != 0,
                ),
                totalSize,
            )
        }
    }
}

/**
 * SPPv2 framing (`A5 A5`) — used by Xiaomi Smart Band 10 with Go-Back-N sequence/ACK/NACK.
 */
data class SppPacketV2(
    val packetType: Int,
    val sequenceNumber: Int,
    val rawChannel: Int = 0,
    val opCode: Int = 0,
    val payload: ByteArray = ByteArray(0),
) {
    val channel: SppChannel
        get() = when (rawChannel) {
            CHANNEL_PROTOBUF -> SppChannel.ProtobufCommand
            CHANNEL_DATA -> SppChannel.Data
            CHANNEL_ACTIVITY -> SppChannel.Activity
            else -> SppChannel.Unknown
        }

    companion object {
        val PREAMBLE = byteArrayOf(0xA5.toByte(), 0xA5.toByte())

        const val TYPE_NACK = 0
        const val TYPE_ACK = 1
        const val TYPE_SESSION_CONFIG = 2
        const val TYPE_DATA = 3

        const val CHANNEL_PROTOBUF = 1
        const val CHANNEL_DATA = 2
        const val CHANNEL_ACTIVITY = 5

        const val OPCODE_PLAINTEXT = 1
        const val OPCODE_ENCRYPTED = 2

        const val SESSION_START_REQ = 1
        const val SESSION_START_RES = 2

        fun encodeFrame(packetType: Int, sequenceNumber: Int, body: ByteArray): ByteArray {
            val buf = ByteBuffer.allocate(8 + body.size).order(ByteOrder.LITTLE_ENDIAN)
            buf.put(PREAMBLE)
            buf.put((packetType and 0x0F).toByte())
            buf.put((sequenceNumber and 0xFF).toByte())
            buf.putShort(body.size.toShort())
            buf.putShort(XiaomiCrypto.crc16Arc(body).toShort())
            buf.put(body)
            return buf.array()
        }

        fun encodeSessionConfigStart(seq: Int = 0): ByteArray {
            // Exact TLV bytes from Gadgetbridge XiaomiSppPacketV2.SessionConfigPacket
            val body = byteArrayOf(
                SESSION_START_REQ.toByte(),
                0x01, 0x03, 0x00, 0x01, 0x00, 0x00,        // VERSION = 01.00.00
                0x02, 0x02, 0x00, 0x00, 0xFC.toByte(),     // MAX_FRAME_SIZE = 64512
                0x03, 0x02, 0x00, 0x20, 0x00,              // TX_WIN = 32 frames
                0x04, 0x02, 0x00, 0x10, 0x27,              // SEND_TIMEOUT = 10000ms
            )
            return encodeFrame(TYPE_SESSION_CONFIG, seq, body)
        }

        fun encodeAck(seq: Int): ByteArray = encodeFrame(TYPE_ACK, seq, ByteArray(0))

        fun encodeDataBody(channel: SppChannel, payload: ByteArray, encryptFn: ((ByteArray) -> ByteArray)?): ByteArray {
            val rawCh = when (channel) {
                SppChannel.Authentication, SppChannel.ProtobufCommand -> CHANNEL_PROTOBUF
                SppChannel.Data -> CHANNEL_DATA
                SppChannel.Activity -> CHANNEL_ACTIVITY
                SppChannel.Unknown -> 0x0F
                SppChannel.Version -> CHANNEL_PROTOBUF
            }
            val opCode = when (channel) {
                SppChannel.Authentication, SppChannel.Data -> OPCODE_PLAINTEXT
                SppChannel.ProtobufCommand, SppChannel.Activity -> OPCODE_ENCRYPTED
                else -> OPCODE_PLAINTEXT
            }
            val bodyPayload = if (opCode == OPCODE_ENCRYPTED && encryptFn != null) encryptFn(payload) else payload
            val body = ByteArray(2 + bodyPayload.size)
            body[0] = (rawCh and 0x0F).toByte()
            body[1] = (opCode and 0xFF).toByte()
            System.arraycopy(bodyPayload, 0, body, 2, bodyPayload.size)
            return body
        }

        fun findNextOffset(buffer: ByteArray): Int {
            for (i in 1 until buffer.size) {
                if (buffer[i] == PREAMBLE[0]) return i
            }
            return buffer.size.coerceAtLeast(1)
        }

        fun parse(buffer: ByteArray): SppParseResult {
            if (buffer.size < 8) return SppParseResult.Incomplete
            if (buffer[0] != PREAMBLE[0] || buffer[1] != PREAMBLE[1]) {
                return SppParseResult.Invalid(findNextOffset(buffer))
            }
            val bb = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN)
            bb.position(2)
            val type = bb.get().toInt() and 0x0F
            val seq = bb.get().toInt() and 0xFF
            val bodyLen = bb.short.toInt() and 0xFFFF
            val givenCrc = bb.short.toInt() and 0xFFFF
            val totalSize = 8 + bodyLen
            if (buffer.size < totalSize) return SppParseResult.Incomplete

            val body = ByteArray(bodyLen)
            bb.get(body)
            val calcCrc = XiaomiCrypto.crc16Arc(body)
            if (calcCrc != givenCrc) {
                return SppParseResult.Invalid(findNextOffset(buffer))
            }

            return when (type) {
                TYPE_ACK, TYPE_NACK -> SppParseResult.Complete(
                    SppPacketV2(packetType = type, sequenceNumber = seq),
                    totalSize,
                )
                TYPE_SESSION_CONFIG -> {
                    val op = if (body.isNotEmpty()) body[0].toInt() and 0xFF else 0
                    SppParseResult.Complete(
                        SppPacketV2(packetType = type, sequenceNumber = seq, opCode = op, payload = body),
                        totalSize,
                    )
                }
                TYPE_DATA -> {
                    if (body.size < 2) return SppParseResult.Invalid(totalSize)
                    val rawCh = body[0].toInt() and 0x0F
                    val op = body[1].toInt() and 0xFF
                    val inner = body.copyOfRange(2, body.size)
                    SppParseResult.Complete(
                        SppPacketV2(packetType = type, sequenceNumber = seq, rawChannel = rawCh, opCode = op, payload = inner),
                        totalSize,
                    )
                }
                else -> SppParseResult.Complete(
                    SppPacketV2(packetType = type, sequenceNumber = seq, payload = body),
                    totalSize,
                )
            }
        }
    }
}

/**
 * Thread-safe Go-Back-N send window matching Gadgetbridge XiaomiSppV2SendWindow.
 */
class SppV2SendWindow {
    private data class Frame(val seq: Int, val bytes: ByteArray)

    private val unacked = ArrayDeque<Frame>()
    private var nextSeq = 0

    @Synchronized
    fun nextSequenceNumber(): Int {
        val seq = nextSeq
        nextSeq = (nextSeq + 1) and 0xFF
        return seq
    }

    @Synchronized
    fun onSent(seq: Int, frame: ByteArray) {
        unacked.addLast(Frame(seq, frame))
        while (unacked.size > MAX_TRACKED_FRAMES) {
            unacked.removeFirst()
        }
    }

    @Synchronized
    fun onAck(seq: Int): Int {
        if (unacked.none { it.seq == seq }) return 0
        var released = 0
        while (unacked.isNotEmpty()) {
            val f = unacked.removeFirst()
            released++
            if (f.seq == seq) break
        }
        return released
    }

    @Synchronized
    fun unackedCount(): Int = unacked.size

    @Synchronized
    fun getOldestUnacked(): Int = unacked.peekFirst()?.seq ?: -1

    @Synchronized
    fun isEmpty(): Boolean = unacked.isEmpty()

    @Synchronized
    fun getUnackedFrames(): List<ByteArray> = unacked.map { it.bytes }

    @Synchronized
    fun clear() {
        unacked.clear()
        nextSeq = 0
    }

    companion object {
        const val MAX_TRACKED_FRAMES = 128
    }
}
