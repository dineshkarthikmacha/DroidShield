package com.droidshield.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.droidshield.core.models.LocationSample
import com.droidshield.data.repository.ShieldRepositoryProvider
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.tasks.await

sealed class LocationCaptureResult {
    data class Captured(val sample: LocationSample) : LocationCaptureResult()
    data object PermissionMissing : LocationCaptureResult()
    data object SystemLocationDisabled : LocationCaptureResult()
    data class Unavailable(val reason: String) : LocationCaptureResult()
}

object LocationValidation {
    fun isValidCoordinate(latitude: Double, longitude: Double): Boolean {
        return latitude in -90.0..90.0 && longitude in -180.0..180.0 && !(latitude == 0.0 && longitude == 0.0)
    }
}

class LocationCollector(private val context: Context) {

    fun hasForegroundLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun isSystemLocationEnabled(): Boolean {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return LocationManagerCompat.isLocationEnabled(lm)
    }

    @SuppressLint("MissingPermission")
    suspend fun captureCurrentLocation(): LocationCaptureResult {
        if (!hasForegroundLocationPermission()) {
            return LocationCaptureResult.PermissionMissing
        }
        if (!isSystemLocationEnabled()) {
            return LocationCaptureResult.SystemLocationDisabled
        }

        val repo = ShieldRepositoryProvider.get(context)
        val client = LocationServices.getFusedLocationProviderClient(context)

        val highAccuracy = runCatching {
            client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, CancellationTokenSource().token).await()
        }.getOrNull()

        val balanced = if (highAccuracy == null) {
            runCatching {
                client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, CancellationTokenSource().token).await()
            }.getOrNull()
        } else {
            highAccuracy
        }

        val fusedLast = balanced ?: runCatching { client.lastLocation.await() }.getOrNull()
        val location: Location? = fusedLast ?: readPlatformLastKnown()

        if (location == null || !LocationValidation.isValidCoordinate(location.latitude, location.longitude)) {
            return LocationCaptureResult.Unavailable("Location enabled, but no GPS/network fix acquired yet.")
        }

        val sample = repo.recordLocation(
            latitude = location.latitude,
            longitude = location.longitude,
            accuracyMeters = location.accuracy,
            provider = location.provider ?: "fused",
        )
        return LocationCaptureResult.Captured(sample)
    }

    @SuppressLint("MissingPermission")
    private fun readPlatformLastKnown(): Location? {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )
        return providers.mapNotNull { provider ->
            runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }
    }
}
