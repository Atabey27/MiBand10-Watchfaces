package com.band10tema.hub.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.band10tema.hub.BondedBand
import com.band10tema.hub.bt.BandSessionManager
import com.band10tema.hub.bt.BandUiState
import com.band10tema.hub.bt.ConnectionState
import com.band10tema.hub.bt.ExportScope
import com.band10tema.hub.bt.LocalWatchfaceItem
import com.band10tema.hub.bt.LogLevel
import com.band10tema.hub.bt.SetupWizardLogic
import com.band10tema.hub.bt.TransportMode
import com.band10tema.hub.bt.WatchfaceMatchHelper
import com.band10tema.hub.bt.WatchfacePreviewStore
import com.band10tema.hub.protocol.WatchfaceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun Band10AppScreen(
    bondedDevices: List<BondedBand>,
    hasBtPermission: Boolean,
    onRequestPermissions: () -> Unit,
    onRefreshDevices: () -> Unit,
    onConnect: (String, String) -> Unit,
    onDisconnect: () -> Unit,
    onArmSniper: (String, String) -> Unit,
    onRequestCompanion: (String) -> Unit,
    onPickWatchfaceFile: () -> Unit,
    onPickCustomPreview: (String) -> Unit,
    onSaveExportZip: (ExportScope) -> Unit,
    onShareExportZip: (ExportScope) -> Unit,
    onOpenPackageSettings: (String) -> Unit,
    onOpenMiFitnessSettings: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onRequestIgnoreBatteryOpt: () -> Unit,
) {
    val ctx = LocalContext.current
    val state by BandSessionManager.state.collectAsState()

    var activeTab by remember { mutableIntStateOf(0) }
    var selectedAddr by remember { mutableStateOf(BandSessionManager.getLastDeviceAddress(ctx)) }
    var authKeyText by remember { mutableStateOf("") }
    var showAuthKey by remember { mutableStateOf(false) }
    var showDeviceMenu by remember { mutableStateOf(false) }
    var showKeyHelp by remember { mutableStateOf(false) }
    var showCloudAuth by remember { mutableStateOf(false) }
    var showWizard by remember { mutableStateOf(false) }
    var autoWizardChecked by remember { mutableStateOf(false) }
    var overwriteMode by remember { mutableStateOf(false) }
    var confirmDeleteFace by remember { mutableStateOf<WatchfaceInfo?>(null) }
    var previewModalData by remember { mutableStateOf<PreviewModalInfo?>(null) }
    var showExportDialog by remember { mutableStateOf(false) }
    var exportScope by remember { mutableStateOf(ExportScope.ALL) }

    LaunchedEffect(bondedDevices) {
        if (selectedAddr.isBlank() && bondedDevices.isNotEmpty()) {
            selectedAddr = bondedDevices.first().address
        } else if (selectedAddr.isNotBlank() && bondedDevices.none { it.address == selectedAddr } && bondedDevices.isNotEmpty()) {
            val b10 = bondedDevices.firstOrNull { it.isBand10 }
            if (b10 != null) selectedAddr = b10.address
        }
        if (selectedAddr.isNotBlank() && authKeyText.isBlank()) {
            authKeyText = BandSessionManager.getAuthKey(ctx, selectedAddr)
        }
        if (!autoWizardChecked) {
            autoWizardChecked = true
            val hasSaved = authKeyText.trim().length >= 32 ||
                (selectedAddr.isNotBlank() && BandSessionManager.getAuthKey(ctx, selectedAddr).trim().length >= 32)
            if (SetupWizardLogic.shouldAutoShowWizard(
                    onboardingCompleted = state.onboardingCompleted,
                    hasSavedAuthKey = hasSaved,
                    isConnected = state.connectionState == ConnectionState.CONNECTED,
                )
            ) {
                showWizard = true
            }
        }
    }

    LaunchedEffect(selectedAddr) {
        if (selectedAddr.isNotBlank()) {
            val saved = BandSessionManager.getAuthKey(ctx, selectedAddr)
            if (saved.isNotBlank()) authKeyText = saved
        }
    }

    LaunchedEffect(state.pendingOpenTab) {
        val t = state.pendingOpenTab
        if (t != null) {
            activeTab = t
            BandSessionManager.consumePendingOpenTab()
        }
    }

    val selectedBandName = bondedDevices.firstOrNull { it.address == selectedAddr }?.name
        ?: state.connectedDeviceName.ifBlank { "Eşleşmiş bileklik seç" }

    Scaffold(
        containerColor = BgDeep,
        bottomBar = {
            NavigationBar(containerColor = CardDark, tonalElevation = 0.dp) {
                NavigationBarItem(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    icon = { Icon(Icons.Rounded.Watch, contentDescription = null) },
                    label = { Text("Bileklik", maxLines = 1) },
                )
                NavigationBarItem(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    icon = { Icon(Icons.Rounded.Public, contentDescription = null) },
                    label = { Text("Çevrimiçi", maxLines = 1) },
                )
                NavigationBarItem(
                    selected = activeTab == 2,
                    onClick = { activeTab = 2 },
                    icon = { Icon(Icons.Rounded.FileUpload, contentDescription = null) },
                    label = { Text("Kütüphane", maxLines = 1) },
                )
                NavigationBarItem(
                    selected = activeTab == 3,
                    onClick = { activeTab = 3 },
                    icon = { Icon(Icons.Rounded.Terminal, contentDescription = null) },
                    label = { Text("Günlük", maxLines = 1) },
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(
                    Brush.verticalGradient(listOf(Color(0xFF0A1224), BgDeep, BgDeep))
                ),
        ) {
            // Top Brand Header
            TopBrandHeader(state = state, onOpenWizard = { showWizard = true })

            if (activeTab == 1) {
                OnlineWatchfacesFullScreen(
                    state = state,
                    overwriteMode = overwriteMode,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                if (activeTab == 0) {
                    item {
                        ConnectionCard(
                            state = state,
                            hasBtPermission = hasBtPermission,
                            bondedDevices = bondedDevices,
                            selectedAddr = selectedAddr,
                            selectedBandName = selectedBandName,
                            authKeyText = authKeyText,
                            showAuthKey = showAuthKey,
                            showDeviceMenu = showDeviceMenu,
                            onToggleDeviceMenu = { showDeviceMenu = it },
                            onSelectDevice = {
                                selectedAddr = it.address
                                showDeviceMenu = false
                            },
                            onRefreshDevices = onRefreshDevices,
                            onRequestPermissions = onRequestPermissions,
                            onAuthKeyChange = { authKeyText = it },
                            onToggleShowKey = { showAuthKey = !showAuthKey },
                            onPasteKey = {
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val clip = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
                                if (clip.isNotBlank()) {
                                    authKeyText = clip
                                    Toast.makeText(ctx, "AuthKey yapıştırıldı", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onShowKeyHelp = { showKeyHelp = true },
                            onOpenCloudAuth = { showCloudAuth = true },
                            onOpenWizard = { showWizard = true },
                            onSelectTransportMode = { BandSessionManager.setTransportMode(ctx, it) },
                            onCopyLogs = {
                                val text = state.logs.take(80).reversed().joinToString("\n") { "[${it.timestamp}] ${it.message}" }
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Band10 Log", text))
                                Toast.makeText(ctx, "Son ${minOf(state.logs.size, 80)} günlük satırı kopyalandı", Toast.LENGTH_SHORT).show()
                            },
                            onConnectClick = {
                                onConnect(selectedAddr, authKeyText)
                            },
                            onDisconnectClick = onDisconnect,
                        )
                    }
                    item {
                        MiFitnessGuardCard(
                            state = state,
                            canArmSniper = selectedAddr.isNotBlank() && authKeyText.trim().length >= 32,
                            onToggleGuard = { BandSessionManager.setGuardEnabled(ctx, it) },
                            onArmSniper = { onArmSniper(selectedAddr, authKeyText) },
                            onRequestCompanion = { onRequestCompanion(selectedAddr) },
                            onOpenPackageSettings = onOpenPackageSettings,
                            onOpenMiFitnessSettings = onOpenMiFitnessSettings,
                            onOpenBluetoothSettings = onOpenBluetoothSettings,
                            onRequestIgnoreBatteryOpt = onRequestIgnoreBatteryOpt,
                        )
                    }
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "⌚ Bileklikteki Temalar (${state.watchfaces.size})",
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                TextButton(
                                    onClick = {
                                        exportScope = if (state.watchfaces.isNotEmpty() && state.localLibrary.isNotEmpty()) {
                                            ExportScope.ALL
                                        } else {
                                            ExportScope.BAND_ONLY
                                        }
                                        showExportDialog = true
                                    },
                                    enabled = state.watchfaces.isNotEmpty() || state.localLibrary.isNotEmpty(),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Icon(Icons.Rounded.FolderZip, contentDescription = null, tint = AccentEmerald, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("ZIP", color = AccentEmerald, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                                }
                                TextButton(
                                    onClick = { BandSessionManager.activeClient?.requestWatchfaceList() },
                                    enabled = state.connectionState == ConnectionState.CONNECTED,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Yenile", fontSize = 12.5.sp)
                                }
                            }
                        }
                    }

                    if (state.watchfaces.isEmpty()) {
                        item {
                            EmptyHintCard(
                                if (state.connectionState == ConnectionState.CONNECTED) {
                                    "Tema listesi yükleniyor veya 'Yenile'ye dokunarak bileklikten çekebilirsiniz."
                                } else {
                                    "Yüklü temaları görmek, aktif temayı değiştirmek veya silmek için önce Mi Band 10'a bağlanın."
                                }
                            )
                        }
                    } else {
                        items(state.watchfaces, key = { it.id }) { face ->
                            InstalledWatchfaceCard(
                                face = face,
                                previewVersion = state.previewVersion,
                                connected = state.connectionState == ConnectionState.CONNECTED,
                                onApply = { BandSessionManager.activeClient?.setActiveWatchface(face.id) },
                                onDelete = { confirmDeleteFace = face },
                                onPreviewClick = {
                                    previewModalData = PreviewModalInfo(
                                        id = face.id,
                                        name = face.name,
                                        subtitle = if (face.active) "Bileklikte Aktif Tema" else if (face.canDelete) "Kullanıcı Teması" else "Sistem Teması",
                                        active = face.active,
                                        isInstalled = true,
                                        binFile = null,
                                        libraryItem = null,
                                    )
                                },
                            )
                        }
                    }
                } else if (activeTab == 2) {
                    item {
                        UploadTabContent(
                            state = state,
                            overwriteMode = overwriteMode,
                            onToggleOverwrite = { overwriteMode = it },
                            onPickFile = onPickWatchfaceFile,
                            onSendSelected = {
                                val wf = state.selectedWatchface
                                if (wf == null) {
                                    Toast.makeText(ctx, "Önce .bin / .face dosyası seçin", Toast.LENGTH_SHORT).show()
                                } else if (state.connectionState != ConnectionState.CONNECTED) {
                                    Toast.makeText(ctx, "Önce bilekliğe bağlanın", Toast.LENGTH_SHORT).show()
                                } else {
                                    BandSessionManager.activeClient?.installAndApplyWatchface(wf, overwriteMode)
                                }
                            },
                        )
                    }
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "📚 Kütüphanem (${state.localLibrary.size})",
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            OutlinedButton(
                                onClick = {
                                    exportScope = if (state.watchfaces.isNotEmpty() && state.localLibrary.isNotEmpty()) {
                                        ExportScope.ALL
                                    } else {
                                        ExportScope.LIBRARY_ONLY
                                    }
                                    showExportDialog = true
                                },
                                enabled = state.localLibrary.isNotEmpty() || state.watchfaces.isNotEmpty(),
                                border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.65f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentEmerald),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Icon(Icons.Rounded.FolderZip, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("ZIP Dışa Aktar", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    if (state.localLibrary.isEmpty()) {
                        item {
                            EmptyHintCard("Seçtiğiniz tüm .bin ve .face temaları burada saklanır; tek dokunuşla tekrar bilekliğe gönderebilirsiniz.")
                        }
                    } else {
                        items(state.localLibrary, key = { it.fileName }) { item ->
                            val installedMatch = WatchfaceMatchHelper.findInstalledById(item.id, state.watchfaces)
                            Card(
                                colors = CardDefaults.cardColors(containerColor = CardDark),
                                border = BorderStroke(
                                    1.dp,
                                    when {
                                        installedMatch?.active == true -> AccentEmerald.copy(alpha = 0.55f)
                                        installedMatch != null -> AccentAmber.copy(alpha = 0.55f)
                                        else -> BorderSubtle
                                    },
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        previewModalData = PreviewModalInfo(
                                            id = item.id,
                                            name = item.name,
                                            subtitle = "Kütüphane · ${item.sizeBytes / 1024} KB",
                                            active = installedMatch?.active == true,
                                            isInstalled = false,
                                            binFile = item.file,
                                            libraryItem = item,
                                        )
                                    },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    WatchfaceThumb(
                                        id = item.id,
                                        name = item.name,
                                        binFile = item.file,
                                        previewVersion = state.previewVersion,
                                        width = 44.dp,
                                        height = 108.dp,
                                        active = installedMatch?.active == true,
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(item.name, color = TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "ID: ${item.id} · ${item.sizeBytes / 1024} KB",
                                            color = TextMuted,
                                            fontSize = 11.5.sp,
                                        )
                                        if (installedMatch != null) {
                                            AlreadyOnBandBadge(active = installedMatch.active)
                                        }
                                        Text(
                                            "Büyütmek için dokun",
                                            color = AccentCyan.copy(alpha = 0.8f),
                                            fontSize = 10.5.sp,
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Button(
                                            onClick = {
                                                val res = BandSessionManager.loadLibraryItem(item)
                                                res.onSuccess { wf ->
                                                    if (state.connectionState == ConnectionState.CONNECTED) {
                                                        BandSessionManager.activeClient?.installAndApplyWatchface(wf, overwriteMode)
                                                    } else {
                                                        Toast.makeText(ctx, "Seçildi. Göndermek için bilekliğe bağlanın.", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF06131F)),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            shape = RoundedCornerShape(10.dp),
                                        ) {
                                            Text("Gönder", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                        IconButton(onClick = { BandSessionManager.removeLibraryItem(ctx, item) }) {
                                            Icon(Icons.Rounded.Delete, contentDescription = "Sil", tint = AccentRose)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("📡 Bağlantı & Protokol Günlüğü", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Row {
                                IconButton(onClick = {
                                    val text = state.logs.joinToString("\n") { "[${it.timestamp}] ${it.message}" }
                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Band10 Log", text))
                                    Toast.makeText(ctx, "Günlük kopyalandı", Toast.LENGTH_SHORT).show()
                                }) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Kopyala", tint = AccentCyan)
                                }
                                IconButton(onClick = { BandSessionManager.clearLogs() }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Temizle", tint = TextMuted)
                                }
                            }
                        }
                    }
                    if (state.logs.isEmpty()) {
                        item { EmptyHintCard("Henüz bağlantı veya yükleme kaydı yok.") }
                    } else {
                        items(state.logs) { entry ->
                            val col = when (entry.level) {
                                LogLevel.OK -> AccentEmerald
                                LogLevel.WARN -> AccentAmber
                                LogLevel.ERROR -> AccentRose
                                LogLevel.INFO -> TextPrimary
                            }
                            Surface(
                                color = CardDark,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, BorderSubtle),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                                    Text(
                                        entry.timestamp,
                                        color = AccentCyan,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(entry.message, color = col, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }

    if (showWizard) {
        OnboardingWizardDialog(
            state = state,
            bondedDevices = bondedDevices,
            hasBtPermission = hasBtPermission,
            selectedAddr = selectedAddr,
            authKeyText = authKeyText,
            onSelectDevice = { dev ->
                selectedAddr = dev.address
                BandSessionManager.saveLastDeviceAddress(ctx, dev.address)
            },
            onAuthKeyChange = { authKeyText = it },
            onRequestPermissions = onRequestPermissions,
            onRefreshDevices = onRefreshDevices,
            onOpenBluetoothSettings = onOpenBluetoothSettings,
            onRequestIgnoreBatteryOpt = onRequestIgnoreBatteryOpt,
            onOpenCloudAuth = { showCloudAuth = true },
            onRequestCompanion = onRequestCompanion,
            onOpenPackageSettings = onOpenPackageSettings,
            onArmSniper = { addr, key -> onArmSniper(addr, key) },
            onConnect = { addr, key -> onConnect(addr, key) },
            onDisconnect = onDisconnect,
            onMarkCompleted = { BandSessionManager.setOnboardingCompleted(ctx, true) },
            onDismiss = {
                BandSessionManager.setOnboardingCompleted(ctx, true)
                showWizard = false
            },
        )
    }

    if (showCloudAuth) {
        CloudAuthDialog(
            selectedBandAddress = selectedAddr,
            selectedBandName = selectedBandName,
            onDismiss = { showCloudAuth = false },
            onKeySelected = { key, mac, connectNow ->
                authKeyText = key
                val targetAddr = selectedAddr.ifBlank { mac }
                if (targetAddr.isNotBlank()) {
                    BandSessionManager.saveAuthKey(ctx, targetAddr, key)
                }
                BandSessionManager.log("☁️ AuthKey Xiaomi hesabından otomatik alındı ve kaydedildi.", LogLevel.OK)
                Toast.makeText(ctx, "AuthKey kaydedildi!", Toast.LENGTH_SHORT).show()
                showCloudAuth = false
                if (connectNow && selectedAddr.isNotBlank()) {
                    onConnect(selectedAddr, key)
                }
            },
        )
    }

    if (showKeyHelp) {
        AlertDialog(
            onDismissRequest = { showKeyHelp = false },
            containerColor = CardDark,
            title = { Text("32 Haneli AuthKey Nasıl Alınır?", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Xiaomi Smart Band 10 bağlantısını şifrelemek için 16 bayt (32 hex karakter) AuthKey gereklidir.\n\n" +
                        "1. Bilekliği önce Mi Fitness uygulamasıyla eşleştirin.\n" +
                        "2. Xiaomi Token/AuthKey çıkarıcı araçla veya Mi Fitness veritabanından (encrypt_key / token) 32 haneli anahtarı alın.\n" +
                        "3. Anahtarı buraya bir kez yapıştırın — uygulama bu cihaz için kalıcı olarak saklar.\n" +
                        "4. Ardından 'Mi Fitness'i Durdur' düğmesiyle Mi Fitness'in arka planda hattı kapmasını engelleyip rahatça tema yükleyin.",
                    color = TextMuted,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = { showKeyHelp = false }) { Text("Tamam", color = AccentCyan) }
            },
        )
    }

    val modal = previewModalData
    if (modal != null) {
        AlertDialog(
            onDismissRequest = { previewModalData = null },
            containerColor = CardDark,
            title = {
                Column {
                    Text(modal.name, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("ID: ${modal.id} · ${modal.subtitle}", color = TextMuted, fontSize = 11.5.sp)
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    WatchfaceThumb(
                        id = modal.id,
                        name = modal.name,
                        binFile = modal.binFile,
                        previewVersion = state.previewVersion,
                        width = 160.dp,
                        height = 392.dp,
                        active = modal.active,
                    )
                    if (!modal.isInstalled) {
                        val modalMatch = WatchfaceMatchHelper.findInstalledById(modal.id, state.watchfaces)
                        if (modalMatch != null) {
                            AlreadyOnBandBadge(active = modalMatch.active)
                        }
                    }
                    OutlinedButton(
                        onClick = { onPickCustomPreview(modal.id) },
                        border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.55f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentCyan),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("🖼️ Resim Ata (Galeriden)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {
                if (modal.isInstalled && !modal.active) {
                    Button(
                        onClick = {
                            BandSessionManager.activeClient?.setActiveWatchface(modal.id)
                            previewModalData = null
                        },
                        enabled = state.connectionState == ConnectionState.CONNECTED,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF06131F)),
                    ) { Text("Tema Yap", fontWeight = FontWeight.Bold) }
                } else if (!modal.isInstalled && modal.libraryItem != null) {
                    Button(
                        onClick = {
                            val res = BandSessionManager.loadLibraryItem(modal.libraryItem)
                            res.onSuccess { wf ->
                                if (state.connectionState == ConnectionState.CONNECTED) {
                                    BandSessionManager.activeClient?.installAndApplyWatchface(wf, overwriteMode)
                                } else {
                                    Toast.makeText(ctx, "Göndermek için önce bilekliğe bağlanın.", Toast.LENGTH_SHORT).show()
                                }
                            }
                            previewModalData = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF042015)),
                    ) { Text("Bilekliğe Gönder", fontWeight = FontWeight.Bold) }
                }
            },
            dismissButton = {
                TextButton(onClick = { previewModalData = null }) { Text("Kapat", color = TextMuted) }
            },
        )
    }

    if (showExportDialog) {
        ExportWatchfacesDialog(
            state = state,
            selectedScope = exportScope,
            onSelectScope = { exportScope = it },
            onSaveZip = { onSaveExportZip(exportScope) },
            onShareZip = { onShareExportZip(exportScope) },
            onDismiss = { showExportDialog = false },
        )
    }

    val delTarget = confirmDeleteFace
    if (delTarget != null) {
        AlertDialog(
            onDismissRequest = { confirmDeleteFace = null },
            containerColor = CardDark,
            title = { Text("Temayı Bileklikten Sil?", color = TextPrimary) },
            text = {
                Text("'${delTarget.name}' (ID: ${delTarget.id}) bileklikten kalıcı olarak silinecek.", color = TextMuted)
            },
            confirmButton = {
                TextButton(onClick = {
                    BandSessionManager.activeClient?.deleteWatchface(delTarget.id)
                    confirmDeleteFace = null
                }) { Text("Sil", color = AccentRose, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteFace = null }) { Text("Vazgeç", color = TextMuted) }
            },
        )
    }
}

@Composable
private fun TopBrandHeader(
    state: BandUiState,
    onOpenWizard: () -> Unit,
) {
    val dotColor = when (state.connectionState) {
        ConnectionState.CONNECTED -> AccentEmerald
        ConnectionState.CONNECTING, ConnectionState.AUTHENTICATING, ConnectionState.RECLAIMING -> AccentAmber
        ConnectionState.ERROR -> AccentRose
        ConnectionState.DISCONNECTED -> TextMuted
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF14243E)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (state.connectionState == ConnectionState.CONNECTED) Icons.Rounded.BluetoothConnected else Icons.Rounded.Bluetooth,
                    contentDescription = null,
                    tint = if (state.connectionState == ConnectionState.CONNECTED) AccentEmerald else AccentCyan,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text("Band 10 Tema Hub", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                    Spacer(Modifier.width(5.dp))
                    Text(state.statusText, color = TextMuted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Surface(
                color = AccentCyan.copy(alpha = 0.14f),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.45f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { onOpenWizard() },
            ) {
                Text(
                    "🧭 Rehber",
                    color = AccentCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
            Surface(
                color = dotColor.copy(alpha = 0.16f),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, dotColor.copy(alpha = 0.45f)),
            ) {
                Text(
                    if (state.connectionState == ConnectionState.CONNECTED && state.protocolVersion != "—") {
                        state.protocolVersion
                    } else {
                        state.transportMode.label
                    },
                    color = dotColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun ConnectionCard(
    state: BandUiState,
    hasBtPermission: Boolean,
    bondedDevices: List<BondedBand>,
    selectedAddr: String,
    selectedBandName: String,
    authKeyText: String,
    showAuthKey: Boolean,
    showDeviceMenu: Boolean,
    onToggleDeviceMenu: (Boolean) -> Unit,
    onSelectDevice: (BondedBand) -> Unit,
    onRefreshDevices: () -> Unit,
    onRequestPermissions: () -> Unit,
    onAuthKeyChange: (String) -> Unit,
    onToggleShowKey: () -> Unit,
    onPasteKey: () -> Unit,
    onShowKeyHelp: () -> Unit,
    onOpenCloudAuth: () -> Unit,
    onOpenWizard: () -> Unit,
    onSelectTransportMode: (TransportMode) -> Unit,
    onCopyLogs: () -> Unit,
    onConnectClick: () -> Unit,
    onDisconnectClick: () -> Unit,
) {
    val isConnectedOrBusy = state.connectionState == ConnectionState.CONNECTED ||
        state.connectionState == ConnectionState.CONNECTING ||
        state.connectionState == ConnectionState.AUTHENTICATING ||
        state.connectionState == ConnectionState.RECLAIMING

    Card(
        colors = CardDefaults.cardColors(containerColor = CardDark),
        border = BorderStroke(1.dp, BorderSubtle),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!hasBtPermission) {
                Button(
                    onClick = onRequestPermissions,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentAmber, contentColor = Color(0xFF1E1302)),
                ) {
                    Text("Bluetooth İznini Onayla", fontWeight = FontWeight.Bold)
                }
            }

            // Device Picker Row
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(modifier = Modifier.weight(1f)) {
                    Surface(
                        color = CardElevated,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, BorderSubtle),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleDeviceMenu(true) },
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Text("Eşleşmiş Bileklik", color = TextMuted, fontSize = 10.5.sp)
                            Text(selectedBandName, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (selectedAddr.isNotBlank()) {
                                Text(selectedAddr, color = AccentCyan, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                    DropdownMenu(expanded = showDeviceMenu, onDismissRequest = { onToggleDeviceMenu(false) }) {
                        if (bondedDevices.isEmpty()) {
                            DropdownMenuItem(
                                text = { Text("Eşleşmiş cihaz yok (BT ayarlarından eşleyin)") },
                                onClick = { onToggleDeviceMenu(false) },
                            )
                        } else {
                            bondedDevices.forEach { dev ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(if (dev.isBand10) "⌚ ${dev.name}" else dev.name, fontWeight = if (dev.isBand10) FontWeight.Bold else FontWeight.Normal)
                                            Text(dev.address, fontSize = 11.sp, color = TextMuted)
                                        }
                                    },
                                    onClick = { onSelectDevice(dev) },
                                )
                            }
                        }
                    }
                }
                IconButton(onClick = onRefreshDevices) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Yenile", tint = AccentCyan)
                }
            }

            // AuthKey Input
            OutlinedTextField(
                value = authKeyText,
                onValueChange = onAuthKeyChange,
                label = { Text("AuthKey (32 hex karakter)") },
                placeholder = { Text("0123456789abcdef...") },
                singleLine = true,
                visualTransformation = if (showAuthKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    Row {
                        IconButton(onClick = onPasteKey) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = "Yapıştır", tint = AccentCyan, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onToggleShowKey) {
                            Icon(
                                if (showAuthKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Göster/Gizle",
                                tint = TextMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(onClick = onShowKeyHelp) {
                            Icon(Icons.Rounded.HelpOutline, contentDescription = "Yardım", tint = TextMuted, modifier = Modifier.size(18.dp))
                        }
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentCyan,
                    unfocusedBorderColor = BorderSubtle,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedButton(
                onClick = onOpenCloudAuth,
                border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.55f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentCyan),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(42.dp),
            ) {
                Text("☁️ Xiaomi Hesabıyla Otomatik AuthKey Al", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
            }

            // Transport Mode Selector
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Bağlantı Modu:", color = TextMuted, fontSize = 11.sp)
                TransportMode.entries.forEach { mode ->
                    val selected = state.transportMode == mode
                    Surface(
                        color = if (selected) AccentCyan.copy(alpha = 0.2f) else CardElevated,
                        border = BorderStroke(1.dp, if (selected) AccentCyan else BorderSubtle),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(enabled = !isConnectedOrBusy) { onSelectTransportMode(mode) },
                    ) {
                        Text(
                            mode.label,
                            color = if (selected) AccentCyan else TextMuted,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            // Connect / Disconnect button
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isConnectedOrBusy) {
                    Button(
                        onClick = onConnectClick,
                        enabled = selectedAddr.isNotBlank() && authKeyText.trim().length >= 32,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF06131F)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Icon(Icons.Rounded.BluetoothConnected, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Bilekliğe Bağlan", fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp)
                    }
                } else {
                    OutlinedButton(
                        onClick = onDisconnectClick,
                        border = BorderStroke(1.dp, AccentRose.copy(alpha = 0.65f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentRose),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                    ) {
                        Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Bağlantıyı Kes", fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (!isConnectedOrBusy) {
                OutlinedButton(
                    onClick = onOpenWizard,
                    border = BorderStroke(1.dp, BorderSubtle),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TextMuted),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("🧭 İlk kez mi bağlıyorsun? Adım Adım Kurulum Sihirbazı", fontSize = 11.5.sp, maxLines = 1)
                }
            }

            // Live diagnostic box on main screen when connecting/authenticating/reclaiming/error
            val showDiag = state.connectionState == ConnectionState.CONNECTING ||
                state.connectionState == ConnectionState.AUTHENTICATING ||
                state.connectionState == ConnectionState.RECLAIMING ||
                state.connectionState == ConnectionState.ERROR
            if (showDiag && state.logs.isNotEmpty()) {
                val isErr = state.connectionState == ConnectionState.ERROR
                Surface(
                    color = if (isErr) AccentRose.copy(alpha = 0.1f) else CardElevated,
                    border = BorderStroke(1.dp, if (isErr) AccentRose.copy(alpha = 0.45f) else BorderSubtle),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (isErr) "❌ Bağlantı Hatası Detayı" else "📡 Canlı Bağlantı Günlüğü",
                                color = if (isErr) AccentRose else AccentCyan,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            TextButton(
                                onClick = onCopyLogs,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Log Kopyala", color = AccentCyan, fontSize = 11.sp)
                            }
                        }
                        state.logs.take(8).forEach { entry ->
                            val c = when (entry.level) {
                                LogLevel.OK -> AccentEmerald
                                LogLevel.WARN -> AccentAmber
                                LogLevel.ERROR -> AccentRose
                                LogLevel.INFO -> TextMuted
                            }
                            Text(
                                "[${entry.timestamp}] ${entry.message}",
                                color = c,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (isErr) {
                            Text(
                                "HyperOS çözümü: Aşağıdan 'Mi Fitness İzni Kapat' → İzinler → Yakındaki cihazlar → İzin verme + Durdurmaya zorla → sonra BT'yi kapatıp aç ve tekrar bağlan.",
                                color = AccentAmber,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiFitnessGuardCard(
    state: BandUiState,
    canArmSniper: Boolean,
    onToggleGuard: (Boolean) -> Unit,
    onArmSniper: () -> Unit,
    onRequestCompanion: () -> Unit,
    onOpenPackageSettings: (String) -> Unit,
    onOpenMiFitnessSettings: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onRequestIgnoreBatteryOpt: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardDark),
        border = BorderStroke(1.dp, if (state.sniperArmed || state.miFitnessGuardEnabled) AccentEmerald.copy(alpha = 0.5f) else BorderSubtle),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Security, contentDescription = null, tint = if (state.miFitnessGuardEnabled) AccentEmerald else TextMuted)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("🛡️ Mi Fitness Ezme & Pusu Modu", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            if (state.miFitnessGuardEnabled) "0ms eşlikçi pususu + 250ms geri alma + 15s Keep-Alive" else "Otomatik geri alma kapalı",
                            color = TextMuted,
                            fontSize = 11.sp,
                        )
                    }
                }
                Switch(
                    checked = state.miFitnessGuardEnabled,
                    onCheckedChange = onToggleGuard,
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = AccentEmerald),
                )
            }

            if (state.sniperArmed) {
                Surface(
                    color = AccentEmerald.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "🎯 PUSU AKTİF: Şimdi BT'yi kapatıp aç veya bilekliği yeniden başlat — 0ms içinde hattı kapacak!",
                        color = AccentEmerald,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(9.dp),
                    )
                }
            }

            // Primary takeover actions: 0ms Sniper + Official Android Companion
            Button(
                onClick = onArmSniper,
                enabled = canArmSniper && state.connectionState != ConnectionState.CONNECTED,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (state.sniperArmed) AccentEmerald else AccentAmber,
                    contentColor = Color(0xFF0A1219),
                ),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (state.sniperArmed) "🎯 Hat Kapma Pususu Aktif (Yeniden Tetikle)" else "🎯 Hat Kapma Pususu (0ms)",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                )
            }

            OutlinedButton(
                onClick = onRequestCompanion,
                border = BorderStroke(1.dp, if (state.companionAssociated) AccentEmerald else AccentCyan.copy(alpha = 0.65f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = if (state.companionAssociated) AccentEmerald else AccentCyan,
                ),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (state.companionAssociated) "✅ Resmi Eşlikçi Aktif (OS Önceliği)" else "🏅 Resmi Eşlikçi Yetkisi Al",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }

            if (state.reclaimCount > 0) {
                Text(
                    "🛡️ Hat şimdiye kadar ${state.reclaimCount} kez otomatik geri alındı.",
                    color = AccentEmerald,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            // Show an individual button for EVERY installed Xiaomi fitness/health package
            val pkgs = state.installedMiFitnessPackages
            if (pkgs.isNotEmpty()) {
                pkgs.forEach { pkg ->
                    val shortLabel = when (pkg) {
                        "com.xiaomi.wearable" -> "Mi Fitness (wearable)"
                        "com.mi.health" -> "Mi Sağlık (mi.health)"
                        "com.xiaomi.hm.health" -> "Zepp Life (hm.health)"
                        else -> pkg
                    }
                    OutlinedButton(
                        onClick = { onOpenPackageSettings(pkg) },
                        border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.6f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentAmber),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("⚡ Durdur / İzin Kapat · $shortLabel", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            } else if (state.miFitnessInstalled) {
                OutlinedButton(
                    onClick = onOpenMiFitnessSettings,
                    border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentAmber),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("⚡ Mi Fitness İzni Kapat", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onRequestIgnoreBatteryOpt,
                    border = BorderStroke(1.dp, BorderSubtle),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentCyan),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Pil Koruması Kapat", fontSize = 11.sp, maxLines = 1)
                }
                OutlinedButton(
                    onClick = onOpenBluetoothSettings,
                    border = BorderStroke(1.dp, BorderSubtle),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("BT Ayarları", fontSize = 11.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun AlreadyOnBandBadge(active: Boolean) {
    val accent = if (active) AccentEmerald else AccentAmber
    Surface(
        color = accent.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
        shape = RoundedCornerShape(8.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                if (active) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(12.dp),
            )
            Text(
                if (active) "Bileklikte aktif yüklü" else "Bileklikte zaten yüklü",
                color = accent,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private data class PreviewModalInfo(
    val id: String,
    val name: String,
    val subtitle: String,
    val active: Boolean,
    val isInstalled: Boolean,
    val binFile: File?,
    val libraryItem: LocalWatchfaceItem?,
)

@Composable
private fun WatchfaceThumb(
    id: String,
    name: String,
    binFile: File?,
    previewVersion: Int,
    width: Dp,
    height: Dp,
    active: Boolean,
    onClick: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, id, name, previewVersion) {
        value = withContext(Dispatchers.IO) {
            WatchfacePreviewStore.loadPreview(ctx, id, name, binFile)
        }
    }
    val shape = RoundedCornerShape(if (width > 100.dp) 40.dp else (width / 2))
    val borderColor = if (active) AccentEmerald else BorderSubtle
    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .clip(shape)
            .background(Color.Black)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xFF0E1B33), Color(0xFF050911)))),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    "10:09",
                    color = AccentCyan.copy(alpha = 0.85f),
                    fontSize = if (width > 100.dp) 28.sp else if (width > 65.dp) 15.sp else 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace,
                )
                Spacer(Modifier.height(if (width > 100.dp) 6.dp else 2.dp))
                Text(
                    name.take(1).uppercase(),
                    color = TextMuted.copy(alpha = 0.7f),
                    fontSize = if (width > 100.dp) 20.sp else 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Surface(
            color = Color.Transparent,
            shape = shape,
            border = BorderStroke(if (active) 2.dp else 1.5.dp, borderColor),
            modifier = Modifier.fillMaxSize(),
        ) {}
    }
}

@Composable
private fun InstalledWatchfaceCard(
    face: WatchfaceInfo,
    previewVersion: Int,
    connected: Boolean,
    onApply: () -> Unit,
    onDelete: () -> Unit,
    onPreviewClick: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = if (face.active) Color(0xFF0E2524) else CardDark),
        border = BorderStroke(1.dp, if (face.active) AccentEmerald.copy(alpha = 0.6f) else BorderSubtle),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onPreviewClick() },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            WatchfaceThumb(
                id = face.id,
                name = face.name,
                binFile = null,
                previewVersion = previewVersion,
                width = 46.dp,
                height = 112.dp,
                active = face.active,
                onClick = onPreviewClick,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (face.active) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = AccentEmerald, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(face.name, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    "ID: ${face.id} · ${if (face.active) "Aktif Tema" else if (face.canDelete) "Kullanıcı Teması" else "Sistem Teması"}",
                    color = if (face.active) AccentEmerald else TextMuted,
                    fontSize = 11.sp,
                )
                Text(
                    "Büyüt / Resim Ata",
                    color = AccentCyan.copy(alpha = 0.78f),
                    fontSize = 10.5.sp,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (face.active) {
                    Surface(
                        color = AccentEmerald.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(
                            "AKTİF",
                            color = AccentEmerald,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                } else {
                    Button(
                        onClick = onApply,
                        enabled = connected,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF06131F)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("Tema Yap", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (face.canDelete && !face.active) {
                    IconButton(onClick = onDelete, enabled = connected) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Sil", tint = AccentRose)
                    }
                }
            }
        }
    }
}

@Composable
private fun UploadTabContent(
    state: BandUiState,
    overwriteMode: Boolean,
    onToggleOverwrite: (Boolean) -> Unit,
    onPickFile: () -> Unit,
    onSendSelected: () -> Unit,
) {
    val wf = state.selectedWatchface
    val up = state.uploadState

    Card(
        colors = CardDefaults.cardColors(containerColor = CardDark),
        border = BorderStroke(1.dp, BorderSubtle),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("📤 .bin / .face Tema Yükle", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.5.sp)
            Text(
                "Telefonundaki herhangi bir Mi Band 10 tema dosyasını seç; uygulama önizlemesini çıkarıp doğrular ve doğrudan bilekliğe gönderir.",
                color = TextMuted,
                fontSize = 12.sp,
            )
            Button(
                onClick = onPickFile,
                colors = ButtonDefaults.buttonColors(containerColor = CardElevated, contentColor = AccentCyan),
                border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.55f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
                Text(".bin / .face Dosyası Seç (Çoklu Seçim)", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
            }

            if (wf != null) {
                val selectedInstalled = WatchfaceMatchHelper.findInstalledById(wf.id, state.watchfaces)
                HorizontalDivider(color = BorderSubtle)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WatchfaceThumb(
                        id = wf.id,
                        name = wf.name,
                        binFile = null,
                        previewVersion = state.previewVersion,
                        width = 82.dp,
                        height = 200.dp,
                        active = true,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("✅ Seçili Tema", color = AccentEmerald, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        Text(wf.name, color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("ID: ${wf.id}", color = AccentCyan, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        Text(
                            "Boyut: ${wf.sizeBytes / 1024} KB" + if (wf.previewWidth > 0) " · ${wf.previewWidth}×${wf.previewHeight}" else "",
                            color = TextMuted,
                            fontSize = 12.sp,
                        )
                        if (selectedInstalled != null) {
                            AlreadyOnBandBadge(active = selectedInstalled.active)
                        }
                        Text("MD5: ${wf.md5Hex.take(16)}...", color = TextMuted, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Aynı ID bileklikte varsa silip yeniden yükle", color = TextMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = overwriteMode,
                        onCheckedChange = onToggleOverwrite,
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = AccentAmber),
                    )
                }

                Button(
                    onClick = onSendSelected,
                    enabled = up?.active != true,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF042015)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                ) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Bilekliğe Gönder & Aktif Tema Yap", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                }
            }

            if (up != null) {
                Surface(
                    color = CardElevated,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(up.stage, color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${up.percent}%" + if (up.speedKbps > 0f) " · ${"%.1f".format(up.speedKbps)} KB/s" else "",
                                color = AccentCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { up.percent / 100f },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(999.dp)),
                            color = AccentEmerald,
                            trackColor = BorderSubtle,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportWatchfacesDialog(
    state: BandUiState,
    selectedScope: ExportScope,
    onSelectScope: (ExportScope) -> Unit,
    onSaveZip: () -> Unit,
    onShareZip: () -> Unit,
    onDismiss: () -> Unit,
) {
    val libIds = remember(state.localLibrary) { state.localLibrary.map { it.id.trim() }.toSet() }
    val bandCount = state.watchfaces.size
    val bandWithBinCount = state.watchfaces.count { libIds.contains(it.id.trim()) }
    val libCount = state.localLibrary.size
    val exp = state.exportState

    val activeTotal = when (selectedScope) {
        ExportScope.ALL -> bandCount + libCount
        ExportScope.BAND_ONLY -> bandCount
        ExportScope.LIBRARY_ONLY -> libCount
    }
    val hasStockWithoutBin = (selectedScope == ExportScope.ALL || selectedScope == ExportScope.BAND_ONLY) &&
        bandCount > bandWithBinCount

    AlertDialog(
        onDismissRequest = { if (exp?.active != true) onDismiss() },
        containerColor = CardDark,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.FolderZip, contentDescription = null, tint = AccentEmerald)
                Column {
                    Text("Temaları ZIP Olarak Dışa Aktar", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("Her temanın önizleme resmi + katalog PNG dahil", color = AccentCyan, fontSize = 11.5.sp)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportScope.entries.forEach { scope ->
                    val countLabel = when (scope) {
                        ExportScope.ALL -> "$bandCount bileklik + $libCount kütüphane"
                        ExportScope.BAND_ONLY -> "$bandCount bileklik ($bandWithBinCount .bin yedeği)"
                        ExportScope.LIBRARY_ONLY -> "$libCount kütüphane (tümü .bin + PNG)"
                    }
                    val enabled = when (scope) {
                        ExportScope.ALL -> bandCount + libCount > 0
                        ExportScope.BAND_ONLY -> bandCount > 0
                        ExportScope.LIBRARY_ONLY -> libCount > 0
                    }
                    val selected = selectedScope == scope
                    Surface(
                        color = if (selected) AccentEmerald.copy(alpha = 0.16f) else CardElevated,
                        border = BorderStroke(1.dp, if (selected) AccentEmerald else BorderSubtle),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = enabled && exp?.active != true) { onSelectScope(scope) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    scope.label,
                                    color = if (enabled) TextPrimary else TextMuted,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                )
                                Text(
                                    countLabel,
                                    color = if (selected) AccentEmerald else TextMuted,
                                    fontSize = 11.sp,
                                )
                            }
                            if (selected) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = AccentEmerald, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                Surface(
                    color = CardElevated,
                    border = BorderStroke(1.dp, BorderSubtle),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("📦 ZIP İçeriği:", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                        Text("• Her tema için önizleme .png resmi ve .bin dosyası yan yana", color = TextMuted, fontSize = 11.sp)
                        Text("• onizleme_katalogu.png (tüm temaların toplu görseli)", color = TextMuted, fontSize = 11.sp)
                        Text("• index.html (çevrimdışı görsel galeri) + manifest.json", color = TextMuted, fontSize = 11.sp)
                    }
                }

                if (hasStockWithoutBin) {
                    Text(
                        "ℹ️ Bileklikte olup kütüphanede .bin dosyası bulunmayan fabrika/stok temaları önizleme resmi ve bilgileriyle pakete eklenir (Mi Band 10 Bluetooth yazılımı stok .bin çekmeye izin vermez).",
                        color = AccentAmber,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                    )
                }

                if (exp != null && exp.active) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(exp.stage, color = AccentCyan, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text("${exp.percent}%", color = AccentEmerald, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                        LinearProgressIndicator(
                            progress = { exp.percent / 100f },
                            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(999.dp)),
                            color = AccentEmerald,
                            trackColor = BorderSubtle,
                        )
                    }
                } else if (!exp?.lastSummary.isNullOrBlank()) {
                    Text(
                        exp!!.lastSummary!!,
                        color = if (exp.lastSummary!!.startsWith("❌")) AccentRose else AccentEmerald,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onSaveZip,
                        enabled = activeTotal > 0 && exp?.active != true,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF042015)),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("ZIP Kaydet", fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp, maxLines = 1)
                    }
                    Button(
                        onClick = onShareZip,
                        enabled = activeTotal > 0 && exp?.active != true,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF06131F)),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Paylaş", fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp, maxLines = 1)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = exp?.active != true) {
                Text("Kapat", color = TextMuted)
            }
        },
    )
}

@Composable
private fun EmptyHintCard(text: String) {
    Surface(
        color = CardDark,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, BorderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = text,
            color = TextMuted,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(14.dp),
        )
    }
}
