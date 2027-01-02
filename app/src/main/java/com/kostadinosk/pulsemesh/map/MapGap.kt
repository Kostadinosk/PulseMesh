// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.map

import android.content.Context
import com.kostadinosk.pulsemesh.BuildConfig
import com.kostadinosk.pulsemesh.util.OfflineRegionDownloader

/** Why there is only an empty background where a map should be. */
enum class MapGap { OFFLINE, NO_STREET_MAP_IN_LITE, DID_NOT_LOAD }

/** Which map a phone can really draw. Lite has no street map of its own, only satellite pictures. */
object MapAvailability {
    /** Map files of the user: an imported pack or a downloaded area. */
    fun hasOwnMap(context: Context): Boolean =
        OfflineMapPackManager.listInstalledPacks(context).isNotEmpty() ||
            OfflineRegionDownloader.getOrLoadLastCachedRegion(context) != null

    fun firstStyle(
        hasOwnMap: Boolean,
        isFull: Boolean = BuildConfig.IS_FULL_FLAVOR,
        hasOwnServer: Boolean = TileSourceRegistry.hasUsableCustomSource()
    ): MapLayerStyle = if (isFull || hasOwnMap || hasOwnServer) MapLayerStyle.STANDARD else MapLayerStyle.SATELLITE

    fun gap(
        style: MapLayerStyle,
        isOnline: Boolean,
        hasOwnMap: Boolean,
        didStreetMapFail: Boolean = false,
        isFull: Boolean = BuildConfig.IS_FULL_FLAVOR,
        hasOwnServer: Boolean = TileSourceRegistry.hasUsableCustomSource()
    ): MapGap? = when {
        style == MapLayerStyle.RADAR || hasOwnMap -> null
        style != MapLayerStyle.SATELLITE && !isFull && !hasOwnServer -> MapGap.NO_STREET_MAP_IN_LITE
        !isOnline -> MapGap.OFFLINE
        didStreetMapFail -> MapGap.DID_NOT_LOAD
        else -> null
    }

    /**
     * The closest zoom that has pictures of its own. Closer than that, the same pictures are drawn larger:
     * the satellite pictures end at zoom 14, and without this the map was gone one step further in.
     */
    fun tileZoom(style: MapLayerStyle, zoom: Float, hasOwnMap: Boolean, hasOwnServer: Boolean = TileSourceRegistry.hasUsableCustomSource()): Int =
        if (style == MapLayerStyle.SATELLITE && !hasOwnMap && !hasOwnServer) zoom.toInt().coerceAtMost(TileSourceRegistry.EOX_SATELLITE_MAX_ZOOM)
        else zoom.toInt()
}
