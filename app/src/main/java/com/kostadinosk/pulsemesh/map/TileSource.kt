// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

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

/** How a user supplied web address is read as a map. */
enum class CustomMapKind(val label: String, val hint: String) {
    /** `https://host/{z}/{x}/{y}.png` (OpenStreetMap style, y counted from the top). */
    XYZ("XYZ tiles", "https://tiles.example.org/{z}/{x}/{y}.png"),
    /** Same as XYZ but y counted from the bottom (TMS). */
    TMS("TMS tiles", "https://tiles.example.org/{z}/{x}/{y}.png"),
    /** WMS GetMap server. `{bbox}` becomes the tile box in EPSG:3857. */
    WMS("WMS server", "https://host/wms?service=WMS&version=1.1.1&request=GetMap&layers=NAME&styles=&format=image/png&transparent=false&srs=EPSG:3857&width=256&height=256&bbox={bbox}"),
    /** MapLibre / Mapbox style.json (vector map). Full build only, needs internet. */
    STYLE_JSON("Vector style", "https://host/style.json")
}

data class CustomHttpTileSource(
    override val id: String = "custom_http",
    override val name: String = "Custom Tile Server",
    val urlTemplate: String,
    override val attribution: String = "© OpenStreetMap contributors (ODbL)",
    override val allowsBulkDownload: Boolean = false,
    override val termsAccepted: Boolean = false,
    val kind: CustomMapKind = CustomMapKind.XYZ
) : TileSource {

    private fun urlAllowed(clean: String): Boolean =
        clean.startsWith("https://") || clean.startsWith("http://127.0.0.1") || clean.startsWith("http://localhost")

    /** True when the address is usable for [kind] (right placeholders, safe scheme). */
    fun isValid(): Boolean {
        val clean = urlTemplate.trim()
        if (!urlAllowed(clean)) return false
        return when (kind) {
            CustomMapKind.XYZ, CustomMapKind.TMS ->
                clean.contains("{z}") && clean.contains("{x}") && (clean.contains("{y}") || clean.contains("{-y}"))
            CustomMapKind.WMS -> clean.contains("{bbox}")
            CustomMapKind.STYLE_JSON -> true
        }
    }

    /** The style.json address for a vector style source, otherwise null. */
    fun styleUrl(): String? =
        if (termsAccepted && kind == CustomMapKind.STYLE_JSON && isValid()) urlTemplate.trim() else null

    override fun buildTileUrl(z: Int, x: Int, y: Int): String? {
        if (!termsAccepted || kind == CustomMapKind.STYLE_JSON || !isValid()) return null
        val clean = urlTemplate.trim()
        val max = 1 shl z
        val flipped = max - 1 - y
        val yValue = if (kind == CustomMapKind.TMS) flipped else y
        var out = clean
            .replace("{z}", z.toString())
            .replace("{x}", x.toString())
            .replace("{-y}", flipped.toString())
            .replace("{y}", yValue.toString())
            .replace("{s}", "abc"[(x + y) % 3].toString())
        if (out.contains("{q}")) out = out.replace("{q}", quadKey(z, x, y))
        if (out.contains("{bbox}")) out = out.replace("{bbox}", webMercatorBbox(z, x, y))
        return out
    }

    /** Address in MapLibre's own placeholder style, and its scheme, for the vector renderer. */
    fun mapLibreRasterTemplate(): Pair<String, String>? {
        if (!termsAccepted || kind == CustomMapKind.STYLE_JSON || !isValid()) return null
        val t = urlTemplate.trim().replace("{bbox}", "{bbox-epsg-3857}").replace("{q}", "{quadkey}")
            .replace("{s}", "a")
        return t to (if (kind == CustomMapKind.TMS) "tms" else "xyz")
    }

    companion object {
        fun quadKey(z: Int, x: Int, y: Int): String {
            val sb = StringBuilder()
            for (i in z downTo 1) {
                var digit = 0
                val mask = 1 shl (i - 1)
                if (x and mask != 0) digit += 1
                if (y and mask != 0) digit += 2
                sb.append(digit)
            }
            return sb.toString()
        }

        /** minx,miny,maxx,maxy of the tile in EPSG:3857 metres. */
        fun webMercatorBbox(z: Int, x: Int, y: Int): String {
            val world = 20037508.342789244
            val size = world * 2 / (1 shl z)
            val minX = -world + x * size
            val maxY = world - y * size
            return "%.6f,%.6f,%.6f,%.6f".format(java.util.Locale.US, minX, maxY - size, minX + size, maxY)
        }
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

    /** Bumped whenever the user changes the external map, so the map screens redraw. */
    var revision by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    fun setCustomSource(source: CustomHttpTileSource?) {
        // Only a real change bumps the counter, and the read is not observed: this is called while a
        // ViewModel is being built, which can be inside a composition.
        if (source == customTileSource) return
        customTileSource = source
        androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { revision += 1 }
    }

    internal fun hasUsableCustomSource(): Boolean {
        val c = customTileSource ?: return false
        return c.termsAccepted && (c.buildTileUrl(0, 0, 0) != null || c.styleUrl() != null)
    }

    /** A user supplied vector style.json is active (it replaces the built in styles). */
    fun customStyleUrl(): String? = customTileSource?.styleUrl()

    /**
     * Full only: street and topo maps use OpenFreeMap vector tiles through MapLibre when online and
     * no custom tile source is configured. Lite has no vector renderer, so it returns null.
     */
    fun vectorBasemapStyleUrl(style: MapLayerStyle, online: Boolean): String? {
        if (!online || !com.kostadinosk.pulsemesh.BuildConfig.IS_FULL_FLAVOR) return null
        if (style != MapLayerStyle.RADAR) customStyleUrl()?.let { return it }
        if (hasUsableCustomSource()) return null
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
