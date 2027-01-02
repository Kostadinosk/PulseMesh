// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.theme

import androidx.compose.ui.graphics.Color

// Tactical OLED Dark Palette
val TacticalBlack = Color(0xFF0A0E14)
val DeepCarbon = Color(0xFF101620)
val TacticalSurface = Color(0xFF141C28)
val TacticalSurfaceVariant = Color(0xFF1C2738)
val TacticalBorder = Color(0xFF283850)
val TacticalBorderBright = Color(0xFF3B5275)

// Daylight Tactical Light Palette
val DaylightCanvas = Color(0xFFF2F5F9)
val DaylightCard = Color(0xFFFFFFFF)
val DaylightSurface = Color(0xFFF8FAFC)
val DaylightSurfaceVariant = Color(0xFFE4ECF4)
val DaylightBorder = Color(0xFFC2D0E0)
val DaylightBorderBright = Color(0xFF94A3B8)

// Functional Accent Colors (Dark)
val EmeraldMesh = Color(0xFF00E676)       // Active links, strong RSSI, verified
val EmeraldMeshDim = Color(0xFF005B2E)
val AmberRootBoost = Color(0xFFFF9100)    // High TX Power (+25 dBm), medium RSSI, KSU
val AmberRootBoostDim = Color(0xFF5E3500)
val CyanGateway = Color(0xFF00B0FF)       // @ai Gateway, packets, Coded PHY
val CyanGatewayDim = Color(0xFF003E5C)
val RedSosAlert = Color(0xFFFF1744)       // SOS Beacon, critical signal loss, alert, end call
val RedSosAlertDim = Color(0xFF5E0013)

// Functional Accent Colors (Light high-contrast equivalents)
val DaylightEmerald = Color(0xFF008F4C)
val DaylightEmeraldDim = Color(0xFFD1FAE5)
val DaylightAmber = Color(0xFFD97706)
val DaylightAmberDim = Color(0xFFFEF3C7)
val DaylightCyan = Color(0xFF0284C7)
val DaylightCyanDim = Color(0xFFE0F2FE)
val DaylightRed = Color(0xFFDC2626)
val DaylightRedDim = Color(0xFFFEE2E2)

// Telemetry & Text Tokens (Dark)
val TelemetryTextPrimary = Color(0xFFF1F5F9)
val TelemetryTextSecondary = Color(0xFF94A3B8)
val TelemetryTextMuted = Color(0xFF64748B)
val TelemetryGreen = Color(0xFF10B981)
val TelemetryYellow = Color(0xFFFBBF24)

// Telemetry & Text Tokens (Light)
val DaylightTextPrimary = Color(0xFF0F172A)
val DaylightTextSecondary = Color(0xFF475569)
val DaylightTextMuted = Color(0xFF64748B)

// Frutiger Aero Palette (Glossy Aqua Sky, Glass & Eco Mint)
val AeroSkyCanvas = Color(0xFFD6F2FF)
val AeroGlassCard = Color(0xDCF3FBFF)
val AeroGlassSurface = Color(0xD6F8FDFF)
val AeroGlassVariant = Color(0xC2D9F1FF)
val AeroCrystalBorder = Color(0xFF64BBE8)
val AeroCrystalBorderBright = Color(0xFFFFFFFF)

val AeroEmerald = Color(0xFF0BA354)
val AeroEmeraldDim = Color(0xFFD2FAE6)
val AeroCyan = Color(0xFF0088E6)
val AeroCyanDim = Color(0xFFD4F0FF)
val AeroAmber = Color(0xFFE07D00)
val AeroAmberDim = Color(0xFFFEF3C7)
val AeroRed = Color(0xFFD81B4A)
val AeroRedDim = Color(0xFFFFE4EA)

val AeroTextPrimary = Color(0xFF072A44)
val AeroTextSecondary = Color(0xFF215273)
val AeroTextMuted = Color(0xFF4C7C99)

// Dark Frutiger Aero Palette (Midnight Aurora, Smoked Sapphire Glass & Luminous Cyan)
val DarkAeroObsidianCanvas = Color(0xFF041320)
val DarkAeroGlassCard = Color(0xCC0A2236)
val DarkAeroGlassSurface = Color(0xC20E2D45)
val DarkAeroGlassVariant = Color(0xBA143D5C)
val DarkAeroCrystalBorder = Color(0xFF3CB8F0)
val DarkAeroCrystalBorderBright = Color(0xB8C7F0FF)

val DarkAeroEmerald = Color(0xFF19E68C)
val DarkAeroEmeraldDim = Color(0x66064E35)
val DarkAeroCyan = Color(0xFF38CFFF)
val DarkAeroCyanDim = Color(0x66083E5C)
val DarkAeroAmber = Color(0xFFFFB02E)
val DarkAeroAmberDim = Color(0x66523200)
val DarkAeroRed = Color(0xFFFF4D6D)
val DarkAeroRedDim = Color(0x66590A1D)

val DarkAeroTextPrimary = Color(0xFFF0F9FF)
val DarkAeroTextSecondary = Color(0xFF9AD4F5)
val DarkAeroTextMuted = Color(0xFF6BA3C7)

/** You, on the map. */
internal val MapSelf = Color(0xFF0A84FF)
internal val MapPinShadow = Color(0x22000000)

/** Answers a call, in every style. */
internal val AcceptGreen = Color(0xFF15803D)

/** What could not be sent. */
internal val FailureOnDark = Color(0xFFFF9AA2)
internal val FailureOnLight = Color(0xFFB3172A)
