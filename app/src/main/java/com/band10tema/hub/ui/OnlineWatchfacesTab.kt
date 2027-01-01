package com.band10tema.hub.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.band10tema.hub.bt.BandSessionManager
import com.band10tema.hub.bt.BandUiState
import com.band10tema.hub.bt.ConnectionState
import com.band10tema.hub.bt.LogLevel
import com.band10tema.hub.bt.WatchfaceMatchHelper
import com.band10tema.hub.bt.WatchfacePreviewStore
import com.band10tema.hub.cloud.AmazfitDownloadOption
import com.band10tema.hub.cloud.AmazfitFilter
import com.band10tema.hub.cloud.AmazfitPageItem
import com.band10tema.hub.cloud.AmazfitPagePayload
import com.band10tema.hub.cloud.OnlineCatalogTheme
import com.band10tema.hub.cloud.OnlineSourceTab
import com.band10tema.hub.cloud.OnlineWatchfaceClient
import com.band10tema.hub.protocol.ParsedWatchface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun OnlineWatchfacesFullScreen(
    state: BandUiState,
    overwriteMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var sourceTab by remember { mutableStateOf(OnlineSourceTab.AMAZFIT_WEB) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("Tümü") }

    var ghThemes by remember { mutableStateOf<List<OnlineCatalogTheme>>(emptyList()) }
    var ghLoading by remember { mutableStateOf(false) }
    var ghError by remember { mutableStateOf<String?>(null) }

    var directUrlText by remember { mutableStateOf("") }
    var directBusy by remember { mutableStateOf(false) }
    var directPct by remember { mutableIntStateOf(0) }
    var directStatus by remember { mutableStateOf<String?>(null) }
    var directIsErr by remember { mutableStateOf(false) }

    // Amazfit WebView download interceptor state
    var webDownloading by remember { mutableStateOf(false) }
    var webDownloadPct by remember { mutableIntStateOf(0) }
    var webDownloadLabel by remember { mutableStateOf("") }
    var importedFromWebWf by remember { mutableStateOf<ParsedWatchface?>(null) }

    var selectedTheme by remember { mutableStateOf<OnlineCatalogTheme?>(null) }
    val importedByUrl = remember { mutableStateMapOf<String, String>() }

    fun loadGithubCommunity() {
        scope.launch {
            ghLoading = true
            ghError = null
            val res = withContext(Dispatchers.IO) { OnlineWatchfaceClient.fetchGithubCommunityThemes() }
            res.onSuccess { list -> ghThemes = list }
                .onFailure { err -> ghError = "Temalar alınamadı: ${err.message}" }
            ghLoading = false
        }
    }

    LaunchedEffect(sourceTab) {
        if (sourceTab == OnlineSourceTab.GITHUB_COMMUNITY && ghThemes.isEmpty() && !ghLoading) {
            loadGithubCommunity()
        }
    }

    fun interceptAmazfitDownload(
        downloadUrl: String,
        contentDisposition: String?,
        mimeType: String?,
        userAgent: String?,
        referer: String?,
    ) {
        if (webDownloading) return
        scope.launch {
            webDownloading = true
            webDownloadPct = 5
            val guessed = URLUtil.guessFileName(downloadUrl, contentDisposition, mimeType)
                .ifBlank { downloadUrl.substringBefore('?').substringAfterLast('/').ifBlank { "amazfit_tema.bin" } }
            val fileName = if (guessed.endsWith(".bin", true) || guessed.endsWith(".face", true)) guessed else "$guessed.bin"
            webDownloadLabel = "İndiriliyor: $fileName"

            val cookies = try {
                CookieManager.getInstance().getCookie(downloadUrl)
                    ?: CookieManager.getInstance().getCookie("https://amazfitwatchfaces.com")
            } catch (_: Exception) {
                null
            }

            val dl = withContext(Dispatchers.IO) {
                OnlineWatchfaceClient.downloadBinary(
                    url = downloadUrl,
                    onProgress = { pct -> webDownloadPct = pct },
                    cookieHeader = cookies,
                    refererUrl = referer ?: OnlineWatchfaceClient.AMAZFIT_BAND10_WEB_URL,
                    customUserAgent = userAgent,
                )
            }
            if (dl.isFailure) {
                val msg = "❌ İndirme başarısız: ${dl.exceptionOrNull()?.message}"
                BandSessionManager.log(msg, LogLevel.ERROR)
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                webDownloading = false
                return@launch
            }
            val imp = withContext(Dispatchers.IO) {
                BandSessionManager.importWatchfaceToLibrary(ctx, dl.getOrThrow(), fileName)
            }
            webDownloading = false
            if (imp.isFailure) {
                val msg = "❌ Geçersiz Mi Band 10 teması: ${imp.exceptionOrNull()?.message}"
                BandSessionManager.log(msg, LogLevel.ERROR)
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                return@launch
            }
            val wf = imp.getOrThrow()
            importedFromWebWf = wf
            Toast.makeText(ctx, "✅ Kütüphaneye eklendi: ${wf.name}", Toast.LENGTH_SHORT).show()
        }
    }

    val categories = remember(ghThemes) {
        listOf("Tümü") + ghThemes.map { it.category }.distinct().filter { it.isNotBlank() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Live band upload progress bar if currently flashing
        val up = state.uploadState
        if (up != null && up.active) {
            Surface(
                color = CardElevated,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            "⌚ ${up.watchfaceName.ifBlank { up.stage }}",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "${up.percent}%" + if (up.speedKbps > 0f) " · ${"%.1f".format(up.speedKbps)} KB/s" else "",
                            color = AccentEmerald,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { up.percent / 100f },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                        color = AccentEmerald,
                        trackColor = BorderSubtle,
                    )
                }
            }
        }

        // Compact Top Source Switcher (AmazfitWatchFaces / GitHub 65+ / Link)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OnlineSourceTab.entries.forEach { tab ->
                val active = sourceTab == tab
                Surface(
                    color = if (active) AccentEmerald.copy(alpha = 0.22f) else CardDark,
                    border = BorderStroke(1.dp, if (active) AccentEmerald else BorderSubtle),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { sourceTab = tab },
                ) {
                    Text(
                        tab.label,
                        color = if (active) AccentEmerald else TextMuted,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }

        // Active Source Body fills remaining viewport cleanly (zero scroll conflict!)
        when (sourceTab) {
            OnlineSourceTab.AMAZFIT_WEB -> {
                AmazfitLiveBrowserPane(
                    state = state,
                    overwriteMode = overwriteMode,
                    downloading = webDownloading,
                    downloadPct = webDownloadPct,
                    downloadLabel = webDownloadLabel,
                    onInterceptDownload = ::interceptAmazfitDownload,
                    onImportedFromWeb = { wf -> importedFromWebWf = wf },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }

            OnlineSourceTab.GITHUB_COMMUNITY -> {
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Search + refresh + category chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Topluluk temalarında ara (Retro, Dino, Aura, Carbon)...", fontSize = 12.sp) },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(18.dp)) },
                            trailingIcon = {
                                if (searchQuery.isNotBlank()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Temizle", tint = TextMuted, modifier = Modifier.size(16.dp))
                                    }
                                }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentCyan,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { loadGithubCommunity() }, enabled = !ghLoading) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Yenile", tint = AccentCyan)
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        categories.forEach { cat ->
                            val picked = selectedCategory == cat
                            Surface(
                                color = if (picked) AccentCyan.copy(alpha = 0.2f) else CardDark,
                                border = BorderStroke(1.dp, if (picked) AccentCyan else BorderSubtle),
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { selectedCategory = cat },
                            ) {
                                Text(
                                    cat,
                                    color = if (picked) AccentCyan else TextMuted,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (picked) FontWeight.Bold else FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }

                    if (ghLoading) {
                        LoadingStoreCard("GitHub topluluk temaları yükleniyor...")
                    } else if (ghError != null) {
                        ErrorStoreCard(ghError!!) { loadGithubCommunity() }
                    } else {
                        val filtered = remember(ghThemes, selectedCategory, searchQuery) {
                            OnlineWatchfaceClient.filterThemes(ghThemes, selectedCategory, searchQuery)
                        }
                        if (filtered.isEmpty()) {
                            EmptyStoreCard("Aramanıza uyan tema bulunamadı.")
                        } else {
                            val libIds = remember(state.localLibrary) { state.localLibrary.map { it.id.trim() }.toSet() }
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(2),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(bottom = 12.dp),
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            ) {
                                items(filtered, key = { it.binUrl }) { t ->
                                    val resolvedId = importedByUrl[t.binUrl] ?: t.id.trim()
                                    val inLib = libIds.contains(resolvedId)
                                    val onBandMatch = WatchfaceMatchHelper.findInstalledById(resolvedId, state.watchfaces)
                                    OnlineThemeCard(
                                        theme = t,
                                        inLibrary = inLib,
                                        onBand = onBandMatch != null,
                                        activeOnBand = onBandMatch?.active == true,
                                        onClick = { selectedTheme = t },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            OnlineSourceTab.DIRECT_URL -> {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    DirectUrlCard(
                        urlText = directUrlText,
                        onUrlChange = { directUrlText = it },
                        busy = directBusy,
                        percent = directPct,
                        statusText = directStatus,
                        isError = directIsErr,
                        onDownload = { sendNow ->
                            val url = directUrlText.trim()
                            if (url.isBlank()) return@DirectUrlCard
                            scope.launch {
                                directBusy = true
                                directPct = 5
                                directIsErr = false
                                directStatus = "Dosya indiriliyor..."
                                val dl = withContext(Dispatchers.IO) {
                                    OnlineWatchfaceClient.downloadBinary(url, onProgress = { p -> directPct = p })
                                }
                                if (dl.isFailure) {
                                    directIsErr = true
                                    directStatus = "❌ ${dl.exceptionOrNull()?.message}"
                                    directBusy = false
                                    return@launch
                                }
                                val fileName = url.substringBefore('?').substringAfterLast('/').ifBlank { "web_tema.bin" }
                                val imp = withContext(Dispatchers.IO) {
                                    BandSessionManager.importWatchfaceToLibrary(ctx, dl.getOrThrow(), fileName)
                                }
                                if (imp.isFailure) {
                                    directIsErr = true
                                    directStatus = "❌ Geçersiz Mi Band 10 teması: ${imp.exceptionOrNull()?.message}"
                                    directBusy = false
                                    return@launch
                                }
                                val wf = imp.getOrThrow()
                                directBusy = false
                                if (sendNow && state.connectionState == ConnectionState.CONNECTED) {
                                    directStatus = "✅ İndirildi ve bilekliğe gönderiliyor: ${wf.name}"
                                    BandSessionManager.activeClient?.installAndApplyWatchface(wf, overwriteMode || true)
                                    Toast.makeText(ctx, "${wf.name} bilekliğe gönderiliyor!", Toast.LENGTH_LONG).show()
                                } else {
                                    directStatus = "✅ Kütüphaneye eklendi: ${wf.name} (${wf.sizeBytes / 1024} KB)"
                                    Toast.makeText(ctx, "Kütüphaneye eklendi: ${wf.name}", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    // Popup after auto-intercepting a .bin/.face download from AmazfitWatchFaces!
    val webWf = importedFromWebWf
    if (webWf != null) {
        AlertDialog(
            onDismissRequest = { importedFromWebWf = null },
            containerColor = CardDark,
            title = {
                Column {
                    Text("✅ Tema İndirildi ve Kütüphaneye Eklendi!", color = AccentEmerald, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("${webWf.name} · ${webWf.sizeBytes / 1024} KB", color = TextMuted, fontSize = 11.5.sp)
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val ctxLocal = LocalContext.current
                    val bmp by produceState<Bitmap?>(initialValue = null, webWf.id) {
                        value = withContext(Dispatchers.IO) {
                            WatchfacePreviewStore.loadPreview(ctxLocal, webWf.id, webWf.name, null)
                        }
                    }
                    val shape = RoundedCornerShape(64.dp)
                    Box(
                        modifier = Modifier
                            .size(width = 128.dp, height = 314.dp)
                            .clip(shape)
                            .background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp!!.asImageBitmap(),
                                contentDescription = webWf.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Surface(color = Color.Transparent, shape = shape, border = BorderStroke(2.dp, AccentEmerald), modifier = Modifier.fillMaxSize()) {}
                    }
                    Button(
                        onClick = {
                            if (state.connectionState == ConnectionState.CONNECTED) {
                                BandSessionManager.activeClient?.installAndApplyWatchface(webWf, overwriteMode || true)
                                Toast.makeText(ctx, "${webWf.name} bilekliğe gönderiliyor!", Toast.LENGTH_LONG).show()
                            } else {
                                Toast.makeText(ctx, "Kütüphaneye kaydedildi. Göndermek için önce bilekliğe bağlanın.", Toast.LENGTH_LONG).show()
                            }
                            importedFromWebWf = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF042015)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                    ) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Şimdi Bilekliğe Gönder", fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { importedFromWebWf = null }) { Text("Kütüphanede Tut", color = AccentCyan) }
            },
        )
    }

    val modalTheme = selectedTheme
    if (modalTheme != null) {
        OnlineThemeDetailDialog(
            theme = modalTheme,
            state = state,
            overwriteMode = overwriteMode,
            onImported = { wfId -> importedByUrl[modalTheme.binUrl] = wfId },
            onDismiss = { selectedTheme = null },
        )
    }
}

private class Band10AwBridge(
    private val onCatalogJson: (String) -> Unit,
    private val onDownloadsJson: (reqId: String, json: String) -> Unit,
    private val onAssetResult: (reqId: String, ok: Boolean, payload: String) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onCatalog(json: String) {
        mainHandler.post { onCatalogJson(json) }
    }

    @JavascriptInterface
    fun onDownloads(reqId: String, json: String) {
        mainHandler.post { onDownloadsJson(reqId, json) }
    }

    @JavascriptInterface
    fun onAsset(reqId: String, ok: Boolean, payload: String) {
        mainHandler.post { onAssetResult(reqId, ok, payload) }
    }
}

private fun jsQuote(s: String): String {
    val sb = StringBuilder(s.length + 2)
    sb.append('"')
    for (ch in s) {
        when (ch) {
            '\\' -> sb.append("\\\\")
            '"' -> sb.append("\\\"")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            else -> sb.append(ch)
        }
    }
    sb.append('"')
    return sb.toString()
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun AmazfitLiveBrowserPane(
    state: BandUiState,
    overwriteMode: Boolean,
    downloading: Boolean,
    downloadPct: Int,
    downloadLabel: String,
    onInterceptDownload: (url: String, contentDisposition: String?, mimeType: String?, userAgent: String?, referer: String?) -> Unit,
    onImportedFromWeb: (ParsedWatchface) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeFilter by remember { mutableStateOf(AmazfitFilter.FRESH) }
    var searchText by remember { mutableStateOf("") }
    var showSiteMode by remember { mutableStateOf(false) }
    var pageProgress by remember { mutableIntStateOf(0) }
    var pageLoading by remember { mutableStateOf(true) }
    var canGoBack by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webUa by remember { mutableStateOf<String?>(null) }
    var pagePayload by remember { mutableStateOf(AmazfitPagePayload("", "", "", "", emptyList())) }
    var selectedItem by remember { mutableStateOf<AmazfitPageItem?>(null) }

    val pendingDownloads = remember { ConcurrentHashMap<String, CompletableDeferred<List<AmazfitDownloadOption>>>() }
    val pendingAssets = remember { ConcurrentHashMap<String, CompletableDeferred<Result<ByteArray>>>() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    fun injectCleanCssAndExtract(wv: WebView?) {
        val view = wv ?: return
        val js = """
            (function(){
              try {
                if (!document.getElementById('b10_clean_css')) {
                  var st = document.createElement('style');
                  st.id = 'b10_clean_css';
                  st.textContent = [
                    'ins.adsbygoogle,.adsbygoogle,.advpanel,.advp,#google_vignette,[id^="aswift_"],[id^="google_ads_iframe"],iframe[src*="googlesyndication"],iframe[src*="doubleclick"],.google-auto-placed,.growl,#growls,#snowfall,#cookieBanner,.page-sidebar,.page-footer{display:none!important;height:0!important;min-height:0!important;visibility:hidden!important;pointer-events:none!important;}',
                    'html,body{overflow-y:auto!important;height:auto!important;padding-top:0!important;padding-bottom:0!important;background:#121722!important;}',
                    '.page-header{position:relative!important;left:0!important;right:0!important;top:0!important;height:auto!important;}',
                    '.page-container,.page-content,.page-inner,#main-wrapper{width:100%!important;max-width:100%!important;float:none!important;margin:0!important;padding:6px!important;height:auto!important;min-height:0!important;overflow:visible!important;display:block!important;background:#121722!important;}',
                    '#wf-row{display:flex!important;flex-wrap:wrap!important;margin:0 -4px!important;opacity:1!important;visibility:visible!important;}',
                    '#wf-row > div{width:50%!important;float:none!important;padding:4px!important;box-sizing:border-box!important;}',
                    '.wf-panel{margin-bottom:8px!important;padding:12px 6px!important;background:#182032!important;border-radius:12px!important;}',
                    '.wf-img{opacity:1!important;visibility:visible!important;display:block!important;margin:0 auto!important;max-width:100%!important;}'
                  ].join(' ');
                  (document.head || document.documentElement).appendChild(st);
                }
                document.body.style.overflowY = 'auto';
                document.querySelectorAll('ins.adsbygoogle,.advpanel,.advp,.google-auto-placed,iframe[src*="google"],iframe[src*="doubleclick"],#growls,.growl,#snowfall,#cookieBanner').forEach(function(el){ el.remove(); });
                document.querySelectorAll('img.wf-img').forEach(function(img){ img.loading = 'eager'; });

                var items = [];
                var panels = document.querySelectorAll('#wf-row .wf-panel, .wf-panel');
                panels.forEach(function(p){
                  var a = p.querySelector('a.wf-act') || p.querySelector('a[href*="/mi-band/view/"]');
                  var img = p.querySelector('img.wf-img') || p.querySelector('img');
                  if (!a || !img) return;
                  var viewUrl = a.getAttribute('href') || '';
                  var imgUrl = img.getAttribute('src') || img.getAttribute('data-src') || '';
                  if (!viewUrl || !imgUrl) return;
                  var title = (p.getAttribute('title') || img.getAttribute('alt') || '').trim();
                  var authorEl = p.querySelector('.wf-user a') || p.querySelector('.wf-user');
                  var author = authorEl ? (authorEl.textContent || '').trim() : '';
                  var nums = [];
                  p.querySelectorAll('.wf-info .text-muted').forEach(function(sp){ nums.push((sp.textContent || '').trim()); });
                  var idMatch = viewUrl.match(/\/view\/(\d+)/);
                  items.push({
                    id: idMatch ? idMatch[1] : '',
                    title: title,
                    viewUrl: viewUrl,
                    imgUrl: imgUrl,
                    author: author,
                    stars: nums[0] || '',
                    views: nums[1] || '',
                    downloads: nums[2] || ''
                  });
                });
                var prevUrl = '', nextUrl = '';
                document.querySelectorAll('ul.pagination li:not(.disabled) a').forEach(function(pa){
                  var txt = (pa.textContent || '').toLowerCase();
                  var href = pa.getAttribute('href') || '';
                  if (!href || href === '#') return;
                  if (txt.indexOf('prev') >= 0 || txt.indexOf('←') >= 0 || txt.indexOf('«') >= 0) prevUrl = href;
                  if (txt.indexOf('next') >= 0 || txt.indexOf('→') >= 0 || txt.indexOf('»') >= 0) nextUrl = href;
                });
                if (window.Band10Aw && window.Band10Aw.onCatalog) {
                  window.Band10Aw.onCatalog(JSON.stringify({
                    url: location.href,
                    title: document.title || '',
                    prevUrl: prevUrl,
                    nextUrl: nextUrl,
                    items: items
                  }));
                }
              } catch(e){}
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    suspend fun fetchDownloadsViaWebView(viewUrl: String): List<AmazfitDownloadOption> {
        val wv = webViewRef ?: return emptyList()
        val reqId = UUID.randomUUID().toString()
        val def = CompletableDeferred<List<AmazfitDownloadOption>>()
        pendingDownloads[reqId] = def
        val js = """
            (function(){
              var reqId = ${jsQuote(reqId)};
              fetch(${jsQuote(viewUrl)}, { credentials: 'include' })
                .then(function(r){ return r.text(); })
                .then(function(html){
                  var doc = new DOMParser().parseFromString(html, 'text/html');
                  var files = [];
                  doc.querySelectorAll('a[href*="/dl/mi-band/"], #dwModal a[href$=".bin"], #dwModal a[href$=".face"]').forEach(function(a){
                    var href = a.getAttribute('href') || '';
                    var label = (a.textContent || '').replace(/\s+/g, ' ').trim();
                    if (href) files.push({ url: href, label: label });
                  });
                  if (window.Band10Aw && window.Band10Aw.onDownloads) {
                    window.Band10Aw.onDownloads(reqId, JSON.stringify({ files: files }));
                  }
                })
                .catch(function(){
                  if (window.Band10Aw && window.Band10Aw.onDownloads) {
                    window.Band10Aw.onDownloads(reqId, JSON.stringify({ files: [] }));
                  }
                });
            })();
        """.trimIndent()
        mainHandler.post { wv.evaluateJavascript(js, null) }
        val result = withTimeoutOrNull(14000L) { def.await() }
        pendingDownloads.remove(reqId)
        return result.orEmpty()
    }

    suspend fun fetchAssetViaWebView(assetUrl: String): Result<ByteArray> {
        val wv = webViewRef ?: return Result.failure(IllegalStateException("Tarayıcı hazır değil"))
        val reqId = UUID.randomUUID().toString()
        val def = CompletableDeferred<Result<ByteArray>>()
        pendingAssets[reqId] = def
        val js = """
            (function(){
              var reqId = ${jsQuote(reqId)};
              fetch(${jsQuote(assetUrl)}, { credentials: 'include' })
                .then(function(r){
                  if (!r.ok) throw new Error('HTTP ' + r.status);
                  return r.blob();
                })
                .then(function(blob){
                  var fr = new FileReader();
                  fr.onloadend = function(){
                    var s = String(fr.result || '');
                    var comma = s.indexOf(',');
                    var b64 = comma >= 0 ? s.substring(comma + 1) : s;
                    if (window.Band10Aw && window.Band10Aw.onAsset) {
                      window.Band10Aw.onAsset(reqId, true, b64);
                    }
                  };
                  fr.onerror = function(){
                    if (window.Band10Aw && window.Band10Aw.onAsset) {
                      window.Band10Aw.onAsset(reqId, false, 'Dosya okunamadı');
                    }
                  };
                  fr.readAsDataURL(blob);
                })
                .catch(function(err){
                  if (window.Band10Aw && window.Band10Aw.onAsset) {
                    window.Band10Aw.onAsset(reqId, false, String(err && err.message ? err.message : err));
                  }
                });
            })();
        """.trimIndent()
        mainHandler.post { wv.evaluateJavascript(js, null) }
        val result = withTimeoutOrNull(30000L) { def.await() }
        pendingAssets.remove(reqId)
        return result ?: Result.failure(IllegalStateException("İndirme zaman aşımına uğradı"))
    }

    suspend fun loadAmazfitPreviewBitmap(url: String): Bitmap? {
        OnlineWatchfaceClient.loadCachedPreviewBitmap(ctx, url)?.let { return it }
        val cookies = try {
            CookieManager.getInstance().getCookie(url)
                ?: CookieManager.getInstance().getCookie("https://amazfitwatchfaces.com")
        } catch (_: Exception) {
            null
        }
        val direct = withContext(Dispatchers.IO) {
            OnlineWatchfaceClient.loadUrlBitmap(
                context = ctx,
                url = url,
                cookieHeader = cookies,
                refererUrl = "https://amazfitwatchfaces.com/",
                customUserAgent = webUa,
            )
        }
        if (direct != null) return direct
        val fallbackBytes = fetchAssetViaWebView(url).getOrNull() ?: return null
        return withContext(Dispatchers.IO) {
            OnlineWatchfaceClient.cacheDecodedPreviewBytes(ctx, url, fallbackBytes)
        }
    }

    fun navigateAmazfit(url: String) {
        pageLoading = true
        pageProgress = 12
        pagePayload = pagePayload.copy(items = emptyList())
        webViewRef?.loadUrl(url)
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingDownloads.values.forEach { it.complete(emptyList()) }
            pendingDownloads.clear()
            pendingAssets.values.forEach { it.complete(Result.failure(IllegalStateException("İptal"))) }
            pendingAssets.clear()
            try {
                webViewRef?.stopLoading()
                webViewRef?.destroy()
            } catch (_: Exception) {
            }
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Row 1: Search bar + Site/Card view switcher + Refresh
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            OutlinedTextField(
                value = searchText,
                onValueChange = { searchText = it },
                placeholder = { Text("Amazfit'te ara (digital, neon, retro)...", fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(16.dp)) },
                trailingIcon = {
                    if (searchText.isNotBlank()) {
                        IconButton(onClick = {
                            searchText = ""
                            navigateAmazfit(activeFilter.url)
                        }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Temizle", tint = TextMuted, modifier = Modifier.size(15.dp))
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    navigateAmazfit(OnlineWatchfaceClient.amazfitSearchUrl(searchText))
                }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentCyan,
                    unfocusedBorderColor = BorderSubtle,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f),
            )
            Surface(
                color = if (showSiteMode) AccentCyan.copy(alpha = 0.22f) else CardDark,
                border = BorderStroke(1.dp, if (showSiteMode) AccentCyan else BorderSubtle),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { showSiteMode = !showSiteMode },
            ) {
                Text(
                    if (showSiteMode) "📱 Kart" else "🌐 Site",
                    color = if (showSiteMode) AccentCyan else TextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 10.dp),
                )
            }
            IconButton(
                onClick = {
                    pageLoading = true
                    webViewRef?.reload()
                },
                modifier = Modifier.size(34.dp),
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Yenile", tint = AccentCyan, modifier = Modifier.size(18.dp))
            }
        }

        // Row 2: Filter chips + Back (in Site mode)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (showSiteMode) {
                IconButton(
                    onClick = { webViewRef?.goBack() },
                    enabled = canGoBack,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Geri", tint = if (canGoBack) AccentCyan else TextMuted, modifier = Modifier.size(17.dp))
                }
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                AmazfitFilter.entries.forEach { f ->
                    val picked = activeFilter == f && searchText.isBlank()
                    Surface(
                        color = if (picked) AccentCyan.copy(alpha = 0.2f) else CardDark,
                        border = BorderStroke(1.dp, if (picked) AccentCyan else BorderSubtle),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable {
                                activeFilter = f
                                searchText = ""
                                navigateAmazfit(f.url)
                            },
                    ) {
                        Text(
                            f.label,
                            color = if (picked) AccentCyan else TextMuted,
                            fontSize = 11.sp,
                            fontWeight = if (picked) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        )
                    }
                }
            }
            if (pagePayload.items.isNotEmpty() && !showSiteMode) {
                Text(
                    "${pagePayload.items.size} tema",
                    color = AccentEmerald,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        if (downloading) {
            Surface(
                color = CardElevated,
                border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.5f)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(downloadLabel, color = AccentCyan, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text("$downloadPct%", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    LinearProgressIndicator(
                        progress = { downloadPct / 100f },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                        color = AccentEmerald,
                        trackColor = BorderSubtle,
                    )
                }
            }
        } else if (pageLoading || pageProgress in 1..99) {
            LinearProgressIndicator(
                progress = { (pageProgress.coerceIn(10, 99)) / 100f },
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(999.dp)),
                color = AccentCyan,
                trackColor = BorderSubtle,
            )
        }

        // Main viewport: Layer 1 = Real full-size Chromium WebView, Layer 2 = Native 2-Column Watchface Cards
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp)),
        ) {
            // Layer 1: Full-size Chromium WebView (always live; visible in Site mode OR if cards haven't parsed / Cloudflare prompt)
            Surface(
                color = Color(0xFF121722),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, BorderSubtle),
                modifier = Modifier.fillMaxSize(),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        WebView(context).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            setBackgroundColor(android.graphics.Color.parseColor("#121722"))
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.loadsImagesAutomatically = true
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = false
                            settings.builtInZoomControls = false
                            settings.setSupportMultipleWindows(false)
                            webUa = settings.userAgentString

                            val bridge = Band10AwBridge(
                                onCatalogJson = { json ->
                                    val parsed = OnlineWatchfaceClient.parseAmazfitPageJson(json)
                                    if (parsed.items.isNotEmpty() || !pageLoading) {
                                        pagePayload = parsed
                                    }
                                    if (parsed.items.isNotEmpty()) {
                                        pageLoading = false
                                    }
                                },
                                onDownloadsJson = { reqId, json ->
                                    val opts = OnlineWatchfaceClient.parseAmazfitDownloadsJson(json)
                                    pendingDownloads.remove(reqId)?.complete(opts)
                                },
                                onAssetResult = { reqId, ok, payload ->
                                    val res = if (ok) {
                                        try {
                                            Result.success(Base64.decode(payload, Base64.DEFAULT))
                                        } catch (e: Exception) {
                                            Result.failure(e)
                                        }
                                    } else {
                                        Result.failure(IllegalStateException(payload.ifBlank { "İndirme hatası" }))
                                    }
                                    pendingAssets.remove(reqId)?.complete(res)
                                },
                            )
                            addJavascriptInterface(bridge, "Band10Aw")

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    pageProgress = newProgress
                                    canGoBack = view?.canGoBack() == true
                                    if (newProgress >= 80 && pagePayload.items.isEmpty()) {
                                        injectCleanCssAndExtract(view)
                                    }
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): WebResourceResponse? {
                                    val host = request?.url?.host
                                    if (OnlineWatchfaceClient.isAdHost(host)) {
                                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                    }
                                    return super.shouldInterceptRequest(view, request)
                                }

                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val uri = request?.url
                                    val u = uri?.toString().orEmpty()
                                    if (OnlineWatchfaceClient.isAdHost(uri?.host)) {
                                        return true
                                    }
                                    if (OnlineWatchfaceClient.isWatchfaceDownloadUrl(u)) {
                                        onInterceptDownload(u, null, "application/octet-stream", view?.settings?.userAgentString, view?.url)
                                        return true
                                    }
                                    return false
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    canGoBack = view?.canGoBack() == true
                                    pageProgress = 100
                                    if (url?.contains("amazfitwatchfaces.com", ignoreCase = true) == true) {
                                        injectCleanCssAndExtract(view)
                                        mainHandler.postDelayed({
                                            if (pagePayload.items.isEmpty()) injectCleanCssAndExtract(view)
                                        }, 800L)
                                        mainHandler.postDelayed({
                                            if (pagePayload.items.isEmpty()) {
                                                injectCleanCssAndExtract(view)
                                                pageLoading = false
                                            }
                                        }, 2200L)
                                    } else {
                                        pageLoading = false
                                    }
                                }
                            }

                            setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                                onInterceptDownload(url, contentDisposition, mimeType, userAgent, this.url)
                            }

                            webViewRef = this
                            loadUrl(activeFilter.url)
                        }
                    },
                )
            }

            // Layer 2: Native 2-Column Watchface Cards (Zero ads, zero snowflakes, crisp pill previews!)
            if (!showSiteMode && pagePayload.items.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(BgDeep),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 8.dp),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    ) {
                        items(pagePayload.items, key = { it.viewId }) { item ->
                            AmazfitNativeCard(
                                item = item,
                                loadPreview = ::loadAmazfitPreviewBitmap,
                                onClick = { selectedItem = item },
                            )
                        }
                    }

                    // Pagination bar (Previous / Next page on AmazfitWatchFaces)
                    if (pagePayload.prevUrl.isNotBlank() || pagePayload.nextUrl.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = { if (pagePayload.prevUrl.isNotBlank()) navigateAmazfit(pagePayload.prevUrl) },
                                enabled = pagePayload.prevUrl.isNotBlank(),
                                border = BorderStroke(1.dp, if (pagePayload.prevUrl.isNotBlank()) AccentCyan else BorderSubtle),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).height(38.dp),
                            ) {
                                Text("◀ Önceki Sayfa", fontSize = 11.5.sp, color = if (pagePayload.prevUrl.isNotBlank()) AccentCyan else TextMuted)
                            }
                            Button(
                                onClick = { if (pagePayload.nextUrl.isNotBlank()) navigateAmazfit(pagePayload.nextUrl) },
                                enabled = pagePayload.nextUrl.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF031521)),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).height(38.dp),
                            ) {
                                Text("Sonraki Sayfa ▶", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            } else if (!showSiteMode && pageLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(BgDeep.copy(alpha = 0.92f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(24.dp),
                    ) {
                        CircularProgressIndicator(color = AccentCyan, modifier = Modifier.size(30.dp), strokeWidth = 3.dp)
                        Text("AmazfitWatchFaces Mi Band 10 temaları yükleniyor...", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        Text("Reklamlar otomatik filtreleniyor", color = TextMuted, fontSize = 11.sp)
                    }
                }
            }
        }
    }

    // Native Detail & 1-Tap Download Modal for tapped AmazfitWatchFaces card
    val detailItem = selectedItem
    if (detailItem != null) {
        AmazfitItemDetailDialog(
            item = detailItem,
            state = state,
            overwriteMode = overwriteMode,
            loadPreview = ::loadAmazfitPreviewBitmap,
            fetchDownloads = ::fetchDownloadsViaWebView,
            fetchBinaryFallback = ::fetchAssetViaWebView,
            webUserAgent = webUa,
            onImported = { wf ->
                selectedItem = null
                onImportedFromWeb(wf)
            },
            onOpenInSite = {
                selectedItem = null
                showSiteMode = true
                webViewRef?.loadUrl(detailItem.viewUrl)
            },
            onDismiss = { selectedItem = null },
        )
    }
}

@Composable
private fun AmazfitNativeCard(
    item: AmazfitPageItem,
    loadPreview: suspend (String) -> Bitmap?,
    onClick: () -> Unit,
) {
    val bmp by produceState<Bitmap?>(initialValue = null, item.previewUrl) {
        value = loadPreview(item.previewUrl)
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = CardDark),
        border = BorderStroke(1.dp, BorderSubtle),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            val shape = RoundedCornerShape(52.dp)
            Box(
                modifier = Modifier
                    .size(width = 104.dp, height = 254.dp)
                    .clip(shape)
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                val loaded = bmp
                if (loaded != null) {
                    Image(
                        bitmap = loaded.asImageBitmap(),
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    CircularProgressIndicator(color = AccentCyan, modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                }
                Surface(
                    color = Color.Transparent,
                    shape = shape,
                    border = BorderStroke(1.5.dp, BorderSubtle),
                    modifier = Modifier.fillMaxSize(),
                ) {}
            }
            Text(
                item.title,
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = buildString {
                append(item.author)
                if (item.downloads.isNotBlank()) append(" · ⬇ ${item.downloads}")
            }
            Text(
                meta,
                color = TextMuted,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Surface(
                color = AccentCyan.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.45f)),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(
                    "İncele / İndir",
                    color = AccentCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun AmazfitItemDetailDialog(
    item: AmazfitPageItem,
    state: BandUiState,
    overwriteMode: Boolean,
    loadPreview: suspend (String) -> Bitmap?,
    fetchDownloads: suspend (String) -> List<AmazfitDownloadOption>,
    fetchBinaryFallback: suspend (String) -> Result<ByteArray>,
    webUserAgent: String?,
    onImported: (ParsedWatchface) -> Unit,
    onOpenInSite: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    val bmp by produceState<Bitmap?>(initialValue = null, item.previewUrl) {
        value = loadPreview(item.previewUrl)
    }
    var loadingLinks by remember { mutableStateOf(true) }
    var downloadOptions by remember { mutableStateOf<List<AmazfitDownloadOption>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var pct by remember { mutableIntStateOf(0) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var isErr by remember { mutableStateOf(false) }

    LaunchedEffect(item.viewUrl) {
        loadingLinks = true
        downloadOptions = fetchDownloads(item.viewUrl)
        loadingLinks = false
    }

    fun startDownload(opt: AmazfitDownloadOption, sendNow: Boolean) {
        if (busy) return
        scope.launch {
            busy = true
            pct = 10
            isErr = false
            statusMsg = "İndiriliyor: ${opt.fileName}..."
            val cookies = try {
                CookieManager.getInstance().getCookie(opt.url)
                    ?: CookieManager.getInstance().getCookie("https://amazfitwatchfaces.com")
            } catch (_: Exception) {
                null
            }
            var dl = withContext(Dispatchers.IO) {
                OnlineWatchfaceClient.downloadBinary(
                    url = opt.url,
                    onProgress = { p -> pct = p },
                    cookieHeader = cookies,
                    refererUrl = item.viewUrl,
                    customUserAgent = webUserAgent,
                )
            }
            if (dl.isFailure) {
                statusMsg = "Tarayıcı oturumuyla indiriliyor..."
                pct = 45
                dl = fetchBinaryFallback(opt.url)
                if (dl.isSuccess) pct = 100
            }
            if (dl.isFailure) {
                isErr = true
                statusMsg = "❌ İndirilemedi: ${dl.exceptionOrNull()?.message}"
                busy = false
                return@launch
            }
            statusMsg = "Mi Band 10 teması doğrulanıyor..."
            val imp = withContext(Dispatchers.IO) {
                BandSessionManager.importWatchfaceToLibrary(ctx, dl.getOrThrow(), opt.fileName)
            }
            busy = false
            if (imp.isFailure) {
                isErr = true
                statusMsg = "❌ Geçersiz Mi Band 10 teması: ${imp.exceptionOrNull()?.message}"
                return@launch
            }
            val wf = imp.getOrThrow()
            if (sendNow) {
                if (state.connectionState == ConnectionState.CONNECTED) {
                    BandSessionManager.activeClient?.installAndApplyWatchface(wf, overwriteMode || true)
                    Toast.makeText(ctx, "${wf.name} bilekliğe gönderiliyor!", Toast.LENGTH_LONG).show()
                    onDismiss()
                } else {
                    Toast.makeText(ctx, "Kütüphaneye kaydedildi. Bilekliğe göndermek için önce bağlanın.", Toast.LENGTH_LONG).show()
                    onImported(wf)
                }
            } else {
                onImported(wf)
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = CardDark,
        title = {
            Column {
                Text(item.title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val sub = buildString {
                    append("@${item.author}")
                    if (item.stars.isNotBlank()) append(" · ⭐ ${item.stars}")
                    if (item.downloads.isNotBlank()) append(" · ⬇ ${item.downloads}")
                }
                Text(sub, color = AccentCyan, fontSize = 11.5.sp)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val shape = RoundedCornerShape(64.dp)
                Box(
                    modifier = Modifier
                        .size(width = 128.dp, height = 314.dp)
                        .clip(shape)
                        .background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    val loaded = bmp
                    if (loaded != null) {
                        Image(
                            bitmap = loaded.asImageBitmap(),
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        CircularProgressIndicator(color = AccentCyan, modifier = Modifier.size(26.dp))
                    }
                    Surface(color = Color.Transparent, shape = shape, border = BorderStroke(2.dp, AccentCyan), modifier = Modifier.fillMaxSize()) {}
                }

                if (busy) {
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { pct / 100f },
                            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(999.dp)),
                            color = AccentEmerald,
                            trackColor = BorderSubtle,
                        )
                        Text("${statusMsg.orEmpty()} ($pct%)", color = AccentCyan, fontSize = 11.sp)
                    }
                } else if (statusMsg != null) {
                    Text(statusMsg!!, color = if (isErr) AccentRose else AccentEmerald, fontSize = 11.5.sp)
                }

                if (loadingLinks) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(vertical = 6.dp),
                    ) {
                        CircularProgressIndicator(color = AccentCyan, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(".bin indirme bağlantıları alınıyor...", color = TextMuted, fontSize = 12.sp)
                    }
                } else if (downloadOptions.isEmpty()) {
                    Text(
                        "Doğrudan .bin linki bulunamadı. Siteden açıp manuel indirebilirsiniz.",
                        color = TextMuted,
                        fontSize = 11.5.sp,
                    )
                    OutlinedButton(
                        onClick = onOpenInSite,
                        border = BorderStroke(1.dp, AccentCyan),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("🌐 Site Sayfasını Aç", color = AccentCyan, fontWeight = FontWeight.Bold)
                    }
                } else {
                    downloadOptions.forEach { opt ->
                        Surface(
                            color = CardElevated,
                            border = BorderStroke(1.dp, BorderSubtle),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (downloadOptions.size > 1) {
                                    Text(
                                        "📦 ${opt.label}",
                                        color = TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Button(
                                    onClick = { startDownload(opt, sendNow = true) },
                                    enabled = !busy,
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF042015)),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth().height(42.dp),
                                ) {
                                    Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("İndir & Bilekliğe Gönder", fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp)
                                }
                                OutlinedButton(
                                    onClick = { startDownload(opt, sendNow = false) },
                                    enabled = !busy,
                                    border = BorderStroke(1.dp, AccentCyan),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth().height(38.dp),
                                ) {
                                    Icon(Icons.Rounded.Download, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Kütüphaneme İndir", color = AccentCyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("Kapat", color = TextMuted) }
        },
    )
}

@Composable
private fun RemoteWatchfaceThumb(
    theme: OnlineCatalogTheme,
    width: Dp,
    height: Dp,
    borderColor: Color = BorderSubtle,
) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(initialValue = null, theme.binUrl, theme.previewUrl) {
        value = withContext(Dispatchers.IO) {
            OnlineWatchfaceClient.loadPreviewBitmap(ctx, theme)
        }
    }
    val shape = RoundedCornerShape(width / 2)
    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .clip(shape)
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = bmp
        if (loaded != null) {
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = theme.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xFF101C34), Color(0xFF060B16)))),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = AccentCyan.copy(alpha = 0.7f), modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
            }
        }
        Surface(
            color = Color.Transparent,
            shape = shape,
            border = BorderStroke(1.5.dp, borderColor),
            modifier = Modifier.fillMaxSize(),
        ) {}
    }
}

@Composable
private fun OnlineThemeCard(
    theme: OnlineCatalogTheme,
    inLibrary: Boolean,
    onBand: Boolean,
    activeOnBand: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = when {
        activeOnBand -> AccentEmerald
        onBand -> AccentAmber
        inLibrary -> AccentCyan
        else -> BorderSubtle
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = CardDark),
        border = BorderStroke(1.dp, if (accent == BorderSubtle) BorderSubtle else accent.copy(alpha = 0.65f)),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.clickable { onClick() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            RemoteWatchfaceThumb(
                theme = theme,
                width = 88.dp,
                height = 216.dp,
                borderColor = accent,
            )
            Text(
                theme.name,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${theme.category} · ${(theme.sizeBytes / 1024).coerceAtLeast(1)} KB" + if (theme.hasAod) " · AOD" else "",
                color = TextMuted,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val statusLabel = when {
                activeOnBand -> "✅ Bileklikte Aktif"
                onBand -> "⌚ Bileklikte Yüklü"
                inLibrary -> "✅ Kütüphanede"
                else -> "İncele / İndir"
            }
            val badgeCol = when {
                activeOnBand || inLibrary -> AccentEmerald
                onBand -> AccentAmber
                else -> AccentCyan
            }
            Surface(
                color = badgeCol.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, badgeCol.copy(alpha = 0.45f)),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(
                    statusLabel,
                    color = badgeCol,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun OnlineThemeDetailDialog(
    theme: OnlineCatalogTheme,
    state: BandUiState,
    overwriteMode: Boolean,
    onImported: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var downloading by remember(theme.binUrl) { mutableStateOf(false) }
    var downloadPct by remember(theme.binUrl) { mutableIntStateOf(0) }
    var statusMsg by remember(theme.binUrl) { mutableStateOf<String?>(null) }
    var isErr by remember(theme.binUrl) { mutableStateOf(false) }

    fun downloadTheme(sendToBand: Boolean) {
        scope.launch {
            downloading = true
            downloadPct = 5
            isErr = false
            statusMsg = "İndiriliyor..."
            val dl = withContext(Dispatchers.IO) {
                OnlineWatchfaceClient.loadOrDownloadBinBytes(ctx, theme.binUrl) { pct -> downloadPct = pct }
            }
            if (dl.isFailure) {
                isErr = true
                statusMsg = "❌ İndirme hatası: ${dl.exceptionOrNull()?.message}"
                downloading = false
                return@launch
            }
            val imp = withContext(Dispatchers.IO) {
                val res = BandSessionManager.importWatchfaceToLibrary(ctx, dl.getOrThrow(), theme.fileName)
                res.onSuccess { wf ->
                    val existing = WatchfacePreviewStore.loadPreview(ctx, wf.id, wf.name, null)
                    if (existing == null && theme.previewUrl.isNotBlank()) {
                        OnlineWatchfaceClient.downloadPreviewBytes(theme.previewUrl)?.let { pBytes ->
                            WatchfacePreviewStore.saveCustomPreview(ctx, wf.id, pBytes)
                        }
                    }
                }
                res
            }
            if (imp.isFailure) {
                isErr = true
                statusMsg = "❌ Tema doğrulanamadı: ${imp.exceptionOrNull()?.message}"
                BandSessionManager.log(statusMsg!!, LogLevel.ERROR)
                downloading = false
                return@launch
            }
            val wf = imp.getOrThrow()
            onImported(wf.id)
            downloading = false

            if (sendToBand) {
                if (state.connectionState == ConnectionState.CONNECTED) {
                    statusMsg = "✅ İndirildi, bilekliğe gönderiliyor..."
                    BandSessionManager.activeClient?.installAndApplyWatchface(wf, overwriteMode || true)
                    Toast.makeText(ctx, "${wf.name} indirildi ve bilekliğe gönderiliyor!", Toast.LENGTH_LONG).show()
                    onDismiss()
                } else {
                    statusMsg = "✅ Kütüphaneye eklendi! Bilekliğe göndermek için önce bağlanın."
                    Toast.makeText(ctx, "Kütüphaneye eklendi! Göndermek için bilekliğe bağlanın.", Toast.LENGTH_LONG).show()
                }
            } else {
                statusMsg = "✅ Kütüphaneye eklendi: ${wf.name} (${wf.sizeBytes / 1024} KB)"
                Toast.makeText(ctx, "Kütüphaneye eklendi: ${wf.name}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        containerColor = CardDark,
        title = {
            Column {
                Text(theme.name, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    "👤 ${theme.author} · ${theme.category} · ${(theme.sizeBytes / 1024).coerceAtLeast(1)} KB" + if (theme.hasAod) " · AOD" else "",
                    color = TextMuted,
                    fontSize = 11.5.sp,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RemoteWatchfaceThumb(
                    theme = theme,
                    width = 142.dp,
                    height = 348.dp,
                    borderColor = AccentCyan,
                )

                if (downloading) {
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(statusMsg ?: "İndiriliyor...", color = AccentCyan, fontSize = 11.5.sp)
                            Text("$downloadPct%", color = AccentEmerald, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                        LinearProgressIndicator(
                            progress = { downloadPct / 100f },
                            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(999.dp)),
                            color = AccentEmerald,
                            trackColor = BorderSubtle,
                        )
                    }
                } else if (statusMsg != null) {
                    Text(
                        statusMsg!!,
                        color = if (isErr) AccentRose else AccentEmerald,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { downloadTheme(sendToBand = false) },
                        enabled = !downloading,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF06131F)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().height(42.dp),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Kütüphaneye Ekle", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                    }
                    Button(
                        onClick = { downloadTheme(sendToBand = true) },
                        enabled = !downloading,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF042015)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().height(42.dp),
                    ) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("İndir & Bilekliğe Gönder", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !downloading) {
                Text("Kapat", color = TextMuted)
            }
        },
    )
}

@Composable
private fun DirectUrlCard(
    urlText: String,
    onUrlChange: (String) -> Unit,
    busy: Boolean,
    percent: Int,
    statusText: String?,
    isError: Boolean,
    onDownload: (Boolean) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardDark),
        border = BorderStroke(1.dp, BorderSubtle),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("🔗 Doğrudan .bin / .face Linkinden İndir", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
            Text(
                "İnternette bulduğun herhangi bir Mi Band 10 .bin veya .face indirme bağlantısını yapıştır; uygulama indirip kütüphanene eklesin veya doğrudan bilekliğine göndersin.",
                color = TextMuted,
                fontSize = 12.sp,
            )
            OutlinedTextField(
                value = urlText,
                onValueChange = onUrlChange,
                placeholder = { Text("https://.../tema.bin", fontSize = 12.5.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onDownload(false) }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentCyan,
                    unfocusedBorderColor = BorderSubtle,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            if (busy) {
                LinearProgressIndicator(
                    progress = { percent / 100f },
                    modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(999.dp)),
                    color = AccentEmerald,
                    trackColor = BorderSubtle,
                )
            }
            if (!statusText.isNullOrBlank()) {
                Text(
                    statusText,
                    color = if (isError) AccentRose else AccentEmerald,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onDownload(false) },
                    enabled = !busy && urlText.trim().startsWith("http"),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF06131F)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Kütüphaneye Ekle", fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                }
                Button(
                    onClick = { onDownload(true) },
                    enabled = !busy && urlText.trim().startsWith("http"),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF042015)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("İndir & Gönder", fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun LoadingStoreCard(msg: String) {
    Surface(
        color = CardDark,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, BorderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(color = AccentCyan, modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
            Text(msg, color = TextMuted, fontSize = 12.5.sp)
        }
    }
}

@Composable
private fun ErrorStoreCard(msg: String, onRetry: () -> Unit) {
    Surface(
        color = AccentRose.copy(alpha = 0.1f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, AccentRose.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("⚠️ $msg", color = AccentRose, fontSize = 12.5.sp)
            OutlinedButton(
                onClick = onRetry,
                border = BorderStroke(1.dp, AccentCyan),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentCyan),
            ) {
                Text("Tekrar Dene", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun EmptyStoreCard(msg: String) {
    Surface(
        color = CardDark,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, BorderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(msg, color = TextMuted, fontSize = 12.5.sp, modifier = Modifier.padding(16.dp))
    }
}
