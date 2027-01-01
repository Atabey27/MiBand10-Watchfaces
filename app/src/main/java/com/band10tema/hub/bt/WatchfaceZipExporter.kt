package com.band10tema.hub.bt

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.band10tema.hub.protocol.WatchfaceInfo
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class ExportScope(val label: String, val fileTag: String) {
    ALL("Tümü (Bileklik + Kütüphane)", "Tumu"),
    BAND_ONLY("Sadece Bilekliktekiler", "Bileklik"),
    LIBRARY_ONLY("Sadece Kütüphanem", "Kutuphane"),
}

data class ExportEntryData(
    val section: String, // "bileklik" or "kutuphane"
    val id: String,
    val name: String,
    val activeOnBand: Boolean,
    val canDelete: Boolean,
    val binFileName: String?,
    val binBytes: ByteArray?,
    val previewPngBytes: ByteArray,
    val previewIsGeneratedFallback: Boolean,
    val sizeBytes: Int,
    val md5Hex: String,
)

data class ExportResult(
    val scope: ExportScope,
    val totalThemes: Int,
    val bandThemesCount: Int,
    val libraryThemesCount: Int,
    val binFilesIncluded: Int,
    val previewsIncluded: Int,
    val realPreviewsCount: Int,
    val zipSizeBytes: Long,
    val outputFile: File? = null,
)

/**
 * Exports Mi Band 10 watchfaces (from the connected band and/or local library) into a structured ZIP archive
 * where EVERY watchface has a crisp preview PNG right next to its `.bin` file, plus a root visual catalog PNG,
 * offline HTML gallery (`index.html`), and machine-readable `manifest.json`.
 */
object WatchfaceZipExporter {

    private val fileTsFmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
    private val isoTsFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun suggestZipFileName(scope: ExportScope, now: Date = Date()): String {
        val ts = synchronized(fileTsFmt) { fileTsFmt.format(now) }
        return "Band10_Temalar_${scope.fileTag}_$ts.zip"
    }

    fun sanitizeSlug(raw: String, fallback: String = "tema"): String {
        val mapped = buildString(raw.length) {
            for (ch in raw.trim()) {
                when (ch) {
                    'ç' -> append('c')
                    'Ç' -> append('C')
                    'ğ' -> append('g')
                    'Ğ' -> append('G')
                    'ı' -> append('i')
                    'İ' -> append('I')
                    'ö' -> append('o')
                    'Ö' -> append('O')
                    'ş' -> append('s')
                    'Ş' -> append('S')
                    'ü' -> append('u')
                    'Ü' -> append('U')
                    in 'a'..'z', in 'A'..'Z', in '0'..'9' -> append(ch)
                    ' ', '-', '_', '.' -> append('_')
                }
            }
        }
        val collapsed = mapped.replace(Regex("_+"), "_").trim('_').take(42)
        return collapsed.ifBlank { fallback }
    }

    fun exportToCacheFile(
        context: Context,
        scope: ExportScope,
        bandWatchfaces: List<WatchfaceInfo>,
        libraryItems: List<LocalWatchfaceItem>,
        deviceName: String,
        deviceAddress: String,
        onProgress: ((Int, String) -> Unit)? = null,
    ): ExportResult {
        val dir = File(context.cacheDir, "exports")
        if (!dir.exists()) dir.mkdirs()
        // Keep cache tidy (remove older temp exports beyond last 4)
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(4)?.forEach { it.delete() }

        val outFile = File(dir, suggestZipFileName(scope))
        val res = FileOutputStream(outFile).use { fos ->
            exportToStream(
                context = context,
                outputStream = fos,
                scope = scope,
                bandWatchfaces = bandWatchfaces,
                libraryItems = libraryItems,
                deviceName = deviceName,
                deviceAddress = deviceAddress,
                onProgress = onProgress,
            )
        }
        return res.copy(zipSizeBytes = outFile.length(), outputFile = outFile)
    }

    fun exportToStream(
        context: Context,
        outputStream: OutputStream,
        scope: ExportScope,
        bandWatchfaces: List<WatchfaceInfo>,
        libraryItems: List<LocalWatchfaceItem>,
        deviceName: String,
        deviceAddress: String,
        onProgress: ((Int, String) -> Unit)? = null,
    ): ExportResult {
        val includeBand = scope == ExportScope.ALL || scope == ExportScope.BAND_ONLY
        val includeLib = scope == ExportScope.ALL || scope == ExportScope.LIBRARY_ONLY

        val libById = libraryItems.associateBy { it.id.trim() }
        val bandById = bandWatchfaces.associateBy { it.id.trim() }

        val targetBand = if (includeBand) bandWatchfaces else emptyList()
        val targetLib = if (includeLib) libraryItems else emptyList()
        val totalToProcess = (targetBand.size + targetLib.size).coerceAtLeast(1)

        val entries = mutableListOf<ExportEntryData>()
        val catalogThumbs = mutableListOf<Pair<ExportEntryData, Bitmap>>()
        var processed = 0

        for (face in targetBand) {
            processed++
            onProgress?.invoke((processed * 70) / totalToProcess, "Bileklik: ${face.name}")
            val matchedLib = libById[face.id.trim()]
            val binBytes = matchedLib?.file?.takeIf { it.exists() }?.let {
                try { it.readBytes() } catch (_: Exception) { null }
            }
            val loadedBmp = WatchfacePreviewStore.loadPreviewForExport(context, face.id, face.name, matchedLib?.file)
            val isFallback = loadedBmp == null
            val finalBmp = loadedBmp ?: renderFallbackPreviewBitmap(
                name = face.name,
                id = face.id,
                badge = if (face.active) "AKTİF TEMA" else if (face.canDelete) "BİLEKLİK" else "SİSTEM TEMASI",
                accentColor = if (face.active) Color.parseColor("#22C55E") else Color.parseColor("#38BDF8"),
            )
            val pngBytes = bitmapToPngBytes(finalBmp)
            val entry = ExportEntryData(
                section = "bileklik",
                id = face.id,
                name = face.name,
                activeOnBand = face.active,
                canDelete = face.canDelete,
                binFileName = matchedLib?.fileName,
                binBytes = binBytes,
                previewPngBytes = pngBytes,
                previewIsGeneratedFallback = isFallback,
                sizeBytes = binBytes?.size ?: 0,
                md5Hex = matchedLib?.md5Hex.orEmpty(),
            )
            entries.add(entry)
            catalogThumbs.add(entry to finalBmp)
        }

        for (item in targetLib) {
            processed++
            onProgress?.invoke((processed * 70) / totalToProcess, "Kütüphane: ${item.name}")
            val binBytes = item.file.takeIf { it.exists() }?.let {
                try { it.readBytes() } catch (_: Exception) { null }
            }
            val onBand = bandById[item.id.trim()]
            val loadedBmp = WatchfacePreviewStore.loadPreviewForExport(context, item.id, item.name, item.file)
            val isFallback = loadedBmp == null
            val finalBmp = loadedBmp ?: renderFallbackPreviewBitmap(
                name = item.name,
                id = item.id,
                badge = if (onBand?.active == true) "AKTİF" else "KÜTÜPHANE",
                accentColor = Color.parseColor("#38BDF8"),
            )
            val pngBytes = bitmapToPngBytes(finalBmp)
            val entry = ExportEntryData(
                section = "kutuphane",
                id = item.id,
                name = item.name,
                activeOnBand = onBand?.active == true,
                canDelete = true,
                binFileName = item.fileName,
                binBytes = binBytes,
                previewPngBytes = pngBytes,
                previewIsGeneratedFallback = isFallback,
                sizeBytes = binBytes?.size ?: item.sizeBytes,
                md5Hex = item.md5Hex,
            )
            entries.add(entry)
            catalogThumbs.add(entry to finalBmp)
        }

        onProgress?.invoke(80, "Toplu önizleme kataloğu oluşturuluyor...")
        val catalogPngBytes = if (catalogThumbs.isNotEmpty()) {
            renderCatalogSheetPng(catalogThumbs, scope, deviceName)
        } else {
            null
        }

        onProgress?.invoke(90, "ZIP arşivi paketleniyor...")
        val exportedAt = synchronized(isoTsFmt) { isoTsFmt.format(Date()) }
        val result = writeZipArchive(
            outputStream = outputStream,
            scope = scope,
            entries = entries,
            catalogPngBytes = catalogPngBytes,
            deviceName = deviceName,
            deviceAddress = deviceAddress,
            exportedAt = exportedAt,
        )
        onProgress?.invoke(100, "ZIP hazır!")
        return result
    }

    /**
     * Pure-JVM ZIP writer — writes flat per-section folders (`bileklik/`, `kutuphane/`) where every watchface
     * has its preview PNG right beside its `.bin`, plus root `onizleme_katalogu.png`, `index.html`, and `manifest.json`.
     */
    fun writeZipArchive(
        outputStream: OutputStream,
        scope: ExportScope,
        entries: List<ExportEntryData>,
        catalogPngBytes: ByteArray?,
        deviceName: String,
        deviceAddress: String,
        exportedAt: String,
    ): ExportResult {
        val countingOut = CountingOutputStream(outputStream)
        val usedPaths = HashSet<String>()
        val manifestItems = mutableListOf<ManifestExportRecord>()
        var binCount = 0
        var realPreviewCount = 0

        fun uniquePath(candidate: String): String {
            if (usedPaths.add(candidate)) return candidate
            val dot = candidate.lastIndexOf('.')
            val base = if (dot > 0) candidate.substring(0, dot) else candidate
            val ext = if (dot > 0) candidate.substring(dot) else ""
            var i = 2
            while (true) {
                val next = "${base}_$i$ext"
                if (usedPaths.add(next)) return next
                i++
            }
        }

        ZipOutputStream(countingOut).use { zos ->
            val sectionCounters = mutableMapOf<String, Int>()
            for (e in entries) {
                val idx = (sectionCounters[e.section] ?: 0) + 1
                sectionCounters[e.section] = idx
                val prefix = String.format(Locale.US, "%02d", idx)
                val slug = sanitizeSlug(e.name, fallback = "tema")
                val idSafe = sanitizeSlug(e.id, fallback = "0")
                val baseName = "${prefix}_${slug}_$idSafe"

                val previewPath = uniquePath("${e.section}/$baseName.png")
                zos.putNextEntry(ZipEntry(previewPath))
                zos.write(e.previewPngBytes)
                zos.closeEntry()
                if (!e.previewIsGeneratedFallback) realPreviewCount++

                var writtenBinPath: String? = null
                if (e.binBytes != null && e.binBytes.isNotEmpty()) {
                    val binPath = uniquePath("${e.section}/$baseName.bin")
                    zos.putNextEntry(ZipEntry(binPath))
                    zos.write(e.binBytes)
                    zos.closeEntry()
                    writtenBinPath = binPath
                    binCount++
                }

                manifestItems.add(
                    ManifestExportRecord(
                        section = e.section,
                        id = e.id,
                        name = e.name,
                        activeOnBand = e.activeOnBand,
                        canDelete = e.canDelete,
                        sizeBytes = e.sizeBytes,
                        md5Hex = e.md5Hex,
                        previewPath = previewPath,
                        previewGeneratedFallback = e.previewIsGeneratedFallback,
                        binPath = writtenBinPath,
                    )
                )
            }

            if (catalogPngBytes != null && catalogPngBytes.isNotEmpty()) {
                val catPath = uniquePath("onizleme_katalogu.png")
                zos.putNextEntry(ZipEntry(catPath))
                zos.write(catalogPngBytes)
                zos.closeEntry()
            }

            val manifestJson = buildManifestJson(
                scope = scope,
                deviceName = deviceName,
                deviceAddress = deviceAddress,
                exportedAt = exportedAt,
                records = manifestItems,
                hasCatalogImage = catalogPngBytes != null && catalogPngBytes.isNotEmpty(),
            )
            zos.putNextEntry(ZipEntry(uniquePath("manifest.json")))
            zos.write(manifestJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            val html = buildOfflineGalleryHtml(
                scope = scope,
                deviceName = deviceName,
                exportedAt = exportedAt,
                records = manifestItems,
                hasCatalogImage = catalogPngBytes != null && catalogPngBytes.isNotEmpty(),
            )
            zos.putNextEntry(ZipEntry(uniquePath("index.html")))
            zos.write(html.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }

        val bandCnt = entries.count { it.section == "bileklik" }
        val libCnt = entries.count { it.section == "kutuphane" }
        return ExportResult(
            scope = scope,
            totalThemes = entries.size,
            bandThemesCount = bandCnt,
            libraryThemesCount = libCnt,
            binFilesIncluded = binCount,
            previewsIncluded = entries.size,
            realPreviewsCount = realPreviewCount,
            zipSizeBytes = countingOut.bytesWritten,
        )
    }

    private data class ManifestExportRecord(
        val section: String,
        val id: String,
        val name: String,
        val activeOnBand: Boolean,
        val canDelete: Boolean,
        val sizeBytes: Int,
        val md5Hex: String,
        val previewPath: String,
        val previewGeneratedFallback: Boolean,
        val binPath: String?,
    )

    private fun jsonEscape(s: String): String = buildString(s.length + 8) {
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
    }

    private fun htmlEscape(s: String): String = buildString(s.length + 8) {
        for (c in s) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(c)
            }
        }
    }

    private fun buildManifestJson(
        scope: ExportScope,
        deviceName: String,
        deviceAddress: String,
        exportedAt: String,
        records: List<ManifestExportRecord>,
        hasCatalogImage: Boolean,
    ): String {
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"app\": \"Band 10 Tema Hub\",\n")
        sb.append("  \"exportedAt\": \"${jsonEscape(exportedAt)}\",\n")
        sb.append("  \"scope\": \"${scope.name}\",\n")
        sb.append("  \"deviceName\": \"${jsonEscape(deviceName)}\",\n")
        sb.append("  \"deviceAddress\": \"${jsonEscape(deviceAddress)}\",\n")
        sb.append("  \"catalogImage\": ${if (hasCatalogImage) "\"onizleme_katalogu.png\"" else "null"},\n")
        sb.append("  \"totalThemes\": ${records.size},\n")
        sb.append("  \"binFilesIncluded\": ${records.count { it.binPath != null }},\n")
        sb.append("  \"previewsIncluded\": ${records.size},\n")
        sb.append("  \"note\": \"Mi Band 10 Bluetooth yazılımı bileklik belleğinden ham .bin çekmeye izin vermez; kütüphanede eşleşen tüm temaların .bin yedeği otomatik eklenir ve her temanın önizleme resmi pakette yer alır.\",\n")
        sb.append("  \"themes\": [\n")
        records.forEachIndexed { i, r ->
            val comma = if (i < records.lastIndex) "," else ""
            sb.append("    {\n")
            sb.append("      \"section\": \"${jsonEscape(r.section)}\",\n")
            sb.append("      \"id\": \"${jsonEscape(r.id)}\",\n")
            sb.append("      \"name\": \"${jsonEscape(r.name)}\",\n")
            sb.append("      \"activeOnBand\": ${r.activeOnBand},\n")
            sb.append("      \"canDelete\": ${r.canDelete},\n")
            sb.append("      \"sizeBytes\": ${r.sizeBytes},\n")
            sb.append("      \"md5\": \"${jsonEscape(r.md5Hex)}\",\n")
            sb.append("      \"previewPath\": \"${jsonEscape(r.previewPath)}\",\n")
            sb.append("      \"previewIsFallback\": ${r.previewGeneratedFallback},\n")
            sb.append("      \"binPath\": ${if (r.binPath != null) "\"${jsonEscape(r.binPath)}\"" else "null"}\n")
            sb.append("    }$comma\n")
        }
        sb.append("  ]\n")
        sb.append("}\n")
        return sb.toString()
    }

    private fun buildOfflineGalleryHtml(
        scope: ExportScope,
        deviceName: String,
        exportedAt: String,
        records: List<ManifestExportRecord>,
        hasCatalogImage: Boolean,
    ): String {
        val sb = StringBuilder()
        sb.append(
            """<!DOCTYPE html>
<html lang="tr">
<head>
<meta charset="UTF-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>Band 10 Tema Hub — Dışa Aktarılan Temalar</title>
<style>
*{box-sizing:border-box}
body{margin:0;padding:20px;background:#070B14;color:#F1F5F9;font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif}
.wrap{max-width:1120px;margin:0 auto}
header{background:#101829;border:1px solid #22304C;border-radius:18px;padding:18px 20px;margin-bottom:20px}
h1{margin:0 0 6px;font-size:22px}
.meta{color:#94A3B8;font-size:13px}
.sec-title{margin:24px 0 12px;font-size:17px;color:#38BDF8;display:flex;align-items:center;gap:8px}
.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(195px,1fr));gap:14px}
.card{background:#101829;border:1px solid #22304C;border-radius:16px;padding:12px;display:flex;flex-direction:column;align-items:center;gap:8px}
.card.active{border-color:#22C55E}
.thumb{width:136px;height:334px;border-radius:68px;object-fit:cover;background:#000;border:2px solid #2B3B5C}
.card.active .thumb{border-color:#22C55E}
.name{font-weight:700;font-size:14px;text-align:center;word-break:break-word}
.id{font-family:monospace;font-size:11.5px;color:#94A3B8}
.badges{display:flex;flex-wrap:wrap;gap:5px;justify-content:center}
.badge{font-size:10.5px;font-weight:700;padding:3px 8px;border-radius:999px;background:#1E293B;color:#CBD5E1}
.badge.ok{background:#052E1E;color:#4ADE80;border:1px solid #166534}
.badge.bin{background:#082F49;color:#38BDF8;border:1px solid #0369A1}
.badge.warn{background:#2E1D07;color:#FBBF24;border:1px solid #92400E}
a.dl{margin-top:auto;width:100%;text-align:center;text-decoration:none;background:#38BDF8;color:#051320;font-weight:700;font-size:12px;padding:8px;border-radius:10px}
a.cat{display:inline-block;margin-top:10px;color:#38BDF8;text-decoration:none;font-weight:600;font-size:13px}
</style>
</head>
<body>
<div class="wrap">
<header>
  <h1>⌚ Band 10 Tema Hub — Tema Arşivi</h1>
  <div class="meta">Kapsam: ${htmlEscape(scope.label)} · Cihaz: ${htmlEscape(deviceName.ifBlank { "Mi Band 10" })} · Tarih: ${htmlEscape(exportedAt)} · Toplam: ${records.size} tema</div>
"""
        )
        if (hasCatalogImage) {
            sb.append("""  <a class="cat" href="onizleme_katalogu.png" target="_blank">🖼️ Toplu Önizleme Kataloğunu Aç (onizleme_katalogu.png)</a>""")
        }
        sb.append("\n</header>\n")

        val sections = listOf("bileklik" to "⌚ Bileklikteki Temalar", "kutuphane" to "📚 Kütüphanemdeki Temalar")
        for ((secKey, secTitle) in sections) {
            val secItems = records.filter { it.section == secKey }
            if (secItems.isEmpty()) continue
            sb.append("<h2 class=\"sec-title\">$secTitle (${secItems.size})</h2>\n<div class=\"grid\">\n")
            for (r in secItems) {
                val activeCls = if (r.activeOnBand) " active" else ""
                sb.append("  <div class=\"card$activeCls\">\n")
                sb.append("    <a href=\"${htmlEscape(r.previewPath)}\" target=\"_blank\"><img class=\"thumb\" src=\"${htmlEscape(r.previewPath)}\" alt=\"${htmlEscape(r.name)}\" /></a>\n")
                sb.append("    <div class=\"name\">${htmlEscape(r.name)}</div>\n")
                sb.append("    <div class=\"id\">ID: ${htmlEscape(r.id)}</div>\n")
                sb.append("    <div class=\"badges\">")
                if (r.activeOnBand) sb.append("<span class=\"badge ok\">AKTİF</span>")
                if (r.binPath != null) {
                    sb.append("<span class=\"badge bin\">.BIN (${(r.sizeBytes / 1024).coerceAtLeast(1)} KB)</span>")
                } else {
                    sb.append("<span class=\"badge warn\">Sadece Önizleme</span>")
                }
                sb.append("</div>\n")
                if (r.binPath != null) {
                    sb.append("    <a class=\"dl\" href=\"${htmlEscape(r.binPath)}\" download>⬇️ .bin Dosyasını Aç</a>\n")
                }
                sb.append("  </div>\n")
            }
            sb.append("</div>\n")
        }
        sb.append("</div></body></html>\n")
        return sb.toString()
    }

    private fun bitmapToPngBytes(bmp: Bitmap): ByteArray {
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 95, baos)
        return baos.toByteArray()
    }

    /**
     * Generates a sleek 212x520 Mi Band 10 pill preview card when a stock band watchface has no local `.bin` or asset preview yet.
     */
    private fun renderFallbackPreviewBitmap(name: String, id: String, badge: String, accentColor: Int): Bitmap {
        val w = 212
        val h = 520
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.BLACK)

        val pillRect = RectF(4f, 4f, w - 4f, h - 4f)
        val clipPath = Path().apply { addRoundRect(pillRect, w / 2f, w / 2f, Path.Direction.CW) }
        c.save()
        c.clipPath(clipPath)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(Color.parseColor("#13233D"), Color.parseColor("#0A1120"), Color.parseColor("#050912")),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

        // Badge pill at top
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        }
        val badgeRect = RectF(34f, 64f, w - 34f, 94f)
        c.drawRoundRect(badgeRect, 15f, 15f, badgePaint)
        val badgeTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            textSize = 13f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        c.drawText(badge, w / 2f, 84f, badgeTxt)

        // Big stylized clock mockup
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 66f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        c.drawText("10", w / 2f, 198f, timePaint)
        val minPaint = Paint(timePaint).apply { color = accentColor }
        c.drawText("09", w / 2f, 266f, minPaint)

        // Watchface title (wrapped up to 2 lines)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F1F5F9")
            textSize = 17f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val cleanName = name.trim().ifBlank { "Mi Band 10 Tema" }
        val lines = wrapText(cleanName, 16, 2)
        var ty = 342f
        for (ln in lines) {
            c.drawText(ln, w / 2f, ty, titlePaint)
            ty += 22f
        }

        // ID & note
        val idPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 12f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.MONOSPACE
        }
        c.drawText("ID: ${id.take(14)}", w / 2f, 412f, idPaint)
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 11f
            textAlign = Paint.Align.CENTER
        }
        c.drawText("Band 10 Tema Hub", w / 2f, 452f, subPaint)
        c.restore()

        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = accentColor
            alpha = 180
        }
        c.drawRoundRect(pillRect, w / 2f, w / 2f, rimPaint)
        return bmp
    }

    /**
     * Renders a crisp dark-mode contact sheet PNG (`onizleme_katalogu.png`) displaying every exported theme.
     */
    private fun renderCatalogSheetPng(
        items: List<Pair<ExportEntryData, Bitmap>>,
        scope: ExportScope,
        deviceName: String,
    ): ByteArray {
        val count = items.size
        val cols = when {
            count <= 2 -> count.coerceAtLeast(1)
            count <= 4 -> count
            count <= 9 -> 3
            else -> 4
        }
        val rows = (count + cols - 1) / cols
        val thumbW = 160
        val thumbH = 392
        val cardPad = 14
        val cardHeaderH = 66
        val cardW = thumbW + cardPad * 2
        val cardH = thumbH + cardHeaderH + cardPad * 2
        val gap = 18
        val topBannerH = 88

        val totalW = cols * cardW + (cols + 1) * gap
        val totalH = topBannerH + rows * cardH + (rows + 1) * gap
        // Cap huge catalogs safely for mobile RAM while staying razor-sharp
        val scale = if (totalH > 4096) 4096f / totalH.toFloat() else 1f
        val bmpW = (totalW * scale).toInt().coerceAtLeast(1)
        val bmpH = (totalH * scale).toInt().coerceAtLeast(1)

        val out = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.scale(scale, scale)
        c.drawColor(Color.parseColor("#070B14"))

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 24f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 13.5f
            textAlign = Paint.Align.CENTER
        }
        c.drawText("BAND 10 TEMA HUB — ÖNİZLEME KATALOĞU", totalW / 2f, 38f, titlePaint)
        c.drawText("${scope.label} · ${deviceName.ifBlank { "Mi Band 10" }} · $count Tema", totalW / 2f, 64f, subPaint)

        val cardBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#101829") }
        val cardBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F1F5F9")
            textSize = 13.5f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 11f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.MONOSPACE
        }
        val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 10.5f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        items.forEachIndexed { idx, (entry, thumbBmp) ->
            val r = idx / cols
            val col = idx % cols
            val x = gap + col * (cardW + gap)
            val y = topBannerH + gap + r * (cardH + gap)
            val cardRect = RectF(x.toFloat(), y.toFloat(), (x + cardW).toFloat(), (y + cardH).toFloat())
            val accent = when {
                entry.activeOnBand -> Color.parseColor("#22C55E")
                entry.section == "bileklik" -> Color.parseColor("#38BDF8")
                else -> Color.parseColor("#A78BFA")
            }
            c.drawRoundRect(cardRect, 16f, 16f, cardBg)
            cardBorder.color = Color.argb(130, Color.red(accent), Color.green(accent), Color.blue(accent))
            c.drawRoundRect(cardRect, 16f, 16f, cardBorder)

            val tx = (x + cardPad).toFloat()
            val ty = (y + cardPad).toFloat()
            val thumbRect = RectF(tx, ty, tx + thumbW, ty + thumbH)
            val pillClip = Path().apply { addRoundRect(thumbRect, thumbW / 2f, thumbW / 2f, Path.Direction.CW) }
            c.save()
            c.clipPath(pillClip)
            c.drawColor(Color.BLACK)
            c.drawBitmap(thumbBmp, Rect(0, 0, thumbBmp.width, thumbBmp.height), thumbRect, imgPaint)
            c.restore()

            val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = accent
            }
            c.drawRoundRect(thumbRect, thumbW / 2f, thumbW / 2f, rim)

            val cx = x + cardW / 2f
            val baseTextY = ty + thumbH + 20f
            val shortName = if (entry.name.length > 20) entry.name.take(19) + "…" else entry.name
            c.drawText(shortName, cx, baseTextY, namePaint)
            c.drawText("ID: ${entry.id.take(12)}", cx, baseTextY + 17f, metaPaint)

            val tagText = buildString {
                append(if (entry.section == "bileklik") "BİLEKLİK" else "KÜTÜPHANE")
                if (entry.activeOnBand) append(" · AKTİF")
                if (entry.binBytes != null) append(" · .BIN")
            }
            tagPaint.color = accent
            c.drawText(tagText, cx, baseTextY + 34f, tagPaint)
        }

        val bytes = bitmapToPngBytes(out)
        out.recycle()
        return bytes
    }

    private fun wrapText(text: String, maxCharsPerLine: Int, maxLines: Int): List<String> {
        if (text.length <= maxCharsPerLine) return listOf(text)
        val words = text.split(Regex("\\s+"))
        val out = mutableListOf<String>()
        var cur = StringBuilder()
        for (w in words) {
            if (cur.isEmpty()) {
                cur.append(w.take(maxCharsPerLine))
            } else if (cur.length + 1 + w.length <= maxCharsPerLine) {
                cur.append(' ').append(w)
            } else {
                out.add(cur.toString())
                if (out.size >= maxLines) return out
                cur = StringBuilder(w.take(maxCharsPerLine))
            }
        }
        if (cur.isNotEmpty() && out.size < maxLines) out.add(cur.toString())
        return out
    }

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len.toLong()
        }

        override fun flush() = delegate.flush()
        override fun close() = delegate.flush() // Keep caller stream open when needed
    }
}
