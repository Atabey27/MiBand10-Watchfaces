package com.band10tema.hub

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.band10tema.hub.bt.BandConnectionService
import com.band10tema.hub.bt.BandSessionManager
import com.band10tema.hub.bt.ExportScope
import com.band10tema.hub.bt.ExportUiState
import com.band10tema.hub.bt.LogLevel
import com.band10tema.hub.bt.WatchfacePreviewStore
import com.band10tema.hub.bt.WatchfaceZipExporter
import com.band10tema.hub.ui.Band10AppScreen
import com.band10tema.hub.ui.Band10Theme
import java.util.concurrent.Executors

data class BondedBand(val name: String, val address: String, val isBand10: Boolean)

class MainActivity : ComponentActivity() {

    private val bondedDevicesState = mutableStateOf<List<BondedBand>>(emptyList())
    private val hasBtPermissionState = mutableStateOf(false)

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissionsAndDevices()
    }

    private var pendingCompanionAddr: String = ""

    private val companionLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val addr = pendingCompanionAddr.ifBlank { BandSessionManager.getLastDeviceAddress(this) }
            checkCompanionAssociation(addr)
            BandSessionManager.log("🏅 Resmi Android Eşlikçi yetkisi onaylandı!", LogLevel.OK)
            Toast.makeText(this, "Resmi Eşlikçi yetkisi aktif!", Toast.LENGTH_SHORT).show()
        } else {
            BandSessionManager.log("ℹ️ Resmi Eşlikçi onayı iptal edildi.", LogLevel.INFO)
        }
    }

    private var pendingPreviewWatchfaceId: String = ""
    private var pendingExportScope: ExportScope = ExportScope.ALL
    private val exportExecutor = Executors.newSingleThreadExecutor()

    private val createZipLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri != null) {
            runZipExportToUri(uri, pendingExportScope)
        }
    }

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            var imported = 0
            for (u in uris) {
                if (handleIncomingWatchfaceUri(u, switchTab = uris.size == 1)) {
                    imported++
                }
            }
            if (uris.size > 1 && imported > 0) {
                Toast.makeText(this, "$imported tema kütüphaneye eklendi!", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val previewImagePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val wfId = pendingPreviewWatchfaceId
        if (uri != null && wfId.isNotBlank()) {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null && bytes.isNotEmpty()) {
                    val ok = WatchfacePreviewStore.saveCustomPreview(this, wfId, bytes)
                    if (ok) {
                        BandSessionManager.log("🖼️ Tema önizleme resmi kaydedildi (ID: $wfId)", LogLevel.OK)
                        Toast.makeText(this, "Önizleme resmi kaydedildi!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Görsel okunamadı.", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Görsel açılamadı: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BandSessionManager.init(this)
        refreshPermissionsAndDevices()
        requestNeededPermissions()

        if (intent?.action == Intent.ACTION_VIEW && intent.data != null) {
            handleIncomingWatchfaceUri(intent.data!!, switchTab = true)
        }

        setContent {
            Band10Theme {
                Band10AppScreen(
                    bondedDevices = bondedDevicesState.value,
                    hasBtPermission = hasBtPermissionState.value,
                    onRequestPermissions = { requestNeededPermissions() },
                    onRefreshDevices = { refreshPermissionsAndDevices() },
                    onConnect = { address, authKey ->
                        if (!hasBtConnectPermission()) {
                            requestNeededPermissions()
                            Toast.makeText(this, "Önce Bluetooth iznini onaylayın.", Toast.LENGTH_SHORT).show()
                        } else {
                            BandConnectionService.connect(this, address, authKey)
                        }
                    },
                    onDisconnect = { BandConnectionService.disconnect(this) },
                    onArmSniper = { address, authKey ->
                        if (!hasBtConnectPermission()) {
                            requestNeededPermissions()
                            Toast.makeText(this, "Önce Bluetooth iznini onaylayın.", Toast.LENGTH_SHORT).show()
                        } else {
                            BandConnectionService.armSniper(this, address, authKey)
                        }
                    },
                    onRequestCompanion = { address ->
                        requestCompanionAssociation(address)
                    },
                    onPickWatchfaceFile = {
                        filePickerLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                    },
                    onPickCustomPreview = { wfId ->
                        pendingPreviewWatchfaceId = wfId
                        previewImagePickerLauncher.launch(arrayOf("image/*"))
                    },
                    onSaveExportZip = { scope ->
                        pendingExportScope = scope
                        createZipLauncher.launch(WatchfaceZipExporter.suggestZipFileName(scope))
                    },
                    onShareExportZip = { scope ->
                        runZipExportAndShare(scope)
                    },
                    onOpenPackageSettings = { pkg -> openAppInfo(pkg) },
                    onOpenMiFitnessSettings = {
                        val pkg = BandSessionManager.state.value.installedMiFitnessPackage
                            ?: BandSessionManager.MI_FITNESS_PACKAGE
                        openAppInfo(pkg)
                    },
                    onOpenBluetoothSettings = {
                        try {
                            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Exception) {
                            Toast.makeText(this, "Bluetooth ayarları açılamadı.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onRequestIgnoreBatteryOpt = { requestIgnoreBatteryOptimizations() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            handleIncomingWatchfaceUri(intent.data!!, switchTab = true)
        }
    }

    override fun onResume() {
        super.onResume()
        BandSessionManager.init(this)
        BandSessionManager.refreshSystemReadiness(this)
        refreshPermissionsAndDevices()
    }

    private fun hasBtConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.BLUETOOTH_SCAN)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (perms.isNotEmpty()) {
            permLauncher.launch(perms.toTypedArray())
        }
    }

    @SuppressLint("MissingPermission")
    private fun refreshPermissionsAndDevices() {
        val ok = hasBtConnectPermission()
        hasBtPermissionState.value = ok
        if (!ok) {
            bondedDevicesState.value = emptyList()
            return
        }
        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter? = bm?.adapter
        val list = try {
            adapter?.bondedDevices?.map { dev: BluetoothDevice ->
                val dName = dev.name ?: "Bilinmeyen Cihaz"
                val isB10 = dName.contains("Band 10", ignoreCase = true) || dName.contains("Smart Band", ignoreCase = true)
                BondedBand(dName, dev.address, isB10)
            }?.sortedWith(compareByDescending<BondedBand> { it.isBand10 }.thenBy { it.name })
                ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        bondedDevicesState.value = list
        val savedAddr = BandSessionManager.getLastDeviceAddress(this)
            .ifBlank { list.firstOrNull { it.isBand10 }?.address.orEmpty() }
        if (savedAddr.isNotBlank()) checkCompanionAssociation(savedAddr)
    }

    private fun checkCompanionAssociation(address: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || address.isBlank()) return
        try {
            val cdm = getSystemService(Context.COMPANION_DEVICE_SERVICE) as? CompanionDeviceManager ?: return
            val associated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                cdm.myAssociations.any {
                    it.deviceMacAddress?.toString().equals(address, ignoreCase = true)
                }
            } else {
                @Suppress("DEPRECATION")
                cdm.associations.any { it.equals(address, ignoreCase = true) }
            }
            BandSessionManager.setCompanionAssociated(associated)
            if (associated && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    cdm.startObservingDevicePresence(address)
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun requestCompanionAssociation(address: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Toast.makeText(this, "Bu özellik Android 8+ gerektirir.", Toast.LENGTH_SHORT).show()
            return
        }
        if (address.isBlank()) {
            Toast.makeText(this, "Önce eşleşmiş bilekliği seçin.", Toast.LENGTH_SHORT).show()
            return
        }
        pendingCompanionAddr = address
        try {
            val cdm = getSystemService(Context.COMPANION_DEVICE_SERVICE) as? CompanionDeviceManager ?: return
            val filter = BluetoothDeviceFilter.Builder().setAddress(address).build()
            val req = AssociationRequest.Builder()
                .addDeviceFilter(filter)
                .setSingleDevice(true)
                .build()
            val callback = object : CompanionDeviceManager.Callback() {
                @Deprecated("Deprecated in Java")
                override fun onDeviceFound(chooserLauncher: IntentSender) {
                    runOnUiThread {
                        companionLauncher.launch(IntentSenderRequest.Builder(chooserLauncher).build())
                    }
                }

                override fun onAssociationPending(intentSender: IntentSender) {
                    runOnUiThread {
                        companionLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                    }
                }

                override fun onAssociationCreated(associationInfo: AssociationInfo) {
                    runOnUiThread {
                        checkCompanionAssociation(address)
                        BandSessionManager.log("🏅 Resmi Eşlikçi kaydı oluşturuldu!", LogLevel.OK)
                    }
                }

                override fun onFailure(error: CharSequence?) {
                    runOnUiThread {
                        BandSessionManager.log("⚠️ Resmi Eşlikçi hatası: ${error ?: "iptal"}", LogLevel.WARN)
                        Toast.makeText(this@MainActivity, "Eşlikçi izni alınamadı: ${error ?: "iptal"}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                cdm.associate(req, Executors.newSingleThreadExecutor(), callback)
            } else {
                cdm.associate(req, callback, null)
            }
        } catch (e: Exception) {
            BandSessionManager.log("⚠️ Resmi Eşlikçi başlatılamadı: ${e.message}", LogLevel.WARN)
            Toast.makeText(this, "Eşlikçi penceresi açılamadı: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleIncomingWatchfaceUri(uri: Uri, switchTab: Boolean): Boolean {
        return try {
            val fileName = resolveFileName(uri)
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes == null || bytes.isEmpty()) {
                Toast.makeText(this, "Dosya okunamadı.", Toast.LENGTH_SHORT).show()
                return false
            }
            val res = BandSessionManager.importWatchfaceToLibrary(this, bytes, fileName)
            res.onSuccess { wf ->
                if (switchTab) BandSessionManager.setSelectedWatchface(wf, switchToUploadTab = true)
                Toast.makeText(this, "Tema hazır: ${wf.name}", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                BandSessionManager.log("❌ Tema dosyası geçersiz: ${err.message}", LogLevel.ERROR)
                Toast.makeText(this, err.message ?: "Geçersiz tema dosyası", Toast.LENGTH_LONG).show()
            }
            res.isSuccess
        } catch (e: Exception) {
            BandSessionManager.log("❌ Dosya açma hatası: ${e.message}", LogLevel.ERROR)
            Toast.makeText(this, "Dosya açılamadı: ${e.message}", Toast.LENGTH_SHORT).show()
            false
        }
    }

    private fun resolveFileName(uri: Uri): String {
        if (uri.scheme == "content") {
            try {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = c.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "tema.bin"
    }

    private fun openAppInfo(packageName: String) {
        try {
            val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(this, "Uygulama ayarları açılamadı.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun runZipExportToUri(uri: Uri, scope: ExportScope) {
        val snap = BandSessionManager.state.value
        BandSessionManager.setExportState(ExportUiState(active = true, percent = 5, stage = "ZIP hazırlanıyor..."))
        exportExecutor.execute {
            try {
                val res = contentResolver.openOutputStream(uri)?.use { os ->
                    WatchfaceZipExporter.exportToStream(
                        context = this,
                        outputStream = os,
                        scope = scope,
                        bandWatchfaces = snap.watchfaces,
                        libraryItems = snap.localLibrary,
                        deviceName = snap.connectedDeviceName.ifBlank { "Mi Band 10" },
                        deviceAddress = snap.connectedDeviceAddress,
                        onProgress = { pct, stage ->
                            BandSessionManager.setExportState(ExportUiState(active = true, percent = pct, stage = stage))
                        },
                    )
                } ?: throw IllegalStateException("Hedef ZIP dosyası açılamadı.")

                val sizeKb = (res.zipSizeBytes / 1024L).coerceAtLeast(1L)
                val summary = "📦 ZIP kaydedildi: ${res.totalThemes} tema · ${res.previewsIncluded} önizleme · ${res.binFilesIncluded} .bin ($sizeKb KB)"
                BandSessionManager.log(summary, LogLevel.OK)
                BandSessionManager.setExportState(ExportUiState(active = false, percent = 100, stage = "Tamamlandı", lastSummary = summary))
                runOnUiThread {
                    Toast.makeText(this, summary, Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                val msg = "❌ ZIP dışa aktarma hatası: ${e.message}"
                BandSessionManager.log(msg, LogLevel.ERROR)
                BandSessionManager.setExportState(ExportUiState(active = false, percent = 0, stage = "Hata", lastSummary = msg))
                runOnUiThread {
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun runZipExportAndShare(scope: ExportScope) {
        val snap = BandSessionManager.state.value
        BandSessionManager.setExportState(ExportUiState(active = true, percent = 5, stage = "Paylaşım için ZIP hazırlanıyor..."))
        exportExecutor.execute {
            try {
                val res = WatchfaceZipExporter.exportToCacheFile(
                    context = this,
                    scope = scope,
                    bandWatchfaces = snap.watchfaces,
                    libraryItems = snap.localLibrary,
                    deviceName = snap.connectedDeviceName.ifBlank { "Mi Band 10" },
                    deviceAddress = snap.connectedDeviceAddress,
                    onProgress = { pct, stage ->
                        BandSessionManager.setExportState(ExportUiState(active = true, percent = pct, stage = stage))
                    },
                )
                val file = res.outputFile ?: throw IllegalStateException("ZIP dosyası oluşturulamadı.")
                val sizeKb = (res.zipSizeBytes / 1024L).coerceAtLeast(1L)
                val summary = "📦 ZIP hazır: ${res.totalThemes} tema · ${res.previewsIncluded} önizleme · ${res.binFilesIncluded} .bin ($sizeKb KB)"
                BandSessionManager.log(summary, LogLevel.OK)
                BandSessionManager.setExportState(ExportUiState(active = false, percent = 100, stage = "Paylaşıma hazır", lastSummary = summary))

                val shareUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/zip"
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    putExtra(Intent.EXTRA_SUBJECT, "Mi Band 10 Tema Arşivi (${res.totalThemes} Tema)")
                    putExtra(Intent.EXTRA_TEXT, "$summary\nİçerik: Her temanın önizleme PNG resmi, toplu katalog görseli, index.html ve .bin dosyaları.")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runOnUiThread {
                    startActivity(Intent.createChooser(shareIntent, "ZIP Tema Paketini Paylaş"))
                }
            } catch (e: Exception) {
                val msg = "❌ ZIP paylaşım hatası: ${e.message}"
                BandSessionManager.log(msg, LogLevel.ERROR)
                BandSessionManager.setExportState(ExportUiState(active = false, percent = 0, stage = "Hata", lastSummary = msg))
                runOnUiThread {
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        try {
            val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(i)
        } catch (_: Exception) {
            openAppInfo(packageName)
        }
    }
}
