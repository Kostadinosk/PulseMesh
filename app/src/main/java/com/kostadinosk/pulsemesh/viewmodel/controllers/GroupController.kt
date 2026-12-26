// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel.controllers

import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.util.DevicePreferences

/**
 * The admins of a group, which only this phone knows of, and its QR code. Members and keys: see GroupOps.
 */
class GroupController(
    private val prefs: DevicePreferences
) {
    fun toggleAdminRole(group: MeshGroup, memberId: String): MeshGroup {
        val norm = memberId.trim().uppercase().removePrefix("0X")
        val isAdmin = group.adminIds.any { it.trim().uppercase().removePrefix("0X") == norm }
        val nextAdmins = if (isAdmin) {
            group.adminIds.filterNot { it.trim().uppercase().removePrefix("0X") == norm }
        } else {
            (group.adminIds + memberId.trim()).distinct()
        }
        return group.copy(adminIds = nextAdmins).also { saveGroup(it) }
    }

    fun buildGroupInviteQrPayload(group: MeshGroup): String {
        return org.json.JSONObject().apply {
            put("pmGroupInvite", 2)
            put("groupId", group.groupId)
            put("groupName", group.groupName)
            put("keyEpoch", group.keyEpoch)
            put("memberIds", org.json.JSONArray(group.memberIds))
            if (group.groupKeyBase64.isNotBlank()) put("keyBase64", group.groupKeyBase64)
            // Who shows the code: that phone adds whoever scans it.
            put("inviterNodeId", prefs.nodeId)
            put("inviterCallsign", prefs.operatorCallsign)
            put("inviterPublicKeyBase64", prefs.ecPublicKey)
        }.toString()
    }

    private fun saveGroup(group: MeshGroup) {
        val all = prefs.loadMeshGroups().filterNot { it.groupId == group.groupId } + group
        prefs.saveMeshGroups(all)
    }
}
