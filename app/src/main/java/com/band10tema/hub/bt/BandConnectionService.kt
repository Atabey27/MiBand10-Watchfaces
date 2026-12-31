package com.band10tema.hub.bt

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.band10tema.hub.MainActivity
import com.band10tema.hub.protocol.XiaomiCrypto

/**
 * Foreground Service providing:
 * - Persistent Bluetooth connection lifecycle immune to background killing
 * - Mi Fitness Takeover Guard: listens to ACL_DISCONNECTED and instantly reclaims
 *   the RFCOMM channel (250ms -> 600ms -> 1200ms -> 2500ms burst) before Mi Fitness wins!
 */
class BandConnectionService : Service(), BandClientListener {

    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var reclaimAttempt = 0
    private var initialRetryDone = false
    private var everAuthenticated = false
    private var receiverRegistered = false
    private var reclaimRunnable: Runnable? = null

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    if (dev != null && dev.address.equals(BandSessionManager.targetDeviceAddress, ignoreCase = true)) {
                        if (!BandSessionManager.userRequestedDisconnect && BandSessionManager.state.value.miFitnessGuardEnabled) {
                            BandSessionManager.log("🛡️ ACL kopması yakalandı! Mi Fitness hattı kapmadan geri alınıyor...", LogLevel.WARN)
                            scheduleReclaim(immediate = true)
                        }
                    }
                }
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    if (dev != null && dev.address.equals(BandSessionManager.targetDeviceAddress, ignoreCase = true)) {
                        val st = BandSessionManager.state.value.connectionState
                        if (!BandSessionManager.userRequestedDisconnect &&
                            BandSessionManager.state.value.miFitnessGuardEnabled &&
                            (BandSessionManager.state.value.sniperArmed || st == ConnectionState.ERROR || st == ConnectionState.RECLAIMING)
                        ) {
                            BandSessionManager.log("⚡ Bileklik ACL bağlantısı açıldı! 0ms Kanal 5 kapma başlatılıyor...", LogLevel.OK)
                            cancelReclaim()
                            connectNow(
                                BandSessionManager.targetDeviceAddress,
                                BandSessionManager.targetAuthKeyHex,
                                sniperFastPath = true,
                            )
                        }
                    }
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val st = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (st == BluetoothAdapter.STATE_ON &&
                        !BandSessionManager.userRequestedDisconnect &&
                        BandSessionManager.state.value.miFitnessGuardEnabled &&
                        BandSessionManager.targetDeviceAddress.isNotBlank() &&
                        BandSessionManager.state.value.connectionState != ConnectionState.CONNECTED
                    ) {
                        BandSessionManager.log("📶 Bluetooth açıldı! 0ms Mi Fitness'ten önce kapma başlatılıyor...", LogLevel.OK)
                        cancelReclaim()
                        connectNow(
                            BandSessionManager.targetDeviceAddress,
                            BandSessionManager.targetAuthKeyHex,
                            sniperFastPath = true,
                        )
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        BandSessionManager.init(this)
        ensureChannel()
        registerBtReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CONNECT -> {
                val addr = intent.getStringExtra(EXTRA_ADDRESS) ?: BandSessionManager.targetDeviceAddress
                val keyHex = intent.getStringExtra(EXTRA_AUTH_KEY) ?: BandSessionManager.targetAuthKeyHex
                if (addr.isBlank()) {
                    BandSessionManager.log("⚠️ Bağlanılacak cihaz adresi boş.", LogLevel.WARN)
                    return START_NOT_STICKY
                }
                BandSessionManager.userRequestedDisconnect = false
                BandSessionManager.setSniperArmed(false)
                everAuthenticated = false
                initialRetryDone = false
                reclaimAttempt = 0
                BandSessionManager.targetDeviceAddress = addr
                BandSessionManager.targetAuthKeyHex = keyHex
                BandSessionManager.saveLastDeviceAddress(this, addr)
                BandSessionManager.saveAuthKey(this, addr, keyHex)
                startForegroundCompat("Mi Band 10'a bağlanılıyor...")
                connectNow(addr, keyHex, sniperFastPath = false)
            }
            ACTION_ARM_SNIPER -> {
                val addr = intent.getStringExtra(EXTRA_ADDRESS) ?: BandSessionManager.targetDeviceAddress
                val keyHex = intent.getStringExtra(EXTRA_AUTH_KEY) ?: BandSessionManager.targetAuthKeyHex
                if (addr.isBlank()) {
                    BandSessionManager.log("⚠️ Pusu için cihaz adresi seçili değil.", LogLevel.WARN)
                    return START_NOT_STICKY
                }
                BandSessionManager.userRequestedDisconnect = false
                BandSessionManager.setSniperArmed(true)
                everAuthenticated = false
                initialRetryDone = false
                reclaimAttempt = 0
                BandSessionManager.targetDeviceAddress = addr
                BandSessionManager.targetAuthKeyHex = keyHex
                BandSessionManager.saveLastDeviceAddress(this, addr)
                BandSessionManager.saveAuthKey(this, addr, keyHex)
                startForegroundCompat("🎯 Hat Kapma Pususu Aktif — BT kapat/aç veya bilekliği yeniden başlat!")
                BandSessionManager.log("🎯 Hat Kapma Pususu (0ms) kuruldu! Şimdi BT kapat/aç veya bilekliği yeniden başlat.", LogLevel.OK)
                connectNow(addr, keyHex, sniperFastPath = true)
            }
            ACTION_SNIPE_NOW -> {
                val addr = intent.getStringExtra(EXTRA_ADDRESS) ?: BandSessionManager.targetDeviceAddress
                if (addr.isBlank()) return START_NOT_STICKY
                if (BandSessionManager.targetAuthKeyHex.isBlank()) {
                    BandSessionManager.targetAuthKeyHex = BandSessionManager.getAuthKey(this, addr)
                }
                if (BandSessionManager.targetAuthKeyHex.isBlank()) return START_NOT_STICKY
                BandSessionManager.targetDeviceAddress = addr
                if (!BandSessionManager.userRequestedDisconnect &&
                    BandSessionManager.state.value.connectionState != ConnectionState.CONNECTED
                ) {
                    startForegroundCompat("🎯 Bileklik görüldü, 0ms bağlanılıyor...")
                    connectNow(addr, BandSessionManager.targetAuthKeyHex, sniperFastPath = true)
                }
            }
            ACTION_DISCONNECT -> {
                BandSessionManager.userRequestedDisconnect = true
                BandSessionManager.setSniperArmed(false)
                cancelReclaim()
                BandSessionManager.activeClient?.close()
                BandSessionManager.activeClient = null
                BandSessionManager.updateConnection(ConnectionState.DISCONNECTED, "Bağlantı kesildi")
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun connectNow(address: String, keyHex: String, sniperFastPath: Boolean = false) {
        val parsedKey = XiaomiCrypto.parseAuthKeyHex(keyHex)
        if (parsedKey == null) {
            BandSessionManager.updateConnection(ConnectionState.ERROR, "Geçersiz AuthKey (32 hex karakter olmalı)")
            BandSessionManager.log("❌ Geçersiz AuthKey! 32 karakterlik hex anahtarını girin.", LogLevel.ERROR)
            return
        }
        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter
        if (adapter == null || !adapter.isEnabled) {
            if (BandSessionManager.state.value.sniperArmed) {
                BandSessionManager.updateConnection(ConnectionState.RECLAIMING, "🎯 BT kapalı — açıldığı anda 0ms kapacak!")
                BandSessionManager.log("🎯 Bluetooth kapalı; açıldığı salise 0ms bağlanılacak!", LogLevel.OK)
            } else {
                BandSessionManager.updateConnection(ConnectionState.ERROR, "Bluetooth kapalı")
                BandSessionManager.log("⚠️ Bluetooth kapalı. Lütfen açın.", LogLevel.WARN)
            }
            return
        }
        val device = try {
            adapter.getRemoteDevice(address)
        } catch (e: Exception) {
            BandSessionManager.updateConnection(ConnectionState.ERROR, "Cihaz bulunamadı")
            BandSessionManager.log("❌ Geçersiz Bluetooth adresi: $address", LogLevel.ERROR)
            return
        }

        BandSessionManager.activeClient?.close()
        val mode = BandSessionManager.state.value.transportMode
        val client = XiaomiBandClient(this, adapter, device, parsedKey, mode, this, sniperFastPath = sniperFastPath)
        BandSessionManager.activeClient = client
        client.start()
    }

    private fun scheduleReclaim(immediate: Boolean) {
        if (BandSessionManager.userRequestedDisconnect || !BandSessionManager.state.value.miFitnessGuardEnabled) return
        if (BandSessionManager.targetDeviceAddress.isBlank() || BandSessionManager.targetAuthKeyHex.isBlank()) return
        cancelReclaim()
        val delays = longArrayOf(250L, 600L, 1200L, 2500L, 4000L)
        val delay = if (immediate) delays[0] else delays[reclaimAttempt.coerceAtMost(delays.lastIndex)]
        reclaimAttempt++
        BandSessionManager.incrementReclaim()
        BandSessionManager.updateConnection(ConnectionState.RECLAIMING, "Hat geri alınıyor (#$reclaimAttempt)...")
        updateNotification("🛡️ Bağlantı geri alınıyor (#$reclaimAttempt)...")

        val r = Runnable {
            if (!BandSessionManager.userRequestedDisconnect && BandSessionManager.state.value.miFitnessGuardEnabled) {
                connectNow(BandSessionManager.targetDeviceAddress, BandSessionManager.targetAuthKeyHex)
            }
        }
        reclaimRunnable = r
        handler.postDelayed(r, delay)
    }

    private fun cancelReclaim() {
        reclaimRunnable?.let { handler.removeCallbacks(it) }
        reclaimRunnable = null
    }

    override fun onAuthenticated(protocol: String) {
        everAuthenticated = true
        initialRetryDone = false
        reclaimAttempt = 0
        BandSessionManager.setSniperArmed(false)
        cancelReclaim()
        updateNotification("⌚ Band 10 Bağlı & Korumalı ($protocol)")
    }

    override fun onDisconnected(reason: String, unexpected: Boolean) {
        if (unexpected && !BandSessionManager.userRequestedDisconnect && BandSessionManager.state.value.miFitnessGuardEnabled) {
            if (everAuthenticated) {
                scheduleReclaim(immediate = false)
            } else if (BandSessionManager.state.value.sniperArmed) {
                BandSessionManager.updateConnection(
                    ConnectionState.RECLAIMING,
                    "🎯 Pusu hazır — BT kapat/aç veya bilekliği yeniden başlat (anında kapacak)",
                )
                updateNotification("🎯 Pusu hazır — BT kapat/aç veya bilekliği yeniden başlat")
            } else if (!initialRetryDone) {
                initialRetryDone = true
                cancelReclaim()
                BandSessionManager.updateConnection(ConnectionState.RECLAIMING, "İlk bağlantı tekrar deneniyor (1/1)...")
                BandSessionManager.log("↻ İlk bağlantı başarısız oldu, 1.5sn sonra son kez tekrar deneniyor...", LogLevel.WARN)
                val r = Runnable {
                    if (!BandSessionManager.userRequestedDisconnect && BandSessionManager.state.value.miFitnessGuardEnabled) {
                        connectNow(BandSessionManager.targetDeviceAddress, BandSessionManager.targetAuthKeyHex, sniperFastPath = false)
                    }
                }
                reclaimRunnable = r
                handler.postDelayed(r, 1500L)
            } else {
                BandSessionManager.updateConnection(ConnectionState.ERROR, reason)
                updateNotification("Bağlantı başarısız")
            }
        } else {
            if (BandSessionManager.state.value.connectionState != ConnectionState.ERROR) {
                BandSessionManager.updateConnection(ConnectionState.DISCONNECTED, reason)
            }
            updateNotification("Bağlı değil")
        }
    }

    override fun onUploadBusyChanged(busy: Boolean) {
        if (busy) {
            acquireWakeLock()
            updateNotification("📤 Tema bilekliğe aktarılıyor...")
        } else {
            releaseWakeLock()
            if (BandSessionManager.state.value.connectionState == ConnectionState.CONNECTED) {
                updateNotification("⌚ Band 10 Bağlı & Korumalı (${BandSessionManager.state.value.protocolVersion})")
            }
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Band10TemaHub::UploadLock").apply {
            setReferenceCounted(false)
            acquire(10 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
    }

    private fun registerBtReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(btReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(btReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL_ID, "Band 10 Bağlantı Koruması", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Xiaomi Smart Band 10 bağlantısını Mi Fitness'e karşı aktif tutar."
        }
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val discIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BandConnectionService::class.java).apply { action = ACTION_DISCONNECT },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Band 10 Tema Yöneticisi")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Bağlantıyı Kes", discIntent)
            .build()
    }

    private fun startForegroundCompat(text: String) {
        val notif = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    override fun onDestroy() {
        cancelReclaim()
        releaseWakeLock()
        if (receiverRegistered) {
            try {
                unregisterReceiver(btReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        BandSessionManager.activeClient?.close()
        BandSessionManager.activeClient = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "band10_guard_channel"
        const val NOTIF_ID = 1010
        const val ACTION_CONNECT = "com.band10tema.hub.CONNECT"
        const val ACTION_ARM_SNIPER = "com.band10tema.hub.ARM_SNIPER"
        const val ACTION_SNIPE_NOW = "com.band10tema.hub.SNIPE_NOW"
        const val ACTION_DISCONNECT = "com.band10tema.hub.DISCONNECT"
        const val EXTRA_ADDRESS = "address"
        const val EXTRA_AUTH_KEY = "auth_key"

        fun connect(context: Context, address: String, authKeyHex: String) {
            val i = Intent(context, BandConnectionService::class.java).apply {
                action = ACTION_CONNECT
                putExtra(EXTRA_ADDRESS, address)
                putExtra(EXTRA_AUTH_KEY, authKeyHex)
            }
            context.startForegroundService(i)
        }

        fun armSniper(context: Context, address: String, authKeyHex: String) {
            val i = Intent(context, BandConnectionService::class.java).apply {
                action = ACTION_ARM_SNIPER
                putExtra(EXTRA_ADDRESS, address)
                putExtra(EXTRA_AUTH_KEY, authKeyHex)
            }
            context.startForegroundService(i)
        }

        fun triggerImmediateSnipe(context: Context, address: String) {
            val i = Intent(context, BandConnectionService::class.java).apply {
                action = ACTION_SNIPE_NOW
                putExtra(EXTRA_ADDRESS, address)
            }
            try {
                context.startForegroundService(i)
            } catch (_: Exception) {
            }
        }

        fun disconnect(context: Context) {
            val i = Intent(context, BandConnectionService::class.java).apply {
                action = ACTION_DISCONNECT
            }
            context.startService(i)
        }
    }
}
