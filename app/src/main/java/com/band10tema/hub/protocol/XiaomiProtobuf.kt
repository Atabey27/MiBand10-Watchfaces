package com.band10tema.hub.protocol

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal, zero-dependency Proto2 wire codec matching Gadgetbridge's Xiaomi .proto definitions:
 * - xiaomi.proto
 * - wear_account.proto
 * - wear_watch_face.proto
 * - wear_mass.proto
 *
 * Explicitly serializes default/zero values for required/present proto2 fields (e.g. CompanionDevice.unknown1 = 0).
 */
class ProtoWriter {
    private val out = ByteArrayOutputStream()

    private fun writeVarintRaw(value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v.toInt() and 0x7F) or 0x80))
            v = v ushr 7
        }
    }

    private fun writeTag(fieldNumber: Int, wireType: Int) {
        writeVarintRaw(((fieldNumber shl 3) or wireType).toLong())
    }

    fun writeUInt32(fieldNumber: Int, value: Int) {
        writeTag(fieldNumber, 0)
        writeVarintRaw(value.toLong() and 0xFFFFFFFFL)
    }

    fun writeBool(fieldNumber: Int, value: Boolean) {
        writeTag(fieldNumber, 0)
        out.write(if (value) 1 else 0)
    }

    fun writeFloat(fieldNumber: Int, value: Float) {
        writeTag(fieldNumber, 5)
        val buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(value).array()
        out.write(buf)
    }

    fun writeBytes(fieldNumber: Int, value: ByteArray) {
        writeTag(fieldNumber, 2)
        writeVarintRaw(value.size.toLong())
        out.write(value)
    }

    fun writeString(fieldNumber: Int, value: String) {
        writeBytes(fieldNumber, value.toByteArray(Charsets.UTF_8))
    }

    fun writeMessage(fieldNumber: Int, value: ByteArray) {
        writeBytes(fieldNumber, value)
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}

class ProtoReader(private val data: ByteArray, private val start: Int = 0, private val end: Int = data.size) {
    private var pos = start

    fun hasNext(): Boolean = pos < end

    fun readTag(): Pair<Int, Int>? {
        if (pos >= end) return null
        val key = readVarint().toInt()
        val fieldNumber = key ushr 3
        val wireType = key and 0x07
        if (fieldNumber == 0) return null
        return fieldNumber to wireType
    }

    fun readVarint(): Long {
        var result = 0L
        var shift = 0
        while (pos < end && shift < 64) {
            val b = data[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
        }
        return result
    }

    fun readUInt32(): Int = (readVarint() and 0xFFFFFFFFL).toInt()
    fun readBool(): Boolean = readVarint() != 0L

    fun readBytes(): ByteArray {
        val len = readVarint().toInt().coerceAtLeast(0)
        val safeEnd = (pos + len).coerceAtMost(end)
        val slice = data.copyOfRange(pos, safeEnd)
        pos = safeEnd
        return slice
    }

    fun readString(): String = String(readBytes(), Charsets.UTF_8)

    fun readFloat(): Float {
        if (pos + 4 > end) {
            pos = end
            return 0f
        }
        val f = ByteBuffer.wrap(data, pos, 4).order(ByteOrder.LITTLE_ENDIAN).float
        pos += 4
        return f
    }

    fun skipField(wireType: Int) {
        when (wireType) {
            0 -> readVarint()
            1 -> pos = (pos + 8).coerceAtMost(end)
            2 -> readBytes()
            5 -> pos = (pos + 4).coerceAtMost(end)
            else -> pos = end
        }
    }
}

data class AppVerify(val nonce: ByteArray, val deviceId: String? = null) {
    fun encode(): ByteArray = ProtoWriter().apply {
        writeBytes(1, nonce)
        if (!deviceId.isNullOrEmpty()) writeString(2, deviceId)
    }.toByteArray()
}

data class DeviceVerify(val nonce: ByteArray, val hmac: ByteArray) {
    companion object {
        fun decode(bytes: ByteArray): DeviceVerify {
            var nonce = ByteArray(0)
            var hmac = ByteArray(0)
            val r = ProtoReader(bytes)
            while (r.hasNext()) {
                val (f, w) = r.readTag() ?: break
                when (f) {
                    1 -> nonce = r.readBytes()
                    2 -> hmac = r.readBytes()
                    else -> r.skipField(w)
                }
            }
            return DeviceVerify(nonce, hmac)
        }
    }
}

data class AppConfirm(val encryptedNonces: ByteArray, val encryptedDeviceInfo: ByteArray) {
    fun encode(): ByteArray = ProtoWriter().apply {
        writeBytes(1, encryptedNonces)
        writeBytes(2, encryptedDeviceInfo)
    }.toByteArray()
}

data class CompanionDevice(
    val unknown1: Int = 0,
    val phoneApiLevel: Float,
    val phoneName: String,
    val unknown3: Int = 224,
    val region: String,
) {
    fun encode(): ByteArray = ProtoWriter().apply {
        writeUInt32(1, unknown1) // Required proto2 field — MUST be serialized even when 0
        writeFloat(2, phoneApiLevel)
        writeString(3, phoneName)
        writeUInt32(4, unknown3)
        writeString(5, region)
    }.toByteArray()
}

data class WearAccount(
    val userId: String? = null,
    val status: Int? = null,
    val appVerify: AppVerify? = null,
    val deviceVerify: DeviceVerify? = null,
    val appConfirm: AppConfirm? = null,
) {
    fun encode(): ByteArray = ProtoWriter().apply {
        userId?.let { writeString(7, it) }
        status?.let { writeUInt32(8, it) }
        appVerify?.let { writeMessage(30, it.encode()) }
        deviceVerify?.let {
            writeMessage(31, ProtoWriter().apply {
                writeBytes(1, it.nonce)
                writeBytes(2, it.hmac)
            }.toByteArray())
        }
        appConfirm?.let { writeMessage(32, it.encode()) }
    }.toByteArray()

    companion object {
        fun decode(bytes: ByteArray): WearAccount {
            var userId: String? = null
            var status: Int? = null
            var deviceVerify: DeviceVerify? = null
            val r = ProtoReader(bytes)
            while (r.hasNext()) {
                val (f, w) = r.readTag() ?: break
                when (f) {
                    7 -> userId = r.readString()
                    8 -> status = r.readUInt32()
                    31 -> deviceVerify = DeviceVerify.decode(r.readBytes())
                    else -> r.skipField(w)
                }
            }
            return WearAccount(userId = userId, status = status, deviceVerify = deviceVerify)
        }
    }
}

data class WatchfaceInfo(
    val id: String,
    val name: String,
    val active: Boolean,
    val canDelete: Boolean,
) {
    companion object {
        fun decode(bytes: ByteArray): WatchfaceInfo {
            var id = ""
            var name = ""
            var active = false
            var canDelete = false
            val r = ProtoReader(bytes)
            while (r.hasNext()) {
                val (f, w) = r.readTag() ?: break
                when (f) {
                    1 -> id = r.readString()
                    2 -> name = r.readString()
                    3 -> active = r.readBool()
                    4 -> canDelete = r.readBool()
                    else -> r.skipField(w)
                }
            }
            return WatchfaceInfo(id, name.ifBlank { "Tema #$id" }, active, canDelete)
        }
    }
}

data class WatchfaceInstallStart(val id: String, val size: Int) {
    fun encode(): ByteArray = ProtoWriter().apply {
        writeString(1, id)
        writeUInt32(2, size)
    }.toByteArray()
}

data class WearWatchface(
    val watchfaceList: List<WatchfaceInfo> = emptyList(),
    val watchfaceId: String? = null,
    val ack: Int? = null,
    val installStatus: Int? = null,
    val installStart: WatchfaceInstallStart? = null,
) {
    fun encode(): ByteArray = ProtoWriter().apply {
        watchfaceId?.let { writeString(2, it) }
        ack?.let { writeUInt32(4, it) }
        installStatus?.let { writeUInt32(5, it) }
        installStart?.let { writeMessage(6, it.encode()) }
    }.toByteArray()

    companion object {
        fun decode(bytes: ByteArray): WearWatchface {
            val faces = mutableListOf<WatchfaceInfo>()
            var watchfaceId: String? = null
            var ack: Int? = null
            var installStatus: Int? = null
            val r = ProtoReader(bytes)
            while (r.hasNext()) {
                val (f, w) = r.readTag() ?: break
                when (f) {
                    1 -> {
                        val lr = ProtoReader(r.readBytes())
                        while (lr.hasNext()) {
                            val (lf, lw) = lr.readTag() ?: break
                            if (lf == 1) {
                                faces.add(WatchfaceInfo.decode(lr.readBytes()))
                            } else {
                                lr.skipField(lw)
                            }
                        }
                    }
                    2 -> watchfaceId = r.readString()
                    4 -> ack = r.readUInt32()
                    5 -> installStatus = r.readUInt32()
                    else -> r.skipField(w)
                }
            }
            return WearWatchface(watchfaceList = faces, watchfaceId = watchfaceId, ack = ack, installStatus = installStatus)
        }
    }
}

data class DataUploadRequest(val type: Int, val md5sum: ByteArray, val size: Int) {
    fun encode(): ByteArray = ProtoWriter().apply {
        writeUInt32(1, type)
        writeBytes(2, md5sum)
        writeUInt32(3, size)
    }.toByteArray()
}

data class DataUploadAck(
    val md5sum: ByteArray = ByteArray(0),
    val errno: Int = 0,
    val resumePosition: Int = 0,
    val chunkSize: Int? = null,
) {
    companion object {
        fun decode(bytes: ByteArray): DataUploadAck {
            var md5 = ByteArray(0)
            var errno = 0
            var resume = 0
            var chunk: Int? = null
            val r = ProtoReader(bytes)
            while (r.hasNext()) {
                val (f, w) = r.readTag() ?: break
                when (f) {
                    1 -> md5 = r.readBytes()
                    2 -> errno = r.readUInt32()
                    4 -> resume = r.readUInt32()
                    5 -> chunk = r.readUInt32()
                    else -> r.skipField(w)
                }
            }
            return DataUploadAck(md5, errno, resume, chunk)
        }
    }
}

data class WearDataUpload(
    val request: DataUploadRequest? = null,
    val ack: DataUploadAck? = null,
) {
    fun encode(): ByteArray = ProtoWriter().apply {
        request?.let { writeMessage(1, it.encode()) }
    }.toByteArray()

    companion object {
        fun decode(bytes: ByteArray): WearDataUpload {
            var ack: DataUploadAck? = null
            val r = ProtoReader(bytes)
            while (r.hasNext()) {
                val (f, w) = r.readTag() ?: break
                when (f) {
                    2 -> ack = DataUploadAck.decode(r.readBytes())
                    else -> r.skipField(w)
                }
            }
            return WearDataUpload(ack = ack)
        }
    }
}

data class WearCommand(
    val type: Int,
    val subtype: Int? = null,
    val auth: WearAccount? = null,
    val watchface: WearWatchface? = null,
    val dataUpload: WearDataUpload? = null,
    val status: Int? = null,
) {
    fun encode(): ByteArray = ProtoWriter().apply {
        writeUInt32(1, type)
        subtype?.let { writeUInt32(2, it) }
        auth?.let { writeMessage(3, it.encode()) }
        watchface?.let { writeMessage(6, it.encode()) }
        dataUpload?.let { writeMessage(24, it.encode()) }
        status?.let { writeUInt32(100, it) }
    }.toByteArray()

    companion object {
        const val TYPE_AUTH = 1
        const val TYPE_WATCHFACE = 4
        const val TYPE_DATA_UPLOAD = 22

        const val SUBTYPE_AUTH_NONCE = 26
        const val SUBTYPE_AUTH_CONFIRM = 27

        const val SUBTYPE_WF_LIST = 0
        const val SUBTYPE_WF_SET = 1
        const val SUBTYPE_WF_DELETE = 2
        const val SUBTYPE_WF_INSTALL = 4

        const val SUBTYPE_UPLOAD_START = 0
        const val UPLOAD_TYPE_WATCHFACE = 16

        fun decode(bytes: ByteArray): WearCommand {
            var type = 0
            var subtype: Int? = null
            var auth: WearAccount? = null
            var watchface: WearWatchface? = null
            var dataUpload: WearDataUpload? = null
            var status: Int? = null
            val r = ProtoReader(bytes)
            while (r.hasNext()) {
                val (f, w) = r.readTag() ?: break
                when (f) {
                    1 -> type = r.readUInt32()
                    2 -> subtype = r.readUInt32()
                    3 -> auth = WearAccount.decode(r.readBytes())
                    6 -> watchface = WearWatchface.decode(r.readBytes())
                    24 -> dataUpload = WearDataUpload.decode(r.readBytes())
                    100 -> status = r.readUInt32()
                    else -> r.skipField(w)
                }
            }
            return WearCommand(type, subtype, auth, watchface, dataUpload, status)
        }
    }
}
