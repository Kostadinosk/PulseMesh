// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.util

internal actual fun createPlatformLockImpl(): PlatformLockImpl = object : PlatformLockImpl {
    private val monitor = Any()
    override fun <T> withLock(block: () -> T): T = synchronized(monitor) { block() }
}
