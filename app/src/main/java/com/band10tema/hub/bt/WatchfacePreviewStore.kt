package com.band10tema.hub.bt

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.band10tema.hub.protocol.WatchfacePreviewDecoder
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Loads, extracts, and caches Mi Band 10 watchface preview thumbnails:
 * 1. In-memory cache (`ConcurrentHashMap`)
 * 2. Disk cache (`filesDir/previews/<id>.png`) extracted from `.bin`/`.face` OR user-assigned
 * 3. Live decode from matching `.bin` inside `filesDir/watchfaces/`
 * 4. Bundled `assets/previews/<id>.png`
 * 5. Bundled asset name-match fallback (covers V3/V4/Modern themes even if ID differs)
 */
object WatchfacePreviewStore {
    private const val MAX_HEIGHT_PX = 520
    private val memoryCache = ConcurrentHashMap<String, Bitmap>()

    private val NAME_TO_ASSET_ID: List<Pair<String, String>> = listOf(
        "aura glass" to "261229101",
        "nordic platinum" to "261229102",
        "taycan" to "261229103",
        "obsidian gold" to "261229004",
        "solar ultra" to "261229105",
        "deep ocean" to "261229106",
        "midnight amethyst" to "261229107",
        "amethyst" to "261229107",
        "mono swiss" to "261229008",
        "emerald chrono" to "261229009",
        "orbital cosmos" to "261229110",
        "cyberpunk" to "261229111",
        "crimson katana" to "261229112",
        "ferrari" to "261229112",
        "aurora" to "261229113",
        "chrono luxe" to "261108201",
        "cyber titanium" to "261108202",
        "cyber hud" to "261108202",
    )

    private fun previewDir(context: Context): File {
        val dir = File(context.filesDir, "previews")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun cacheFile(context: Context, id: String): File {
        val safeId = id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(previewDir(context), "$safeId.png")
    }

    private fun scaleDownIfNeeded(bmp: Bitmap): Bitmap {
        if (bmp.height <= MAX_HEIGHT_PX) return bmp
        val ratio = MAX_HEIGHT_PX.toFloat() / bmp.height.toFloat()
        val newW = (bmp.width * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bmp, newW, MAX_HEIGHT_PX, true)
    }

    private fun writePngAtomic(dest: File, bmp: Bitmap) {
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 92, fos)
            fos.flush()
        }
        if (dest.exists()) dest.delete()
        tmp.renameTo(dest)
    }

    fun extractAndCacheFromBin(context: Context, id: String, binBytes: ByteArray): Bitmap? {
        return try {
            val decoded = WatchfacePreviewDecoder.decodePreviewFromBin(binBytes)
            val rawBmp = if (decoded != null) {
                Bitmap.createBitmap(decoded.argbPixels, decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
            } else {
                val pngBytes = WatchfacePreviewDecoder.extractEmbeddedPngBytes(binBytes) ?: return null
                BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size) ?: return null
            }
            val finalBmp = scaleDownIfNeeded(rawBmp)
            writePngAtomic(cacheFile(context, id), finalBmp)
            memoryCache[id] = finalBmp
            BandSessionManager.bumpPreviewVersion()
            finalBmp
        } catch (_: Exception) {
            null
        }
    }

    fun saveCustomPreview(context: Context, id: String, imageBytes: ByteArray): Boolean {
        return try {
            val decoded = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size) ?: return false
            val finalBmp = scaleDownIfNeeded(decoded)
            writePngAtomic(cacheFile(context, id), finalBmp)
            memoryCache[id] = finalBmp
            BandSessionManager.bumpPreviewVersion()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun loadPreview(context: Context, id: String, name: String = "", binFile: File? = null): Bitmap? {
        // 1. Memory cache
        memoryCache[id]?.let { return it }

        // 2. Disk cache (filesDir/previews/<id>.png)
        val disk = cacheFile(context, id)
        if (disk.exists() && disk.length() > 0) {
            BitmapFactory.decodeFile(disk.absolutePath)?.let { bmp ->
                memoryCache[id] = bmp
                return bmp
            }
        }

        // 3. Live decode from explicit binFile or matching watchfaces/<id>_*.bin
        val candidateBin = binFile ?: findMatchingLibraryBin(context, id)
        if (candidateBin != null && candidateBin.exists()) {
            try {
                extractAndCacheFromBin(context, id, candidateBin.readBytes())?.let { return it }
            } catch (_: Exception) {
            }
        }

        // 4. Bundled asset by exact ID
        loadAssetById(context, id)?.let { bmp ->
            memoryCache[id] = bmp
            return bmp
        }

        // 5. Bundled asset by normalized watchface name
        val lowName = name.lowercase(Locale.ROOT)
        if (lowName.isNotBlank()) {
            for ((keyword, assetId) in NAME_TO_ASSET_ID) {
                if (lowName.contains(keyword)) {
                    loadAssetById(context, assetId)?.let { bmp ->
                        memoryCache[id] = bmp
                        return bmp
                    }
                }
            }
        }

        return null
    }

    fun loadPreviewForExport(context: Context, id: String, name: String = "", binFile: File? = null): Bitmap? {
        // Prefer full-resolution decode directly from .bin when available so exported PNGs are crisp 212x520
        val candidateBin = binFile ?: findMatchingLibraryBin(context, id)
        if (candidateBin != null && candidateBin.exists()) {
            try {
                val raw = candidateBin.readBytes()
                val decoded = WatchfacePreviewDecoder.decodePreviewFromBin(raw)
                if (decoded != null) {
                    return Bitmap.createBitmap(decoded.argbPixels, decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
                }
                val pngBytes = WatchfacePreviewDecoder.extractEmbeddedPngBytes(raw)
                if (pngBytes != null) {
                    BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)?.let { return it }
                }
            } catch (_: Exception) {
            }
        }
        return loadPreview(context, id, name, binFile)
    }

    private fun findMatchingLibraryBin(context: Context, id: String): File? {
        val dir = File(context.filesDir, "watchfaces")
        if (!dir.exists()) return null
        return dir.listFiles { f -> f.isFile && f.name.startsWith("${id}_") }?.firstOrNull()
    }

    private fun loadAssetById(context: Context, assetId: String): Bitmap? {
        return try {
            context.assets.open("previews/$assetId.png").use { ins ->
                BitmapFactory.decodeStream(ins)
            }
        } catch (_: Exception) {
            null
        }
    }
}
