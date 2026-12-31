// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import com.kostadinosk.pulsemesh.util.AppStrings.tr
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.model.TacticalWaypoint
import com.kostadinosk.pulsemesh.model.WaypointType
import com.kostadinosk.pulsemesh.service.LiveMeshNetworkService
import com.kostadinosk.pulsemesh.service.TacticalSensorService
import com.kostadinosk.pulsemesh.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.kostadinosk.pulsemesh.R
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.NativeTileMapManager
import com.kostadinosk.pulsemesh.util.OfflineRegionDownloader
import kotlin.math.*

/** Map commands for a caller that draws its own buttons. The map fills them in while it is on screen. */
class TacticalMapController {
    var zoomIn: () -> Unit = {}
    var zoomOut: () -> Unit = {}
    var centerOnMe: () -> Unit = {}
    var dropPinAtCenter: () -> Unit = {}
    var openOfflineDownload: () -> Unit = {}
    var showPlace: (Double, Double) -> Unit = { _, _ -> }

    /** True when the online street map did not arrive. */
    var didStreetMapFail by mutableStateOf(false)
}

/**
 * 100% Native Jetpack Compose Interactive Slippy Street Map.
 * Renders standard 256x256 Web Mercator tiles with persistent disk caching in context.filesDir/osm_tiles/$z/$x/$y.png.
 * Supports smooth pan, pinch-to-zoom (3.0f to 19.0f), +/- buttons, "Center on My GPS",
 * true Web Mercator geographic radius boundary scaling, live compass bearing arrow, barometric altitude ASL,
 * and shared tactical map pins (RALLY, HAZARD, SUPPLY, SOS) on long-press.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TacticalMap(
    userLat: Double?,
    userLon: Double?,
    isGpsLocked: Boolean,
    nodes: List<MeshNode>,
    selectedNode: MeshNode?,
    onSelectNode: (MeshNode?) -> Unit,
    onSetManualLocation: (Double, Double) -> Unit,
    onRequestGps: () -> Unit,
    isInternetEnabled: Boolean = false,
    deviceHeadingDeg: Float = 0f,
    barometricAltitudeMeters: Double? = null,
    waypoints: List<TacticalWaypoint> = emptyList(),
    onDropWaypoint: (String, WaypointType, Double, Double) -> Unit = { _, _, _, _ -> },
    broadcastCoarseLocationInBle: Boolean = false,
    onToggleBroadcastCoarseLocation: () -> Unit = {},
    locationShareMode: LocationShareMode = LocationShareMode.EXACT,
    onSelectLocationShareMode: (LocationShareMode) -> Unit = {},
    breadcrumbs: List<com.kostadinosk.pulsemesh.model.BreadcrumbPoint> = emptyList(),
    geofenceEnabled: Boolean = false,
    geofenceLat: Double = 0.0,
    geofenceLng: Double = 0.0,
    geofenceRadiusMeters: Int = 500,
    geofenceAlertMessage: String = "",
    onDismissGeofenceAlert: () -> Unit = {},
    hasBarometerSensor: Boolean = false,
    barometricPressureHpa: Float? = null,
    weatherTrendLabel: String = "",
    isStormAlertActive: Boolean = false,
    appLanguage: String = "en",
    onExportGpx: () -> String = { "" },
    onToggleCotBridge: (Boolean) -> Unit = {},
    isCotBridgeEnabled: Boolean = false,
    onImportMapPack: () -> Unit = {},
    onImportGpxKml: () -> Unit = {},
    externalLayerStyle: com.kostadinosk.pulsemesh.map.MapLayerStyle? = null,
    onLayerStyleChanged: (com.kostadinosk.pulsemesh.map.MapLayerStyle) -> Unit = {},
    compactHudMode: Boolean = false,
    externalCompassRotateEnabled: Boolean? = null,
    externalRulerMode: Boolean? = null,
    openDownloadDialogTrigger: Int = 0,
    /** When set, the map draws no buttons of its own and takes its commands from here. */
    controller: TacticalMapController? = null,
    /** Where notes drawn over the map start, under what the caller puts at the top. */
    overlayTop: androidx.compose.ui.unit.Dp = 12.dp,
    onRulerModeChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val p = LocalPulsePalette.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var centerLat by remember { mutableDoubleStateOf(userLat ?: 37.7749) }
    var centerLon by remember { mutableDoubleStateOf(userLon ?: -122.4194) }
    var zoomLevel by remember { mutableFloatStateOf(14.0f) }
    var hasCenteredOnInitialGps by remember { mutableStateOf(userLat != null && userLon != null && (userLat != 0.0 || userLon != 0.0)) }

    // Center automatically on initial GPS lock without yanking map pan on subsequent 2s GPS ticks
    LaunchedEffect(userLat, userLon) {
        if (!hasCenteredOnInitialGps && userLat != null && userLon != null && (userLat != 0.0 || userLon != 0.0)) {
            centerLat = userLat
            centerLon = userLon
            hasCenteredOnInitialGps = true
        }
    }

    // True once the MapLibre basemap is drawing the location point itself (Standard and Topo in Full).
    var selfPointDrawnByMap by remember { mutableStateOf(false) }
    var tileRefreshCounter by remember { mutableIntStateOf(0) }
    val hasOwnMap = remember(externalLayerStyle) { com.kostadinosk.pulsemesh.map.MapAvailability.hasOwnMap(context) }
    var showDownloadDialog by remember { mutableStateOf(false) }
    LaunchedEffect(openDownloadDialogTrigger) {
        if (openDownloadDialogTrigger > 0) {
            showDownloadDialog = true
        }
    }
    var pendingPinCoords by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var selectedPinType by remember { mutableStateOf(WaypointType.RALLY) }
    var customPinTitle by remember { mutableStateOf("") }
    var selectedLayerStyle by remember { mutableStateOf(externalLayerStyle ?: com.kostadinosk.pulsemesh.map.MapLayerStyle.STANDARD) }
    LaunchedEffect(externalLayerStyle) {
        if (externalLayerStyle != null && externalLayerStyle != selectedLayerStyle) {
            selectedLayerStyle = externalLayerStyle
            tileRefreshCounter++
        }
    }
    LaunchedEffect(selectedLayerStyle) {
        onLayerStyleChanged(selectedLayerStyle)
        tileRefreshCounter++
    }
    var compassRotateEnabled by remember { mutableStateOf(externalCompassRotateEnabled ?: false) }
    LaunchedEffect(externalCompassRotateEnabled) {
        if (externalCompassRotateEnabled != null) compassRotateEnabled = externalCompassRotateEnabled
    }
    var isRulerMode by remember { mutableStateOf(externalRulerMode ?: false) }
    var rulerPointA by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var rulerPointB by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    LaunchedEffect(externalRulerMode) {
        if (externalRulerMode != null) {
            isRulerMode = externalRulerMode
            if (!isRulerMode) {
                rulerPointA = null
                rulerPointB = null
            }
        }
    }
    var gpxStatusBanner by remember { mutableStateOf("") }

    val downloadProgress by OfflineRegionDownloader.downloadState.collectAsState()
    var cacheStats by remember { mutableStateOf(OfflineRegionDownloader.getDiskCacheStats(context)) }

    LaunchedEffect(downloadProgress.isCompleted) {
        if (downloadProgress.isCompleted) {
            tileRefreshCounter++
            cacheStats = OfflineRegionDownloader.getDiskCacheStats(context)
        }
    }

    LaunchedEffect(isRulerMode) { onRulerModeChanged(isRulerMode) }
    val centerOnMe = {
        if (userLat != null && userLon != null) {
            centerLat = userLat
            centerLon = userLon
            zoomLevel = 15.0f
        } else {
            onRequestGps()
        }
    }
    if (controller != null) {
        SideEffect {
            controller.zoomIn = { zoomLevel = (zoomLevel + 1.0f).coerceAtMost(19.0f) }
            controller.zoomOut = { zoomLevel = (zoomLevel - 1.0f).coerceAtLeast(3.0f) }
            controller.centerOnMe = centerOnMe
            controller.dropPinAtCenter = { pendingPinCoords = Pair(centerLat, centerLon) }
            controller.openOfflineDownload = { showDownloadDialog = true }
            controller.showPlace = { lat, lon -> centerLat = lat; centerLon = lon; zoomLevel = 15.0f }
        }
    }

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 500.dp)
            .fillMaxSize()
            .background(p.background)
            .testTag("slippy_street_map_container")
    ) {
        com.kostadinosk.pulsemesh.map.FlavorTacticalMapSurface(
            centerLat = centerLat,
            centerLon = centerLon,
            zoomLevel = zoomLevel,
            bearingDeg = deviceHeadingDeg,
            compassRotateEnabled = compassRotateEnabled,
            layerStyle = selectedLayerStyle,
            isInternetEnabled = isInternetEnabled,
            selfLat = nodes.firstOrNull { it.isSelf && (it.latitude != 0.0 || it.longitude != 0.0) }?.latitude,
            selfLon = nodes.firstOrNull { it.isSelf && (it.latitude != 0.0 || it.longitude != 0.0) }?.longitude,
            onSelfPointDrawnByMap = { selfPointDrawnByMap = it },
            onStreetMapFailed = { controller?.didStreetMapFail = it },
            modifier = Modifier.fillMaxSize()
        )

        // -----------------------------------------------------------------
        // SLIPPY STREET MAP CANVAS (Zero per-frame allocations & stable pointerInput)
        // -----------------------------------------------------------------
        val latestNodes by rememberUpdatedState(nodes)
        val latestCenterLat by rememberUpdatedState(centerLat)
        val latestCenterLon by rememberUpdatedState(centerLon)
        val latestZoomLevel by rememberUpdatedState(zoomLevel)
        val latestIsRulerMode by rememberUpdatedState(isRulerMode)
        val paintText = remember {
            Paint().apply {
                color = android.graphics.Color.WHITE
                textSize = 27f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                isAntiAlias = true
            }
        }
        val paintTextHalo = remember {
            Paint().apply {
                color = android.graphics.Color.argb(190, 8, 12, 20)
                textSize = 27f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                isAntiAlias = true
                style = Paint.Style.STROKE
                strokeWidth = 5f
            }
        }
        val paintLetter = remember {
            Paint().apply {
                color = android.graphics.Color.WHITE
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                isAntiAlias = true
            }
        }
        val paintSub = remember {
            Paint().apply {
                color = android.graphics.Color.rgb(0, 230, 118)
                textSize = 21f
                typeface = Typeface.MONOSPACE
                isAntiAlias = true
            }
        }
        val dashFenceEffect = remember {
            androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(14f, 10f))
        }
        val dashSingleHopEffect = remember {
            androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
        }
        val dashMultiHopEffect = remember {
            androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 10f))
        }
        val tileRedrawGateMs = remember { java.util.concurrent.atomic.AtomicLong(0L) }
        val tileRedrawQueued = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
        val scheduleTileRedraw: () -> Unit = remember(coroutineScope) {
            {
                val now = android.os.SystemClock.uptimeMillis()
                val prev = tileRedrawGateMs.get()
                if (now - prev >= 55L && tileRedrawGateMs.compareAndSet(prev, now)) {
                    tileRefreshCounter++
                } else if (tileRedrawQueued.compareAndSet(false, true)) {
                    coroutineScope.launch {
                        delay(55L)
                        tileRedrawQueued.set(false)
                        tileRedrawGateMs.set(android.os.SystemClock.uptimeMillis())
                        tileRefreshCounter++
                    }
                }
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        zoomLevel = (zoomLevel + (zoom - 1f) * 1.8f).coerceIn(3.0f, 19.0f)
                        val n = 2.0.pow(zoomLevel.toDouble())
                        val degreesPerPixel = 360.0 / (256.0 * n)
                        centerLon -= pan.x * degreesPerPixel
                        centerLat += pan.y * degreesPerPixel * cos(Math.toRadians(centerLat))
                        centerLat = centerLat.coerceIn(-85.0, 85.0)
                        centerLon = centerLon.coerceIn(-180.0, 180.0)
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { tapOffset ->
                            val curLat = latestCenterLat
                            val curLon = latestCenterLon
                            val curZoom = latestZoomLevel
                            val intZoom = curZoom.toInt()
                            val (curTileX, curTileY) = NativeTileMapManager.latLonToTileCoords(curLat, curLon, intZoom)
                            val subScale = 2.0.pow((curZoom - intZoom).toDouble()).toFloat()
                            val tileSizePx = 256f * subScale
                            val viewCenterX = size.width / 2f
                            val viewCenterY = size.height / 2f

                            // Detect tap on peer pins
                            for (node in latestNodes) {
                                val (nodeTileX, nodeTileY) = NativeTileMapManager.latLonToTileCoords(node.latitude, node.longitude, intZoom)
                                val px = viewCenterX + ((nodeTileX - curTileX) * tileSizePx).toFloat()
                                val py = viewCenterY + ((nodeTileY - curTileY) * tileSizePx).toFloat()

                                if (hypot(tapOffset.x - px, tapOffset.y - py) < 40.dp.toPx()) {
                                    onSelectNode(node)
                                    return@detectTapGestures
                                }
                            }
                            onSelectNode(null)
                        },
                        onLongPress = { longPressOffset ->
                            val dx = longPressOffset.x - (size.width / 2f)
                            val dy = longPressOffset.y - (size.height / 2f)
                            val (tappedLat, tappedLon) = com.kostadinosk.pulsemesh.map.MapCoordinateMath.pixelOffsetToLatLon(
                                centerLat = latestCenterLat,
                                centerLon = latestCenterLon,
                                zoomLevel = latestZoomLevel,
                                dxPx = dx,
                                dyPx = dy
                            )
                            if (latestIsRulerMode) {
                                if (rulerPointA == null || rulerPointB != null) {
                                    rulerPointA = Pair(tappedLat, tappedLon)
                                    rulerPointB = null
                                } else {
                                    rulerPointB = Pair(tappedLat, tappedLon)
                                }
                            } else {
                                pendingPinCoords = Pair(tappedLat, tappedLon)
                            }
                        }
                    )
                }
        ) {
            @Suppress("UNUSED_VARIABLE")
            val redraw = tileRefreshCounter

            val canvasWidth = size.width
            val canvasHeight = size.height
            val viewCenterX = canvasWidth / 2f
            val viewCenterY = canvasHeight / 2f

            val intZoom = com.kostadinosk.pulsemesh.map.MapAvailability.tileZoom(selectedLayerStyle, zoomLevel, hasOwnMap)
            val subScale = 2.0.pow((zoomLevel - intZoom).toDouble()).toFloat()
            val tileSizePx = 256f * subScale

            val (curTileX, curTileY) = NativeTileMapManager.latLonToTileCoords(centerLat, centerLon, intZoom)
            val halfVisibleTilesX = (canvasWidth / tileSizePx) / 2f + 1f
            val halfVisibleTilesY = (canvasHeight / tileSizePx) / 2f + 1f

            val minTileX = (curTileX - halfVisibleTilesX).toInt()
            val maxTileX = (curTileX + halfVisibleTilesX).toInt()
            val minTileY = (curTileY - halfVisibleTilesY).toInt()
            val maxTileY = (curTileY + halfVisibleTilesY).toInt()

            val maxWorldTiles = 1 shl intZoom

            // 1. Draw per-style raster map tiles cleanly (no wireframe grid clutter; RADAR skips raster completely)
            val vectorBasemapActive = com.kostadinosk.pulsemesh.map.TileSourceRegistry
                .vectorBasemapStyleUrl(selectedLayerStyle, isInternetEnabled) != null
            if (selectedLayerStyle != com.kostadinosk.pulsemesh.map.MapLayerStyle.RADAR && !vectorBasemapActive) {
                for (tx in minTileX..maxTileX) {
                    for (ty in minTileY..maxTileY) {
                        val wrappedX = ((tx % maxWorldTiles) + maxWorldTiles) % maxWorldTiles
                        if (ty < 0 || ty >= maxWorldTiles) continue

                        val tileLeft = viewCenterX + ((tx - curTileX) * tileSizePx).toFloat()
                        val tileTop = viewCenterY + ((ty - curTileY) * tileSizePx).toFloat()

                        val cachedBmp = NativeTileMapManager.getCachedTile(context, intZoom, wrappedX, ty, selectedLayerStyle)
                        if (cachedBmp != null) {
                            drawImage(
                                image = cachedBmp,
                                dstOffset = IntOffset(tileLeft.toInt(), tileTop.toInt()),
                                dstSize = IntSize(ceil(tileSizePx).toInt() + 1, ceil(tileSizePx).toInt() + 1)
                            )
                        } else {
                            // Fetch style-specific tile asynchronously (checks per-style offline disk cache & .mbtiles first on IO)
                            NativeTileMapManager.fetchTileAsync(
                                context = context,
                                z = intZoom,
                                x = wrappedX,
                                y = ty,
                                scope = coroutineScope,
                                isInternetEnabled = isInternetEnabled,
                                layerStyle = selectedLayerStyle
                            ) { _, _, _, _ ->
                                scheduleTileRedraw()
                            }
                        }
                    }
                }
            }

            // 1b. Draw True Web Mercator Cached Region Boundary if a sector was downloaded
            OfflineRegionDownloader.getOrLoadLastCachedRegion(context)?.let { cachedRegion ->
                val (regTileX, regTileY) = NativeTileMapManager.latLonToTileCoords(
                    cachedRegion.centerLat,
                    cachedRegion.centerLon,
                    intZoom
                )
                val regPx = viewCenterX + ((regTileX - curTileX) * tileSizePx).toFloat()
                val regPy = viewCenterY + ((regTileY - curTileY) * tileSizePx).toFloat()
                val realRadiusPx = OfflineRegionDownloader.calculateRealRadiusPixels(
                    centerLat = cachedRegion.centerLat,
                    zoom = zoomLevel.toDouble(),
                    selectedRadiusKm = cachedRegion.radiusKm
                )
                val safeRadiusPx = realRadiusPx.coerceIn(2f, 100_000f)
                drawCircle(
                    color = p.emerald.copy(alpha = 0.08f),
                    radius = safeRadiusPx,
                    center = Offset(regPx, regPy)
                )
                drawCircle(
                    color = p.emerald.copy(alpha = 0.65f),
                    radius = safeRadiusPx,
                    center = Offset(regPx, regPy),
                    style = Stroke(width = 1.5.dp.toPx())
                )
            }

            // Draw Geofence Perimeter Circle when enabled
            if (geofenceEnabled && (geofenceLat != 0.0 || geofenceLng != 0.0)) {
                val (gfTileX, gfTileY) = NativeTileMapManager.latLonToTileCoords(geofenceLat, geofenceLng, intZoom)
                val gfPx = viewCenterX + ((gfTileX - curTileX) * tileSizePx).toFloat()
                val gfPy = viewCenterY + ((gfTileY - curTileY) * tileSizePx).toFloat()
                val gfRadiusPx = OfflineRegionDownloader.calculateRealRadiusPixels(
                    centerLat = geofenceLat,
                    zoom = zoomLevel.toDouble(),
                    selectedRadiusKm = geofenceRadiusMeters / 1000.0
                ).coerceIn(8f, 100_000f)
                val fenceColor = if (geofenceAlertMessage.isNotBlank()) p.red else p.cyan
                drawCircle(
                    color = fenceColor.copy(alpha = 0.09f),
                    radius = gfRadiusPx,
                    center = Offset(gfPx, gfPy)
                )
                drawCircle(
                    color = fenceColor.copy(alpha = 0.85f),
                    radius = gfRadiusPx,
                    center = Offset(gfPx, gfPy),
                    style = Stroke(
                        width = 2.dp.toPx(),
                        pathEffect = dashFenceEffect
                    )
                )
            }

            // Draw Mesh Topology & Relay Route Lines between Self and live Peers
            val selfNodeWithPos = nodes.firstOrNull { it.isSelf && (it.latitude != 0.0 || it.longitude != 0.0) }
            if (selfNodeWithPos != null) {
                val (sxT, syT) = NativeTileMapManager.latLonToTileCoords(selfNodeWithPos.latitude, selfNodeWithPos.longitude, intZoom)
                val selfPx = viewCenterX + ((sxT - curTileX) * tileSizePx).toFloat()
                val selfPy = viewCenterY + ((syT - curTileY) * tileSizePx).toFloat()
                nodes.forEach { peer ->
                    if (!peer.isSelf && (peer.latitude != 0.0 || peer.longitude != 0.0)) {
                        val (pxT, pyT) = NativeTileMapManager.latLonToTileCoords(peer.latitude, peer.longitude, intZoom)
                        val pPx = viewCenterX + ((pxT - curTileX) * tileSizePx).toFloat()
                        val pPy = viewCenterY + ((pyT - curTileY) * tileSizePx).toFloat()
                        val linkColor = when {
                            peer.isGateway -> p.cyan.copy(alpha = 0.78f)
                            peer.hopCount <= 1 -> p.emerald.copy(alpha = 0.75f)
                            else -> p.amber.copy(alpha = 0.78f)
                        }
                        drawLine(
                            color = linkColor,
                            start = Offset(selfPx, selfPy),
                            end = Offset(pPx, pPy),
                            strokeWidth = if (peer.isGateway) 2.5.dp.toPx() else 1.8.dp.toPx(),
                            pathEffect = if (peer.hopCount <= 1) dashSingleHopEffect else dashMultiHopEffect
                        )
                    }
                }
            }

            // 2. Draw Real Peer GPS Pin Markers using pre-allocated Paints (zero per-frame GC / shadow-layer stalls)
            nodes.forEach { node ->
                if (node.latitude != 0.0 && node.longitude != 0.0) {
                    val (nodeTileX, nodeTileY) = NativeTileMapManager.latLonToTileCoords(node.latitude, node.longitude, intZoom)
                    val px = viewCenterX + ((nodeTileX - curTileX) * tileSizePx).toFloat()
                    val py = viewCenterY + ((nodeTileY - curTileY) * tileSizePx).toFloat()

                    val isSelf = node.isSelf
                    val isSelected = selectedNode?.id == node.id

                    // The Map tab: a coloured disc with the person's letter, and a blue dot for this phone.
                    // Names, distances and the rest are in the list and in the card on tap.
                    if (controller != null) {
                        val at = Offset(px, py)
                        if (isSelf) {
                            if (!selfPointDrawnByMap) {
                                drawCircle(MapSelf.copy(alpha = 0.18f), radius = 30.dp.toPx(), center = at)
                                drawCircle(Color.White, radius = 12.dp.toPx(), center = at)
                                drawCircle(MapSelf, radius = 8.5.dp.toPx(), center = at)
                            }
                        } else {
                            if (isSelected) drawCircle(MapSelf, radius = 24.dp.toPx(), center = at, style = Stroke(width = 3.dp.toPx()))
                            drawCircle(MapPinShadow, radius = 21.dp.toPx(), center = at.copy(y = py + 3.dp.toPx()))
                            drawCircle(Color.White, radius = 20.dp.toPx(), center = at)
                            drawCircle(com.kostadinosk.pulsemesh.ui.screens.map.personColor(node.id), radius = 17.dp.toPx(), center = at)
                            paintLetter.textSize = 16.dp.toPx()
                            val letter = node.callsign.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"
                            drawContext.canvas.nativeCanvas.drawText(letter, px, py + 5.5.dp.toPx(), paintLetter)
                        }
                        return@forEach
                    }

                    // Selection ring
                    if (isSelected) {
                        drawCircle(
                            color = p.emerald,
                            radius = 26f,
                            center = Offset(px, py),
                            style = Stroke(width = 3f)
                        )
                    }

                    // Outer Pin Ring (our own point is drawn by the map when it can, so it never drifts)
                    if (!(isSelf && selfPointDrawnByMap)) {
                        drawCircle(
                            color = if (isSelf) Color(0xFF00B0FF) else p.emerald,
                            radius = 16f,
                            center = Offset(px, py)
                        )
                        drawCircle(
                            color = Color.Black,
                            radius = 12f,
                            center = Offset(px, py)
                        )
                        drawCircle(
                            color = if (isSelf) Color(0xFF00E5FF) else p.emerald,
                            radius = 8f,
                            center = Offset(px, py)
                        )
                    }

                    // Self marker stays clean on canvas (details shown in collapsible chip);
                    // peer markers draw a high-contrast background pill behind text for legibility.
                    if (!isSelf) {
                        val title = node.callsign
                        val distStr = node.distanceMeters?.let { d ->
                            if (d >= 1000) " • %.1fkm".format(d / 1000.0) else " • ${d.toInt()}m"
                        } ?: ""
                        val bearingStr = if (userLat != null && userLon != null) {
                            val absBrg = TacticalSensorService.calculateBearingDegrees(userLat, userLon, node.latitude, node.longitude)
                            val relBrg = TacticalSensorService.calculateRelativeBearingDegrees(absBrg, deviceHeadingDeg)
                            val arrow = TacticalSensorService.bearingToCompassArrow(relBrg)
                            " • $arrow${relBrg.toInt()}°"
                        } else ""
                        val altMeters = node.altitudeM.toInt()
                        val sub = "${node.id}$distStr$bearingStr • ${altMeters}m • ${node.batteryPercent}%"
                        val boxW = maxOf(paintText.measureText(title), paintSub.measureText(sub)) + 16f
                        drawRoundRect(
                            color = Color(0xCC0B111C),
                            topLeft = Offset(px + 14f, py - 26f),
                            size = Size(boxW, 54f),
                            cornerRadius = CornerRadius(10f, 10f)
                        )
                        drawContext.canvas.nativeCanvas.drawText(title, px + 22f, py - 6f, paintTextHalo)
                        drawContext.canvas.nativeCanvas.drawText(title, px + 22f, py - 6f, paintText)
                        drawContext.canvas.nativeCanvas.drawText(sub, px + 22f, py + 18f, paintSub)
                    }
                }
            }

            // Draw Operator Breadcrumb Track Polyline (filter out cold-fix jumps > 25 km to prevent stray blue lines)
            if (breadcrumbs.size >= 2) {
                var prevOffset: Offset? = null
                var prevPt: com.kostadinosk.pulsemesh.model.BreadcrumbPoint? = null
                for (pt in breadcrumbs) {
                    if (pt.lat == 0.0 && pt.lon == 0.0) continue
                    val (bTileX, bTileY) = NativeTileMapManager.latLonToTileCoords(pt.lat, pt.lon, intZoom)
                    val bx = viewCenterX + ((bTileX - curTileX) * tileSizePx).toFloat()
                    val by = viewCenterY + ((bTileY - curTileY) * tileSizePx).toFloat()
                    val curOffset = Offset(bx, by)
                    val jumpMeters = prevPt?.let { p0 ->
                        com.kostadinosk.pulsemesh.service.LiveMeshNetworkService.calculateDistanceMeters(
                            p0.lat, p0.lon, pt.lat, pt.lon
                        )
                    } ?: 0.0
                    if (prevOffset != null && jumpMeters <= 25_000.0) {
                        drawLine(
                            color = p.cyan.copy(alpha = 0.78f),
                            start = prevOffset,
                            end = curOffset,
                            strokeWidth = 5f
                        )
                    }
                    drawCircle(
                        color = p.cyan,
                        radius = 4.5f,
                        center = curOffset
                    )
                    prevOffset = curOffset
                    prevPt = pt
                }
            }

            // 3. Draw Shared Tactical Waypoints (RALLY, HAZARD, SUPPLY, SOS) with Live Distance & Compass Bearing
            waypoints.forEach { wp ->
                if (wp.latitude != 0.0 || wp.longitude != 0.0) {
                    val (wpTileX, wpTileY) = NativeTileMapManager.latLonToTileCoords(wp.latitude, wp.longitude, intZoom)
                    val px = viewCenterX + ((wpTileX - curTileX) * tileSizePx).toFloat()
                    val py = viewCenterY + ((wpTileY - curTileY) * tileSizePx).toFloat()

                    val pinColor = when (wp.type) {
                        WaypointType.SOS -> p.red
                        WaypointType.HAZARD -> p.amber
                        WaypointType.SUPPLY, WaypointType.WATER, WaypointType.CACHE -> p.emerald
                        WaypointType.RALLY, WaypointType.MEETUP, WaypointType.CAMP -> p.cyan
                    }

                    drawCircle(
                        color = pinColor.copy(alpha = 0.25f),
                        radius = 22f,
                        center = Offset(px, py)
                    )
                    drawCircle(
                        color = pinColor,
                        radius = 12f,
                        center = Offset(px, py)
                    )
                    drawCircle(
                        color = Color.Black,
                        radius = 5f,
                        center = Offset(px, py)
                    )

                    // The Map tab names the pin only, readable over any map: distance is in the list.
                    if (controller != null) {
                        paintLetter.textSize = 13.dp.toPx()
                        val half = paintLetter.measureText(wp.title) / 2 + 8.dp.toPx()
                        drawRoundRect(
                            color = Color(0xE60B111C),
                            topLeft = Offset(px - half, py + 15.dp.toPx()),
                            size = Size(half * 2, 20.dp.toPx()),
                            cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx())
                        )
                        drawContext.canvas.nativeCanvas.drawText(wp.title, px, py + 29.5.dp.toPx(), paintLetter)
                        return@forEach
                    }

                    val distBearingStr = if (userLat != null && userLon != null) {
                        val distM = LiveMeshNetworkService.calculateDistanceMeters(userLat, userLon, wp.latitude, wp.longitude)
                        val distLabel = if (distM >= 1000) "%.1fkm".format(distM / 1000.0) else "${distM.toInt()}m"
                        val absBrg = TacticalSensorService.calculateBearingDegrees(userLat, userLon, wp.latitude, wp.longitude)
                        val relBrg = TacticalSensorService.calculateRelativeBearingDegrees(absBrg, deviceHeadingDeg)
                        val arrow = TacticalSensorService.bearingToCompassArrow(relBrg)
                        ", $distLabel, $arrow${relBrg.toInt()}°"
                    } else ""

                    val wpHeader = wp.title
                    val wpSub = tr(appLanguage, "by ${wp.creatorCallsign}$distBearingStr", "από ${wp.creatorCallsign}$distBearingStr")
                    drawContext.canvas.nativeCanvas.drawText(
                        wpHeader,
                        px + 18f,
                        py - 6f,
                        paintText
                    )
                    drawContext.canvas.nativeCanvas.drawText(
                        wpSub,
                        px + 18f,
                        py + 18f,
                        paintSub
                    )
                }
            }

            // 4. Bearing & Distance Ruler Overlay
            rulerPointA?.let { (latA, lonA) ->
                val (aTileX, aTileY) = NativeTileMapManager.latLonToTileCoords(latA, lonA, intZoom)
                val aPx = viewCenterX + ((aTileX - curTileX) * tileSizePx).toFloat()
                val aPy = viewCenterY + ((aTileY - curTileY) * tileSizePx).toFloat()
                drawCircle(color = p.amber, radius = 9f, center = Offset(aPx, aPy))

                val endCoords = rulerPointB ?: if (userLat != null && userLon != null) Pair(userLat, userLon) else null
                endCoords?.let { (latB, lonB) ->
                    val (bTileX, bTileY) = NativeTileMapManager.latLonToTileCoords(latB, lonB, intZoom)
                    val bPx = viewCenterX + ((bTileX - curTileX) * tileSizePx).toFloat()
                    val bPy = viewCenterY + ((bTileY - curTileY) * tileSizePx).toFloat()
                    drawCircle(color = p.cyan, radius = 9f, center = Offset(bPx, bPy))
                    drawLine(
                        color = p.amber,
                        start = Offset(aPx, aPy),
                        end = Offset(bPx, bPy),
                        strokeWidth = 3.dp.toPx(),
                        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(12f, 8f))
                    )
                }
            }
        }

        // -----------------------------------------------------------------
        // MAP CONTROLS OVERLAY (Clean minimal right controls in compactHudMode)
        // -----------------------------------------------------------------
        if (controller != null) {
            val attribution = com.kostadinosk.pulsemesh.map.TileSourceRegistry.activeAttribution(selectedLayerStyle, isInternetEnabled)
            if (attribution.isNotBlank()) {
                Text(
                    text = attribution,
                    color = p.textSecondary,
                    // The credit grows with the text size only a little: it must not cover the map.
                    fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { (10.dp * fontScale.coerceAtMost(1.3f)).toSp() },
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .background(p.card.copy(alpha = 0.85f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .testTag("map_osm_attribution")
                )
            }
        } else if (compactHudMode) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(end = 12.dp, bottom = 84.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    color = p.card.copy(alpha = 0.88f),
                    shape = RoundedCornerShape(22.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, p.border)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconButton(
                            onClick = { zoomLevel = (zoomLevel + 1.0f).coerceAtMost(19.0f) },
                            modifier = Modifier.size(38.dp).testTag("map_zoom_in_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = tr(appLanguage, "Zoom In", "Μεγέθυνση"), tint = p.textPrimary, modifier = Modifier.size(18.dp))
                        }
                        HorizontalDivider(modifier = Modifier.width(24.dp), color = p.border)
                        IconButton(
                            onClick = { zoomLevel = (zoomLevel - 1.0f).coerceAtLeast(3.0f) },
                            modifier = Modifier.size(38.dp).testTag("map_zoom_out_button")
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = tr(appLanguage, "Zoom Out", "Σμίκρυνση"), tint = p.textPrimary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                SmallFloatingActionButton(
                    onClick = { pendingPinCoords = Pair(centerLat, centerLon) },
                    containerColor = p.card.copy(alpha = 0.90f),
                    contentColor = p.cyan,
                    shape = CircleShape,
                    modifier = Modifier.testTag("map_drop_waypoint_button")
                ) {
                    Icon(Icons.Default.AddLocationAlt, contentDescription = tr(appLanguage, "Drop Waypoint", "Τοποθέτηση σημείου"), modifier = Modifier.size(19.dp))
                }
                SmallFloatingActionButton(
                    onClick = {
                        if (userLat != null && userLon != null) {
                            centerLat = userLat
                            centerLon = userLon
                            zoomLevel = 15.0f
                        } else {
                            onRequestGps()
                        }
                    },
                    containerColor = p.card.copy(alpha = 0.90f),
                    contentColor = if (isGpsLocked) p.emerald else p.amber,
                    shape = CircleShape,
                    modifier = Modifier.testTag("map_center_gps_button")
                ) {
                    Icon(
                        imageVector = if (isGpsLocked) Icons.Default.MyLocation else Icons.Default.LocationSearching,
                        contentDescription = tr(appLanguage, "Center GPS", "Κεντράρισμα GPS"),
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        } else {
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .navigationBarsPadding()
                .padding(end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // "Center on My GPS" Button
            FloatingActionButton(
                onClick = {
                    if (userLat != null && userLon != null) {
                        centerLat = userLat
                        centerLon = userLon
                        zoomLevel = 15.0f
                    } else {
                        onRequestGps()
                    }
                },
                containerColor = p.card,
                contentColor = if (isGpsLocked) p.emerald else p.amber,
                shape = CircleShape,
                modifier = Modifier
                    .size(48.dp)
                    .border(1.dp, if (isGpsLocked) p.emerald else p.border, CircleShape)
                    .testTag("map_center_gps_button")
            ) {
                Icon(
                    imageVector = if (isGpsLocked) Icons.Default.MyLocation else Icons.Default.LocationSearching,
                    contentDescription = tr(appLanguage, "Center GPS", "Κεντράρισμα GPS"),
                    modifier = Modifier.size(22.dp)
                )
            }

            // Drop Tactical Waypoint Button
            FloatingActionButton(
                onClick = {
                    pendingPinCoords = Pair(centerLat, centerLon)
                },
                containerColor = p.card,
                contentColor = p.cyan,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .size(44.dp)
                    .border(1.dp, p.cyan, RoundedCornerShape(8.dp))
                    .testTag("map_drop_waypoint_button")
            ) {
                Icon(
                    imageVector = Icons.Default.AddLocationAlt,
                    contentDescription = tr(appLanguage, "Drop Shared Tactical Waypoint", "Τοποθέτηση κοινόχρηστου σημείου"),
                    modifier = Modifier.size(20.dp)
                )
            }

            // Zoom In (+) Button
            FloatingActionButton(
                onClick = { zoomLevel = (zoomLevel + 1.0f).coerceAtMost(19.0f) },
                containerColor = p.card,
                contentColor = p.textPrimary,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .size(44.dp)
                    .border(1.dp, p.border, RoundedCornerShape(8.dp))
                    .testTag("map_zoom_in_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = tr(appLanguage, "Zoom In", "Μεγέθυνση"),
                    modifier = Modifier.size(20.dp)
                )
            }

            // Zoom Out (-) Button
            FloatingActionButton(
                onClick = { zoomLevel = (zoomLevel - 1.0f).coerceAtLeast(3.0f) },
                containerColor = p.card,
                contentColor = p.textPrimary,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .size(44.dp)
                    .border(1.dp, p.border, RoundedCornerShape(8.dp))
                    .testTag("map_zoom_out_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Remove,
                    contentDescription = tr(appLanguage, "Zoom Out", "Σμίκρυνση"),
                    modifier = Modifier.size(20.dp)
                )
            }

            // Download Offline Region Button
            FloatingActionButton(
                onClick = {
                    cacheStats = OfflineRegionDownloader.getDiskCacheStats(context)
                    showDownloadDialog = true
                },
                containerColor = p.card,
                contentColor = p.emerald,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .size(44.dp)
                    .border(1.dp, p.emerald, RoundedCornerShape(8.dp))
                    .testTag("map_download_region_button")
            ) {
                Icon(
                    imageVector = Icons.Default.CloudDownload,
                    contentDescription = tr(appLanguage, "Download Region Offline", "Λήψη περιοχής για χρήση εκτός σύνδεσης"),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        }

        // Top Status HUD Overlay (Hidden in compactHudMode except active alerts / ruler readout)
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                // A caller with its own buttons has them in the top right corner.
                .padding(
                    top = if (compactHudMode && controller == null) 56.dp else overlayTop,
                    start = 12.dp,
                    end = if (controller != null) 76.dp else 12.dp
                ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!compactHudMode) {
            Surface(
                color = p.card.copy(alpha = 0.88f),
                shape = RoundedCornerShape(6.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, p.border)
            ) {
                val cardinal = TacticalSensorService.bearingToCardinal(deviceHeadingDeg)
                val altText = barometricAltitudeMeters?.let { "• ${it.toInt()}m ASL" } ?: ""
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (isGpsLocked) p.emerald else p.amber)
                    )
                    Text(
                        text = if (isGpsLocked) {
                            "GPS: %.4f, %.4f".format(centerLat, centerLon)
                        } else {
                            com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "GPS: ACQUIRING (PAN/PIN ACTIVE)", "GPS: ΑΝΑΖΗΤΗΣΗ ΣΗΜΑΤΟΣ")
                        },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = p.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Text(
                        text = "• HDG ${deviceHeadingDeg.toInt()}° $cardinal $altText • Z${zoomLevel.toInt()}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = p.cyan
                        )
                    )
                }
            }
            }

            // Barometric Weather Pill (In compactHudMode, only surface on active Storm Drop alert)
            if (hasBarometerSensor && barometricPressureHpa != null && (!compactHudMode || isStormAlertActive)) {
                val localizedTrend = com.kostadinosk.pulsemesh.util.AppStrings.weatherTrendLabel(appLanguage, weatherTrendLabel)
                Surface(
                    color = if (isStormAlertActive) p.red.copy(alpha = 0.92f) else p.card.copy(alpha = 0.88f),
                    shape = RoundedCornerShape(6.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (isStormAlertActive) Color.White else p.cyan.copy(alpha = 0.7f)
                    )
                ) {
                    Text(
                        text = if (isStormAlertActive) {
                            com.kostadinosk.pulsemesh.util.AppStrings.tr(
                                appLanguage,
                                "Storm pressure drop, %.1f hPa, %s".format(barometricPressureHpa, localizedTrend),
                                "Πτώση πίεσης καταιγίδας, %.1f hPa, %s".format(barometricPressureHpa, localizedTrend)
                            )
                        } else {
                            com.kostadinosk.pulsemesh.util.AppStrings.tr(
                                appLanguage,
                                "Barometer %.1f hPa, %s".format(barometricPressureHpa, localizedTrend),
                                "Βαρόμετρο %.1f hPa, %s".format(barometricPressureHpa, localizedTrend)
                            )
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = Color.White
                        ),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // Geofence Breach Alert Banner
            if (geofenceAlertMessage.isNotBlank()) {
                Surface(
                    color = p.red.copy(alpha = 0.94f),
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White),
                    modifier = Modifier.clickable { onDismissGeofenceAlert() }
                ) {
                    Text(
                        text = com.kostadinosk.pulsemesh.util.AppStrings.tr(
                            appLanguage,
                            "$geofenceAlertMessage. Tap to close.",
                            "$geofenceAlertMessage. Πατήστε για κλείσιμο."
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace,
                            color = Color.White
                        ),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
            }

            if (!compactHudMode) {
            Surface(
                color = p.card.copy(alpha = 0.90f),
                shape = RoundedCornerShape(8.dp),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    when (locationShareMode) {
                        LocationShareMode.OFF -> p.emerald.copy(alpha = 0.7f)
                        LocationShareMode.COARSE -> p.amber
                        LocationShareMode.EXACT -> p.cyan
                    }
                ),
                modifier = Modifier.testTag("map_location_share_selector")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (locationShareMode == LocationShareMode.OFF) Icons.Default.LocationOff else Icons.Default.LocationOn,
                        contentDescription = tr(appLanguage, "Location Sharing Mode", "Τρόπος κοινοποίησης τοποθεσίας"),
                        tint = when (locationShareMode) {
                            LocationShareMode.OFF -> p.emerald
                            LocationShareMode.COARSE -> p.amber
                            LocationShareMode.EXACT -> p.cyan
                        },
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = tr(appLanguage, "LOC:", "ΘΕΣΗ:"),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = p.textSecondary,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    LocationShareMode.entries.forEach { mode ->
                        val isSelected = locationShareMode == mode
                        val activeBg = when (mode) {
                            LocationShareMode.OFF -> p.emerald
                            LocationShareMode.COARSE -> p.amber
                            LocationShareMode.EXACT -> p.cyan
                        }
                        Box(
                            modifier = Modifier
                                .heightIn(min = 32.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (isSelected) activeBg else p.surfaceVariant.copy(alpha = 0.65f))
                                .clickable { onSelectLocationShareMode(mode) }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("map_loc_mode_${mode.name.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (isSelected) Color.Black else p.textPrimary,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            )
                        }
                    }
                }
            }

            // Tactical Map 2.0 Quick Action Strip: Layer / Ruler / Compass Rotate / GPX / ATAK CoT
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Surface(
                    color = p.card.copy(alpha = 0.90f),
                    shape = RoundedCornerShape(6.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, p.cyan.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .clickable {
                            val entries = com.kostadinosk.pulsemesh.map.MapLayerStyle.entries
                            val nextStyle = entries[(selectedLayerStyle.ordinal + 1) % entries.size]
                            selectedLayerStyle = nextStyle
                            onLayerStyleChanged(nextStyle)
                        }
                        .testTag("map_layer_selector")
                ) {
                    val layerRes = when (selectedLayerStyle) {
                        com.kostadinosk.pulsemesh.map.MapLayerStyle.STANDARD -> R.string.map_layer_standard
                        com.kostadinosk.pulsemesh.map.MapLayerStyle.TOPO -> R.string.map_layer_topo
                        com.kostadinosk.pulsemesh.map.MapLayerStyle.SATELLITE -> R.string.map_layer_satellite
                        com.kostadinosk.pulsemesh.map.MapLayerStyle.RADAR -> R.string.map_layer_radar
                    }
                    val layerName = AppStrings.resolve(context, appLanguage, layerRes).uppercase()
                    Text(
                        text = AppStrings.resolve(context, appLanguage, R.string.map_layer_prefix, layerName),
                        color = p.cyan,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Surface(
                    color = p.card.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("map_osm_attribution")
                ) {
                    Text(
                        text = com.kostadinosk.pulsemesh.map.TileSourceRegistry.activeAttribution(selectedLayerStyle, isInternetEnabled),
                        color = p.textSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Surface(
                    color = if (isRulerMode) p.amber else p.card.copy(alpha = 0.90f),
                    shape = RoundedCornerShape(6.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, p.amber.copy(alpha = 0.8f)),
                    modifier = Modifier
                        .clickable {
                            isRulerMode = !isRulerMode
                            if (!isRulerMode) {
                                rulerPointA = null
                                rulerPointB = null
                            }
                        }
                        .testTag("map_ruler_toggle")
                ) {
                    Text(
                        text = AppStrings.resolve(
                            context,
                            appLanguage,
                            if (isRulerMode) R.string.map_ruler_on else R.string.map_ruler_off
                        ),
                        color = if (isRulerMode) Color.Black else p.amber,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Surface(
                    color = if (compassRotateEnabled) p.emerald else p.card.copy(alpha = 0.90f),
                    shape = RoundedCornerShape(6.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, p.emerald.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .clickable { compassRotateEnabled = !compassRotateEnabled }
                        .testTag("map_compass_rotate_toggle")
                ) {
                    Text(
                        text = AppStrings.resolve(
                            context,
                            appLanguage,
                            if (compassRotateEnabled) R.string.map_compass_hdg_up else R.string.map_compass_north_up
                        ),
                        color = if (compassRotateEnabled) Color.Black else p.emerald,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Surface(
                    color = p.card.copy(alpha = 0.90f),
                    shape = RoundedCornerShape(6.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
                    modifier = Modifier
                        .clickable {
                            val custom = onExportGpx()
                            val gpxXml = custom.ifBlank {
                                com.kostadinosk.pulsemesh.map.GpxKmlInterop.exportGpx(
                                    waypoints = waypoints,
                                    tracks = mapOf("SelfTrack" to breadcrumbs)
                                )
                            }
                            runCatching {
                                val outDir = java.io.File(context.filesDir, "exports").apply { mkdirs() }
                                java.io.File(outDir, "pulsemesh_tactical.gpx").writeText(gpxXml)
                            }
                            gpxStatusBanner = tr(appLanguage, "GPX exported (${waypoints.size} pins, ${breadcrumbs.size} pts)", "Εξήχθη GPX (${waypoints.size} σημεία, ${breadcrumbs.size} ίχνη)")
                        }
                        .testTag("map_gpx_export_btn")
                ) {
                    Text(
                        text = AppStrings.resolve(context, appLanguage, R.string.map_export_gpx),
                        color = p.textPrimary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Surface(
                    color = p.card.copy(alpha = 0.90f),
                    shape = RoundedCornerShape(6.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
                    modifier = Modifier
                        .clickable { onImportGpxKml() }
                        .testTag("map_import_gpx_btn")
                ) {
                    Text(
                        text = AppStrings.resolve(context, appLanguage, R.string.map_import_gpx_kml),
                        color = p.textPrimary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Surface(
                    color = p.card.copy(alpha = 0.90f),
                    shape = RoundedCornerShape(6.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, p.emerald.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .clickable { onImportMapPack() }
                        .testTag("map_import_pack_btn")
                ) {
                    Text(
                        text = AppStrings.resolve(context, appLanguage, R.string.map_import_pack),
                        color = p.emerald,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            }

            if (gpxStatusBanner.isNotBlank()) {
                Surface(
                    color = p.card.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(6.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, p.emerald.copy(alpha = 0.6f)),
                    modifier = Modifier.clickable { gpxStatusBanner = "" }
                ) {
                    Text(
                        text = gpxStatusBanner,
                        color = p.emerald,
                        fontSize = 9.5.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            val rulerEnd = rulerPointB ?: if (userLat != null && userLon != null) Pair(userLat, userLon) else null
            if (rulerPointA != null && rulerEnd != null) {
                val (latA, lonA) = rulerPointA!!
                val (latB, lonB) = rulerEnd
                val distM = com.kostadinosk.pulsemesh.map.MapCoordinateMath.haversineDistanceMeters(latA, lonA, latB, lonB)
                val brg = com.kostadinosk.pulsemesh.map.MapCoordinateMath.initialBearingDegrees(latA, lonA, latB, lonB)
                val card = com.kostadinosk.pulsemesh.map.MapCoordinateMath.cardinalDirection(brg)
                val distStr = if (distM >= 1000.0) "%.2f km".format(distM / 1000.0) else "${distM.toInt()} m"
                Surface(
                    color = p.card.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(6.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, p.amber),
                    modifier = Modifier.testTag("map_ruler_readout")
                ) {
                    Text(
                        text = tr(appLanguage, "Ruler $distStr, ${brg.toInt()}° $card", "Χάρακας $distStr, ${brg.toInt()}° $card"),
                        color = p.amber,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // -----------------------------------------------------------------
        // SHARED TACTICAL WAYPOINT DROP / MANUAL GPS / RULER MODAL
        // -----------------------------------------------------------------
        pendingPinCoords?.let { (pinLat, pinLon) ->
            AlertDialog(
                onDismissRequest = { pendingPinCoords = null },
                title = { Text(tr(appLanguage, "Drop a pin", "Νέο σημείο")) },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = tr(appLanguage, "Coords: %.5f, %.5f", "Συντ.: %.5f, %.5f").format(pinLat, pinLon),
                            fontSize = 13.sp
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val pinTypes = listOf(
                                WaypointType.RALLY,
                                WaypointType.HAZARD,
                                WaypointType.SUPPLY,
                                WaypointType.SOS
                            )
                            pinTypes.forEach { t ->
                                val selected = selectedPinType == t
                                FilterChip(
                                    selected = selected,
                                    onClick = { selectedPinType = t },
                                    label = { Text(com.kostadinosk.pulsemesh.ui.screens.map.pinTypeName(appLanguage, t)) }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = customPinTitle,
                            onValueChange = { customPinTitle = it },
                            label = { Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "Name (optional)", "Όνομα (προαιρετικό)")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onSetManualLocation(pinLat, pinLon)
                                    pendingPinCoords = null
                                },
                                modifier = Modifier.weight(1f).testTag("map_set_manual_gps_btn")
                            ) {
                                Text(tr(appLanguage, "Set as my location", "Ορισμός ως θέση μου"), fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                            OutlinedButton(
                                onClick = {
                                    if (rulerPointA == null || rulerPointB != null) {
                                        rulerPointA = Pair(pinLat, pinLon)
                                        rulerPointB = null
                                    } else {
                                        rulerPointB = Pair(pinLat, pinLon)
                                    }
                                    isRulerMode = true
                                    pendingPinCoords = null
                                },
                                modifier = Modifier.weight(1f).testTag("map_set_ruler_point_btn")
                            ) {
                                Text(tr(appLanguage, "Measure from here", "Μέτρηση από εδώ"), fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val label = customPinTitle.trim().ifBlank { selectedPinType.label }
                            onDropWaypoint(label, selectedPinType, pinLat, pinLon)
                            customPinTitle = ""
                            pendingPinCoords = null
                        }
                    ) {
                        Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "Send pin", "Αποστολή σημείου"))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingPinCoords = null }) {
                        Text(com.kostadinosk.pulsemesh.util.AppStrings.tr(appLanguage, "Close", "Κλείσιμο"))
                    }
                }
            )
        }

        // -----------------------------------------------------------------
        // TACTICAL OFFLINE REGION DOWNLOADER DIALOG
        // -----------------------------------------------------------------
        if (showDownloadDialog) {
            InteractiveMapAreaSelectorDialog(
                lang = appLanguage,
                initialLat = userLat ?: centerLat,
                initialLon = userLon ?: centerLon,
                initialZoom = zoomLevel,
                onDismissRequest = { showDownloadDialog = false },
                onDownloadComplete = {
                    tileRefreshCounter++
                    cacheStats = OfflineRegionDownloader.getDiskCacheStats(context)
                }
            )
        }
    }
}
