// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

import com.kostadinosk.pulsemesh.service.WireMeshPacket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MeshHopsTest {
    @Test fun defaultsFitTheFourBitWireField() {
        assertTrue(MeshHops.DEFAULT_TTL <= MeshHops.MAX_TTL)
        assertTrue(MeshHops.MAX_TTL <= 15)
    }
    @Test fun clampKeepsValuesInRange() {
        assertEquals(15, MeshHops.clampTtl(99))
        assertEquals(0, MeshHops.clampTtl(-3))
        assertEquals(10, MeshHops.clampTtl(10))
    }
    @Test fun newPacketsUseTheDefault() {
        assertEquals(MeshHops.DEFAULT_TTL, WireMeshPacket("p", "a", "b", "ALL", "CHAT", "x").ttl)
    }
}
