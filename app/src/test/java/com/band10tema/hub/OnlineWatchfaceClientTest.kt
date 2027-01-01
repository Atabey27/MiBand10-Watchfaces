package com.band10tema.hub

import com.band10tema.hub.cloud.AmazfitFilter
import com.band10tema.hub.cloud.OnlineSourceTab
import com.band10tema.hub.cloud.OnlineWatchfaceClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineWatchfaceClientTest {

    @Test
    fun sourceTabs_startsWithAmazfitAndGithubAndExcludesHubStore() {
        val tabs = OnlineSourceTab.entries
        assertEquals(3, tabs.size)
        assertEquals(OnlineSourceTab.AMAZFIT_WEB, tabs[0])
        assertEquals(OnlineSourceTab.GITHUB_COMMUNITY, tabs[1])
        assertEquals(OnlineSourceTab.DIRECT_URL, tabs[2])
        assertTrue(tabs.none { it.label.contains("Tema Hub", ignoreCase = true) })
    }

    @Test
    fun isWatchfaceDownloadUrl_detectsAmazfitAndDirectBinFaceUrls() {
        assertTrue(OnlineWatchfaceClient.isWatchfaceDownloadUrl("https://amazfitwatchfaces.com/dl/mi-band/bin/674/test.bin"))
        assertTrue(OnlineWatchfaceClient.isWatchfaceDownloadUrl("https://example.com/files/custom.face?v=2"))
        assertFalse(OnlineWatchfaceClient.isWatchfaceDownloadUrl("https://amazfitwatchfaces.com/mi-band/view/674"))
    }

    @Test
    fun isLikelyBand10Watchface_filtersOutBipProAndTinyFiles() {
        assertFalse(OnlineWatchfaceClient.isLikelyBand10Watchface("norulab/bip-faces", "Amazfit Bip", "norulab-banquise-bip.bin", 17400))
        assertFalse(OnlineWatchfaceClient.isLikelyBand10Watchface("dev/rezero", "Mi Band 10 Pro watchface", "SubaruRBD.face", 1756348))
        assertFalse(OnlineWatchfaceClient.isLikelyBand10Watchface("dev/band10-watchface", "Smart Band 10", "tiny.bin", 4096))
        assertTrue(OnlineWatchfaceClient.isLikelyBand10Watchface("utsabfdahal/band10-toolkit", "Xiaomi Smart Band 10 watch faces", "carbon-signal.face", 53056))
    }

    @Test
    fun isAdHost_blocksAdNetworksAndAllowsAmazfitAndGithub() {
        assertTrue(OnlineWatchfaceClient.isAdHost("pagead2.googlesyndication.com"))
        assertTrue(OnlineWatchfaceClient.isAdHost("googleads.g.doubleclick.net"))
        assertTrue(OnlineWatchfaceClient.isAdHost("ep1.adtrafficquality.google"))
        assertFalse(OnlineWatchfaceClient.isAdHost("amazfitwatchfaces.com"))
        assertFalse(OnlineWatchfaceClient.isAdHost("github.com"))
        assertFalse(OnlineWatchfaceClient.isAdHost("raw.githubusercontent.com"))
    }

    @Test
    fun curatedCommunityThemes_excludesOwnThemesAndFilterWorks() {
        val all = OnlineWatchfaceClient.curatedCommunityThemes()
        assertTrue(all.size >= 24)
        assertTrue(all.all { it.binUrl.startsWith("https://") })
        assertTrue(all.none { it.binUrl.contains("Atabey27", ignoreCase = true) })
        assertTrue(all.none { it.author.contains("Band 10 Tema Hub", ignoreCase = true) })
        val retro = OnlineWatchfaceClient.filterThemes(all, "Retro", "amber")
        assertEquals(1, retro.size)
        assertEquals("Retro LCD Amber", retro[0].name)
    }

    @Test
    fun parseOpenCatalogJson_parsesWatchfacesCleanly() {
        val sampleJson = """
            {
              "themes": [
                {
                  "id": "261231802",
                  "name": "Airport Split-Flap",
                  "series": "V17 Sıra Dışı",
                  "category": "Sıra Dışı",
                  "sizeBytes": 981552,
                  "hasAod": true,
                  "binPath": "bins/261231802_02-airport-split-flap.bin",
                  "previewPath": "previews/261231802_02-airport-split-flap.png",
                  "author": "Topluluk"
                }
              ]
            }
        """.trimIndent()
        val parsed = OnlineWatchfaceClient.parseOpenCatalogJson(sampleJson, "https://raw.githubusercontent.com/x/y/main/online_catalog/")
        assertEquals(1, parsed.size)
        assertEquals("Airport Split-Flap", parsed[0].name)
        assertEquals("https://raw.githubusercontent.com/x/y/main/online_catalog/previews/261231802_02-airport-split-flap.png", parsed[0].previewUrl)
    }

    @Test
    fun parseAmazfitPageJson_andDownloadsJson_normalizesUrlsAndSkipsRpk() {
        assertTrue(AmazfitFilter.entries.all { it.url.contains("compatible=Smart_Band_10") && it.url.contains("package=bin") })
        assertEquals(
            "https://amazfitwatchfaces.com/search/mi-band/text/neon%20clock?compatible=Smart_Band_10&package=bin",
            OnlineWatchfaceClient.amazfitSearchUrl("neon clock"),
        )

        val pageJson = """
            {
              "url": "https://amazfitwatchfaces.com/mi-band/fresh?compatible=Smart_Band_10&package=bin",
              "title": "Fresh Xiaomi Smart Band 10",
              "prevUrl": "#",
              "nextUrl": "/mi-band/fresh/p/2?compatible=Smart_Band_10&package=bin",
              "items": [
                {
                  "id": "673",
                  "title": "Arcade80s",
                  "viewUrl": "/mi-band/view/673",
                  "imgUrl": "/storage/mi-band/img/1798407571_a94e2b697e.png",
                  "author": "MiZo20",
                  "stars": "4",
                  "views": "364",
                  "downloads": "77"
                }
              ]
            }
        """.trimIndent()
        val payload = OnlineWatchfaceClient.parseAmazfitPageJson(pageJson)
        assertEquals("", payload.prevUrl)
        assertEquals("https://amazfitwatchfaces.com/mi-band/fresh/p/2?compatible=Smart_Band_10&package=bin", payload.nextUrl)
        assertEquals(1, payload.items.size)
        assertEquals("Arcade80s", payload.items[0].title)
        assertEquals("https://amazfitwatchfaces.com/mi-band/view/673", payload.items[0].viewUrl)
        assertEquals("https://amazfitwatchfaces.com/storage/mi-band/img/1798407571_a94e2b697e.png", payload.items[0].previewUrl)

        val dlJson = """
            {
              "files": [
                {"url": "/dl/mi-band/bin/665/eventhorizon.bin", "label": "Event Horizon AOD"},
                {"url": "/dl/mi-band/rpk/999/miniapp.rpk", "label": "Mini App"}
              ]
            }
        """.trimIndent()
        val opts = OnlineWatchfaceClient.parseAmazfitDownloadsJson(dlJson)
        assertEquals(1, opts.size)
        assertEquals("https://amazfitwatchfaces.com/dl/mi-band/bin/665/eventhorizon.bin", opts[0].url)
        assertEquals("eventhorizon.bin", opts[0].fileName)
    }
}
