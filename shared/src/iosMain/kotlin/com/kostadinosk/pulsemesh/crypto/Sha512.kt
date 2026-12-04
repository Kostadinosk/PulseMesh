// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.crypto

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA512
import platform.CoreCrypto.CC_SHA512_DIGEST_LENGTH

// NOTE: written for the opt-in iOS build (-Ppulsemesh.ios=true); not compiled on the CI machine yet.
@OptIn(ExperimentalForeignApi::class)
actual fun sha512(data: ByteArray): ByteArray {
    val out = ByteArray(CC_SHA512_DIGEST_LENGTH)
    val input = if (data.isEmpty()) ByteArray(1) else data
    input.usePinned { inp ->
        out.usePinned { o ->
            CC_SHA512(inp.addressOf(0), data.size.toUInt(), o.addressOf(0).reinterpret())
        }
    }
    return out
}
