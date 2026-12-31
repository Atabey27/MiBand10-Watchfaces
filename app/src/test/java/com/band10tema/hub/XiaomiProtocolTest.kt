package com.band10tema.hub

import com.band10tema.hub.bt.SetupWizardLogic
import com.band10tema.hub.bt.WatchfaceMatchHelper
import com.band10tema.hub.bt.XiaomiBandClient
import com.band10tema.hub.cloud.XiaomiCloudAuthClient
import com.band10tema.hub.cloud.XiaomiCloudCrypto
import com.band10tema.hub.protocol.AppVerify
import com.band10tema.hub.protocol.BleV1Codec
import com.band10tema.hub.protocol.BleV1Reassembler
import com.band10tema.hub.protocol.CompanionDevice
import com.band10tema.hub.protocol.DataUploadAck
import com.band10tema.hub.protocol.DataUploadRequest
import com.band10tema.hub.protocol.ProtoWriter
import com.band10tema.hub.protocol.SppChannel
import com.band10tema.hub.protocol.SppPacketV1
import com.band10tema.hub.protocol.SppPacketV2
import com.band10tema.hub.protocol.SppParseResult
import com.band10tema.hub.protocol.SppV2SendWindow
import com.band10tema.hub.protocol.WatchfaceInstallStart
import com.band10tema.hub.protocol.WatchfaceParser
import com.band10tema.hub.protocol.WatchfacePreviewDecoder
import com.band10tema.hub.protocol.WearAccount
import com.band10tema.hub.protocol.WearCommand
import com.band10tema.hub.protocol.WearDataUpload
import com.band10tema.hub.protocol.WearWatchface
import com.band10tema.hub.protocol.XiaomiCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.GeneralSecurityException

class XiaomiProtocolTest {

    @Test
    fun parseAuthKeyAndDerive64ByteMaterial() {
        assertNull(XiaomiCrypto.parseAuthKeyHex("too_short"))
        val key = XiaomiCrypto.parseAuthKeyHex("0x00112233445566778899aabbccddeeff")
        assertNotNull(key)
        assertEquals(16, key!!.size)
        assertEquals("00112233445566778899aabbccddeeff", XiaomiCrypto.toHex(key))

        val pNonce = ByteArray(16) { it.toByte() }
        val wNonce = ByteArray(16) { (15 - it).toByte() }
        val k1 = XiaomiCrypto.computeAuthKeyMaterial(key, pNonce, wNonce)
        val k2 = XiaomiCrypto.computeAuthKeyMaterial(key, pNonce, wNonce)
        assertEquals(16, k1.decryptionKey.size)
        assertEquals(16, k1.encryptionKey.size)
        assertEquals(4, k1.decryptionNonce.size)
        assertEquals(4, k1.encryptionNonce.size)
        assertArrayEquals(k1.encryptionKey, k2.encryptionKey)
        assertArrayEquals(k1.decryptionKey, k2.decryptionKey)
    }

    @Test
    fun crc16ArcMatchesStandardVector() {
        val check = XiaomiCrypto.crc16Arc("123456789".toByteArray(Charsets.US_ASCII))
        assertEquals(0xBB3D, check)
    }

    @Test
    fun aesCcmRoundTripAndMacRejection() {
        val key = ByteArray(16) { (it * 3 + 1).toByte() }
        val nonce = ByteArray(12) { (it + 5).toByte() }
        val plain = "Xiaomi Smart Band 10 Watchface Auth Payload!".toByteArray(Charsets.UTF_8)

        val ct = XiaomiCrypto.aesCcmEncrypt(key, nonce, plain, macBytes = 4)
        assertEquals(plain.size + 4, ct.size)

        val dec = XiaomiCrypto.aesCcmDecrypt(key, nonce, ct, macBytes = 4, checkMac = true)
        assertArrayEquals(plain, dec)

        // Flip a byte in the MAC tag and ensure decryption rejects it
        val tampered = ct.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0x01).toByte()
        try {
            XiaomiCrypto.aesCcmDecrypt(key, nonce, tampered, macBytes = 4, checkMac = true)
            fail("Tampered MAC should throw GeneralSecurityException")
        } catch (_: GeneralSecurityException) {
            // expected
        }
    }

    @Test
    fun aesCtrV2RoundTrip() {
        val key = ByteArray(16) { (0xA0 + it).toByte() }
        val plain = ByteArray(97) { (it * 7).toByte() }
        val ct = XiaomiCrypto.aesCtrCrypt(true, key, key, plain)
        val dec = XiaomiCrypto.aesCtrCrypt(false, key, key, ct)
        assertArrayEquals(plain, dec)
    }

    @Test
    fun protobufCodecsMatchXiaomiWireFormat() {
        // CompanionDevice must serialize unknown1 = 0 explicitly (tag 0x08, val 0x00)
        val cdBytes = CompanionDevice(unknown1 = 0, phoneApiLevel = 35f, phoneName = "Pixel", unknown3 = 224, region = "TR").encode()
        assertEquals(0x08.toByte(), cdBytes[0])
        assertEquals(0x00.toByte(), cdBytes[1])

        // AppVerify encode/decode sanity
        val cmd1 = WearCommand(
            type = WearCommand.TYPE_AUTH,
            subtype = WearCommand.SUBTYPE_AUTH_NONCE,
            auth = WearAccount(appVerify = AppVerify(ByteArray(16) { 0x42 })),
        )
        val dec1 = WearCommand.decode(cmd1.encode())
        assertEquals(1, dec1.type)
        assertEquals(26, dec1.subtype)

        // WatchfaceList decode
        val wfItem = ProtoWriter().apply {
            writeString(1, "261108201")
            writeString(2, "Chrono Luxe Gold")
            writeBool(3, true)
            writeBool(4, true)
        }.toByteArray()
        val wfList = ProtoWriter().apply { writeMessage(1, wfItem) }.toByteArray()
        val wfMsg = ProtoWriter().apply { writeMessage(1, wfList) }.toByteArray()
        val fullListCmd = ProtoWriter().apply {
            writeUInt32(1, 4)
            writeUInt32(2, 0)
            writeMessage(6, wfMsg)
        }.toByteArray()
        val decodedList = WearCommand.decode(fullListCmd)
        assertEquals(1, decodedList.watchface?.watchfaceList?.size)
        val info = decodedList.watchface!!.watchfaceList[0]
        assertEquals("261108201", info.id)
        assertEquals("Chrono Luxe Gold", info.name)
        assertTrue(info.active)
        assertTrue(info.canDelete)

        // DataUploadAck decode
        val ackBytes = ProtoWriter().apply {
            writeUInt32(2, 0)    // errno = 0
            writeUInt32(4, 1024) // resumePosition
            writeUInt32(5, 2048) // chunkSize
        }.toByteArray()
        val ack = DataUploadAck.decode(ackBytes)
        assertEquals(0, ack.errno)
        assertEquals(1024, ack.resumePosition)
        assertEquals(2048, ack.chunkSize)

        // InstallStart & UploadRequest encode without errors
        val inst = WearCommand(4, 4, watchface = WearWatchface(installStart = WatchfaceInstallStart("12345", 549476))).encode()
        assertTrue(inst.isNotEmpty())
        val upReq = WearCommand(22, 0, dataUpload = WearDataUpload(request = DataUploadRequest(16, ByteArray(16), 549476))).encode()
        assertTrue(upReq.isNotEmpty())
    }

    @Test
    fun sppV1AndV2FramingAndSendWindow() {
        val probe = SppPacketV1.buildVersionProbe()
        val p1 = SppPacketV1.parse(probe)
        assertTrue(p1 is SppParseResult.Complete<*>)
        val pkt1 = (p1 as SppParseResult.Complete<*>).packet as SppPacketV1
        assertEquals(SppChannel.Version, pkt1.channel)
        assertEquals(SppPacketV1.OPCODE_READ, pkt1.opCode)

        val sc = SppPacketV2.encodeSessionConfigStart(0)
        val p2 = SppPacketV2.parse(sc)
        assertTrue(p2 is SppParseResult.Complete<*>)
        val pkt2 = (p2 as SppParseResult.Complete<*>).packet as SppPacketV2
        assertEquals(SppPacketV2.TYPE_SESSION_CONFIG, pkt2.packetType)
        assertEquals(SppPacketV2.SESSION_START_REQ, pkt2.opCode)

        val ackFrame = SppPacketV2.encodeAck(42)
        val pAck = SppPacketV2.parse(ackFrame) as SppParseResult.Complete<*>
        assertEquals(42, (pAck.packet as SppPacketV2).sequenceNumber)

        val win = SppV2SendWindow()
        val s0 = win.nextSequenceNumber()
        val s1 = win.nextSequenceNumber()
        val s2 = win.nextSequenceNumber()
        win.onSent(s0, byteArrayOf(0))
        win.onSent(s1, byteArrayOf(1))
        win.onSent(s2, byteArrayOf(2))
        assertEquals(3, win.unackedCount())
        assertEquals(2, win.onAck(s1)) // cumulative ACK releases s0 & s1
        assertEquals(1, win.unackedCount())
        assertEquals(s2, win.getOldestUnacked())
    }

    @Test
    fun watchfaceParserReadsBand10HeaderAndRejectsGarbage() {
        val bad = WatchfaceParser.parse(ByteArray(200), "bad.bin")
        assertTrue(bad.isFailure)

        val buf = ByteArray(256)
        buf[0] = 0x5A.toByte()
        buf[1] = 0xA5.toByte()
        buf[2] = 0x34.toByte()
        buf[3] = 0x12.toByte()
        val idBytes = "261108201".toByteArray(Charsets.US_ASCII)
        System.arraycopy(idBytes, 0, buf, 0x28, idBytes.size)
        val nameBytes = "Chrono Luxe Gold".toByteArray(Charsets.UTF_8)
        System.arraycopy(nameBytes, 0, buf, 0x68, nameBytes.size)

        val parsed = WatchfaceParser.parse(buf, "01-modern-01-chrono-luxe.bin")
        assertTrue(parsed.isSuccess)
        val wf = parsed.getOrThrow()
        assertEquals("261108201", wf.id)
        assertEquals("Chrono Luxe Gold", wf.name)
        assertEquals(256, wf.sizeBytes)
        assertEquals(32, wf.md5Hex.length)
    }

    @Test
    fun xiaomiCloudCryptoAndSourceListParser() {
        val cleaned = XiaomiCloudCrypto.parseXiaomiJson("&&&START&&&{\"code\":0}")
        assertEquals("{\"code\":0}", cleaned)

        val ssec = java.util.Base64.getEncoder().encodeToString(ByteArray(16) { (it + 1).toByte() })
        val nonce = XiaomiCloudCrypto.generateNonce()
        val enc = XiaomiCloudCrypto.miEncryptParams(
            method = "POST",
            signingPath = "/app/v1/source/get_source_list",
            params = mapOf("data" to """{"page_size":50,"status":1}"""),
            nonceB64 = nonce,
            ssecurityB64 = ssec,
        )
        assertTrue(enc.containsKey("data"))
        assertTrue(enc.containsKey("rc4_hash__"))
        assertTrue(enc.containsKey("signature"))
        assertEquals(nonce, enc["_nonce"])

        // Encrypt & decrypt response round-trip with RC4-drop[1024]
        val rc4Key = XiaomiCloudCrypto.deriveRc4Key(ssec, nonce)
        val sampleJson = """{"code":0,"result":{"list":[{"name":"Xiaomi Smart Band 10","model":"miwear.watch.o66","detail":"{\"mac\":\"AA:BB:CC:DD:EE:FF\",\"encrypt_key\":\"00112233445566778899aabbccddeeff\"}"},{"name":"NoKey","detail":"{\"mac\":\"11:22:33:44:55:66\"}"}]}}"""
        val encRespB64 = java.util.Base64.getEncoder().encodeToString(
            XiaomiCloudCrypto.makeRc4Drop1024(rc4Key).crypt(sampleJson.toByteArray(Charsets.UTF_8))
        )
        val decResp = XiaomiCloudCrypto.miDecryptResponse(encRespB64, nonce, ssec)
        assertEquals(sampleJson, decResp)

        val parsed = XiaomiCloudCrypto.extractWearablesFromSourceList(decResp, "de")
        assertEquals(1, parsed.size)
        assertEquals("Xiaomi Smart Band 10", parsed[0].name)
        assertEquals("AA:BB:CC:DD:EE:FF", parsed[0].mac)
        assertEquals("00112233445566778899aabbccddeeff", parsed[0].authKey)
        assertEquals("DE", parsed[0].region)
    }

    @Test
    fun cloudPhoneNormalizationAndCookieExpiryFiltering() {
        assertEquals("+905300000000", XiaomiCloudAuthClient.normalizeUsername("+90 530 000 00 00"))
        assertEquals("05300000000", XiaomiCloudAuthClient.normalizeUsername("0530-000-00-00"))
        assertEquals("user@example.com", XiaomiCloudAuthClient.normalizeUsername("  user@example.com  "))

        val jar = linkedMapOf<String, String>("identity_session" to "keep_me")
        XiaomiCloudAuthClient.applySetCookies(
            jar,
            listOf(
                "identity_session=EXPIRED; Path=/",
                "ick=abc123; Path=/; HttpOnly",
                "temp=val; Max-Age=0; Path=/",
                "old=deleted; Path=/",
            ),
        )
        assertNull(jar["identity_session"]) // expired cookie removed cleanly
        assertEquals("abc123", jar["ick"])
        assertNull(jar["temp"])
        assertNull(jar["old"])
    }

    @Test
    fun identityListUrlPreservesAllQueryParams() {
        val notif = "https://account.xiaomi.com/fe/service/identity/authStart?sid=miothealth&context=CTX123&flag=4&_sign=SIG%3D%3D&qs=%3Fsid%3Dmiothealth"
        val listUrl = XiaomiCloudAuthClient.buildIdentityListUrl(notif)
        assertEquals(
            "https://account.xiaomi.com/identity/list?sid=miothealth&context=CTX123&flag=4&_sign=SIG%3D%3D&qs=%3Fsid%3Dmiothealth",
            listUrl,
        )
    }

    @Test
    fun extractConfirmPhoneSkipUrlHandlesFeAndNonFe() {
        val feWithSkip = "https://account.xiaomi.com/fe/service/bind/phone?skipUrl=%2Fpass%2FserviceLoginAuth2%2Fend%3Fsts%3D1"
        assertEquals(
            "https://account.xiaomi.com/pass/serviceLoginAuth2/end?sts=1",
            XiaomiCloudAuthClient.extractConfirmPhoneSkipUrl(feWithSkip),
        )
        val nonFe = "https://account.xiaomi.com/pass/serviceLogin?skipUrl=https%3A%2F%2Fexample.com"
        assertNull(XiaomiCloudAuthClient.extractConfirmPhoneSkipUrl(nonFe))
    }

    @Test
    fun bleV1SingleAndChunkedCodecRoundTrip() {
        val sample = byteArrayOf(0x08, 0x01, 0x10, 0x1A, 0x22, 0x03, 0x41, 0x42, 0x43)
        val singlePlain = BleV1Codec.encodeSingle(sample, encrypted = false)
        val decPlain = BleV1Codec.decodeFrame(singlePlain) as BleV1Codec.DecodedFrame.SingleCommand
        assertEquals(false, decPlain.encrypted)
        assertArrayEquals(sample, decPlain.payload)

        val singleEnc = BleV1Codec.encodeSingle(sample, encrypted = true, encryptedIndex = 7)
        val decEnc = BleV1Codec.decodeFrame(singleEnc) as BleV1Codec.DecodedFrame.SingleCommand
        assertEquals(true, decEnc.encrypted)
        assertEquals(7, decEnc.encryptedIndex)
        assertArrayEquals(sample, decEnc.payload)

        val big = ByteArray(100) { (it * 5 + 3).toByte() }
        val (startFrame, chunks) = BleV1Codec.encodeChunked(big, encrypted = true, maxWriteSize = 26)
        val startDec = BleV1Codec.decodeFrame(startFrame) as BleV1Codec.DecodedFrame.ChunkStart
        assertEquals(true, startDec.encrypted)
        assertEquals(chunks.size, startDec.numChunks)

        val reassembler = BleV1Reassembler()
        reassembler.onStart(startDec.numChunks, startDec.encrypted)
        var result: Pair<Boolean, ByteArray>? = null
        for (raw in chunks) {
            val part = BleV1Codec.decodeFrame(raw) as BleV1Codec.DecodedFrame.ChunkData
            result = reassembler.onChunk(part.seq, part.bytes)
        }
        assertNotNull(result)
        assertEquals(true, result!!.first)
        assertArrayEquals(big, result!!.second)
    }

    @Test
    fun sppCandidateUuidFilterExcludesStandardProfiles() {
        assertEquals(false, XiaomiBandClient.isCandidateSppUuid(XiaomiBandClient.SPP_UUID))
        assertEquals(false, XiaomiBandClient.isCandidateSppUuid(java.util.UUID.fromString("0000110b-0000-1000-8000-00805f9b34fb")))
        assertEquals(false, XiaomiBandClient.isCandidateSppUuid(java.util.UUID.fromString("00001800-0000-1000-8000-00805f9b34fb")))
        assertEquals(true, XiaomiBandClient.isCandidateSppUuid(java.util.UUID.fromString("0000fe95-0000-1000-8000-00805f9b34fb")))
        assertEquals(true, XiaomiBandClient.isCandidateSppUuid(java.util.UUID.fromString("a1b2c3d4-e5f6-7890-abcd-ef1234567890")))
    }

    @Test
    fun priorityRfcommChannelsStartWithChannel5() {
        val ch = XiaomiBandClient.PRIORITY_RFCOMM_CHANNELS
        assertEquals(5, ch.first())
        for (expected in 1..6) {
            assertTrue("Missing RFCOMM channel $expected", expected in ch)
        }
    }

    @Test
    fun sniperAttemptPlanFocusesOnSppAndChannel5() {
        val plan = XiaomiBandClient.sniperAttemptPlanMs()
        assertTrue(plan.size in 1..4)
        assertTrue(plan.first().second <= 5_000L)
        assertTrue(plan.any { it.first.contains("0x1101") })
        assertTrue(plan.any { it.first.contains("Kanal 5") })
    }

    @Test
    fun previewDecoderDecodesRle32AndRle8Band10Images() {
        // Synthetic 16x16 RLE32 image (mode 0x04): 128 red + 128 green BGRA pixels
        val w = 16
        val h = 16
        val rle32Body = java.io.ByteArrayOutputStream().apply {
            write(byteArrayOf(0xE0.toByte(), 0x21, 0xA5.toByte(), 0x5A, 0x04, 0x00, 0x00, 0x00))
            // Repeat 127 red + 1 red (BGRA: 00 00 FF FF)
            write(127); write(byteArrayOf(0x00, 0x00, 0xFF.toByte(), 0xFF.toByte()))
            write(1); write(byteArrayOf(0x00, 0x00, 0xFF.toByte(), 0xFF.toByte()))
            // Repeat 127 green + 1 green (BGRA: 00 FF 00 FF)
            write(127); write(byteArrayOf(0x00, 0xFF.toByte(), 0x00, 0xFF.toByte()))
            write(1); write(byteArrayOf(0x00, 0xFF.toByte(), 0x00, 0xFF.toByte()))
        }.toByteArray()

        val previewOff = 0x160
        val bin = ByteArray(previewOff + 12 + rle32Body.size)
        bin[0] = 0x5A.toByte()
        bin[1] = 0xA5.toByte()
        java.nio.ByteBuffer.wrap(bin, 0x20, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(previewOff)
        java.nio.ByteBuffer.wrap(bin, previewOff + 4, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putShort(w.toShort())
            .putShort(h.toShort())
            .putInt(rle32Body.size)
        System.arraycopy(rle32Body, 0, bin, previewOff + 12, rle32Body.size)

        val decoded32 = WatchfacePreviewDecoder.decodePreviewFromBin(bin)
        assertNotNull(decoded32)
        assertEquals(16, decoded32!!.width)
        assertEquals(16, decoded32.height)
        assertEquals(0xFFFF0000.toInt(), decoded32.argbPixels[0])
        assertEquals(0xFF00FF00.toInt(), decoded32.argbPixels[255])

        // Synthetic 16x16 RLE8 palette-indexed image (mode 0x01)
        val rawPalAndIdx = ByteArray(1024 + 256)
        // Palette index 1 = Blue (BGRA: FF 00 00 FF)
        rawPalAndIdx[4] = 0xFF.toByte()
        rawPalAndIdx[5] = 0x00
        rawPalAndIdx[6] = 0x00
        rawPalAndIdx[7] = 0xFF.toByte()
        for (i in 0 until 256) rawPalAndIdx[1024 + i] = 1
        val rle8Body = java.io.ByteArrayOutputStream().apply {
            write(byteArrayOf(0xE0.toByte(), 0x21, 0xA5.toByte(), 0x5A, 0x01, 0x00, 0x00, 0x00))
            // Encode rawPalAndIdx with literal chunks of 127
            var p = 0
            while (p < rawPalAndIdx.size) {
                val n = minOf(127, rawPalAndIdx.size - p)
                write(0x80 or n)
                write(rawPalAndIdx, p, n)
                p += n
            }
        }.toByteArray()

        val px8 = WatchfacePreviewDecoder.decodeImageBody(16, 16, rle8Body, 0, rle8Body.size)
        assertNotNull(px8)
        assertEquals(0xFF0000FF.toInt(), px8!![0])
        assertEquals(0xFF0000FF.toInt(), px8[255])
    }

    @Test
    fun setupWizardLogicComputesCorrectStepAndAutoShow() {
        assertEquals(0, SetupWizardLogic.computeRecommendedStep(false, true, true, true, true, true, false))
        assertEquals(0, SetupWizardLogic.computeRecommendedStep(true, false, true, true, true, true, false))
        assertEquals(1, SetupWizardLogic.computeRecommendedStep(true, true, false, true, true, true, false))
        assertEquals(2, SetupWizardLogic.computeRecommendedStep(true, true, true, false, true, true, false))
        assertEquals(3, SetupWizardLogic.computeRecommendedStep(true, true, true, true, false, true, false))
        assertEquals(4, SetupWizardLogic.computeRecommendedStep(true, true, true, true, true, true, false))
        assertEquals(5, SetupWizardLogic.computeRecommendedStep(true, true, true, true, true, false, false))
        assertEquals(5, SetupWizardLogic.computeRecommendedStep(false, false, false, false, false, true, true))

        assertTrue(SetupWizardLogic.shouldAutoShowWizard(onboardingCompleted = false, hasSavedAuthKey = false, isConnected = false))
        assertEquals(false, SetupWizardLogic.shouldAutoShowWizard(onboardingCompleted = true, hasSavedAuthKey = false, isConnected = false))
        assertEquals(false, SetupWizardLogic.shouldAutoShowWizard(onboardingCompleted = false, hasSavedAuthKey = true, isConnected = false))
        assertEquals(false, SetupWizardLogic.shouldAutoShowWizard(onboardingCompleted = false, hasSavedAuthKey = false, isConnected = true))
    }

    @Test
    fun watchfaceMatchHelperFindsInstalledAndActiveFaces() {
        val installed = listOf(
            com.band10tema.hub.protocol.WatchfaceInfo("261229102", "Nordic Platinum XL", active = true, canDelete = true),
            com.band10tema.hub.protocol.WatchfaceInfo("261229111", "Cyberpunk Tokyo XL", active = false, canDelete = true),
        )
        val activeMatch = WatchfaceMatchHelper.findInstalledById(" 261229102 ", installed)
        assertNotNull(activeMatch)
        assertTrue(activeMatch!!.active)

        val installedMatch = WatchfaceMatchHelper.findInstalledById("261229111", installed)
        assertNotNull(installedMatch)
        assertEquals(false, installedMatch!!.active)

        assertNull(WatchfaceMatchHelper.findInstalledById("999999999", installed))
        assertNull(WatchfaceMatchHelper.findInstalledById("   ", installed))
    }
}
