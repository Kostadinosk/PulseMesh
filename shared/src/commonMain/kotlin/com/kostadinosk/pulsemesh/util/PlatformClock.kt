// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.util

/** Wall-clock time in milliseconds since the Unix epoch, supplied by each platform. */
expect fun currentTimeMillis(): Long
