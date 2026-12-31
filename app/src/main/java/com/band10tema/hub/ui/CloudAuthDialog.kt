package com.band10tema.hub.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.band10tema.hub.bt.BandSessionManager
import com.band10tema.hub.bt.LogLevel
import com.band10tema.hub.cloud.CloudLoginResult
import com.band10tema.hub.cloud.CloudWearableDevice
import com.band10tema.hub.cloud.Send2FaResult
import com.band10tema.hub.cloud.XiaomiCloudAuthClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private enum class CloudStep { LOGIN, CAPTCHA, TWO_FA, WEBVIEW_2FA, RESULTS }

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CloudAuthDialog(
    selectedBandAddress: String,
    selectedBandName: String,
    onDismiss: () -> Unit,
    onKeySelected: (authKey: String, mac: String, connectNow: Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember {
        XiaomiCloudAuthClient(onLog = { msg -> BandSessionManager.log(msg, LogLevel.INFO) })
    }

    var step by remember { mutableStateOf(CloudStep.LOGIN) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    var captchaBytes by remember { mutableStateOf<ByteArray?>(null) }
    var captchaCode by remember { mutableStateOf("") }
    var captchaFor2FaSend by remember { mutableStateOf(false) }

    var available2FaFlags by remember { mutableStateOf(listOf(4, 8)) }
    var useSms2Fa by remember { mutableStateOf(true) }
    var twoFaCode by remember { mutableStateOf("") }
    var twoFaSentNote by remember { mutableStateOf("") }

    var webViewHandled by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageProgress by remember { mutableIntStateOf(0) }
    var currentUrl by remember { mutableStateOf("") }
    var webError by remember { mutableStateOf("") }

    var busy by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf("") }
    var logsCopiedNote by remember { mutableStateOf(false) }
    var foundDevices by remember { mutableStateOf<List<CloudWearableDevice>>(emptyList()) }

    val targetMacClean = selectedBandAddress.replace(":", "").uppercase(Locale.ROOT)
    val targetTail4 = Regex("([0-9A-Fa-f]{4})$").find(selectedBandName)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
        ?: targetMacClean.takeLast(4)

    fun matchesTarget(d: CloudWearableDevice): Boolean {
        val dm = d.mac.replace(":", "").uppercase(Locale.ROOT)
        if (targetMacClean.isNotEmpty() && dm == targetMacClean) return true
        if (targetTail4.length == 4 && dm.endsWith(targetTail4)) return true
        return false
    }

    fun copyRecentLogs() {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val lines = BandSessionManager.state.value.logs
            .takeLast(12)
            .joinToString("\n") { "[${it.timestamp}] ${it.message}" }
            .ifBlank { "Günlük kaydı yok." }
        cm.setPrimaryClip(ClipData.newPlainText("Band10Logs", lines))
        logsCopiedNote = true
    }

    fun collectMergedWebCookies(): String {
        val cm = CookieManager.getInstance()
        val acct = cm.getCookie("https://account.xiaomi.com").orEmpty()
        val hlth = cm.getCookie("https://hlth.io.mi.com").orEmpty()
        return listOf(acct, hlth).filter { it.isNotBlank() }.joinToString("; ")
    }

    fun handleResult(res: CloudLoginResult) {
        busy = false
        logsCopiedNote = false
        when (res) {
            is CloudLoginResult.Success -> {
                errorMsg = ""
                statusMsg = "${res.devices.size} cihaz anahtarı bulundu!"
                foundDevices = res.devices.sortedByDescending { matchesTarget(it) }
                step = CloudStep.RESULTS
            }
            is CloudLoginResult.Needs2Fa -> {
                errorMsg = ""
                statusMsg = res.message
                available2FaFlags = res.availableFlags.ifEmpty { listOf(4, 8) }
                useSms2Fa = (res.preferredFlag == 4) || (4 in available2FaFlags && 8 !in available2FaFlags)
                step = CloudStep.TWO_FA
            }
            is CloudLoginResult.NeedsCaptcha -> {
                errorMsg = ""
                captchaBytes = res.captchaImageBytes
                captchaCode = ""
                captchaFor2FaSend = res.isFor2FaSend
                statusMsg = res.message
                step = CloudStep.CAPTCHA
            }
            is CloudLoginResult.Error -> {
                errorMsg = res.message
            }
        }
    }

    fun finishFromWebView(finishUrl: String?) {
        if (webViewHandled || busy) return
        webViewHandled = true
        busy = true
        errorMsg = ""
        webError = ""
        val mergedCookies = collectMergedWebCookies()
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                client.completeFromWebView(finishUrl, mergedCookies)
            }
            if (r is CloudLoginResult.Error) {
                webViewHandled = false
                step = CloudStep.TWO_FA
            }
            handleResult(r)
        }
    }

    fun request2FaCode(sms: Boolean, captcha: String? = null) {
        useSms2Fa = sms
        busy = true
        errorMsg = ""
        twoFaSentNote = ""
        logsCopiedNote = false
        scope.launch {
            val res = withContext(Dispatchers.IO) { client.send2FaTicket(sms, captcha) }
            busy = false
            when (res) {
                is Send2FaResult.Success -> {
                    twoFaSentNote = res.message
                    captchaFor2FaSend = false
                    if (step == CloudStep.CAPTCHA) step = CloudStep.TWO_FA
                }
                is Send2FaResult.NeedsCaptcha -> {
                    captchaBytes = res.captchaImageBytes
                    captchaCode = ""
                    captchaFor2FaSend = true
                    statusMsg = res.message
                    step = CloudStep.CAPTCHA
                }
                is Send2FaResult.Error -> {
                    errorMsg = res.message
                    if (step == CloudStep.CAPTCHA) {
                        captchaFor2FaSend = false
                        step = CloudStep.TWO_FA
                    }
                }
            }
        }
    }

    // Dedicated FULL-SCREEN Dialog for WebView so hardware-accelerated WebView never renders
    // black inside Compose AlertDialog + verticalScroll on Android / Xiaomi HyperOS.
    if (step == CloudStep.WEBVIEW_2FA) {
        val startUrl = client.getNotificationUrl()
        val hostLabel = remember(currentUrl) {
            runCatching { Uri.parse(currentUrl).host }.getOrNull().takeIf { !it.isNullOrBlank() } ?: "account.xiaomi.com"
        }
        Dialog(
            onDismissRequest = { if (!busy) step = CloudStep.TWO_FA },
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
                    // Top bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CardDark)
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = { if (!busy) step = CloudStep.TWO_FA },
                            enabled = !busy,
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Geri", tint = TextPrimary)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Resmi Xiaomi Doğrulama",
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (pageProgress in 1..99) "Yükleniyor (%$pageProgress) · $hostLabel" else hostLabel,
                                color = TextMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = {
                                webError = ""
                                webViewRef?.reload()
                            },
                            enabled = !busy,
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Yenile", tint = AccentCyan)
                        }
                        Button(
                            onClick = { finishFromWebView(null) },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AccentEmerald,
                                contentColor = Color(0xFF042015),
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text("Tamamla", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    if (pageProgress in 1..99) {
                        LinearProgressIndicator(
                            progress = { pageProgress / 100f },
                            modifier = Modifier.fillMaxWidth().height(3.dp),
                            color = AccentCyan,
                            trackColor = BorderSubtle,
                        )
                    }

                    if (busy) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF0E2524))
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = AccentEmerald,
                                strokeWidth = 2.dp,
                            )
                            Text(
                                "Doğrulama alındı, AuthKey çekiliyor...",
                                color = AccentEmerald,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    if (webError.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(AccentRose.copy(alpha = 0.16f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                webError,
                                color = AccentRose,
                                fontSize = 11.5.sp,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                webError = ""
                                if (startUrl.isNotBlank()) webViewRef?.loadUrl(startUrl) else webViewRef?.reload()
                            }) {
                                Text("Tekrar", color = AccentCyan, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    AndroidView(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(Color.White),
                        factory = { viewCtx ->
                            WebView(viewCtx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                setBackgroundColor(android.graphics.Color.WHITE)
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = true
                                settings.javaScriptCanOpenWindowsAutomatically = true
                                settings.userAgentString = XiaomiCloudAuthClient.UA_WEBVIEW

                                val cm = CookieManager.getInstance()
                                cm.setAcceptCookie(true)
                                cm.setAcceptThirdPartyCookies(this, true)
                                client.getCookiesSnapshot().forEach { (k, v) ->
                                    cm.setCookie("https://account.xiaomi.com", "$k=$v; Path=/; Domain=.xiaomi.com")
                                    cm.setCookie("https://xiaomi.com", "$k=$v; Path=/; Domain=.xiaomi.com")
                                }
                                cm.flush()

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        pageProgress = newProgress
                                    }
                                }

                                webViewClient = object : WebViewClient() {
                                    private fun isCompletionUrl(urlStr: String): Boolean {
                                        return urlStr.contains("identity/result/check") ||
                                            urlStr.contains("serviceLoginAuth2/end") ||
                                            urlStr.contains("sts.hlth.io.mi.com") ||
                                            urlStr.contains("sts.api.io.mi.com")
                                    }

                                    private fun tryIntercept(urlStr: String): Boolean {
                                        if (webViewHandled) return true
                                        if (!isCompletionUrl(urlStr)) return false
                                        finishFromWebView(urlStr)
                                        return true
                                    }

                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): Boolean {
                                        val u = request?.url?.toString().orEmpty()
                                        return if (u.isNotBlank()) tryIntercept(u) else false
                                    }

                                    @Deprecated("Deprecated in Java")
                                    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                                        return if (!url.isNullOrBlank()) tryIntercept(url) else false
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        if (!url.isNullOrBlank()) {
                                            currentUrl = url
                                            webError = ""
                                            tryIntercept(url)
                                        }
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        pageProgress = 100
                                        if (!url.isNullOrBlank()) currentUrl = url
                                        val cookies = CookieManager.getInstance()
                                            .getCookie("https://account.xiaomi.com").orEmpty()
                                        if (!webViewHandled &&
                                            cookies.contains("passToken=") &&
                                            !url.orEmpty().contains("/identity/authStart") &&
                                            !url.orEmpty().contains("/identity/auth/")
                                        ) {
                                            finishFromWebView(null)
                                        }
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?,
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            webError = "Sayfa yüklenemedi: ${error?.description ?: "ağ hatası"}"
                                        }
                                    }
                                }

                                webViewRef = this
                                if (startUrl.isNotBlank()) {
                                    currentUrl = startUrl
                                    loadUrl(startUrl)
                                } else {
                                    webError = "Xiaomi doğrulama adresi bulunamadı."
                                }
                            }
                        },
                        onRelease = { wv ->
                            if (webViewRef === wv) webViewRef = null
                            wv.stopLoading()
                            wv.destroy()
                        },
                    )
                }
            }
        }
        return
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = CardDark,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = AccentCyan)
                Spacer(Modifier.width(8.dp))
                Text("Xiaomi Hesabıyla AuthKey Al", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.5.sp)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (step) {
                    CloudStep.LOGIN -> {
                        Text(
                            "Mi Fitness'e bağlı Xiaomi hesabınla giriş yap; 32 haneli Band 10 AuthKey otomatik çekilir.",
                            color = TextMuted,
                            fontSize = 12.sp,
                        )
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            label = { Text("E-posta / Telefon / Xiaomi ID") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentCyan,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Xiaomi Şifresi") },
                            singleLine = true,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(
                                        if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = "Göster/Gizle",
                                        tint = TextMuted,
                                    )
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
                        Text(
                            "🔒 Şifreniz hiçbir yere kaydedilmez veya loglanmaz; yalnızca doğrudan Xiaomi sunucusuna (HTTPS) gönderilir.",
                            color = AccentEmerald,
                            fontSize = 11.sp,
                        )
                    }

                    CloudStep.CAPTCHA -> {
                        Text(statusMsg, color = AccentAmber, fontSize = 12.5.sp)
                        val bytes = captchaBytes
                        val bmp = remember(bytes) {
                            bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
                        }
                        if (bmp != null) {
                            Surface(color = Color.White, shape = RoundedCornerShape(10.dp)) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = "Xiaomi güvenlik görseli",
                                    modifier = Modifier.fillMaxWidth().height(72.dp).padding(6.dp),
                                )
                            }
                        }
                        OutlinedTextField(
                            value = captchaCode,
                            onValueChange = { captchaCode = it },
                            label = { Text("Görseldeki kodu yaz") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentCyan,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    CloudStep.TWO_FA -> {
                        Text(statusMsg, color = TextMuted, fontSize = 12.5.sp)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val emailSelected = !useSms2Fa
                            val smsSelected = useSms2Fa
                            if (emailSelected) {
                                Button(
                                    onClick = { request2FaCode(false) },
                                    enabled = !busy,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AccentCyan,
                                        contentColor = Color(0xFF06131F),
                                    ),
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                ) { Text("📧 E-posta", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                            } else {
                                OutlinedButton(
                                    onClick = { request2FaCode(false) },
                                    enabled = !busy,
                                    border = BorderStroke(1.dp, BorderSubtle),
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                ) { Text("📧 E-posta", fontSize = 12.sp, color = TextMuted) }
                            }

                            if (smsSelected) {
                                Button(
                                    onClick = { request2FaCode(true) },
                                    enabled = !busy,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AccentCyan,
                                        contentColor = Color(0xFF06131F),
                                    ),
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                ) { Text("📱 SMS", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                            } else {
                                OutlinedButton(
                                    onClick = { request2FaCode(true) },
                                    enabled = !busy,
                                    border = BorderStroke(1.dp, BorderSubtle),
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                ) { Text("📱 SMS", fontSize = 12.sp, color = TextMuted) }
                            }
                        }
                        if (twoFaSentNote.isNotBlank()) {
                            Text("✅ $twoFaSentNote", color = AccentEmerald, fontSize = 11.5.sp)
                        }
                        OutlinedTextField(
                            value = twoFaCode,
                            onValueChange = { twoFaCode = it },
                            label = { Text("6 haneli doğrulama kodu") },
                            singleLine = true,
                            trailingIcon = {
                                IconButton(onClick = {
                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val raw = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                    val digits = Regex("\\d{4,8}").find(raw)?.value ?: raw.trim()
                                    if (digits.isNotBlank()) twoFaCode = digits
                                }) {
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
                        if (client.getNotificationUrl().isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    errorMsg = ""
                                    webError = ""
                                    pageProgress = 0
                                    currentUrl = client.getNotificationUrl()
                                    webViewHandled = false
                                    step = CloudStep.WEBVIEW_2FA
                                },
                                enabled = !busy,
                                border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.55f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentCyan),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Resmi Xiaomi Sayfasında Doğrula", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    CloudStep.RESULTS -> {
                        Text(statusMsg, color = AccentEmerald, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                        foundDevices.forEach { dev ->
                            val isMatch = matchesTarget(dev)
                            Surface(
                                color = if (isMatch) Color(0xFF0E2524) else CardElevated,
                                border = BorderStroke(1.dp, if (isMatch) AccentEmerald else BorderSubtle),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (isMatch) {
                                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = AccentEmerald, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                        }
                                        Text(
                                            dev.name + if (isMatch) " (Eşleşti)" else "",
                                            color = if (isMatch) AccentEmerald else TextPrimary,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (dev.mac.isNotBlank() || dev.model.isNotBlank()) {
                                        Text("${dev.model} · ${dev.mac} · ${dev.region}", color = TextMuted, fontSize = 10.5.sp)
                                    }
                                    Text(
                                        dev.authKey,
                                        color = AccentCyan,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                                        OutlinedButton(
                                            onClick = { onKeySelected(dev.authKey, dev.mac, false) },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.weight(1f),
                                        ) { Text("Sadece Doldur", fontSize = 11.5.sp) }
                                        Button(
                                            onClick = { onKeySelected(dev.authKey, dev.mac, true) },
                                            colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF042015)),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.weight(1f),
                                        ) { Text("Seç ve Bağlan", fontSize = 11.5.sp, fontWeight = FontWeight.Bold) }
                                    }
                                }
                            }
                        }
                    }

                    CloudStep.WEBVIEW_2FA -> Unit
                }

                if (busy) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = AccentCyan, strokeWidth = 2.dp)
                        Text("Xiaomi bulutu ile iletişim kuruluyor...", color = TextMuted, fontSize = 12.sp)
                    }
                }
                if (errorMsg.isNotBlank()) {
                    Surface(
                        color = AccentRose.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, AccentRose.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(errorMsg, color = AccentRose, fontSize = 12.sp)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(
                                    onClick = { copyRecentLogs() },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.ContentCopy,
                                        contentDescription = null,
                                        tint = AccentCyan,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        if (logsCopiedNote) "Kopyalandı" else "Log Kopyala",
                                        color = AccentCyan,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (step) {
                CloudStep.LOGIN -> Button(
                    onClick = {
                        busy = true
                        errorMsg = ""
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { client.startLogin(username, password) }
                            handleResult(r)
                        }
                    },
                    enabled = !busy && username.isNotBlank() && password.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF06131F)),
                ) { Text("Giriş Yap & Çek", fontWeight = FontWeight.Bold) }

                CloudStep.CAPTCHA -> Button(
                    onClick = {
                        if (captchaFor2FaSend) {
                            request2FaCode(useSms2Fa, captchaCode)
                        } else {
                            busy = true
                            errorMsg = ""
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { client.startLogin(username, password, captchaCode) }
                                handleResult(r)
                            }
                        }
                    },
                    enabled = !busy && captchaCode.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF06131F)),
                ) { Text("Kodu Gönder", fontWeight = FontWeight.Bold) }

                CloudStep.TWO_FA -> Button(
                    onClick = {
                        busy = true
                        errorMsg = ""
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { client.verify2FaCode(useSms2Fa, twoFaCode) }
                            handleResult(r)
                        }
                    },
                    enabled = !busy && twoFaCode.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF042015)),
                ) { Text("Doğrula & Al", fontWeight = FontWeight.Bold) }

                CloudStep.RESULTS, CloudStep.WEBVIEW_2FA -> Spacer(Modifier.height(0.dp))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("Kapat", color = TextMuted) }
        },
    )
}
