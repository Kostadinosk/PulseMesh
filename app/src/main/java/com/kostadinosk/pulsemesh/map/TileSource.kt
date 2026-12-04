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

    // Built-in online sources that need no account or API key and allow use from apps.
    // Terms were checked on 2026-12-04; see docs/THIRD_PARTY.md.
    const val OPENFREEMAP_LIBERTY_STYLE = "https://tiles.openfreemap.org/styles/liberty"
    const val OPENFREEMAP_ATTRIBUTION = "© OpenFreeMap © OpenMapTiles Data from OpenStreetMap"
    const val EOX_SATELLITE_TEMPLATE =
        "https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless-2025_3857/default/g/{z}/{y}/{x}.jpg"
    const val EOX_SATELLITE_MAX_ZOOM = 14
    const val EOX_ATTRIBUTION =
        "Sentinel-2 cloudless - https://s2maps.eu by EOX IT Services GmbH (Contains modified Copernicus Sentinel data 2025)"
    const val TERRAIN_DEM_TEMPLATE = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"
    const val TERRAIN_ATTRIBUTION = "Terrain: Mapzen/AWS Terrain Tiles"

    private fun hasUsableCustomSource(): Boolean {
        val c = customTileSource ?: return false
        return c.termsAccepted && c.buildTileUrl(0, 0, 0) != null
    }

    /**
     * Full only: street and topo maps use OpenFreeMap vector tiles through MapLibre when online and
     * no custom tile source is configured. Lite has no vector renderer, so it returns null.
     */
    fun vectorBasemapStyleUrl(style: MapLayerStyle, online: Boolean): String? {
        if (!online || !com.kostadinosk.pulsemesh.BuildConfig.IS_FULL_FLAVOR || hasUsableCustomSource()) return null
        return if (style == MapLayerStyle.STANDARD || style == MapLayerStyle.TOPO) OPENFREEMAP_LIBERTY_STYLE else null
    }

    /** Keyless raster tile for [style], or null. Only satellite has one (EOX Sentinel-2 cloudless). */
    fun builtInRasterTileUrl(style: MapLayerStyle, z: Int, x: Int, y: Int): String? {
        if (style != MapLayerStyle.SATELLITE || z !in 0..EOX_SATELLITE_MAX_ZOOM) return null
        return EOX_SATELLITE_TEMPLATE.replace("{z}", z.toString()).replace("{x}", x.toString()).replace("{y}", y.toString())
    }

    fun activeAttribution(style: MapLayerStyle? = null, online: Boolean = true): String {
        val custom = customTileSource
        if (custom != null && custom.termsAccepted && custom.attribution.isNotBlank()) return custom.attribution
        if (style == MapLayerStyle.SATELLITE) return EOX_ATTRIBUTION
        if (style != null && vectorBasemapStyleUrl(style, online) != null) {
            return if (style == MapLayerStyle.TOPO) "$OPENFREEMAP_ATTRIBUTION · $TERRAIN_ATTRIBUTION" else OPENFREEMAP_ATTRIBUTION
        }
        return OSM_ODBL_ATTRIBUTION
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
