// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.map.CustomHttpTileSource
import com.kostadinosk.pulsemesh.map.LocalArchiveTileSource
import com.kostadinosk.pulsemesh.map.MapLayerStyle
import com.kostadinosk.pulsemesh.map.TileSourceRegistry
import com.kostadinosk.pulsemesh.util.NativeTileMapManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Task11MapsAndTileSourceTest {

    @After
    fun tearDown() {
        TileSourceRegistry.customTileSource = null
    }

    @Test
    fun defaultBuildTileUrls_returnsEmptyWithZeroHardcodedOsmOrArcgisUrls() {
        TileSourceRegistry.customTileSource = null
        val banned = listOf("openstreetmap.org", "arcgisonline.com", "opentopomap.org", "tile.osm")
        for (style in MapLayerStyle.entries) {
            val urls = NativeTileMapManager.buildTileUrlsForStyle(style, 12, 2317, 1581)
            // Only satellite has a built-in raster source (EOX Sentinel-2 cloudless, no key, attribution shown).
            if (style == MapLayerStyle.SATELLITE) {
                assertEquals(1, urls.size)
                assertTrue(urls[0].startsWith("https://tiles.maps.eox.at/"))
            } else {
                assertTrue("Expected zero hardcoded URLs for $style, got $urls", urls.isEmpty())
            }
            assertTrue("No OSM, ArcGIS or OpenTopoMap servers for $style", urls.none { u -> banned.any { u.contains(it) } })
        }
        assertNull(TileSourceRegistry.activeBulkDownloadSource())
        assertEquals(TileSourceRegistry.OSM_ODBL_ATTRIBUTION, TileSourceRegistry.activeAttribution())
        assertEquals(TileSourceRegistry.EOX_ATTRIBUTION, TileSourceRegistry.activeAttribution(MapLayerStyle.SATELLITE))
    }

    @Test
    fun customTileSource_requiresTermsAcceptedAndBulkFlag() {
        val unaccepted = CustomHttpTileSource(
            urlTemplate = "https://tiles.example.org/{z}/{x}/{y}.png",
            allowsBulkDownload = true,
            termsAccepted = false
        )
        TileSourceRegistry.customTileSource = unaccepted
        assertNull(unaccepted.buildTileUrl(10, 1, 2))
        assertNull(TileSourceRegistry.activeBulkDownloadSource())
        assertTrue(NativeTileMapManager.buildTileUrlsForStyle(MapLayerStyle.STANDARD, 10, 1, 2).isEmpty())

        val accepted = unaccepted.copy(termsAccepted = true, attribution = "© Example Map + OSM (ODbL)")
        TileSourceRegistry.customTileSource = accepted
        assertEquals("https://tiles.example.org/10/1/2.png", accepted.buildTileUrl(10, 1, 2))
        assertEquals(listOf("https://tiles.example.org/10/1/2.png"), NativeTileMapManager.buildTileUrlsForStyle(MapLayerStyle.STANDARD, 10, 1, 2))
        assertEquals(accepted, TileSourceRegistry.activeBulkDownloadSource())
        assertEquals("© Example Map + OSM (ODbL)", TileSourceRegistry.activeAttribution())
    }

    @Test
    fun localArchiveTileSource_alwaysUsesOsmOdblAttributionAndZeroNetworkUrls() {
        val local = LocalArchiveTileSource()
        assertNull(local.buildTileUrl(12, 100, 200))
        assertTrue(local.attribution.contains("OpenStreetMap"))
        assertTrue(local.attribution.contains("ODbL"))
    }
}
