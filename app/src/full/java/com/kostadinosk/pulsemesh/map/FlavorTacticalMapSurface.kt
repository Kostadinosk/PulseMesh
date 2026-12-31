// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.map

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Full-flavor MapLibre Native surface with synchronized camera + Dark/Topo/Satellite/Radar styles.
 * Automatically renders the pure-Canvas grid fallback under Robolectric or if MapLibre GL cannot
 * initialize on headless environments.
 */
@Composable
fun FlavorTacticalMapSurface(
    centerLat: Double,
    centerLon: Double,
    zoomLevel: Float,
    bearingDeg: Float,
    compassRotateEnabled: Boolean,
    layerStyle: MapLayerStyle,
    isInternetEnabled: Boolean,
    selfLat: Double? = null,
    selfLon: Double? = null,
    onSelfPointDrawnByMap: (Boolean) -> Unit = {},
    onStreetMapFailed: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isRobolectric = remember {
        Build.FINGERPRINT.equals("robolectric", ignoreCase = true) ||
            Build.MODEL.contains("robolectric", ignoreCase = true)
    }

    val mapLibreReady = remember(context) {
        if (isRobolectric) false
        else runCatching {
            MapLibre.getInstance(context.applicationContext)
            true
        }.getOrDefault(false)
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Base offline grid / Radar layer underneath or fallback if GL/network is unavailable
        Canvas(modifier = Modifier.fillMaxSize()) {
            val bgColor = when (layerStyle) {
                MapLayerStyle.STANDARD -> Color(0xFFECE8DF)
                MapLayerStyle.TOPO -> Color(0xFFE6ECE3)
                MapLayerStyle.SATELLITE -> Color(0xFF1C2A3A)
                MapLayerStyle.RADAR -> Color(0xFF061310)
            }
            drawRect(bgColor)
            val gridColor = when (layerStyle) {
                MapLayerStyle.STANDARD -> Color(0xFFD6D0C4)
                MapLayerStyle.TOPO -> Color(0xFFCBD8C7)
                MapLayerStyle.SATELLITE -> Color(0xFF283C52)
                MapLayerStyle.RADAR -> Color(0xFF0F3D2E)
            }
            val step = 64.dp.toPx()
            var x = 0f
            while (x <= size.width) {
                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                x += step
            }
            var y = 0f
            while (y <= size.height) {
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                y += step
            }
            if (layerStyle == MapLayerStyle.RADAR) {
                val c = Offset(size.width / 2f, size.height / 2f)
                val maxR = minOf(size.width, size.height) * 0.45f
                for (ring in 1..4) {
                    drawCircle(
                        color = Color(0xFF00E676).copy(alpha = 0.22f),
                        radius = maxR * (ring / 4f),
                        center = c,
                        style = Stroke(width = 1.2f)
                    )
                }
                if (compassRotateEnabled) {
                    val rad = Math.toRadians((bearingDeg - 90f).toDouble())
                    drawLine(
                        color = Color(0xFF00E676).copy(alpha = 0.55f),
                        start = c,
                        end = Offset(
                            c.x + (cos(rad) * maxR).toFloat(),
                            c.y + (sin(rad) * maxR).toFloat()
                        ),
                        strokeWidth = 2f
                    )
                }
            }
        }

        // Only mount heavy MapLibre GL MapView when local offline vector packs are installed;
        // standard/topo/satellite raster tiles are rendered directly at 60fps on the Compose Canvas
        // (eliminating double tile fetching and OpenGL camera lag on every pan frame).
        val hasVectorPacks = remember(context) {
            OfflineMapPackManager.listInstalledPacks(context).any {
                it.fileName.endsWith(".pmtiles", ignoreCase = true)
            }
        }
        val onlineVectorStyleUrl = TileSourceRegistry.vectorBasemapStyleUrl(layerStyle, isInternetEnabled)
        // Says so when the online street map does not arrive, instead of leaving an empty background.
        var isStreetMapLoaded by remember(onlineVectorStyleUrl, layerStyle) { mutableStateOf(false) }
        val latestFailed by androidx.compose.runtime.rememberUpdatedState(onStreetMapFailed)
        LaunchedEffect(onlineVectorStyleUrl, layerStyle, isStreetMapLoaded) {
            latestFailed(false)
            if (onlineVectorStyleUrl != null && !isStreetMapLoaded) {
                delay(STREET_MAP_WAIT_MS)
                latestFailed(true)
            }
        }
        if (mapLibreReady && (hasVectorPacks || onlineVectorStyleUrl != null) && layerStyle != MapLayerStyle.RADAR) {
            val lifecycleOwner = LocalLifecycleOwner.current
            var mapController by remember { mutableStateOf<MapLibreMap?>(null) }
            val mapView = remember {
                runCatching {
                    // TextureView mode draws the map in step with the Compose layer above it, instead of
                    // a frame behind as a separate SurfaceView does, so the markers do not slide over it.
                    MapView(
                        context,
                        org.maplibre.android.maps.MapLibreMapOptions.createFromAttributes(context).textureMode(true)
                    ).apply {
                        onCreate(null)
                    }
                }.getOrNull()
            }

            if (mapView != null) {
                DisposableEffect(lifecycleOwner, mapView) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_START -> runCatching { mapView.onStart() }
                            Lifecycle.Event.ON_RESUME -> runCatching { mapView.onResume() }
                            Lifecycle.Event.ON_PAUSE -> runCatching { mapView.onPause() }
                            Lifecycle.Event.ON_STOP -> runCatching { mapView.onStop() }
                            Lifecycle.Event.ON_DESTROY -> runCatching { mapView.onDestroy() }
                            else -> Unit
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                        runCatching { mapView.onDestroy() }
                    }
                }

                val scope = androidx.compose.runtime.rememberCoroutineScope()
                LaunchedEffect(mapView, layerStyle, isInternetEnabled, onlineVectorStyleUrl, TileSourceRegistry.revision) {
                    runCatching {
                        mapView.getMapAsync { mlMap ->
                            mapController = mlMap
                            mlMap.uiSettings.setAllGesturesEnabled(false)
                            mlMap.uiSettings.isCompassEnabled = false
                            mlMap.uiSettings.isLogoEnabled = false
                            mlMap.uiSettings.isAttributionEnabled = false
                            if (onlineVectorStyleUrl != null) {
                                if (layerStyle == MapLayerStyle.TOPO && TileSourceRegistry.customStyleUrl() == null) {
                                    // Topo = street map plus hillshade from open elevation tiles.
                                    scope.launch(Dispatchers.IO) {
                                        val topoJson = buildTopoStyleJson(onlineVectorStyleUrl)
                                        withContext(Dispatchers.Main) {
                                            runCatching {
                                                if (topoJson != null) mlMap.setStyle(Style.Builder().fromJson(topoJson))
                                                else mlMap.setStyle(Style.Builder().fromUri(onlineVectorStyleUrl))
                                            }
                                        }
                                    }
                                } else {
                                    mlMap.setStyle(Style.Builder().fromUri(onlineVectorStyleUrl))
                                }
                            } else {
                                val styleJson = buildLocalVectorOrRasterStyleJson(layerStyle, isInternetEnabled)
                                mlMap.setStyle(Style.Builder().fromJson(styleJson))
                            }
                        }
                    }
                }

                // MapLibre sizes its world in density-scaled logical pixels (512 per tile), while the Compose
                // layer that pans and draws markers uses 256 raw pixels per tile. Measure the real scale once
                // from MapLibre's own projection so the basemap and the markers move together at any density.
                var zoomOffset by remember(mapController) { mutableStateOf<Double?>(null) }
                LaunchedEffect(mapController) {
                    val mlMap = mapController ?: return@LaunchedEffect
                    // Wait for the view to be laid out: the measurement needs its pixel width.
                    var waited = 0
                    while (mapView.width <= 0 && waited < 40) {
                        delay(100L)
                        waited++
                    }
                    runCatching {
                        mlMap.cameraPosition = CameraPosition.Builder()
                            .target(LatLng(0.0, 0.0)).zoom(4.0).bearing(0.0).build()
                        // The visible longitude span across the whole view gives pixels per degree in the
                        // view's own device pixels, independent of whatever unit the projection helpers use.
                        val lonSpan = mlMap.projection.visibleRegion.latLngBounds.longitudeSpan
                        if (mapView.width > 0 && lonSpan > 0.0) {
                            val actualPxPerDeg = mapView.width / lonSpan
                            val expectedPxPerDeg = 256.0 * 2.0.pow(4.0 + 1.0) / 360.0
                            zoomOffset = (kotlin.math.ln(expectedPxPerDeg / actualPxPerDeg) / kotlin.math.ln(2.0))
                                .coerceIn(-3.0, 1.0)
                        }
                    }
                    // Measurement failed: fall back to the uncorrected camera rather than freezing the map.
                    if (zoomOffset == null) zoomOffset = 0.0
                }

                // The location point is drawn by the map itself, so it is part of the same render pass as the
                // basemap and cannot slide over it. The Compose layer hides its own copy once this reports true.
                val latestSelf by androidx.compose.runtime.rememberUpdatedState(
                    if (selfLat != null && selfLon != null) Pair(selfLat, selfLon) else null
                )
                val latestDrawnCallback by androidx.compose.runtime.rememberUpdatedState(onSelfPointDrawnByMap)
                val density = context.resources.displayMetrics.density
                DisposableEffect(mapController) {
                    val mlMap = mapController
                    if (mlMap == null) return@DisposableEffect onDispose { }
                    val ensureSelfLayers = {
                        runCatching {
                            mlMap.getStyle { style ->
                                runCatching {
                                    if (style.getSource(SELF_SOURCE_ID) == null) {
                                        style.addSource(org.maplibre.android.style.sources.GeoJsonSource(SELF_SOURCE_ID))
                                        fun dot(id: String, radiusPx: Float, color: String) = style.addLayer(
                                            org.maplibre.android.style.layers.CircleLayer(id, SELF_SOURCE_ID).withProperties(
                                                org.maplibre.android.style.layers.PropertyFactory.circleRadius(radiusPx / density),
                                                org.maplibre.android.style.layers.PropertyFactory.circleColor(color)
                                            )
                                        )
                                        dot("pm-self-outer", 16f, "#00B0FF")
                                        dot("pm-self-mid", 12f, "#000000")
                                        dot("pm-self-inner", 8f, "#00E5FF")
                                    }
                                    pushSelfPoint(style, latestSelf)
                                    latestDrawnCallback(true)
                                }
                            }
                        }
                    }
                    val styleListener = MapView.OnDidFinishLoadingStyleListener {
                        isStreetMapLoaded = true
                        ensureSelfLayers()
                    }
                    mapView.addOnDidFinishLoadingStyleListener(styleListener)
                    ensureSelfLayers()
                    onDispose {
                        runCatching { mapView.removeOnDidFinishLoadingStyleListener(styleListener) }
                        latestDrawnCallback(false)
                    }
                }
                LaunchedEffect(mapController, selfLat, selfLon) {
                    val mlMap = mapController ?: return@LaunchedEffect
                    runCatching { mlMap.getStyle { style -> pushSelfPoint(style, latestSelf) } }
                }

                AndroidView(
                    factory = { mapView },
                    modifier = Modifier.fillMaxSize(),
                    // Applied in the same frame as the Compose markers, not a coroutine later.
                    update = {
                        val mlMap = mapController
                        val offset = zoomOffset
                        if (mlMap != null && offset != null) {
                            runCatching {
                                mlMap.cameraPosition = CameraPosition.Builder()
                                    .target(LatLng(centerLat, centerLon))
                                    .zoom((zoomLevel - 1.0 + offset).coerceIn(1.0, 22.0))
                                    .bearing(if (compassRotateEnabled) bearingDeg.toDouble() else 0.0)
                                    .build()
                            }
                        }
                    }
                )
            }
        }
    }
}

private const val STREET_MAP_WAIT_MS = 12_000L
private const val SELF_SOURCE_ID = "pm-self-source"

private fun pushSelfPoint(style: Style, pos: Pair<Double, Double>?) {
    val source = style.getSourceAs<org.maplibre.android.style.sources.GeoJsonSource>(SELF_SOURCE_ID) ?: return
    if (pos == null) {
        source.setGeoJson(org.maplibre.geojson.FeatureCollection.fromFeatures(emptyList<org.maplibre.geojson.Feature>()))
    } else {
        source.setGeoJson(
            org.maplibre.geojson.Feature.fromGeometry(org.maplibre.geojson.Point.fromLngLat(pos.second, pos.first))
        )
    }
}

private fun buildLocalVectorOrRasterStyleJson(style: MapLayerStyle, online: Boolean): String {
    val bgHex = when (style) {
        MapLayerStyle.STANDARD -> "#ECE8DF"
        MapLayerStyle.TOPO -> "#E6ECE3"
        MapLayerStyle.SATELLITE -> "#1C2A3A"
        MapLayerStyle.RADAR -> "#061310"
    }
    if (!online || style == MapLayerStyle.RADAR) {
        return """{"version":8,"name":"PulseMeshOffline","sources":{},"layers":[{"id":"bg","type":"background","paint":{"background-color":"$bgHex"}}]}"""
    }
    // No public volunteer or proprietary tile servers are hard-coded (see docs/OFFLINE_MAPS.md):
    // online tiles come only from a tile source the user configured and accepted the terms of.
    val custom = com.kostadinosk.pulsemesh.map.TileSourceRegistry.customTileSource
    val rasterTemplate = custom?.mapLibreRasterTemplate()
    val tileUrl = rasterTemplate?.first
    val tileScheme = rasterTemplate?.second ?: "xyz"
    if (tileUrl == null) {
        return """{"version":8,"name":"PulseMeshOffline","sources":{},"layers":[{"id":"bg","type":"background","paint":{"background-color":"$bgHex"}}]}"""
    }
    return """
    {
      "version": 8,
      "name": "PulseMesh-${style.name}",
      "sources": {
        "osm-raster": {
          "type": "raster",
          "tiles": ["$tileUrl"],
          "scheme": "$tileScheme",
          "tileSize": 256
        }
      },
      "layers": [
        {"id": "bg", "type": "background", "paint": {"background-color": "$bgHex"}},
        {"id": "raster-tiles", "type": "raster", "source": "osm-raster", "paint": {"raster-opacity": 0.96}}
      ]
    }
    """.trimIndent()
}

/**
 * Downloads the OpenFreeMap style and adds a hillshade layer from open terrain tiles, placed above the
 * land fills and below roads and labels. Returns null if the style cannot be fetched or edited.
 */
private fun buildTopoStyleJson(styleUrl: String): String? = runCatching {
    val conn = com.kostadinosk.pulsemesh.util.NetworkGuard.openHttp(java.net.URL(styleUrl)).apply {
        connectTimeout = 6000
        readTimeout = 8000
        setRequestProperty("User-Agent", "PulseMesh-Android")
    }
    val text = try { conn.inputStream.bufferedReader().use { it.readText() } } finally { runCatching { conn.disconnect() } }
    val style = org.json.JSONObject(text)
    style.getJSONObject("sources").put(
        "terrain-dem",
        org.json.JSONObject()
            .put("type", "raster-dem")
            .put("tiles", org.json.JSONArray().put(TileSourceRegistry.TERRAIN_DEM_TEMPLATE))
            .put("encoding", "terrarium")
            .put("tileSize", 256)
            .put("maxzoom", 14)
            .put("attribution", TileSourceRegistry.TERRAIN_ATTRIBUTION)
    )
    val layers = style.getJSONArray("layers")
    val hillshade = org.json.JSONObject()
        .put("id", "pm-hillshade")
        .put("type", "hillshade")
        .put("source", "terrain-dem")
        .put("paint", org.json.JSONObject()
            .put("hillshade-exaggeration", 0.55)
            .put("hillshade-shadow-color", "#3b3426")
            .put("hillshade-highlight-color", "#ffffff"))
    var insertAt = -1
    for (i in 0 until layers.length()) {
        val t = layers.getJSONObject(i).optString("type")
        if (t == "line" || t == "symbol") { insertAt = i; break }
    }
    val out = org.json.JSONArray()
    for (i in 0 until layers.length()) {
        if (i == insertAt) out.put(hillshade)
        out.put(layers.get(i))
    }
    if (insertAt < 0) out.put(hillshade)
    style.put("layers", out)
    style.toString()
}.getOrNull()
