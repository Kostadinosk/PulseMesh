// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

/**
 * Relay reach. The PMB2 binary frame stores TTL and hop count in 4 bits each, so 15 is the hard
 * ceiling. The default is lower than the ceiling because every extra hop multiplies the traffic of a
 * flooded mesh; lower it if the network grows large.
 */
object MeshHops {
    const val DEFAULT_TTL = 10
    const val MAX_TTL = 15

    fun clampTtl(ttl: Int): Int = ttl.coerceIn(0, MAX_TTL)
}
