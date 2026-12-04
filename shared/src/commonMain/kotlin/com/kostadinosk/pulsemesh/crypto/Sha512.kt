// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.crypto

/** SHA-512 of [data]; each platform uses its own native implementation. */
expect fun sha512(data: ByteArray): ByteArray
