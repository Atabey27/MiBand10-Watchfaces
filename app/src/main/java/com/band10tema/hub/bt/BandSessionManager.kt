package com.band10tema.hub.bt

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import com.band10tema.hub.protocol.ParsedWatchface
import com.band10tema.hub.protocol.WatchfaceInfo
import com.band10tema.hub.protocol.WatchfaceParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    AUTHENTICATING,
    CONNECTED,
    RECLAIMING,
    ERROR,
}

enum class LogLevel { INFO, OK, WARN, ERROR }

data class LogEntry(
    val timestamp: String,
    val message: String,
    val level: LogLevel = LogLevel.INFO,
)

data class UploadState(
    val active: Boolean = false,
    val fileName: String = "",
    val watchfaceName: String = "",
    val percent: Int = 0,
    val speedKbps: Float = 0f,
    val stage: String = "",
)

data class ExportUiState(
    val active: Boolean = false,
    val percent: Int = 0,
    val stage: String = "",
    val lastSummary: String? = null,
)

data class LocalWatchfaceItem(
    val fileName: String,
    val id: String,
    val name: String,
    val sizeBytes: Int,
    val md5Hex: String,
    val file: File,
)

enum class TransportMode(val label: String) {
    AUTO("Otomatik"),
    SPP("SPP"),
    BLE("BLE"),
}

data class BandUiState(
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val statusText: String = "Bağlı değil",
    val protocolVersion: String = "—",
    val transportMode: TransportMode = TransportMode.AUTO,
    val connectedDeviceName: String = "",
    val connectedDeviceAddress: String = "",
    val miFitnessGuardEnabled: Boolean = true,
    val miFitnessInstalled: Boolean = false,
    val installedMiFitnessPackage: String? = null,
    val installedMiFitnessPackages: List<String> = emptyList(),
    val companionAssociated: Boolean = false,
    val sniperArmed: Boolean = false,
    val onboardingCompleted: Boolean = false,
    val isBatteryOptIgnored: Boolean = false,
    val isBluetoothEnabled: Boolean = false,
    val reclaimCount: Int = 0,
    val watchfaces: List<WatchfaceInfo> = emptyList(),
    val selectedWatchface: ParsedWatchface? = null,
    val localLibrary: List<LocalWatchfaceItem> = emptyList(),
    val previewVersion: Int = 0,
    val uploadState: UploadState? = null,
    val exportState: ExportUiState? = null,
    val logs: List<LogEntry> = emptyList(),
    val pendingOpenTab: Int? = null,
)

object BandSessionManager {
    private const val PREFS_NAME = "band10_tema_prefs"
    private const val KEY_LAST_ADDR = "last_device_address"
    private const val KEY_GUARD_ENABLED = "mi_fitness_guard_enabled"
    private const val KEY_TRANSPORT_MODE = "transport_mode"
    private const val KEY_ONBOARDING_DONE = "onboarding_completed"
    private const val KEY_AUTH_PREFIX = "auth_key_"
    const val MI_FITNESS_PACKAGE = "com.xiaomi.wearable"
    val MI_FITNESS_PACKAGES = listOf("com.xiaomi.wearable", "com.mi.health", "com.xiaomi.hm.health")

    private val _state = MutableStateFlow(BandUiState())
    val state: StateFlow<BandUiState> = _state.asStateFlow()

    @Volatile
    var activeClient: XiaomiBandClient? = null

    @Volatile
    var userRequestedDisconnect: Boolean = false

    @Volatile
    var targetDeviceAddress: String = ""

    @Volatile
    var targetAuthKeyHex: String = ""

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val guard = prefs.getBoolean(KEY_GUARD_ENABLED, true)
        val lastAddr = prefs.getString(KEY_LAST_ADDR, "") ?: ""
        val modeName = prefs.getString(KEY_TRANSPORT_MODE, TransportMode.AUTO.name)
        val mode = TransportMode.entries.firstOrNull { it.name == modeName } ?: TransportMode.AUTO
        val allInstalled = findAllInstalledMiFitnessPackages(context)
        val installedPkg = allInstalled.firstOrNull()
        val onboardingDone = prefs.getBoolean(KEY_ONBOARDING_DONE, false)
        _state.update {
            it.copy(
                miFitnessGuardEnabled = guard,
                transportMode = mode,
                miFitnessInstalled = installedPkg != null,
                installedMiFitnessPackage = installedPkg,
                installedMiFitnessPackages = allInstalled,
                onboardingCompleted = onboardingDone,
                connectedDeviceAddress = if (it.connectedDeviceAddress.isBlank()) lastAddr else it.connectedDeviceAddress,
            )
        }
        refreshSystemReadiness(context)
        refreshLibrary(context)
    }

    fun refreshSystemReadiness(context: Context) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryIgnored = try {
            pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        } catch (_: Exception) {
            false
        }
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val btEnabled = try {
            bm?.adapter?.isEnabled == true
        } catch (_: Exception) {
            false
        }
        val allInstalled = findAllInstalledMiFitnessPackages(context)
        val installedPkg = allInstalled.firstOrNull()
        _state.update {
            it.copy(
                isBatteryOptIgnored = batteryIgnored,
                isBluetoothEnabled = btEnabled,
                miFitnessInstalled = installedPkg != null,
                installedMiFitnessPackage = installedPkg,
                installedMiFitnessPackages = allInstalled,
            )
        }
    }

    fun setOnboardingCompleted(context: Context, done: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ONBOARDING_DONE, done).apply()
        _state.update { it.copy(onboardingCompleted = done) }
    }

    fun findAllInstalledMiFitnessPackages(context: Context): List<String> {
        val found = mutableListOf<String>()
        for (pkg in MI_FITNESS_PACKAGES) {
            try {
                context.packageManager.getPackageInfo(pkg, 0)
                found.add(pkg)
            } catch (_: PackageManager.NameNotFoundException) {
                continue
            } catch (_: Exception) {
                continue
            }
        }
        return found
    }

    fun findInstalledMiFitnessPackage(context: Context): String? =
        findAllInstalledMiFitnessPackages(context).firstOrNull()

    fun isMiFitnessInstalled(context: Context): Boolean = findInstalledMiFitnessPackage(context) != null

    fun setCompanionAssociated(associated: Boolean) {
        _state.update { it.copy(companionAssociated = associated) }
    }

    fun setSniperArmed(armed: Boolean) {
        _state.update { it.copy(sniperArmed = armed) }
    }

    fun setTransportMode(context: Context, mode: TransportMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_TRANSPORT_MODE, mode.name).apply()
        _state.update { it.copy(transportMode = mode) }
        log("🔄 Bağlantı modu: ${mode.label}", LogLevel.INFO)
    }

    fun getLastDeviceAddress(context: Context): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_ADDR, "") ?: ""
    }

    fun saveLastDeviceAddress(context: Context, address: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_LAST_ADDR, address).apply()
    }

    fun getAuthKey(context: Context, address: String): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString("$KEY_AUTH_PREFIX${address.uppercase(Locale.ROOT)}", "") ?: ""
    }

    fun saveAuthKey(context: Context, address: String, keyHex: String) {
        if (address.isBlank()) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("$KEY_AUTH_PREFIX${address.uppercase(Locale.ROOT)}", keyHex.trim()).apply()
    }

    fun setGuardEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_GUARD_ENABLED, enabled).apply()
        _state.update { it.copy(miFitnessGuardEnabled = enabled) }
        log(if (enabled) "🛡️ Mi Fitness ezme ve bağlantı koruması açıldı." else "⏸️ Bağlantı koruması kapatıldı.", LogLevel.INFO)
    }

    fun updateConnection(
        connState: ConnectionState,
        statusText: String,
        protocolVersion: String? = null,
        deviceName: String? = null,
        deviceAddress: String? = null,
    ) {
        _state.update { cur ->
            cur.copy(
                connectionState = connState,
                statusText = statusText,
                protocolVersion = protocolVersion ?: cur.protocolVersion,
                connectedDeviceName = deviceName ?: cur.connectedDeviceName,
                connectedDeviceAddress = deviceAddress ?: cur.connectedDeviceAddress,
            )
        }
    }

    fun incrementReclaim() {
        _state.update { it.copy(reclaimCount = it.reclaimCount + 1) }
    }

    fun setWatchfaces(list: List<WatchfaceInfo>) {
        val sorted = list.sortedWith(compareByDescending<WatchfaceInfo> { it.active }.thenBy { it.name.lowercase(Locale.getDefault()) })
        _state.update { it.copy(watchfaces = sorted) }
    }

    fun setSelectedWatchface(wf: ParsedWatchface?, switchToUploadTab: Boolean = false) {
        _state.update {
            it.copy(
                selectedWatchface = wf,
                pendingOpenTab = if (switchToUploadTab) 2 else it.pendingOpenTab,
            )
        }
    }

    fun consumePendingOpenTab() {
        _state.update { it.copy(pendingOpenTab = null) }
    }

    fun setUploadState(upload: UploadState?) {
        _state.update { it.copy(uploadState = upload) }
    }

    fun setExportState(export: ExportUiState?) {
        _state.update { it.copy(exportState = export) }
    }

    fun bumpPreviewVersion() {
        _state.update { it.copy(previewVersion = it.previewVersion + 1) }
    }

    fun log(message: String, level: LogLevel = LogLevel.INFO) {
        val ts = synchronized(timeFmt) { timeFmt.format(Date()) }
        val entry = LogEntry(ts, message, level)
        _state.update { cur ->
            val updated = ArrayList<LogEntry>(minOf(cur.logs.size + 1, 200))
            updated.add(entry)
            updated.addAll(cur.logs.take(199))
            cur.copy(logs = updated)
        }
    }

    fun clearLogs() {
        _state.update { it.copy(logs = emptyList()) }
    }

    private fun libraryDir(context: Context): File {
        val dir = File(context.filesDir, "watchfaces")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun importWatchfaceToLibrary(context: Context, bytes: ByteArray, rawFileName: String): Result<ParsedWatchface> {
        val safeName = rawFileName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "tema.bin" }
        val parsed = WatchfaceParser.parse(bytes, safeName)
        if (parsed.isFailure) return parsed
        val wf = parsed.getOrThrow()
        val destName = "${wf.id}_${safeName.substringBeforeLast('.')}.bin"
        val dest = File(libraryDir(context), destName)
        dest.writeBytes(bytes)
        WatchfacePreviewStore.extractAndCacheFromBin(context, wf.id, bytes)
        refreshLibrary(context)
        setSelectedWatchface(wf.copy(fileName = destName), switchToUploadTab = false)
        log("📥 Kütüphaneye eklendi: ${wf.name} (ID: ${wf.id}, ${wf.sizeBytes / 1024} KB)", LogLevel.OK)
        return Result.success(wf.copy(fileName = destName))
    }

    fun loadLibraryItem(item: LocalWatchfaceItem): Result<ParsedWatchface> {
        return try {
            val bytes = item.file.readBytes()
            val res = WatchfaceParser.parse(bytes, item.fileName)
            res.onSuccess { setSelectedWatchface(it) }
            res
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun removeLibraryItem(context: Context, item: LocalWatchfaceItem) {
        if (item.file.exists()) item.file.delete()
        _state.update { cur ->
            val clearSel = cur.selectedWatchface?.fileName == item.fileName
            cur.copy(selectedWatchface = if (clearSel) null else cur.selectedWatchface)
        }
        refreshLibrary(context)
        log("🗑️ Kütüphaneden kaldırıldı: ${item.name}", LogLevel.INFO)
    }

    fun refreshLibrary(context: Context) {
        val files = libraryDir(context).listFiles { f ->
            f.isFile && (f.name.endsWith(".bin", ignoreCase = true) || f.name.endsWith(".face", ignoreCase = true))
        } ?: emptyArray()
        val items = files.sortedByDescending { it.lastModified() }.mapNotNull { f ->
            try {
                val raw = f.readBytes()
                val res = WatchfaceParser.parse(raw, f.name).getOrNull() ?: return@mapNotNull null
                WatchfacePreviewStore.loadPreview(context, res.id, res.name, f)
                LocalWatchfaceItem(
                    fileName = f.name,
                    id = res.id,
                    name = res.name,
                    sizeBytes = res.sizeBytes,
                    md5Hex = res.md5Hex,
                    file = f,
                )
            } catch (_: Exception) {
                null
            }
        }
        _state.update { it.copy(localLibrary = items) }
    }
}

/**
 * Pure-JVM decision logic for the 6-step Guided Setup & Connection Wizard.
 */
object SetupWizardLogic {
    fun computeRecommendedStep(
        hasBtPerm: Boolean,
        btEnabled: Boolean,
        hasSelectedDevice: Boolean,
        hasValidAuthKey: Boolean,
        companionAssociated: Boolean,
        hasMiFitnessInstalled: Boolean,
        isConnected: Boolean,
    ): Int {
        if (isConnected) return 5
        if (!hasBtPerm || !btEnabled) return 0
        if (!hasSelectedDevice) return 1
        if (!hasValidAuthKey) return 2
        if (!companionAssociated) return 3
        if (hasMiFitnessInstalled) return 4
        return 5
    }

    fun shouldAutoShowWizard(
        onboardingCompleted: Boolean,
        hasSavedAuthKey: Boolean,
        isConnected: Boolean,
    ): Boolean = !onboardingCompleted && !hasSavedAuthKey && !isConnected
}

object WatchfaceMatchHelper {
    fun findInstalledById(watchfaceId: String, installed: List<WatchfaceInfo>): WatchfaceInfo? {
        val target = watchfaceId.trim()
        if (target.isEmpty()) return null
        return installed.firstOrNull { it.id.trim() == target }
    }
}
