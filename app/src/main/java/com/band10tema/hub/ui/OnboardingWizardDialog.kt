package com.band10tema.hub.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.band10tema.hub.BondedBand
import com.band10tema.hub.bt.BandUiState
import com.band10tema.hub.bt.ConnectionState
import com.band10tema.hub.bt.LogLevel
import com.band10tema.hub.bt.SetupWizardLogic

/**
 * Full-screen 6-step guided setup & connection wizard for new and existing users.
 * Every step reads live Android system state so returning from Settings automatically
 * turns each check green.
 */
@Composable
fun OnboardingWizardDialog(
    state: BandUiState,
    bondedDevices: List<BondedBand>,
    hasBtPermission: Boolean,
    selectedAddr: String,
    authKeyText: String,
    onSelectDevice: (BondedBand) -> Unit,
    onAuthKeyChange: (String) -> Unit,
    onRequestPermissions: () -> Unit,
    onRefreshDevices: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onRequestIgnoreBatteryOpt: () -> Unit,
    onOpenCloudAuth: () -> Unit,
    onRequestCompanion: (String) -> Unit,
    onOpenPackageSettings: (String) -> Unit,
    onArmSniper: (String, String) -> Unit,
    onConnect: (String, String) -> Unit,
    onDisconnect: () -> Unit,
    onMarkCompleted: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val hasValidKey = authKeyText.trim().length >= 32
    val isConnected = state.connectionState == ConnectionState.CONNECTED
    val isBusy = state.connectionState == ConnectionState.CONNECTING ||
        state.connectionState == ConnectionState.AUTHENTICATING ||
        state.connectionState == ConnectionState.RECLAIMING

    var step by remember {
        mutableIntStateOf(
            SetupWizardLogic.computeRecommendedStep(
                hasBtPerm = hasBtPermission,
                btEnabled = state.isBluetoothEnabled,
                hasSelectedDevice = selectedAddr.isNotBlank(),
                hasValidAuthKey = hasValidKey,
                companionAssociated = state.companionAssociated,
                hasMiFitnessInstalled = state.installedMiFitnessPackages.isNotEmpty(),
                isConnected = isConnected,
            )
        )
    }

    LaunchedEffect(isConnected) {
        if (isConnected) {
            step = 5
            onMarkCompleted()
        }
    }

    val totalSteps = 6
    val stepTitles = listOf(
        "İzinler & Pil",
        "Bilekliğini Seç",
        "AuthKey Al",
        "Eşlikçi Yetkisi",
        "Mi Fitness Ayarı",
        "Bağlan & Bitir",
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = BgDeep,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CardDark)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Explore, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("Adım Adım Bağlantı Sihirbazı", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp)
                                Text("Adım ${step + 1} / $totalSteps · ${stepTitles[step]}", color = AccentCyan, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        TextButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = null, tint = TextMuted, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("Kapat", color = TextMuted, fontSize = 12.sp)
                        }
                    }

                    LinearProgressIndicator(
                        progress = { (step + 1).toFloat() / totalSteps.toFloat() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = if (isConnected) AccentEmerald else AccentCyan,
                        trackColor = BorderSubtle,
                    )

                    // Tappable step dots
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        repeat(totalSteps) { idx ->
                            val isCurrent = idx == step
                            val isDone = when (idx) {
                                0 -> hasBtPermission && state.isBluetoothEnabled && state.isBatteryOptIgnored
                                1 -> selectedAddr.isNotBlank()
                                2 -> hasValidKey
                                3 -> state.companionAssociated
                                4 -> state.installedMiFitnessPackages.isEmpty() || idx < step
                                5 -> isConnected
                                else -> false
                            }
                            Surface(
                                color = when {
                                    isCurrent -> AccentCyan
                                    isDone -> AccentEmerald.copy(alpha = 0.25f)
                                    else -> CardElevated
                                },
                                border = BorderStroke(
                                    1.dp,
                                    when {
                                        isCurrent -> AccentCyan
                                        isDone -> AccentEmerald
                                        else -> BorderSubtle
                                    }
                                ),
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable { step = idx },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        if (isDone && !isCurrent) "✓" else "${idx + 1}",
                                        color = when {
                                            isCurrent -> Color(0xFF06131F)
                                            isDone -> AccentEmerald
                                            else -> TextMuted
                                        },
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                    )
                                }
                            }
                        }
                    }
                }

                // Body
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (step) {
                        0 -> WizardStepPermissions(
                            hasBtPermission = hasBtPermission,
                            btEnabled = state.isBluetoothEnabled,
                            batteryIgnored = state.isBatteryOptIgnored,
                            onRequestPermissions = onRequestPermissions,
                            onOpenBluetoothSettings = onOpenBluetoothSettings,
                            onRequestIgnoreBatteryOpt = onRequestIgnoreBatteryOpt,
                        )
                        1 -> WizardStepSelectDevice(
                            bondedDevices = bondedDevices,
                            selectedAddr = selectedAddr,
                            onSelectDevice = onSelectDevice,
                            onOpenBluetoothSettings = onOpenBluetoothSettings,
                            onRefreshDevices = onRefreshDevices,
                        )
                        2 -> WizardStepAuthKey(
                            authKeyText = authKeyText,
                            hasValidKey = hasValidKey,
                            onAuthKeyChange = onAuthKeyChange,
                            onOpenCloudAuth = onOpenCloudAuth,
                            onPaste = {
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val clip = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
                                if (clip.isNotBlank()) onAuthKeyChange(clip)
                            },
                        )
                        3 -> WizardStepCompanion(
                            selectedAddr = selectedAddr,
                            companionAssociated = state.companionAssociated,
                            onRequestCompanion = onRequestCompanion,
                        )
                        4 -> WizardStepMiFitness(
                            installedPackages = state.installedMiFitnessPackages,
                            onOpenPackageSettings = onOpenPackageSettings,
                        )
                        5 -> WizardStepConnect(
                            state = state,
                            selectedAddr = selectedAddr,
                            authKeyText = authKeyText,
                            hasValidKey = hasValidKey,
                            isConnected = isConnected,
                            isBusy = isBusy,
                            onArmSniper = { onArmSniper(selectedAddr, authKeyText) },
                            onConnect = { onConnect(selectedAddr, authKeyText) },
                            onDisconnect = onDisconnect,
                            onOpenBluetoothSettings = onOpenBluetoothSettings,
                            onBackToMiFitness = { step = 4 },
                            onFinish = {
                                onMarkCompleted()
                                onDismiss()
                            },
                        )
                    }
                }

                // Footer navigation bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CardDark)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (step > 0) {
                        OutlinedButton(
                            onClick = { step-- },
                            border = BorderStroke(1.dp, BorderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(46.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Geri", fontWeight = FontWeight.Bold)
                        }
                    } else {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f).height(46.dp),
                        ) {
                            Text("Sonra Yap", color = TextMuted)
                        }
                    }

                    if (step < totalSteps - 1) {
                        Button(
                            onClick = { step++ },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF06131F)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1.4f).height(46.dp),
                        ) {
                            Text("İleri", fontWeight = FontWeight.ExtraBold)
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    } else {
                        Button(
                            onClick = {
                                if (isConnected) {
                                    onMarkCompleted()
                                    onDismiss()
                                } else if (selectedAddr.isNotBlank() && hasValidKey) {
                                    onArmSniper(selectedAddr, authKeyText)
                                }
                            },
                            enabled = isConnected || (selectedAddr.isNotBlank() && hasValidKey),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isConnected) AccentEmerald else AccentAmber,
                                contentColor = Color(0xFF06131F),
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1.4f).height(46.dp),
                        ) {
                            Text(
                                if (isConnected) "⌚ Temalarıma Geç" else "🎯 Pusuyla Bağlan",
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WizardCheckCard(
    title: String,
    desc: String,
    ok: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = if (ok) Color(0xFF0E2524) else CardDark),
        border = BorderStroke(1.dp, if (ok) AccentEmerald.copy(alpha = 0.6f) else BorderSubtle),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = if (ok) AccentEmerald else AccentAmber,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(title, color = if (ok) AccentEmerald else TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            Text(desc, color = TextMuted, fontSize = 12.sp, lineHeight = 17.sp)
            if (!ok) {
                Button(
                    onClick = onAction,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF06131F)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(actionLabel, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                }
            }
        }
    }
}

@Composable
private fun WizardStepPermissions(
    hasBtPermission: Boolean,
    btEnabled: Boolean,
    batteryIgnored: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onRequestIgnoreBatteryOpt: () -> Unit,
) {
    Text("1️⃣ Temel İzinler ve Pil Hazırlığı", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
    Text("Uygulamanın bilekliğinle kesintisiz konuşabilmesi için aşağıdaki 3 ayarı hazır hale getir.", color = TextMuted, fontSize = 12.5.sp)

    WizardCheckCard(
        title = if (hasBtPermission) "Bluetooth & Bildirim İzni Verildi" else "Bluetooth & Bildirim İzni Gerekli",
        desc = "Mi Band 10'u görmek ve arka planda bağlantıyı canlı tutmak için Bluetooth ve bildirim izni şarttır.",
        ok = hasBtPermission,
        actionLabel = "İzinleri Onayla",
        onAction = onRequestPermissions,
    )
    WizardCheckCard(
        title = if (btEnabled) "Bluetooth Açık" else "Bluetooth Kapalı",
        desc = "Bilekliğe bağlanabilmek için telefonun Bluetooth'u açık olmalıdır.",
        ok = btEnabled,
        actionLabel = "Bluetooth Ayarlarını Aç",
        onAction = onOpenBluetoothSettings,
    )
    WizardCheckCard(
        title = if (batteryIgnored) "Pil Koruması Kapatıldı" else "Pil Koruması Açık (Önerilir: Kapat)",
        desc = "Telefonun tema yüklerken uygulamayı uyutmaması için pil kısıtlamasını kaldırman önerilir.",
        ok = batteryIgnored,
        actionLabel = "Pil Korumasını Kapat",
        onAction = onRequestIgnoreBatteryOpt,
    )
}

@Composable
private fun WizardStepSelectDevice(
    bondedDevices: List<BondedBand>,
    selectedAddr: String,
    onSelectDevice: (BondedBand) -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onRefreshDevices: () -> Unit,
) {
    Text("2️⃣ Mi Band 10 Bilekliğini Seç", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
    Text("Eşleşmiş cihazlar arasından bilekliğine dokun. Listede yoksa önce Bluetooth ayarlarından eşleştir.", color = TextMuted, fontSize = 12.5.sp)

    if (bondedDevices.isEmpty()) {
        Surface(
            color = CardDark,
            border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.5f)),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Eşleşmiş cihaz bulunamadı", color = AccentAmber, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(
                    "Bilekliğin henüz telefona eşleşmediyse önce Mi Fitness ile bir kez eşleştir (veya telefonun Bluetooth ayarlarından eşle), sonra 'Listeyi Yenile'ye bas.",
                    color = TextMuted,
                    fontSize = 12.sp,
                )
            }
        }
    } else {
        bondedDevices.forEach { dev ->
            val isSelected = dev.address.equals(selectedAddr, ignoreCase = true)
            Card(
                colors = CardDefaults.cardColors(containerColor = if (isSelected) Color(0xFF0E2524) else CardDark),
                border = BorderStroke(if (isSelected) 2.dp else 1.dp, if (isSelected) AccentEmerald else if (dev.isBand10) AccentCyan.copy(alpha = 0.55f) else BorderSubtle),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectDevice(dev) },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Watch, contentDescription = null, tint = if (isSelected) AccentEmerald else AccentCyan)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(dev.name, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (dev.isBand10) {
                                    Surface(color = AccentCyan.copy(alpha = 0.2f), shape = RoundedCornerShape(6.dp)) {
                                        Text("Önerilen", color = AccentCyan, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                                    }
                                }
                            }
                            Text(dev.address, color = TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                    if (isSelected) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = AccentEmerald)
                    }
                }
            }
        }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = onOpenBluetoothSettings,
            border = BorderStroke(1.dp, BorderSubtle),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("BT Ayarları", fontSize = 12.sp)
        }
        OutlinedButton(
            onClick = onRefreshDevices,
            border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.55f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentCyan),
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Listeyi Yenile", fontSize = 12.sp)
        }
    }
}

@Composable
private fun WizardStepAuthKey(
    authKeyText: String,
    hasValidKey: Boolean,
    onAuthKeyChange: (String) -> Unit,
    onOpenCloudAuth: () -> Unit,
    onPaste: () -> Unit,
) {
    Text("3️⃣ Şifreleme Anahtarı (AuthKey)", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
    Text(
        "Mi Band 10 güvenli bağlantı için 32 karakterlik bir AuthKey ister. Xiaomi hesabınla tek seferde otomatik alabilirsin — şifren kaydedilmez.",
        color = TextMuted,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
    )

    if (hasValidKey) {
        Surface(
            color = Color(0xFF0E2524),
            border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.6f)),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = AccentEmerald)
                Spacer(Modifier.width(8.dp))
                Text("32 haneli AuthKey hazır! İleri'ye geçebilirsin.", color = AccentEmerald, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
            }
        }
    }

    Button(
        onClick = onOpenCloudAuth,
        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF06131F)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().height(50.dp),
    ) {
        Text("☁️ Xiaomi Hesabıyla Otomatik AuthKey Al", fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
    }

    Text("Zaten elinde varsa aşağıya yapıştır:", color = TextMuted, fontSize = 11.5.sp, modifier = Modifier.padding(top = 4.dp))
    OutlinedTextField(
        value = authKeyText,
        onValueChange = onAuthKeyChange,
        label = { Text("AuthKey (32 hex karakter)") },
        singleLine = true,
        trailingIcon = {
            IconButton(onClick = onPaste) {
                Icon(Icons.Rounded.ContentPaste, contentDescription = "Yapıştır", tint = AccentCyan)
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
}

@Composable
private fun WizardStepCompanion(
    selectedAddr: String,
    companionAssociated: Boolean,
    onRequestCompanion: (String) -> Unit,
) {
    Text("4️⃣ Resmi Eşlikçi Yetkisi", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
    Text(
        "Bu resmi Android onayı, uygulamamıza Mi Fitness ile aynı işletim sistemi önceliğini verir ve bileklik göründüğü anda bağlantıyı yakalamasını sağlar.",
        color = TextMuted,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
    )

    WizardCheckCard(
        title = if (companionAssociated) "Resmi Eşlikçi Aktif!" else "Resmi Eşlikçi Yetkisini Onayla",
        desc = if (companionAssociated) {
            "Uygulama artık Band 10 için resmi eşlikçi saat uygulaması olarak kayıtlı."
        } else {
            "Açılacak sistem penceresinde 'İzin ver' diyerek onayla. Telefonun desteklemiyorsa bu adımı geçebilirsin."
        },
        ok = companionAssociated,
        actionLabel = "🏅 Resmi Eşlikçi Yetkisi Al",
        onAction = { onRequestCompanion(selectedAddr) },
    )
}

@Composable
private fun WizardStepMiFitness(
    installedPackages: List<String>,
    onOpenPackageSettings: (String) -> Unit,
) {
    Text("5️⃣ Mi Fitness Hattını Serbest Bırak", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)

    if (installedPackages.isEmpty()) {
        Surface(
            color = Color(0xFF0E2524),
            border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.6f)),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = AccentEmerald)
                Spacer(Modifier.width(10.dp))
                Text(
                    "Çakışan Mi Fitness uygulaması bulunamadı — doğrudan bağlanabilirsin!",
                    color = AccentEmerald,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                )
            }
        }
        return
    }

    Text(
        "Mi Band 10 aynı anda yalnızca 1 uygulamaya bağlanır. Tema yüklerken Mi Fitness'in hattı tutmaması için bu 3 adımı yap (verilerin silinmez, işin bitince izni geri açabilirsin):",
        color = TextMuted,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
    )

    Card(
        colors = CardDefaults.cardColors(containerColor = CardDark),
        border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("1. Aşağıdaki düğmeden uygulama ayarını aç", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text("2. İzinler → Yakındaki cihazlar → İzin verme", color = AccentAmber, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text("3. Geri dönüp Durdurmaya zorla düğmesine bas", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }

    installedPackages.forEach { pkg ->
        val label = when (pkg) {
            "com.xiaomi.wearable" -> "Mi Fitness (wearable)"
            "com.mi.health" -> "Mi Sağlık (mi.health)"
            "com.xiaomi.hm.health" -> "Zepp Life (hm.health)"
            else -> pkg
        }
        Button(
            onClick = { onOpenPackageSettings(pkg) },
            colors = ButtonDefaults.buttonColors(containerColor = AccentAmber, contentColor = Color(0xFF1A1002)),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            Text("⚡ Ayarı Aç · $label", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
        }
    }
}

@Composable
private fun WizardStepConnect(
    state: BandUiState,
    selectedAddr: String,
    authKeyText: String,
    hasValidKey: Boolean,
    isConnected: Boolean,
    isBusy: Boolean,
    onArmSniper: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onBackToMiFitness: () -> Unit,
    onFinish: () -> Unit,
) {
    Text("6️⃣ Bağlan ve Kullanmaya Başla", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)

    when {
        isConnected -> {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF0E2524)),
                border = BorderStroke(1.5.dp, AccentEmerald),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = AccentEmerald, modifier = Modifier.size(44.dp))
                    Text("🎉 Mi Band 10 Bağlandı! (${state.protocolVersion})", color = AccentEmerald, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                    Text("${state.watchfaces.size} yüklü tema bulundu. Artık tüm temaları resimleriyle görebilir ve yenilerini gönderebilirsin.", color = TextPrimary, fontSize = 12.5.sp)
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = onFinish,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF042015)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Text("⌚ Temalarıma Geç", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                    }
                }
            }
        }

        isBusy || state.sniperArmed -> {
            Card(
                colors = CardDefaults.cardColors(containerColor = CardDark),
                border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.55f)),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), color = AccentCyan, strokeWidth = 2.5.dp)
                        Text(state.statusText, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    Surface(
                        color = AccentEmerald.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "🎯 Pusu aktif! 10 sn içinde bağlanmazsa BT Ayarları'ndan Bluetooth'u kapatıp 3 sn sonra aç (veya bilekliği yeniden başlat) — açıldığı anda otomatik bağlanacak.",
                            color = AccentEmerald,
                            fontSize = 11.5.sp,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                    state.logs.take(4).forEach { entry ->
                        val c = when (entry.level) {
                            LogLevel.OK -> AccentEmerald
                            LogLevel.WARN -> AccentAmber
                            LogLevel.ERROR -> AccentRose
                            LogLevel.INFO -> TextMuted
                        }
                        Text("[${entry.timestamp}] ${entry.message}", color = c, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onOpenBluetoothSettings,
                            border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.55f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentCyan),
                            modifier = Modifier.weight(1f),
                        ) { Text("📶 BT Ayarları", fontSize = 12.sp) }
                        OutlinedButton(
                            onClick = onDisconnect,
                            border = BorderStroke(1.dp, AccentRose.copy(alpha = 0.55f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentRose),
                            modifier = Modifier.weight(1f),
                        ) { Text("İptal", fontSize = 12.sp) }
                    }
                }
            }
        }

        else -> {
            Text(
                "Her şey hazır! Önerilen 'Hat Kapma Pususu' ile bağlanarak Mi Fitness'ten önce hattı yakala.",
                color = TextMuted,
                fontSize = 12.5.sp,
            )
            Button(
                onClick = onArmSniper,
                enabled = selectedAddr.isNotBlank() && hasValidKey,
                colors = ButtonDefaults.buttonColors(containerColor = AccentAmber, contentColor = Color(0xFF1A1002)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) {
                Text("🎯 Hat Kapma Pususuyla Bağlan (Önerilen)", fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
            }
            OutlinedButton(
                onClick = onConnect,
                enabled = selectedAddr.isNotBlank() && hasValidKey,
                border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.6f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentCyan),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(46.dp),
            ) {
                Text("Normal Bağlan", fontWeight = FontWeight.Bold)
            }
            if (state.connectionState == ConnectionState.ERROR) {
                Surface(
                    color = AccentRose.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, AccentRose.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(state.statusText, color = AccentRose, fontSize = 12.sp)
                        TextButton(onClick = onBackToMiFitness, contentPadding = PaddingValues(0.dp)) {
                            Text("← Adım 5'e Dön (Mi Fitness Kontrol)", color = AccentAmber, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
