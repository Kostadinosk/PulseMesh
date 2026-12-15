// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.map.CustomHttpTileSource
import com.kostadinosk.pulsemesh.map.CustomMapKind
import com.kostadinosk.pulsemesh.map.TileSourceRegistry
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.util.NativeTileMapManager

/**
 * Lets the user point the map at their own web address: XYZ or TMS tiles, a WMS server,
 * or (Full build) a vector style.json. The user accepts that server's terms of use.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExternalMapSourceCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember { DevicePreferences(context) }
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    val saved = remember { prefs.loadCustomMapSource() }

    var kind by remember { mutableStateOf(saved?.kind ?: CustomMapKind.XYZ) }
    var url by remember { mutableStateOf(saved?.urlTemplate.orEmpty()) }
    var name by remember { mutableStateOf(saved?.name.orEmpty()) }
    var attribution by remember { mutableStateOf(saved?.attribution.orEmpty()) }
    var terms by remember { mutableStateOf(saved?.termsAccepted ?: false) }
    var status by remember { mutableStateOf(if (saved != null) "Using ${saved.name}" else "") }

    Column(
        modifier = modifier.fillMaxWidth().testTag("external_map_card"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text("External map (web address)", color = p.textPrimary, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, fontSize = 12.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CustomMapKind.entries.forEach { k ->
                FilterChip(
                    selected = kind == k,
                    onClick = { kind = k },
                    label = { Text(k.label, fontSize = 11.sp) }
                )
            }
        }
        OutlinedTextField(
            value = url,
            onValueChange = { url = it.trim() },
            label = { Text("Address", fontSize = 11.sp) },
            placeholder = { Text(kind.hint, fontSize = 10.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("external_map_url")
        )
        Text(
            text = when (kind) {
                CustomMapKind.XYZ -> "Use {z}, {x}, {y} (optional {s} for a, b, c servers)."
                CustomMapKind.TMS -> "Use {z}, {x}, {y}. The y number is counted from the bottom."
                CustomMapKind.WMS -> "Use {bbox} where the box goes. Pick the EPSG:3857 projection."
                CustomMapKind.STYLE_JSON -> "A MapLibre or Mapbox style.json. Full build only, needs internet."
            },
            color = p.textSecondary,
            fontSize = 10.sp
        )
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Name (optional)", fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = attribution,
            onValueChange = { attribution = it },
            label = { Text("Credit shown on the map", fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = terms, onCheckedChange = { terms = it })
            Text("I accept this map server's terms of use", color = p.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val src = CustomHttpTileSource(
                        name = name.ifBlank { "External map" },
                        urlTemplate = url,
                        attribution = attribution,
                        termsAccepted = terms,
                        kind = kind
                    )
                    status = when {
                        !terms -> "Accept the terms of use first."
                        !src.isValid() -> "That address does not fit ${kind.label}. It must start with https:// and contain the placeholders shown above."
                        else -> {
                            prefs.saveCustomMapSource(src)
                            NativeTileMapManager.clearTileCaches(context)
                            TileSourceRegistry.setCustomSource(src)
                            "Using ${src.name}"
                        }
                    }
                },
                modifier = Modifier.weight(1f).testTag("external_map_apply")
            ) { Text("Use this map", fontSize = 11.sp) }
            OutlinedButton(
                onClick = {
                    prefs.saveCustomMapSource(null)
                    NativeTileMapManager.clearTileCaches(context)
                    TileSourceRegistry.setCustomSource(null)
                    url = ""; name = ""; attribution = ""; terms = false
                    status = "Back to the built-in maps"
                },
                modifier = Modifier.testTag("external_map_remove")
            ) { Text("Remove", fontSize = 11.sp) }
        }
        if (status.isNotBlank()) Text(status, color = p.textSecondary, fontSize = 11.sp)
    }
}
