// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Once a contact's own signed beacons arrive, an unsigned packet under its ID cannot move it. */
@RunWith(RobolectricTestRunner::class)
class SignedFixTest : PeerIdentityTestBase() {

    private fun MeshViewModel.latitude() = peersBackingMap.values.single().latitude

    private fun beacon(p: Phone, lat: Double) = packet(p, "GPS_BEACON").copy(lat = lat, lng = 23.0)

    @Test
    fun `an unsigned beacon does not move a contact whose signed beacons arrive`() {
        val vm = newViewModel()
        val p = phone()
        vm.receive(announce(p), beacon(p, 37.0).signedBy(p))
        vm.receive(beacon(p, 40.0))
        assertEquals(37.0, vm.latitude(), 1e-9)
        vm.receive(beacon(p, 41.0).copy(headerSig = "bm90IGEgc2lnbmF0dXJl", type = "HEARTBEAT"))
        assertEquals(37.0, vm.latitude(), 1e-9)
        vm.receive(beacon(p, 38.0).signedBy(p))
        assertEquals(38.0, vm.latitude(), 1e-9)
    }

    @Test
    fun `a phone that never signs its beacons still moves`() {
        val vm = newViewModel()
        val p = phone()
        vm.receive(announce(p), beacon(p, 37.0))
        vm.receive(beacon(p, 40.0))
        assertEquals(40.0, vm.latitude(), 1e-9)
    }
}
