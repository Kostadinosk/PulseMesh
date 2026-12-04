// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.util

/** Minimal mutual-exclusion lock; each platform supplies its own. */
class PlatformLock {
    private val impl = createPlatformLockImpl()
    fun <T> withLock(block: () -> T): T = impl.withLock(block)
}

interface PlatformLockImpl { fun <T> withLock(block: () -> T): T }

internal expect fun createPlatformLockImpl(): PlatformLockImpl
