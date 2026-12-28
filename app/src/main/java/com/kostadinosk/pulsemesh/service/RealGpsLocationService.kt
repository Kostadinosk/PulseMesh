// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import com.kostadinosk.pulsemesh.util.say
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class GpsLockState(
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitude: Double? = null,
    val accuracy: Float? = null,
    val isLocked: Boolean = false,
    val isManualPin: Boolean = false,
    val statusMessage: String = "GPS Not Locked Yet — Tap 'Request GPS' or Set Location Pin"
)

class RealGpsLocationService(private val context: Context) {

    companion object {
        /**
         * Guards against the 800m coarse cell-tower offset bug:
         * Never let coarse LocationManager.NETWORK_PROVIDER (accuracy > 40m) overwrite a recent
         * LocationManager.GPS_PROVIDER fix (within 60s) or an accurate current fix (accuracy <= 35m).
         */
        fun shouldAcceptLocationUpdate(
            provider: String?,
            incomingAccuracy: Float,
            nowMs: Long,
            lastGpsFixTimeMs: Long,
            currentBestAccuracy: Float?
        ): Boolean {
            if (provider == LocationManager.NETWORK_PROVIDER) {
                val hasRecentGpsFix = lastGpsFixTimeMs > 0L && (nowMs - lastGpsFixTimeMs) <= 60_000L
                val hasAccurateFix = currentBestAccuracy != null && currentBestAccuracy <= 35f
                if ((hasRecentGpsFix || hasAccurateFix) && incomingAccuracy > 40f) {
                    return false
                }
            }
            return true
        }
    }

    private val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private val _gpsState = MutableStateFlow(GpsLockState())
    val gpsState: StateFlow<GpsLockState> = _gpsState.asStateFlow()

    private var isListening = false
    private var lastGpsFixTimeMs: Long = 0L

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val now = System.currentTimeMillis()
            val curAcc = _gpsState.value.accuracy

            if (!shouldAcceptLocationUpdate(location.provider, location.accuracy, now, lastGpsFixTimeMs, curAcc)) {
                // Ignore coarse cell-tower network triangulation update so it never jumps 800m away
                return
            }

            if (location.provider == LocationManager.GPS_PROVIDER) {
                lastGpsFixTimeMs = now
            }

            _gpsState.value = GpsLockState(
                latitude = location.latitude,
                longitude = location.longitude,
                altitude = location.altitude,
                accuracy = location.accuracy,
                isLocked = true,
                isManualPin = false,
                statusMessage = context.say("GPS Locked (${location.provider?.uppercase() ?: "SAT"}): %.6f, %.6f (±%.0fm)", "Το GPS κλείδωσε (${location.provider?.uppercase() ?: "SAT"}): %.6f, %.6f (±%.0fm)").format(
                    location.latitude,
                    location.longitude,
                    location.accuracy
                )
            )
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {
            if (_gpsState.value.isManualPin) return
            _gpsState.value = _gpsState.value.copy(
                statusMessage = context.say("GPS Provider Disabled — Enable Location in Android Settings", "Η υπηρεσία GPS είναι κλειστή: ενεργοποιήστε την Τοποθεσία στις ρυθμίσεις Android")
            )
        }
    }

    fun startWatchingLocation() {
        if (isListening) return
        val hasFine = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.ACCESS_FINE_LOCATION
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val hasCoarse = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.ACCESS_COARSE_LOCATION
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

        if (!hasFine && !hasCoarse) {
            _gpsState.value = _gpsState.value.copy(
                statusMessage = context.say("GPS Permission Not Granted — Tap 'GRANT PERMISSIONS' to activate telemetry", "Δεν δόθηκε άδεια GPS: πατήστε «GRANT PERMISSIONS» για ενεργοποίηση")
            )
            return
        }

        try {
            val hasGps = runCatching { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
            val hasNetwork = runCatching { locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
            val hasPassive = runCatching { locationManager.isProviderEnabled(LocationManager.PASSIVE_PROVIDER) }.getOrDefault(false)

            if (!hasGps && !hasNetwork && !hasPassive) {
                _gpsState.value = _gpsState.value.copy(
                    statusMessage = context.say("No Location Provider Available. Set pin manually on map.", "Δεν υπάρχει διαθέσιμη πηγή τοποθεσίας. Βάλτε την πινέζα χειροκίνητα στον χάρτη.")
                )
                return
            }

            // Seed instant coordinates on launch from GPS, NETWORK, or PASSIVE last-known location
            val gpsLast = if (hasGps) runCatching { locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull() else null
            val netLast = if (hasNetwork) runCatching { locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull() else null
            val passiveLast = if (hasPassive) runCatching { locationManager.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER) }.getOrNull() else null

            val candidates = listOfNotNull(gpsLast, netLast, passiveLast)
                .filter { it.latitude != 0.0 || it.longitude != 0.0 }
            val nowMs = System.currentTimeMillis()
            val bestLastKnown: Location? = when {
                gpsLast != null && (gpsLast.accuracy <= 45f || (nowMs - gpsLast.time) <= 10 * 60_000L) -> gpsLast
                candidates.isNotEmpty() -> candidates.maxByOrNull { loc ->
                    val agePenalty = ((nowMs - loc.time).coerceAtLeast(0L) / 60_000L).toFloat() * 8f
                    -(loc.accuracy.coerceAtLeast(1f) + agePenalty)
                }
                else -> null
            }

            bestLastKnown?.let { loc ->
                if (loc.provider == LocationManager.GPS_PROVIDER) {
                    lastGpsFixTimeMs = nowMs
                }
                _gpsState.value = GpsLockState(
                    latitude = loc.latitude,
                    longitude = loc.longitude,
                    altitude = loc.altitude,
                    accuracy = loc.accuracy,
                    isLocked = true,
                    isManualPin = false,
                    statusMessage = context.say("GPS Locked (${loc.provider?.uppercase() ?: "CACHED"}): %.6f, %.6f (±%.0fm)", "Το GPS κλείδωσε (${loc.provider?.uppercase() ?: "CACHED"}): %.6f, %.6f (±%.0fm)").format(
                        loc.latitude,
                        loc.longitude,
                        loc.accuracy
                    )
                )
            }

            // Trigger immediate active one-shot fix on Android 11+ so cold launches lock without waiting for movement
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                val fastProvider = when {
                    hasGps -> LocationManager.GPS_PROVIDER
                    hasNetwork -> LocationManager.NETWORK_PROVIDER
                    else -> null
                }
                if (fastProvider != null) {
                    runCatching {
                        locationManager.getCurrentLocation(
                            fastProvider,
                            null,
                            androidx.core.content.ContextCompat.getMainExecutor(context)
                        ) { loc ->
                            if (loc != null) {
                                locationListener.onLocationChanged(loc)
                            }
                        }
                    }
                }
            }

            if (hasGps) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    2000L,
                    0.5f,
                    locationListener,
                    Looper.getMainLooper()
                )
            }
            if (hasNetwork) {
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    5000L,
                    5.0f,
                    locationListener,
                    Looper.getMainLooper()
                )
            }
            if (hasPassive) {
                runCatching {
                    locationManager.requestLocationUpdates(
                        LocationManager.PASSIVE_PROVIDER,
                        2000L,
                        1.0f,
                        locationListener,
                        Looper.getMainLooper()
                    )
                }
            }
            isListening = true
        } catch (e: SecurityException) {
            _gpsState.value = _gpsState.value.copy(
                statusMessage = context.say("GPS Permission Denied — Tap Grant GPS to activate telemetry", "Η άδεια GPS απορρίφθηκε: δώστε άδεια GPS για ενεργοποίηση")
            )
        } catch (e: Exception) {
            _gpsState.value = _gpsState.value.copy(
                statusMessage = context.say("Location Service Error: ${e.localizedMessage}", "Σφάλμα υπηρεσίας τοποθεσίας: ${e.localizedMessage}")
            )
        }
    }

    fun stopWatchingLocation() {
        if (!isListening) return
        try {
            locationManager.removeUpdates(locationListener)
            isListening = false
        } catch (_: Exception) {}
    }

    /**
     * Fallback for indoor / mock / manual mesh coordinate testing
     */
    fun setManualLocation(latitude: Double, longitude: Double) {
        lastGpsFixTimeMs = System.currentTimeMillis()
        _gpsState.value = GpsLockState(
            latitude = latitude,
            longitude = longitude,
            altitude = 120.0,
            accuracy = 5.0f,
            isLocked = true,
            isManualPin = true,
            statusMessage = context.say("Manual Map Pin Set: %.6f, %.6f", "Η πινέζα ορίστηκε χειροκίνητα: %.6f, %.6f").format(latitude, longitude)
        )
    }
}
