package com.band10tema.hub

import com.band10tema.hub.bt.ExportEntryData
import com.band10tema.hub.bt.ExportScope
import com.band10tema.hub.bt.WatchfaceZipExporter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class WatchfaceZipExporterTest {

    private fun fakePng(tag: Int): ByteArray =
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, tag.toByte())

    private fun fakeBin(tag: Int): ByteArray =
        byteArrayOf(0x5A, 0xA5.toByte(), 0x34, 0x12, tag.toByte(), 0x01, 0x02, 0x03)

    @Test
    fun sanitizeSlug_transliteratesTurkishAndRemovesSymbols() {
        assertEquals("Gunes_Isigi_Ozel", WatchfaceZipExporter.sanitizeSlug("Güneş Işığı — Özel!"))
        assertEquals("Cagdas_Tema_10", WatchfaceZipExporter.sanitizeSlug("  Çağdaş / Tema #10 "))
        assertEquals("tema", WatchfaceZipExporter.sanitizeSlug("   ???   "))
    }

    @Test
    fun writeZipArchive_includesEveryPreviewBinCatalogHtmlAndManifest() {
        val entries = listOf(
            ExportEntryData(
                section = "bileklik",
                id = "261231801",
                name = "Nixie Vacuum Tube",
                activeOnBand = true,
                canDelete = true,
                binFileName = "261231801_nixie.bin",
                binBytes = fakeBin(1),
                previewPngBytes = fakePng(1),
                previewIsGeneratedFallback = false,
                sizeBytes = 8,
                md5Hex = "abcd1234",
            ),
            ExportEntryData(
                section = "bileklik",
                id = "100001",
                name = "Stok Fabrika Kadran",
                activeOnBand = false,
                canDelete = false,
                binFileName = null,
                binBytes = null,
                previewPngBytes = fakePng(2),
                previewIsGeneratedFallback = true,
                sizeBytes = 0,
                md5Hex = "",
            ),
            ExportEntryData(
                section = "kutuphane",
                id = "261231802",
                name = "Airport Split-Flap",
                activeOnBand = false,
                canDelete = true,
                binFileName = "261231802_split.bin",
                binBytes = fakeBin(3),
                previewPngBytes = fakePng(3),
                previewIsGeneratedFallback = false,
                sizeBytes = 8,
                md5Hex = "efgh5678",
            ),
        )

        val baos = ByteArrayOutputStream()
        val res = WatchfaceZipExporter.writeZipArchive(
            outputStream = baos,
            scope = ExportScope.ALL,
            entries = entries,
            catalogPngBytes = fakePng(99),
            deviceName = "Xiaomi Smart Band 10",
            deviceAddress = "04:34:C3:69:07:89",
            exportedAt = "2027-01-01 15:20:00",
        )

        assertEquals(3, res.totalThemes)
        assertEquals(2, res.bandThemesCount)
        assertEquals(1, res.libraryThemesCount)
        assertEquals(2, res.binFilesIncluded)
        assertEquals(3, res.previewsIncluded)
        assertEquals(2, res.realPreviewsCount)
        assertTrue(res.zipSizeBytes > 0)

        val unzipped = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(baos.toByteArray())).use { zis ->
            var ze = zis.nextEntry
            while (ze != null) {
                unzipped[ze.name] = zis.readBytes()
                zis.closeEntry()
                ze = zis.nextEntry
            }
        }

        // Every watchface has its preview PNG right next to its .bin
        assertArrayEquals(fakePng(1), unzipped["bileklik/01_Nixie_Vacuum_Tube_261231801.png"])
        assertArrayEquals(fakeBin(1), unzipped["bileklik/01_Nixie_Vacuum_Tube_261231801.bin"])
        assertArrayEquals(fakePng(2), unzipped["bileklik/02_Stok_Fabrika_Kadran_100001.png"])
        assertTrue(!unzipped.containsKey("bileklik/02_Stok_Fabrika_Kadran_100001.bin"))
        assertArrayEquals(fakePng(3), unzipped["kutuphane/01_Airport_Split_Flap_261231802.png"])
        assertArrayEquals(fakeBin(3), unzipped["kutuphane/01_Airport_Split_Flap_261231802.bin"])

        // Root catalog, manifest, and offline gallery HTML
        assertArrayEquals(fakePng(99), unzipped["onizleme_katalogu.png"])
        val manifest = String(unzipped.getValue("manifest.json"), Charsets.UTF_8)
        assertTrue(manifest.contains("\"totalThemes\": 3"))
        assertTrue(manifest.contains("\"binFilesIncluded\": 2"))
        assertTrue(manifest.contains("Nixie Vacuum Tube"))
        assertTrue(manifest.contains("Airport Split-Flap"))

        val html = String(unzipped.getValue("index.html"), Charsets.UTF_8)
        assertTrue(html.contains("onizleme_katalogu.png"))
        assertTrue(html.contains("bileklik/01_Nixie_Vacuum_Tube_261231801.png"))
        assertTrue(html.contains("kutuphane/01_Airport_Split_Flap_261231802.bin"))
    }
}
