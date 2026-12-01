// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.map

/**
 * Implementation-independent map tile source abstraction.
 *
 * PulseMesh does not hard-code bulk downloads against public OpenStreetMap volunteer servers
 * (`tile.openstreetmap.org`) or proprietary Esri ArcGIS imagery (`server.arcgisonline.com`).
 * Users either import offline `.mbtiles` / `.pmtiles` packs (recommended) or explicitly
 * configure a custom tile source URL template and accept its terms of use.
 */
interface TileSource {
    val id: String
    val name: String
    val attribution: String
    val allowsBulkDownload: Boolean
    val termsAccepted: Boolean

    /** Returns an HTTP(S) tile URL for `(z, x, y)`, or null for local-only archive sources. */
    fun buildTileUrl(z: Int, x: Int, y: Int): String?
}

data class LocalArchiveTileSource(
    override val id: String = "local_archive",
    override val name: String = "Offline .mbtiles / .pmtiles Pack",
    override val attribution: String = "© OpenStreetMap contributors (ODbL)"
) : TileSource {
    override val allowsBulkDownload: Boolean = false
    override val termsAccepted: Boolean = true
    override fun buildTileUrl(z: Int, x: Int, y: Int): String? = null
}

data class CustomHttpTileSource(
    override val id: String = "custom_http",
    override val name: String = "Custom Tile Server",
    val urlTemplate: String,
    override val attribution: String = "© OpenStreetMap contributors (ODbL)",
    override val allowsBulkDownload: Boolean = false,
    override val termsAccepted: Boolean = false
) : TileSource {
    override fun buildTileUrl(z: Int, x: Int, y: Int): String? {
        if (!termsAccepted) return null
        val clean = urlTemplate.trim()
        if (!clean.startsWith("https://") && !clean.startsWith("http://127.0.0.1") && !clean.startsWith("http://localhost")) {
            return null
        }
        return clean
            .replace("{z}", z.toString())
            .replace("{x}", x.toString())
            .replace("{y}", y.toString())
    }
}

object TileSourceRegistry {
    const val OSM_ODBL_ATTRIBUTION = "© OpenStreetMap contributors (ODbL)"

    @Volatile
    var customTileSource: CustomHttpTileSource? = null

    fun activeAttribution(): String {
        val custom = customTileSource
        return if (custom != null && custom.termsAccepted && custom.attribution.isNotBlank()) {
            custom.attribution
        } else {
            OSM_ODBL_ATTRIBUTION
        }
    }

    fun activeBulkDownloadSource(): CustomHttpTileSource? {
        val custom = customTileSource ?: return null
        return if (custom.termsAccepted && custom.allowsBulkDownload && custom.buildTileUrl(0, 0, 0) != null) {
            custom
        } else {
            null
        }
    }
}
