// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.util

import platform.Foundation.NSRecursiveLock

internal actual fun createPlatformLockImpl(): PlatformLockImpl = object : PlatformLockImpl {
    private val lock = NSRecursiveLock()
    override fun <T> withLock(block: () -> T): T {
        lock.lock()
        try { return block() } finally { lock.unlock() }
    }
}
