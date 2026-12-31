package com.band10tema.hub.bt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import com.band10tema.hub.protocol.AppConfirm
import com.band10tema.hub.protocol.AppVerify
import com.band10tema.hub.protocol.AuthKeys
import com.band10tema.hub.protocol.BleV1Codec
import com.band10tema.hub.protocol.BleV1Reassembler
import com.band10tema.hub.protocol.CompanionDevice
import com.band10tema.hub.protocol.DataUploadRequest
import com.band10tema.hub.protocol.ParsedWatchface
import com.band10tema.hub.protocol.SppChannel
import com.band10tema.hub.protocol.SppPacketV1
import com.band10tema.hub.protocol.SppPacketV2
import com.band10tema.hub.protocol.SppParseResult
import com.band10tema.hub.protocol.SppV2SendWindow
import com.band10tema.hub.protocol.WatchfaceInstallStart
import com.band10tema.hub.protocol.WearAccount
import com.band10tema.hub.protocol.WearCommand
import com.band10tema.hub.protocol.WearDataUpload
import com.band10tema.hub.protocol.WearWatchface
import com.band10tema.hub.protocol.XiaomiCrypto
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

interface BandClientListener {
    fun onAuthenticated(protocol: String)
    fun onDisconnected(reason: String, unexpected: Boolean)
    fun onUploadBusyChanged(busy: Boolean)
}

/**
 * Dual-transport Xiaomi Smart Band 10 client:
 * - Watchdogged BT Classic RFCOMM / SPP (UUID 0x1101 + device UUIDs + channels 1..6 secure/insecure)
 *   with strict per-attempt timeouts so HyperOS can never deadlock `connect()`
 * - Full BLE GATT fallback/mode (`0000fe95-...`):
 *   - BLE V2 (`005e`/`005f`) running `SppPacketV2` over GATT notifications/writes
 *   - BLE V1 (`0051`/`0052`/`0055`) running Gadgetbridge `XiaomiCharacteristicV1` framing
 * - Encrypted "miwear-auth" HMAC + AES-128-CCM handshake & AES-128-CTR (V2) / AES-CCM (V1) commands
 * - Watchface list / activate / delete / install & auto-activate
 */
class XiaomiBandClient(
    private val context: Context,
    private val adapter: BluetoothAdapter,
    private val device: BluetoothDevice,
    private val authKey: ByteArray,
    private val transportMode: TransportMode,
    private val listener: BandClientListener,
    private val sniperFastPath: Boolean = false,
) {
    private val running = AtomicBoolean(false)
    private val useV2 = AtomicBoolean(false)
    private val useBle = AtomicBoolean(false)
    private val bleFallbackTried = AtomicBoolean(false)
    private val anyBytesReceived = AtomicBoolean(false)
    private val authenticated = AtomicBoolean(false)
    private val closedByCaller = AtomicBoolean(false)
    private var fallbackToBleAllowed = false
    private val sppChannelBusyDetected = AtomicBoolean(false)
    private val bleAutoConnectTried = AtomicBoolean(false)

    @Volatile
    private var bleProtocolMode = 0 // 0 = none, 1 = BLE V1 (0051/0052), 2 = BLE V2 (005e/005f)

    @Volatile
    private var connectingSocket: BluetoothSocket? = null

    @Volatile
    private var socket: BluetoothSocket? = null

    @Volatile
    private var bluetoothGatt: BluetoothGatt? = null

    private var bleRxChar: BluetoothGattCharacteristic? = null
    private var bleTxChar: BluetoothGattCharacteristic? = null
    private var bleUploadChar: BluetoothGattCharacteristic? = null
    private var bleMtu = 247
    private val bleWriteQueue = ArrayDeque<Pair<BluetoothGattCharacteristic, ByteArray>>()
    private val bleWriteInFlight = AtomicBoolean(false)
    private var bleWriteKickTask: ScheduledFuture<*>? = null
    private var bleConnectWatchdog: ScheduledFuture<*>? = null
    private var bleDiscoverFallbackTask: ScheduledFuture<*>? = null
    private var bleServicesRequested = AtomicBoolean(false)
    private val bleV1Reassembler = BleV1Reassembler()
    private val bleV1EncCounter = AtomicInteger(1)
    private var bleV1PendingChunks: List<ByteArray> = emptyList()
    private var bleV1PendingTargetChar: BluetoothGattCharacteristic? = null
    private val bleCccdQueue = ArrayDeque<BluetoothGattCharacteristic>()

    private var readerThread: Thread? = null
    private val writerExec: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val timerExec: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()

    private val rxBuffer = ByteArrayOutputStream()
    private val v1FrameCounter = AtomicInteger(0)
    private val v1EncCounter = AtomicInteger(0)
    private val v2SendWindow = SppV2SendWindow()

    private var versionTimeoutTask: ScheduledFuture<*>? = null
    private var silentSppWatchdogTask: ScheduledFuture<*>? = null
    private var keepAliveTask: ScheduledFuture<*>? = null
    private var resendTimeoutTask: ScheduledFuture<*>? = null
    private var v2TimeoutsWithoutAck = 0

    private var phoneNonce = ByteArray(16)
    private var authKeys: AuthKeys? = null

    @Volatile
    private var pendingWatchface: ParsedWatchface? = null

    @Volatile
    private var forceOverwritePending: Boolean = false

    @Volatile
    private var awaitingDeleteBeforeInstall: String? = null

    @Volatile
    private var uploading: Boolean = false

    @Volatile
    private var uploadCancelRequested: Boolean = false

    @SuppressLint("MissingPermission")
    fun start() {
        if (!running.compareAndSet(false, true)) return
        val devName = safeDeviceName()
        val devType = safeDeviceType()
        val bondLabel = safeBondState()
        val uuidsSummary = safeUuidsSummary()

        BandSessionManager.updateConnection(
            ConnectionState.CONNECTING,
            "Bağlantı hazırlanıyor (${transportMode.label})...",
            deviceName = devName,
            deviceAddress = device.address,
        )
        BandSessionManager.log(
            "🔌 $devName (${device.address}) · Tip=$devType · Eşleşme=$bondLabel · Mod=${transportMode.label}",
            LogLevel.INFO,
        )
        BandSessionManager.log("📋 UUID'ler: $uuidsSummary", LogLevel.INFO)

        writerExec.execute {
            if (sniperFastPath) {
                BandSessionManager.log("🎯 Hızlı SPP Pusu yolu: yalnızca 0x1101 ve Kanal 5 deneniyor...", LogLevel.INFO)
                startSppFlow(allowBleFallback = false)
                return@execute
            }
            when (transportMode) {
                TransportMode.BLE -> startBleGatt()
                TransportMode.SPP -> startSppFlow(allowBleFallback = false)
                TransportMode.AUTO -> {
                    if (device.type == BluetoothDevice.DEVICE_TYPE_LE) {
                        BandSessionManager.log("ℹ️ Cihaz LE tipi bildiriyor, doğrudan BLE GATT deneniyor...", LogLevel.INFO)
                        startBleGatt()
                    } else {
                        startSppFlow(allowBleFallback = true)
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startSppFlow(allowBleFallback: Boolean) {
        fallbackToBleAllowed = allowBleFallback
        useBle.set(false)
        bleProtocolMode = 0
        anyBytesReceived.set(false)

        val sock = if (sniperFastPath) openSocketSniperFast() else openSocketWithTakeover()
        if (sock == null) {
            if (closedByCaller.get() || !running.get()) return
            if (allowBleFallback && bleFallbackTried.compareAndSet(false, true)) {
                BandSessionManager.log("🔄 Tüm SPP stratejileri başarısız; BLE GATT (FE95) yedeği deneniyor...", LogLevel.WARN)
                startBleGatt()
                return
            }
            val msg = if (sppChannelBusyDetected.get()) {
                "Bilekliğin SPP/Kanal 5 hattı meşgul (Mi Fitness arka planda hattı tutuyor). Mi Fitness 'Yakındaki cihazlar' iznini kapatıp BT'yi yenileyin."
            } else {
                "RFCOMM/SPP soketi açılamadı (Mi Fitness hattı tutuyor veya bileklik yanıt vermiyor)."
            }
            finishDisconnect(msg, unexpected = true)
            return
        }

        socket = sock
        synchronized(rxBuffer) { rxBuffer.reset() }
        BandSessionManager.updateConnection(ConnectionState.AUTHENTICATING, "Protokol sürümü sorgulanıyor...")
        BandSessionManager.log("✅ RFCOMM hattı alındı, sürüm sorgusu gönderiliyor...", LogLevel.OK)

        readerThread = Thread(::readerLoop, "Band10-Reader").apply {
            isDaemon = true
            start()
        }

        // Send SPPv1 Version Probe (exact Gadgetbridge XiaomiSppSupport flow)
        writeRaw(SppPacketV1.buildVersionProbe())

        versionTimeoutTask?.cancel(false)
        versionTimeoutTask = timerExec.schedule({
            if (running.get() && !useBle.get() && !useV2.get() && !authenticated.get()) {
                BandSessionManager.log("⏱️ Sürüm yanıtı zaman aşımı (4s), SPPv1 kimlik doğrulama deneniyor...", LogLevel.WARN)
                startEncryptedHandshake()
            }
        }, 4000L, TimeUnit.MILLISECONDS)

        silentSppWatchdogTask?.cancel(false)
        if (allowBleFallback) {
            silentSppWatchdogTask = timerExec.schedule({
                if (running.get() && !useBle.get() && !anyBytesReceived.get() && !authenticated.get() &&
                    bleFallbackTried.compareAndSet(false, true)
                ) {
                    BandSessionManager.log("⏱️ Açık RFCOMM kanalından 7sn boyunca yanıt gelmedi; BLE GATT deneniyor...", LogLevel.WARN)
                    switchDeadSppToBle()
                }
            }, 7000L, TimeUnit.MILLISECONDS)
        }
    }

    private fun switchDeadSppToBle() {
        versionTimeoutTask?.cancel(false)
        silentSppWatchdogTask?.cancel(false)
        val oldSock = socket
        socket = null
        try {
            oldSock?.close()
        } catch (_: Exception) {
        }
        try {
            readerThread?.interrupt()
        } catch (_: Exception) {
        }
        readerThread = null
        if (running.get() && !closedByCaller.get()) {
            writerExec.execute { startBleGatt() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(): String = try {
        device.name ?: "Xiaomi Smart Band 10"
    } catch (_: Exception) {
        "Xiaomi Smart Band 10"
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceType(): String = try {
        when (device.type) {
            BluetoothDevice.DEVICE_TYPE_CLASSIC -> "CLASSIC"
            BluetoothDevice.DEVICE_TYPE_LE -> "LE"
            BluetoothDevice.DEVICE_TYPE_DUAL -> "DUAL"
            else -> "UNKNOWN"
        }
    } catch (_: Exception) {
        "?"
    }

    @SuppressLint("MissingPermission")
    private fun safeBondState(): String = try {
        when (device.bondState) {
            BluetoothDevice.BOND_BONDED -> "BONDED"
            BluetoothDevice.BOND_BONDING -> "BONDING"
            BluetoothDevice.BOND_NONE -> "NONE"
            else -> "?"
        }
    } catch (_: Exception) {
        "?"
    }

    @SuppressLint("MissingPermission")
    private fun safeUuidsSummary(): String = try {
        val arr = device.uuids
        if (arr.isNullOrEmpty()) {
            "yok"
        } else {
            arr.joinToString(", ") { it.uuid.toString().take(8) }
        }
    } catch (_: Exception) {
        "okunamadı"
    }

    @SuppressLint("MissingPermission")
    private fun connectWithTimeout(
        label: String,
        timeoutMs: Long,
        markBusyOnTimeout: Boolean = false,
        factory: () -> BluetoothSocket,
    ): BluetoothSocket? {
        if (closedByCaller.get() || !running.get()) return null
        val secLabel = if (timeoutMs % 1000L == 0L) "${timeoutMs / 1000}s" else "${String.format(Locale.ROOT, "%.1f", timeoutMs / 1000.0)}s"
        BandSessionManager.updateConnection(ConnectionState.CONNECTING, "$label...")
        BandSessionManager.log("↳ $label ($secLabel)", LogLevel.INFO)

        val sock = try {
            factory()
        } catch (e: Exception) {
            BandSessionManager.log("↳ $label soket oluşturulamadı: ${e.message ?: "hata"}", LogLevel.WARN)
            return null
        }

        connectingSocket = sock
        val timedOut = AtomicBoolean(false)
        val watchdog = try {
            timerExec.schedule({
                timedOut.set(true)
                if (markBusyOnTimeout) sppChannelBusyDetected.set(true)
                BandSessionManager.log("⏱️ $label zaman aşımı ($secLabel)", LogLevel.WARN)
                try {
                    sock.close()
                } catch (_: Exception) {
                }
            }, timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            null
        }

        return try {
            sock.connect()
            if (closedByCaller.get() || !running.get() || timedOut.get()) {
                try {
                    sock.close()
                } catch (_: Exception) {
                }
                null
            } else {
                sock
            }
        } catch (e: Exception) {
            if (!timedOut.get()) {
                BandSessionManager.log("↳ $label başarısız: ${e.message ?: "reddedildi"}", LogLevel.WARN)
            }
            try {
                sock.close()
            } catch (_: Exception) {
            }
            null
        } finally {
            watchdog?.cancel(false)
            if (connectingSocket === sock) connectingSocket = null
        }
    }

    @SuppressLint("MissingPermission")
    private fun openSocketSniperFast(): BluetoothSocket? {
        try {
            if (adapter.isDiscovering) adapter.cancelDiscovery()
        } catch (_: Exception) {
        }
        sppChannelBusyDetected.set(false)

        for ((idx, step) in sniperAttemptPlanMs().withIndex()) {
            if (closedByCaller.get() || !running.get()) return null
            val (label, timeoutMs) = step
            val sock = when (idx) {
                0, 3 -> connectWithTimeout(label, timeoutMs, markBusyOnTimeout = true) {
                    device.createRfcommSocketToServiceRecord(SPP_UUID)
                }
                1 -> connectWithTimeout(label, timeoutMs, markBusyOnTimeout = true) {
                    val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                    m.invoke(device, 5) as BluetoothSocket
                }
                else -> connectWithTimeout(label, timeoutMs, markBusyOnTimeout = true) {
                    device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
                }
            }
            if (sock != null) return sock
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private fun openSocketWithTakeover(): BluetoothSocket? {
        try {
            if (adapter.isDiscovering) adapter.cancelDiscovery()
        } catch (_: Exception) {
        }
        sppChannelBusyDetected.set(false)

        // Refresh SDP UUID cache non-blockingly if empty
        try {
            if (device.uuids.isNullOrEmpty()) {
                device.fetchUuidsWithSdp()
            }
        } catch (_: Exception) {
        }

        // Strategy 1 & 2: Standard SPP UUID (0x1101) secure & insecure (Gadgetbridge-grade timeout)
        connectWithTimeout("Güvenli SPP (0x1101)", 12_000L, markBusyOnTimeout = true) {
            device.createRfcommSocketToServiceRecord(SPP_UUID)
        }?.let { return it }

        connectWithTimeout("Doğrudan SPP (Insecure)", 10_000L, markBusyOnTimeout = true) {
            device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
        }?.let { return it }

        // Strategy 3: Priority RFCOMM Channel 5 (confirmed Band 10 SPP channel) immediately after 0x1101
        connectWithTimeout("RFCOMM Kanal 5 (Secure)", 12_000L, markBusyOnTimeout = true) {
            val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
            m.invoke(device, 5) as BluetoothSocket
        }?.let { return it }

        connectWithTimeout("RFCOMM Kanal 5 (Insecure)", 10_000L, markBusyOnTimeout = true) {
            val m = device.javaClass.getMethod("createInsecureRfcommSocket", Int::class.javaPrimitiveType)
            m.invoke(device, 5) as BluetoothSocket
        }?.let { return it }

        // Strategy 4: Non-standard candidate UUIDs cached on the bonded device (max 3)
        val extraUuids = try {
            device.uuids?.map { it.uuid }?.filter { isCandidateSppUuid(it) }?.distinct()?.take(3).orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        for (u in extraUuids) {
            connectWithTimeout("Özel UUID ${u.toString().take(8)}", 6_000L) {
                device.createInsecureRfcommSocketToServiceRecord(u)
            }?.let { return it }
        }

        // Strategy 5: Remaining RFCOMM channels (1, 2, 3, 4, 6)
        for (ch in PRIORITY_RFCOMM_CHANNELS.filter { it != 5 }) {
            if (closedByCaller.get() || !running.get()) return null
            connectWithTimeout("RFCOMM Kanal $ch (Secure)", 3_500L) {
                val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(device, ch) as BluetoothSocket
            }?.let { return it }

            connectWithTimeout("RFCOMM Kanal $ch (Insecure)", 3_500L) {
                val m = device.javaClass.getMethod("createInsecureRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(device, ch) as BluetoothSocket
            }?.let { return it }
        }
        return null
    }

    // ==================== BLE GATT Transport (FE95 V2 & V1) ====================

    @SuppressLint("MissingPermission")
    private fun startBleGatt(autoConnect: Boolean = false) {
        if (!running.get() || closedByCaller.get()) return
        try {
            if (adapter.isDiscovering) adapter.cancelDiscovery()
        } catch (_: Exception) {
        }
        useBle.set(true)
        bleFallbackTried.set(true)
        bleServicesRequested.set(false)
        bleProtocolMode = 0
        bleWriteInFlight.set(false)
        synchronized(bleWriteQueue) { bleWriteQueue.clear() }
        bleCccdQueue.clear()
        bleV1Reassembler.reset()
        synchronized(rxBuffer) { rxBuffer.reset() }

        closeGattOnly()
        val timeoutMs = if (autoConnect) 12_000L else 8_000L
        val modeTag = if (autoConnect) "autoConnect" else "direct"
        BandSessionManager.updateConnection(ConnectionState.CONNECTING, "BLE GATT ($modeTag) bağlanılıyor...")
        BandSessionManager.log("📶 BLE GATT (TRANSPORT_LE, $modeTag, ${timeoutMs / 1000}s) başlatılıyor...", LogLevel.INFO)

        bleConnectWatchdog?.cancel(false)
        bleConnectWatchdog = try {
            timerExec.schedule({
                if (running.get() && useBle.get() && bleProtocolMode == 0 && !authenticated.get()) {
                    BandSessionManager.log("⏱️ BLE GATT ($modeTag) zaman aşımı (${timeoutMs / 1000}s)", LogLevel.WARN)
                    if (!autoConnect && transportMode == TransportMode.BLE && bleAutoConnectTried.compareAndSet(false, true)) {
                        BandSessionManager.log("↻ BLE autoConnect=true ile tekrar deneniyor...", LogLevel.WARN)
                        writerExec.execute { startBleGatt(autoConnect = true) }
                    } else {
                        val msg = if (sppChannelBusyDetected.get()) {
                            "SPP/Kanal 5 meşgul (Mi Fitness hattı tutuyor olabilir) ve BLE yanıt vermedi. Mi Fitness 'Yakındaki cihazlar' iznini kapatıp BT'yi yenileyin."
                        } else {
                            "BLE GATT bağlantısı zaman aşımına uğradı (${timeoutMs / 1000}s)."
                        }
                        finishDisconnect(msg, unexpected = true)
                    }
                }
            }, timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            null
        }

        try {
            bluetoothGatt = device.connectGatt(context, autoConnect, gattCallback, BluetoothDevice.TRANSPORT_LE)
            if (bluetoothGatt == null) {
                finishDisconnect("BLE GATT başlatılamadı (null döndü).", unexpected = true)
            }
        } catch (e: Exception) {
            finishDisconnect("BLE GATT hatası: ${e.message ?: "bilinmiyor"}", unexpected = true)
        }
    }

    private fun closeGattOnly() {
        bleConnectWatchdog?.cancel(false)
        bleDiscoverFallbackTask?.cancel(false)
        bleWriteKickTask?.cancel(false)
        val g = bluetoothGatt
        bluetoothGatt = null
        if (g != null) {
            try {
                g.disconnect()
            } catch (_: Exception) {
            }
            try {
                g.close()
            } catch (_: Exception) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (!running.get() || closedByCaller.get()) return
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    bleConnectWatchdog?.cancel(false)
                    BandSessionManager.log("✅ BLE GATT bağlandı (status=$status), MTU isteniyor...", LogLevel.OK)
                    BandSessionManager.updateConnection(ConnectionState.AUTHENTICATING, "BLE servisleri keşfediliyor...")
                    val mtuRequested = try {
                        gatt.requestMtu(512)
                    } catch (_: Exception) {
                        false
                    }
                    bleDiscoverFallbackTask?.cancel(false)
                    if (!mtuRequested) {
                        if (bleServicesRequested.compareAndSet(false, true)) gatt.discoverServices()
                    } else {
                        bleDiscoverFallbackTask = try {
                            timerExec.schedule({
                                if (running.get() && bleServicesRequested.compareAndSet(false, true)) {
                                    BandSessionManager.log("ℹ️ MTU yanıtı gecikti, servis keşfi başlatılıyor...", LogLevel.INFO)
                                    gatt.discoverServices()
                                }
                            }, 600L, TimeUnit.MILLISECONDS)
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (useBle.get()) {
                        finishDisconnect("BLE GATT bağlantısı kesildi (status=$status).", unexpected = true)
                    }
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (!running.get()) return
            bleDiscoverFallbackTask?.cancel(false)
            bleMtu = if (status == BluetoothGatt.GATT_SUCCESS) mtu.coerceIn(23, 517) else 23
            BandSessionManager.log("📐 BLE MTU: $bleMtu (status=$status)", LogLevel.INFO)
            if (bleServicesRequested.compareAndSet(false, true)) {
                gatt.discoverServices()
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (!running.get() || closedByCaller.get()) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                finishDisconnect("BLE servis keşfi başarısız (status=$status).", unexpected = true)
                return
            }

            // Locate FE95 service or scan all services for V2 (005e/005f) or V1 (0051/0052)
            val allServices = gatt.services.orEmpty()
            val fe95 = allServices.firstOrNull { it.uuid == BLE_SERVICE_FE95 }

            fun findChar(uuid: UUID): BluetoothGattCharacteristic? {
                fe95?.getCharacteristic(uuid)?.let { return it }
                for (svc in allServices) {
                    svc.getCharacteristic(uuid)?.let { return it }
                }
                return null
            }

            val v2Rx = findChar(BLE_V2_RX)
            val v2Tx = findChar(BLE_V2_TX)
            val v1Read = findChar(BLE_V1_READ)
            val v1Write = findChar(BLE_V1_WRITE)
            val v1Upload = findChar(BLE_V1_UPLOAD)

            when {
                v2Rx != null && v2Tx != null -> {
                    bleProtocolMode = 2
                    useV2.set(true)
                    v2SendWindow.clear()
                    bleRxChar = v2Rx
                    bleTxChar = v2Tx
                    BandSessionManager.log("🎯 BLE V2 (005e/005f) bulundu! Bildirimler açılıyor...", LogLevel.OK)
                    bleCccdQueue.clear()
                    bleCccdQueue.add(v2Rx)
                    enableNextCccd(gatt)
                }
                v1Read != null && v1Write != null -> {
                    bleProtocolMode = 1
                    useV2.set(false)
                    bleRxChar = v1Read
                    bleTxChar = v1Write
                    bleUploadChar = v1Upload
                    bleV1EncCounter.set(1)
                    bleV1Reassembler.reset()
                    BandSessionManager.log("🎯 BLE V1 (0051/0052) bulundu! Bildirimler açılıyor...", LogLevel.OK)
                    bleCccdQueue.clear()
                    bleCccdQueue.add(v1Read)
                    if ((v1Write.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
                        bleCccdQueue.add(v1Write)
                    }
                    enableNextCccd(gatt)
                }
                else -> {
                    BandSessionManager.log("❌ Xiaomi FE95 (005e/005f veya 0051/0052) bulunamadı. Keşfedilen servisler:", LogLevel.ERROR)
                    for (svc in allServices) {
                        val chars = svc.characteristics.joinToString(",") { it.uuid.toString().substring(4, 8) }
                        BandSessionManager.log("  • ${svc.uuid.toString().substring(4, 8)}: [$chars]", LogLevel.WARN)
                    }
                    finishDisconnect(
                        "Bileklikte Xiaomi SPP veya BLE FE95 servisi bulunamadı. Bluetooth'u kapatıp açıp tekrar deneyin.",
                        unexpected = true,
                    )
                }
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (!running.get() || closedByCaller.get()) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                BandSessionManager.log("⚠️ CCCD yazma uyarısı (${descriptor.characteristic.uuid.toString().substring(4, 8)}): status=$status", LogLevel.WARN)
            }
            if (bleCccdQueue.isNotEmpty()) {
                enableNextCccd(gatt)
                return
            }
            if (bleProtocolMode == 2) {
                BandSessionManager.updateConnection(ConnectionState.AUTHENTICATING, "BLE V2 oturumu açılıyor...", protocolVersion = "BLE V2")
                BandSessionManager.log("📡 BLE V2 SessionConfig gönderiliyor...", LogLevel.INFO)
                writeQueued("BLE V2 session config") {
                    writeRaw(SppPacketV2.encodeSessionConfigStart(0))
                }
            } else if (bleProtocolMode == 1) {
                BandSessionManager.updateConnection(ConnectionState.AUTHENTICATING, "BLE V1 kimlik doğrulama...", protocolVersion = "BLE V1")
                startEncryptedHandshake()
            }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            bleWriteKickTask?.cancel(false)
            bleWriteInFlight.set(false)
            if (status != BluetoothGatt.GATT_SUCCESS) {
                BandSessionManager.log("⚠️ BLE yazma hatası (status=$status)", LogLevel.WARN)
            }
            drainBleWriteQueue()
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            handleBleIncoming(characteristic.uuid, value)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                val v = characteristic.value ?: return
                handleBleIncoming(characteristic.uuid, v)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun enableNextCccd(gatt: BluetoothGatt) {
        val ch = bleCccdQueue.pollFirst() ?: return
        try {
            gatt.setCharacteristicNotification(ch, true)
            val desc = ch.getDescriptor(CCCD_UUID)
            if (desc == null) {
                if (bleCccdQueue.isNotEmpty()) enableNextCccd(gatt)
                else onAllCccdReady()
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(desc, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                @Suppress("DEPRECATION")
                desc.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(desc)
            }
        } catch (e: Exception) {
            BandSessionManager.log("⚠️ Bildirim açma hatası: ${e.message}", LogLevel.WARN)
        }
    }

    private fun onAllCccdReady() {
        if (bleProtocolMode == 2) {
            BandSessionManager.updateConnection(ConnectionState.AUTHENTICATING, "BLE V2 oturumu açılıyor...", protocolVersion = "BLE V2")
            writeQueued("BLE V2 session config") {
                writeRaw(SppPacketV2.encodeSessionConfigStart(0))
            }
        } else if (bleProtocolMode == 1) {
            BandSessionManager.updateConnection(ConnectionState.AUTHENTICATING, "BLE V1 kimlik doğrulama...", protocolVersion = "BLE V1")
            startEncryptedHandshake()
        }
    }

    private fun handleBleIncoming(charUuid: UUID, value: ByteArray) {
        if (!running.get() || value.isEmpty()) return
        anyBytesReceived.set(true)
        if (bleProtocolMode == 2 && charUuid == BLE_V2_RX) {
            synchronized(rxBuffer) {
                rxBuffer.write(value)
                processRxBuffer()
            }
        } else if (bleProtocolMode == 1 && (charUuid == BLE_V1_READ || charUuid == BLE_V1_WRITE)) {
            handleBleV1Frame(value)
        }
    }

    private fun handleBleV1Frame(data: ByteArray) {
        when (val frame = BleV1Codec.decodeFrame(data)) {
            is BleV1Codec.DecodedFrame.Ack -> Unit
            is BleV1Codec.DecodedFrame.ChunkStartAck -> {
                val target = bleV1PendingTargetChar
                val chunks = bleV1PendingChunks
                bleV1PendingChunks = emptyList()
                if (target != null && chunks.isNotEmpty()) {
                    for (c in chunks) enqueueBleRaw(target, c)
                }
            }
            is BleV1Codec.DecodedFrame.ChunkEndAck -> Unit
            is BleV1Codec.DecodedFrame.ChunkStart -> {
                bleV1Reassembler.onStart(frame.numChunks, frame.encrypted)
                bleRxChar?.let { enqueueBleRaw(it, BleV1Codec.CHUNK_START_ACK) }
            }
            is BleV1Codec.DecodedFrame.ChunkData -> {
                val done = bleV1Reassembler.onChunk(frame.seq, frame.bytes)
                if (done != null) {
                    val (enc, assembled) = done
                    bleRxChar?.let { enqueueBleRaw(it, BleV1Codec.CHUNK_END_ACK) }
                    val plain = if (enc && assembled.size > 2) {
                        val encIdx = ByteBuffer.wrap(assembled, 0, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                        decryptBleV1(assembled.copyOfRange(2, assembled.size), encIdx)
                    } else assembled
                    if (plain != null) handleProtobufBytes(plain)
                }
            }
            is BleV1Codec.DecodedFrame.SingleCommand -> {
                val plain = if (frame.encrypted) {
                    decryptBleV1(frame.payload, frame.encryptedIndex)
                } else {
                    frame.payload
                }
                bleRxChar?.let { enqueueBleRaw(it, BleV1Codec.PAYLOAD_ACK) }
                if (plain != null) handleProtobufBytes(plain)
            }
            is BleV1Codec.DecodedFrame.Ignored -> Unit
        }
    }

    private fun decryptBleV1(cipher: ByteArray, index: Int): ByteArray? {
        val keys = authKeys ?: return null
        val nonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .put(keys.decryptionNonce)
            .putInt(0)
            .putInt(index)
            .array()
        return try {
            XiaomiCrypto.aesCcmDecrypt(keys.decryptionKey, nonce, cipher, macBytes = 4, checkMac = false)
        } catch (e: Exception) {
            BandSessionManager.log("BLE V1 şifre çözme hatası: ${e.message}", LogLevel.ERROR)
            null
        }
    }

    private fun sendBleV1Command(target: BluetoothGattCharacteristic, raw: ByteArray, encrypt: Boolean) {
        val keys = authKeys
        val maxSize = (bleMtu - 3).coerceAtLeast(20)
        val payloadToSend = if (encrypt && keys != null) {
            val idx = bleV1EncCounter.getAndIncrement()
            val nonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                .put(keys.encryptionNonce)
                .putInt(0)
                .putInt(idx)
                .array()
            val enc = XiaomiCrypto.aesCcmEncrypt(keys.encryptionKey, nonce, raw, macBytes = 4)
            if (enc.size + 6 > maxSize) {
                val withIdx = ByteBuffer.allocate(2 + enc.size).order(ByteOrder.LITTLE_ENDIAN)
                    .putShort(idx.toShort())
                    .put(enc)
                    .array()
                val (start, chunks) = BleV1Codec.encodeChunked(withIdx, true, maxSize)
                bleV1PendingTargetChar = target
                bleV1PendingChunks = chunks
                enqueueBleRaw(target, start)
                return
            } else {
                enqueueBleRaw(target, BleV1Codec.encodeSingle(enc, true, idx))
                return
            }
        } else {
            raw
        }

        if (payloadToSend.size + 4 > maxSize) {
            val (start, chunks) = BleV1Codec.encodeChunked(payloadToSend, false, maxSize)
            bleV1PendingTargetChar = target
            bleV1PendingChunks = chunks
            enqueueBleRaw(target, start)
        } else {
            enqueueBleRaw(target, BleV1Codec.encodeSingle(payloadToSend, false))
        }
    }

    private fun enqueueBleChunked(target: BluetoothGattCharacteristic, bytes: ByteArray) {
        val chunkLen = (bleMtu - 3).coerceAtLeast(20)
        var offset = 0
        synchronized(bleWriteQueue) {
            while (offset < bytes.size) {
                val end = minOf(offset + chunkLen, bytes.size)
                bleWriteQueue.addLast(target to bytes.copyOfRange(offset, end))
                offset = end
            }
        }
        drainBleWriteQueue()
    }

    private fun enqueueBleRaw(target: BluetoothGattCharacteristic, bytes: ByteArray) {
        synchronized(bleWriteQueue) {
            bleWriteQueue.addLast(target to bytes)
        }
        drainBleWriteQueue()
    }

    @SuppressLint("MissingPermission")
    private fun drainBleWriteQueue() {
        val gatt = bluetoothGatt ?: return
        if (!running.get() || closedByCaller.get()) return
        if (!bleWriteInFlight.compareAndSet(false, true)) return

        val next = synchronized(bleWriteQueue) { bleWriteQueue.pollFirst() }
        if (next == null) {
            bleWriteInFlight.set(false)
            return
        }
        val (ch, data) = next
        val writeType = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        try {
            val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(ch, data, writeType) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                ch.writeType = writeType
                @Suppress("DEPRECATION")
                ch.value = data
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(ch)
            }
            if (!started) {
                bleWriteInFlight.set(false)
                drainBleWriteQueue()
            } else {
                bleWriteKickTask?.cancel(false)
                bleWriteKickTask = try {
                    timerExec.schedule({
                        if (bleWriteInFlight.compareAndSet(true, false)) {
                            drainBleWriteQueue()
                        }
                    }, 2000L, TimeUnit.MILLISECONDS)
                } catch (_: Exception) {
                    null
                }
            }
        } catch (e: Exception) {
            bleWriteInFlight.set(false)
            BandSessionManager.log("⚠️ BLE yazma istisnası: ${e.message}", LogLevel.WARN)
        }
    }

    // ==================== Lifecycle ====================

    fun close() {
        closedByCaller.set(true)
        finishDisconnect("Bağlantı kullanıcı tarafından kesildi.", unexpected = false)
    }

    private fun finishDisconnect(reason: String, unexpected: Boolean) {
        if (!running.getAndSet(false) && socket == null && connectingSocket == null && bluetoothGatt == null) return
        val wasUploading = uploading
        uploading = false
        if (wasUploading) {
            listener.onUploadBusyChanged(false)
            BandSessionManager.setUploadState(null)
        }
        authenticated.set(false)
        versionTimeoutTask?.cancel(false)
        silentSppWatchdogTask?.cancel(false)
        keepAliveTask?.cancel(false)
        resendTimeoutTask?.cancel(false)
        v2SendWindow.clear()
        try {
            connectingSocket?.close()
        } catch (_: Exception) {
        }
        connectingSocket = null
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
        closeGattOnly()
        writerExec.shutdownNow()
        timerExec.shutdownNow()
        BandSessionManager.log(if (unexpected) "⚠️ $reason" else "🔌 $reason", if (unexpected) LogLevel.WARN else LogLevel.INFO)
        listener.onDisconnected(reason, unexpected)
    }

    private fun readerLoop() {
        val buf = ByteArray(4096)
        try {
            val ins = socket?.inputStream ?: return
            while (running.get() && !useBle.get()) {
                val read = ins.read(buf)
                if (read < 0) throw IOException("Akış kapandı")
                if (read == 0) continue
                anyBytesReceived.set(true)
                silentSppWatchdogTask?.cancel(false)
                synchronized(rxBuffer) {
                    rxBuffer.write(buf, 0, read)
                    processRxBuffer()
                }
            }
        } catch (e: Exception) {
            if (running.get() && !closedByCaller.get() && !useBle.get()) {
                if (fallbackToBleAllowed && !anyBytesReceived.get() && bleFallbackTried.compareAndSet(false, true)) {
                    BandSessionManager.log("🔄 RFCOMM kapandı; BLE GATT (FE95) yedeği deneniyor...", LogLevel.WARN)
                    switchDeadSppToBle()
                } else {
                    finishDisconnect("Bağlantı koptu: ${e.message ?: "EOF"}", unexpected = true)
                }
            }
        }
    }

    private fun processRxBuffer() {
        while (running.get()) {
            val snapshot = rxBuffer.toByteArray()
            if (snapshot.isEmpty()) return
            val res = if (useV2.get()) SppPacketV2.parse(snapshot) else SppPacketV1.parse(snapshot)
            when (res) {
                is SppParseResult.Incomplete -> return
                is SppParseResult.Invalid -> {
                    dropRxPrefix(res.skipBytes.coerceAtMost(snapshot.size))
                }
                is SppParseResult.Complete<*> -> {
                    dropRxPrefix(res.packetSize)
                    val pkt = res.packet
                    if (pkt is SppPacketV1) handleV1Packet(pkt)
                    else if (pkt is SppPacketV2) handleV2Packet(pkt)
                }
            }
        }
    }

    private fun dropRxPrefix(count: Int) {
        val arr = rxBuffer.toByteArray()
        rxBuffer.reset()
        if (count < arr.size) {
            rxBuffer.write(arr, count, arr.size - count)
        }
    }

    private fun handleV1Packet(pkt: SppPacketV1) {
        when (pkt.channel) {
            SppChannel.Version -> {
                versionTimeoutTask?.cancel(false)
                val ver = if (pkt.payload.isNotEmpty()) pkt.payload[0].toInt() and 0xFF else 0
                BandSessionManager.log("📡 Bileklik SPP protokol sürümü: v$ver", LogLevel.INFO)
                if (ver >= 2) {
                    useV2.set(true)
                    v2SendWindow.clear()
                    BandSessionManager.updateConnection(ConnectionState.AUTHENTICATING, "SPPv2 oturumu açılıyor...", protocolVersion = "SPPv2")
                    writeQueued("SPPv2 session config") {
                        writeRaw(SppPacketV2.encodeSessionConfigStart(0))
                    }
                } else {
                    BandSessionManager.updateConnection(ConnectionState.AUTHENTICATING, "SPPv1 kimlik doğrulama...", protocolVersion = "SPPv1")
                    startEncryptedHandshake()
                }
            }
            SppChannel.ProtobufCommand -> {
                val plain = if (pkt.dataType == SppPacketV1.DATA_TYPE_ENCRYPTED && pkt.payload.size > 2) {
                    val keys = authKeys ?: return
                    val nonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                        .put(keys.decryptionNonce)
                        .putInt(0)
                        .putInt(0)
                        .array()
                    val enc = pkt.payload.copyOfRange(2, pkt.payload.size)
                    try {
                        XiaomiCrypto.aesCcmDecrypt(keys.decryptionKey, nonce, enc, macBytes = 4, checkMac = false)
                    } catch (e: Exception) {
                        BandSessionManager.log("SPPv1 şifre çözme hatası: ${e.message}", LogLevel.ERROR)
                        return
                    }
                } else {
                    pkt.payload
                }
                handleProtobufBytes(plain)
            }
            else -> Unit
        }
    }

    private fun handleV2Packet(pkt: SppPacketV2) {
        when (pkt.packetType) {
            SppPacketV2.TYPE_SESSION_CONFIG -> {
                val label = if (useBle.get()) "BLE V2" else "SPPv2"
                BandSessionManager.log("✅ $label SessionConfig kabul edildi (opcode=${pkt.opCode}).", LogLevel.OK)
                startEncryptedHandshake()
            }
            SppPacketV2.TYPE_DATA -> {
                val plain = if (pkt.opCode == SppPacketV2.OPCODE_ENCRYPTED) {
                    val keys = authKeys ?: return
                    try {
                        XiaomiCrypto.aesCtrCrypt(false, keys.decryptionKey, keys.decryptionKey, pkt.payload)
                    } catch (e: Exception) {
                        BandSessionManager.log("AES-CTR çözme hatası: ${e.message}", LogLevel.ERROR)
                        return
                    }
                } else {
                    pkt.payload
                }
                if (pkt.channel == SppChannel.ProtobufCommand) {
                    handleProtobufBytes(plain)
                }
                val seq = pkt.sequenceNumber
                writeQueued("ACK #$seq") {
                    writeRaw(SppPacketV2.encodeAck(seq))
                }
            }
            SppPacketV2.TYPE_ACK -> {
                if (v2SendWindow.onAck(pkt.sequenceNumber) > 0) {
                    v2TimeoutsWithoutAck = 0
                    resendTimeoutTask?.cancel(false)
                    if (!v2SendWindow.isEmpty()) armV2ResendTimer()
                }
            }
            SppPacketV2.TYPE_NACK -> {
                v2SendWindow.onAck((pkt.sequenceNumber - 1) and 0xFF)
                if (v2SendWindow.getOldestUnacked() == pkt.sequenceNumber) {
                    BandSessionManager.log("↻ Bileklik NACK istedi (seq=${pkt.sequenceNumber}), paketler yeniden gönderiliyor...", LogLevel.WARN)
                    writeQueued("NACK resend") {
                        resendV2Unacked()
                    }
                }
            }
        }
    }

    private fun armV2ResendTimer() {
        resendTimeoutTask?.cancel(false)
        resendTimeoutTask = try {
            timerExec.schedule({
                if (!running.get() || v2SendWindow.isEmpty()) return@schedule
                v2TimeoutsWithoutAck++
                if (v2TimeoutsWithoutAck >= 3) {
                    finishDisconnect("ACK alınamadı (3 zaman aşımı).", unexpected = true)
                    return@schedule
                }
                BandSessionManager.log("⏱️ ACK gecikti (#$v2TimeoutsWithoutAck), yeniden gönderiliyor...", LogLevel.WARN)
                writeQueued("timeout resend") {
                    resendV2Unacked()
                }
            }, 10_000L, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            null
        }
    }

    private fun resendV2Unacked() {
        for (frame in v2SendWindow.getUnackedFrames()) {
            if (!writeRaw(frame)) break
        }
        armV2ResendTimer()
    }

    private fun startEncryptedHandshake() {
        authenticated.set(false)
        SecureRandom().nextBytes(phoneNonce)
        val cmd = WearCommand(
            type = WearCommand.TYPE_AUTH,
            subtype = WearCommand.SUBTYPE_AUTH_NONCE,
            auth = WearAccount(appVerify = AppVerify(nonce = phoneNonce)),
        )
        BandSessionManager.log("🔐 Kimlik doğrulama 1/2 gönderiliyor...", LogLevel.INFO)
        sendCommand(cmd)
    }

    private fun handleProtobufBytes(bytes: ByteArray) {
        val cmd = try {
            WearCommand.decode(bytes)
        } catch (e: Exception) {
            BandSessionManager.log("Protobuf çözümleme hatası: ${e.message}", LogLevel.WARN)
            return
        }

        when (cmd.type) {
            WearCommand.TYPE_AUTH -> handleAuthCommand(cmd)
            WearCommand.TYPE_WATCHFACE -> handleWatchfaceCommand(cmd)
            WearCommand.TYPE_DATA_UPLOAD -> handleDataUploadCommand(cmd)
        }
    }

    private fun currentProtocolLabel(): String = when {
        useBle.get() && bleProtocolMode == 2 -> "BLE V2"
        useBle.get() && bleProtocolMode == 1 -> "BLE V1"
        useV2.get() -> "SPPv2"
        else -> "SPPv1"
    }

    private fun handleAuthCommand(cmd: WearCommand) {
        when (cmd.subtype) {
            WearCommand.SUBTYPE_AUTH_NONCE -> {
                val dv = cmd.auth?.deviceVerify
                if (dv == null || dv.nonce.isEmpty() || dv.hmac.isEmpty()) {
                    finishDisconnect("Bileklik geçersiz Auth yanıtı verdi (AuthKey hatalı olabilir).", unexpected = false)
                    return
                }
                val keys = XiaomiCrypto.computeAuthKeyMaterial(authKey, phoneNonce, dv.nonce)
                authKeys = keys
                val expectedHmac = XiaomiCrypto.hmacSha256(keys.decryptionKey, dv.nonce + phoneNonce)
                if (!expectedHmac.contentEquals(dv.hmac)) {
                    BandSessionManager.updateConnection(ConnectionState.ERROR, "AuthKey eşleşmedi! Anahtarı kontrol edin.")
                    finishDisconnect("AuthKey doğrulaması başarısız (HMAC uyuşmadı).", unexpected = false)
                    return
                }

                val region = Locale.getDefault().country.take(2).uppercase(Locale.ROOT).ifBlank { "TR" }
                val companion = CompanionDevice(
                    unknown1 = 0,
                    phoneApiLevel = Build.VERSION.SDK_INT.toFloat(),
                    phoneName = Build.MODEL ?: "Android",
                    unknown3 = 224,
                    region = region,
                ).encode()

                val encNonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                    .put(keys.encryptionNonce)
                    .putInt(0)
                    .putInt(0)
                    .array()

                val encryptedDeviceInfo = XiaomiCrypto.aesCcmEncrypt(keys.encryptionKey, encNonce, companion, macBytes = 4)
                val encryptedNonces = XiaomiCrypto.hmacSha256(keys.encryptionKey, phoneNonce + dv.nonce)

                val confirmCmd = WearCommand(
                    type = WearCommand.TYPE_AUTH,
                    subtype = WearCommand.SUBTYPE_AUTH_CONFIRM,
                    auth = WearAccount(appConfirm = AppConfirm(encryptedNonces, encryptedDeviceInfo)),
                )
                BandSessionManager.log("🔐 Kimlik doğrulama 2/2 (AES-CCM) gönderiliyor...", LogLevel.INFO)
                sendCommand(confirmCmd)
            }
            WearCommand.SUBTYPE_AUTH_CONFIRM -> {
                authenticated.set(true)
                val proto = currentProtocolLabel()
                BandSessionManager.updateConnection(ConnectionState.CONNECTED, "Bağlı · $proto Şifreli", protocolVersion = proto)
                BandSessionManager.log("🎉 Mi Band 10 kimlik doğrulaması başarılı ($proto)!", LogLevel.OK)
                listener.onAuthenticated(proto)
                requestWatchfaceList()
                startKeepAlive()
            }
        }
    }

    private fun handleWatchfaceCommand(cmd: WearCommand) {
        val wf = cmd.watchface ?: return
        when (cmd.subtype) {
            WearCommand.SUBTYPE_WF_LIST -> {
                BandSessionManager.setWatchfaces(wf.watchfaceList)
                BandSessionManager.log("⌚ Bileklikteki ${wf.watchfaceList.size} tema güncellendi.", LogLevel.OK)
            }
            WearCommand.SUBTYPE_WF_SET -> {
                BandSessionManager.log("✨ Tema değiştirme onayı (ack=${wf.ack ?: 0}).", LogLevel.OK)
                timerExec.schedule({ if (authenticated.get()) requestWatchfaceList() }, 700L, TimeUnit.MILLISECONDS)
            }
            WearCommand.SUBTYPE_WF_DELETE -> {
                BandSessionManager.log("🗑️ Tema silme onayı (ack=${wf.ack ?: 0}).", LogLevel.INFO)
                val pendingId = awaitingDeleteBeforeInstall
                val pWf = pendingWatchface
                if (pendingId != null && pWf != null && pWf.id == pendingId) {
                    awaitingDeleteBeforeInstall = null
                    timerExec.schedule({
                        if (authenticated.get()) sendInstallStart(pWf)
                    }, 500L, TimeUnit.MILLISECONDS)
                } else {
                    requestWatchfaceList()
                }
            }
            WearCommand.SUBTYPE_WF_INSTALL -> {
                val target = pendingWatchface ?: return
                val status = wf.installStatus ?: -1
                when (status) {
                    0 -> {
                        BandSessionManager.log("📤 Yükleme izni verildi, dosya aktarımı başlatılıyor...", LogLevel.OK)
                        BandSessionManager.setUploadState(
                            UploadState(true, target.fileName, target.name, 2, 0f, "Aktarım başlatılıyor...")
                        )
                        val reqCmd = WearCommand(
                            type = WearCommand.TYPE_DATA_UPLOAD,
                            subtype = WearCommand.SUBTYPE_UPLOAD_START,
                            dataUpload = WearDataUpload(
                                request = DataUploadRequest(
                                    type = WearCommand.UPLOAD_TYPE_WATCHFACE,
                                    md5sum = XiaomiCrypto.md5(target.bytes),
                                    size = target.bytes.size,
                                )
                            ),
                        )
                        sendCommand(reqCmd)
                    }
                    2 -> {
                        if (forceOverwritePending) {
                            forceOverwritePending = false
                            BandSessionManager.log("♻️ Aynı tema bileklikte var, silinip yeniden yüklenecek: ${target.id}", LogLevel.WARN)
                            awaitingDeleteBeforeInstall = target.id
                            deleteWatchface(target.id, ignoreGuard = true)
                        } else {
                            BandSessionManager.log("ℹ️ Bu tema zaten bileklikte yüklü! Doğrudan aktif tema yapılıyor...", LogLevel.OK)
                            uploading = false
                            listener.onUploadBusyChanged(false)
                            BandSessionManager.setUploadState(null)
                            pendingWatchface = null
                            setActiveWatchface(target.id)
                        }
                    }
                    else -> {
                        uploading = false
                        listener.onUploadBusyChanged(false)
                        BandSessionManager.setUploadState(null)
                        pendingWatchface = null
                        BandSessionManager.log("❌ Bileklik yüklemeyi reddetti (installStatus=$status).", LogLevel.ERROR)
                    }
                }
            }
        }
    }

    private fun handleDataUploadCommand(cmd: WearCommand) {
        if (cmd.subtype != WearCommand.SUBTYPE_UPLOAD_START) return
        val ack = cmd.dataUpload?.ack ?: return
        val target = pendingWatchface ?: return
        if (ack.errno != 0) {
            uploading = false
            listener.onUploadBusyChanged(false)
            BandSessionManager.setUploadState(null)
            pendingWatchface = null
            BandSessionManager.log("❌ Veri yükleme hatası (errno=${ack.errno}).", LogLevel.ERROR)
            return
        }
        val chunkSize = (ack.chunkSize ?: 2048).coerceIn(256, 8192)
        val resumePos = ack.resumePosition.coerceIn(0, target.bytes.size)
        BandSessionManager.log("🚀 Tema yükleniyor: chunk=$chunkSize B, resume=$resumePos B", LogLevel.INFO)
        Thread({
            streamWatchfaceChunks(target, chunkSize, resumePos)
        }, "Band10-Uploader").apply {
            isDaemon = true
            start()
        }
    }

    private fun streamWatchfaceChunks(target: ParsedWatchface, chunkSize: Int, resumePos: Int) {
        val startMs = System.currentTimeMillis()
        try {
            val bytes = target.bytes
            val md5 = XiaomiCrypto.md5(bytes)
            val tailLen = bytes.size - resumePos
            val buf1 = ByteBuffer.allocate(2 + 16 + 4 + tailLen).order(ByteOrder.LITTLE_ENDIAN)
            buf1.put(0.toByte())
            buf1.put(WearCommand.UPLOAD_TYPE_WATCHFACE.toByte())
            buf1.put(md5)
            buf1.putInt(bytes.size)
            buf1.put(bytes, resumePos, tailLen)
            val buf1Arr = buf1.array()

            val payload = ByteBuffer.allocate(buf1Arr.size + 4).order(ByteOrder.LITTLE_ENDIAN)
                .put(buf1Arr)
                .putInt(XiaomiCrypto.crc32(buf1Arr))
                .array()

            val partSize = (chunkSize - 4).coerceAtLeast(128)
            val totalParts = ((payload.size + partSize - 1) / partSize).coerceAtLeast(1)

            for (i in 0 until totalParts) {
                if (!running.get() || uploadCancelRequested) {
                    throw IOException("Aktarım iptal edildi veya bağlantı koptu")
                }

                if (useV2.get()) {
                    var waitLoops = 0
                    while (running.get() && v2SendWindow.unackedCount() >= 22 && waitLoops < 150) {
                        Thread.sleep(25)
                        waitLoops++
                    }
                }

                val currentPart = i + 1
                val startIdx = i * partSize
                val endIdx = minOf(startIdx + partSize, payload.size)
                val chunk = ByteArray(4 + (endIdx - startIdx))
                ByteBuffer.wrap(chunk, 0, 4).order(ByteOrder.LITTLE_ENDIAN)
                    .putShort(totalParts.toShort())
                    .putShort(currentPart.toShort())
                System.arraycopy(payload, startIdx, chunk, 4, endIdx - startIdx)

                sendDataChunk(chunk)

                val pct = ((currentPart * 100f) / totalParts).toInt().coerceIn(0, 100)
                val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000f).coerceAtLeast(0.2f)
                val kbps = (endIdx / 1024f) / elapsedSec
                if (currentPart == totalParts || currentPart % 4 == 0) {
                    BandSessionManager.setUploadState(
                        UploadState(
                            active = true,
                            fileName = target.fileName,
                            watchfaceName = target.name,
                            percent = pct,
                            speedKbps = kbps,
                            stage = "Parça $currentPart/$totalParts gönderiliyor",
                        )
                    )
                }
                Thread.sleep(if (useV2.get()) 8L else 16L)
            }

            if (useV2.get()) {
                var wait = 0
                while (running.get() && !v2SendWindow.isEmpty() && wait < 80) {
                    Thread.sleep(40)
                    wait++
                }
            } else {
                Thread.sleep(350)
            }

            BandSessionManager.log("🎉 '${target.name}' bilekliğe yüklendi! Aktif tema yapılıyor...", LogLevel.OK)
            BandSessionManager.setUploadState(
                UploadState(false, target.fileName, target.name, 100, 0f, "Tamamlandı ve uygulandı!")
            )
            setActiveWatchface(target.id)
            timerExec.schedule({
                if (authenticated.get()) requestWatchfaceList()
                BandSessionManager.setUploadState(null)
            }, 1400L, TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            BandSessionManager.log("❌ Yükleme yarıda kaldı: ${e.message}", LogLevel.ERROR)
            BandSessionManager.setUploadState(null)
        } finally {
            uploading = false
            pendingWatchface = null
            forceOverwritePending = false
            listener.onUploadBusyChanged(false)
        }
    }

    private fun startKeepAlive() {
        keepAliveTask?.cancel(false)
        keepAliveTask = try {
            timerExec.scheduleAtFixedRate({
                if (running.get() && authenticated.get() && !uploading && BandSessionManager.state.value.miFitnessGuardEnabled) {
                    requestWatchfaceList()
                }
            }, 15L, 15L, TimeUnit.SECONDS)
        } catch (_: Exception) {
            null
        }
    }

    fun requestWatchfaceList() {
        if (!authenticated.get()) return
        sendCommand(WearCommand(type = WearCommand.TYPE_WATCHFACE, subtype = WearCommand.SUBTYPE_WF_LIST))
    }

    fun setActiveWatchface(watchfaceId: String) {
        if (!authenticated.get()) {
            BandSessionManager.log("⚠️ Tema değiştirmek için önce bilekliğe bağlanın.", LogLevel.WARN)
            return
        }
        BandSessionManager.log("✨ Aktif tema yapılıyor: #$watchfaceId", LogLevel.INFO)
        sendCommand(
            WearCommand(
                type = WearCommand.TYPE_WATCHFACE,
                subtype = WearCommand.SUBTYPE_WF_SET,
                watchface = WearWatchface(watchfaceId = watchfaceId),
            )
        )
    }

    fun deleteWatchface(watchfaceId: String, ignoreGuard: Boolean = false) {
        if (!authenticated.get()) return
        if (!ignoreGuard) {
            val info = BandSessionManager.state.value.watchfaces.firstOrNull { it.id == watchfaceId }
            if (info != null && (!info.canDelete || info.active)) {
                BandSessionManager.log("⚠️ Sistem veya aktif tema silinemez: ${info.name}", LogLevel.WARN)
                return
            }
        }
        BandSessionManager.log("🗑️ Bileklikten siliniyor: #$watchfaceId", LogLevel.INFO)
        sendCommand(
            WearCommand(
                type = WearCommand.TYPE_WATCHFACE,
                subtype = WearCommand.SUBTYPE_WF_DELETE,
                watchface = WearWatchface(watchfaceId = watchfaceId),
            )
        )
    }

    fun installAndApplyWatchface(wf: ParsedWatchface, overwriteIfExists: Boolean) {
        if (!authenticated.get()) {
            BandSessionManager.log("⚠️ Yüklemek için önce bilekliğe bağlanın.", LogLevel.WARN)
            return
        }
        if (uploading) {
            BandSessionManager.log("⏳ Zaten bir tema yüklemesi devam ediyor.", LogLevel.WARN)
            return
        }
        uploading = true
        uploadCancelRequested = false
        pendingWatchface = wf
        forceOverwritePending = overwriteIfExists
        listener.onUploadBusyChanged(true)
        BandSessionManager.setUploadState(UploadState(true, wf.fileName, wf.name, 1, 0f, "Bileklikten onay isteniyor..."))
        sendInstallStart(wf)
    }

    private fun sendInstallStart(wf: ParsedWatchface) {
        BandSessionManager.log("📦 Tema kurulumu başlatılıyor: ${wf.name} (ID: ${wf.id}, ${wf.sizeBytes / 1024} KB)", LogLevel.INFO)
        sendCommand(
            WearCommand(
                type = WearCommand.TYPE_WATCHFACE,
                subtype = WearCommand.SUBTYPE_WF_INSTALL,
                watchface = WearWatchface(
                    installStart = WatchfaceInstallStart(id = wf.id, size = wf.bytes.size)
                ),
            )
        )
    }

    private fun sendCommand(cmd: WearCommand) {
        val raw = cmd.encode()
        val ch = if (cmd.type == WearCommand.TYPE_AUTH) SppChannel.Authentication else SppChannel.ProtobufCommand
        if (useBle.get() && bleProtocolMode == 1) {
            val target = bleTxChar ?: return
            val encrypt = ch != SppChannel.Authentication
            writeQueued("bleV1 cmd ${cmd.type}/${cmd.subtype}") {
                sendBleV1Command(target, raw, encrypt)
            }
            return
        }

        if (useV2.get()) {
            val keys = authKeys
            val body = SppPacketV2.encodeDataBody(ch, raw) { plain ->
                if (keys != null) XiaomiCrypto.aesCtrCrypt(true, keys.encryptionKey, keys.encryptionKey, plain) else plain
            }
            writeQueued("cmd ${cmd.type}/${cmd.subtype}") {
                val seq = v2SendWindow.nextSequenceNumber()
                val frame = SppPacketV2.encodeFrame(SppPacketV2.TYPE_DATA, seq, body)
                v2SendWindow.onSent(seq, frame)
                writeRaw(frame)
                armV2ResendTimer()
            }
        } else {
            val dt = if (ch == SppChannel.Authentication) SppPacketV1.DATA_TYPE_AUTH else SppPacketV1.DATA_TYPE_ENCRYPTED
            val payload = if (dt == SppPacketV1.DATA_TYPE_ENCRYPTED) {
                val keys = authKeys ?: return
                val ctr = v1EncCounter.incrementAndGet()
                val nonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                    .put(keys.encryptionNonce)
                    .putInt(0)
                    .putInt(ctr)
                    .array()
                val enc = XiaomiCrypto.aesCcmEncrypt(keys.encryptionKey, nonce, raw, macBytes = 4)
                ByteBuffer.allocate(2 + enc.size).order(ByteOrder.LITTLE_ENDIAN)
                    .putShort(ctr.toShort())
                    .put(enc)
                    .array()
            } else raw
            val pkt = SppPacketV1(
                channel = ch,
                opCode = SppPacketV1.OPCODE_SEND,
                frameSerial = v1FrameCounter.getAndIncrement(),
                dataType = dt,
                payload = payload,
            ).encode()
            writeQueued("cmdV1 ${cmd.type}/${cmd.subtype}") {
                writeRaw(pkt)
            }
        }
    }

    private fun sendDataChunk(chunk: ByteArray) {
        if (useBle.get() && bleProtocolMode == 1) {
            val target = bleUploadChar ?: bleTxChar ?: return
            writeQueued("bleV1 chunk") {
                sendBleV1Command(target, chunk, encrypt = false)
            }
            return
        }

        if (useV2.get()) {
            val body = SppPacketV2.encodeDataBody(SppChannel.Data, chunk, null)
            writeQueued("data chunk") {
                val seq = v2SendWindow.nextSequenceNumber()
                val frame = SppPacketV2.encodeFrame(SppPacketV2.TYPE_DATA, seq, body)
                v2SendWindow.onSent(seq, frame)
                writeRaw(frame)
                armV2ResendTimer()
            }
        } else {
            val pkt = SppPacketV1(
                channel = SppChannel.Data,
                opCode = SppPacketV1.OPCODE_SEND,
                frameSerial = v1FrameCounter.getAndIncrement(),
                dataType = SppPacketV1.DATA_TYPE_PLAIN,
                payload = chunk,
            ).encode()
            writeQueued("dataV1 chunk") {
                writeRaw(pkt)
            }
        }
    }

    private fun writeQueued(task: String, block: () -> Unit) {
        if (!running.get() || writerExec.isShutdown) return
        try {
            writerExec.execute {
                if (running.get()) {
                    try {
                        block()
                    } catch (e: Exception) {
                        BandSessionManager.log("Yazma hatası ($task): ${e.message}", LogLevel.WARN)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun writeRaw(bytes: ByteArray): Boolean {
        if (useBle.get()) {
            val target = bleTxChar ?: return false
            enqueueBleChunked(target, bytes)
            return true
        }
        val os = socket?.outputStream ?: return false
        return try {
            os.write(bytes)
            os.flush()
            true
        } catch (e: Exception) {
            if (running.get() && !closedByCaller.get()) {
                finishDisconnect("Yazma sırasında bağlantı koptu: ${e.message}", unexpected = true)
            }
            false
        }
    }

    companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")
        val BLE_SERVICE_FE95: UUID = UUID.fromString("0000fe95-0000-1000-8000-00805f9b34fb")
        val BLE_V2_RX: UUID = UUID.fromString("0000005e-0000-1000-8000-00805f9b34fb")
        val BLE_V2_TX: UUID = UUID.fromString("0000005f-0000-1000-8000-00805f9b34fb")
        val BLE_V1_READ: UUID = UUID.fromString("00000051-0000-1000-8000-00805f9b34fb")
        val BLE_V1_WRITE: UUID = UUID.fromString("00000052-0000-1000-8000-00805f9b34fb")
        val BLE_V1_UPLOAD: UUID = UUID.fromString("00000055-0000-1000-8000-00805f9b34fb")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        /**
         * Priority order for direct RFCOMM channel probing (Channel 5 is Band 10's primary SPP server channel).
         */
        val PRIORITY_RFCOMM_CHANNELS: List<Int> = listOf(5, 1, 2, 3, 4, 6)

        /**
         * Focused sniper attempt plan targeting only Band 10's verified SPP endpoints
         * (`0x1101` & Channel 5) with fast progressive timeouts to win the connection race.
         */
        fun sniperAttemptPlanMs(): List<Pair<String, Long>> = listOf(
            "🎯 Güvenli SPP (0x1101)" to 4_500L,
            "🎯 RFCOMM Kanal 5 (Secure)" to 4_500L,
            "🎯 Doğrudan SPP (Insecure)" to 6_000L,
            "🎯 Güvenli SPP (0x1101 · 2. tur)" to 10_000L,
        )

        private val EXCLUDED_STANDARD_SHORT_UUIDS = setOf(
            "1101", // already tried explicitly first
            "1108", "110a", "110b", "110c", "110d", "110e", "110f", // Audio/AVRCP/HFP/A2DP
            "1112", "1115", "1116", "111e", "111f", // HSP/PAN/HFP
            "1124", "112d", "112e", "112f", "1132", "1133", // HID/SAP/PBAP/MAP
            "1200", "1800", "1801", "180a", "180f", // PnP/GAP/GATT/DIS/BAS
            "0000",
        )

        /**
         * Returns true if the given cached device UUID might expose a vendor RFCOMM/SPP channel
         * (excludes standard SPP already tried first and audio/HID/PBAP/MAP/GAP/GATT profiles).
         */
        fun isCandidateSppUuid(uuid: UUID): Boolean {
            val s = uuid.toString().lowercase(Locale.ROOT)
            if (s.endsWith("-0000-1000-8000-00805f9b34fb")) {
                val short = s.substring(4, 8)
                return short !in EXCLUDED_STANDARD_SHORT_UUIDS
            }
            return true
        }
    }
}
