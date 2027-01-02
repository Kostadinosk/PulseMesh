// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// Offline map tile sharing, split out of MeshViewModel.

internal fun MeshViewModel.broadcastOfflineMapTilesToPeersImpl(
    centerLat: Double = _uiState.value.userLatitude ?: 37.9838,
    centerLon: Double = _uiState.value.userLongitude ?: 23.7275
): Int {
    val chunks = com.kostadinosk.pulsemesh.util.NativeTileMapManager.exportCachedTilesNear(
        context = getApplication(),
        centerLat = centerLat,
        centerLon = centerLon,
        maxTiles = 12
    )
    if (chunks.isEmpty()) {
        _uiState.update {
            it.copy(p2pTileSyncStatus = say("No cached map tiles found at current location to beam", "Δεν υπάρχουν αποθηκευμένα πλακίδια χάρτη εδώ για αποστολή"))
        }
        return 0
    }
    val st = _uiState.value
    _uiState.update {
        it.copy(p2pTileSyncStatus = say("Beaming ${chunks.size} cached map tiles to local mesh peers...", "Αποστολή ${chunks.size} πλακιδίων χάρτη στους κοντινούς κόμβους..."))
    }
    viewModelScope.launch(Dispatchers.IO) {
        for ((idx, chunk) in chunks.withIndex()) {
            val payloadJson = org.json.JSONObject().apply {
                put("z", chunk.z)
                put("x", chunk.x)
                put("y", chunk.y)
                put("b64", chunk.base64Png)
            }.toString()
            val pktJson = org.json.JSONObject().apply {
                val pktId = "tile_${chunk.z}_${chunk.x}_${chunk.y}_${System.currentTimeMillis() and 0xFFFF}"
                put("id", pktId)
                put("packetId", pktId)
                put("type", "MAP_TILE_SYNC")
                put("t", "MAP_TILE_SYNC")
                put("srcId", st.localNodeId)
                put("src", st.localNodeId)
                put("srcName", st.operatorCallsign)
                put("cs", st.operatorCallsign)
                put("dstId", "ALL")
                put("dst", "ALL")
                put("ttl", 2)
                put("hops", 0)
                put("payload", payloadJson)
                put("p", payloadJson)
            }.toString()
            autoHotspotNegotiator.sendPacket(pktJson)
            delay(90L)
            _uiState.update {
                it.copy(p2pTileSyncStatus = say("Beamed ${idx + 1}/${chunks.size} map tiles over local mesh", "Στάλθηκαν ${idx + 1}/${chunks.size} πλακίδια χάρτη μέσω mesh"))
            }
        }
    }
    triggerHaptic(45)
    return chunks.size
}

