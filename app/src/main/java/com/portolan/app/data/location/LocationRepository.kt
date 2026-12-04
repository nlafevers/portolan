package com.portolan.app.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Position fixes from Play services' fused location provider. */
class LocationRepository(context: Context) {

    private val appContext = context.applicationContext

    private val client: FusedLocationProviderClient by lazy {
        LocationServices.getFusedLocationProviderClient(appContext)
    }

    /**
     * High-accuracy fixes every [intervalMs] while collected. The caller must hold a location
     * permission ([hasPermission]); updates stop when collection ends.
     */
    @SuppressLint("MissingPermission")
    fun locations(intervalMs: Long): Flow<Location> = callbackFlow {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs)
            .setMinUpdateIntervalMillis(intervalMs)
            .build()
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { trySend(it) }
            }
        }
        client.requestLocationUpdates(request, callback, Looper.getMainLooper())
        awaitClose { client.removeLocationUpdates(callback) }
    }

    companion object {
        /** The GPS interval choices offered in Settings, in seconds. */
        val INTERVAL_CHOICES_S = listOf(1, 5, 15, 30)

        /** Longest interval at which fixes are close enough together for a course-over-ground vector. */
        const val MAX_COURSE_INTERVAL_S = 5

        /** The settings' `gpsIntervalS` as a request interval in milliseconds (at least 1 s). */
        fun intervalMs(gpsIntervalS: Int): Long = gpsIntervalS.coerceAtLeast(1) * 1_000L

        /** True when fixes [gpsIntervalS] apart are frequent enough to draw the COG vector. */
        fun showsCourse(gpsIntervalS: Int): Boolean = gpsIntervalS <= MAX_COURSE_INTERVAL_S

        /** True when the app may read the position, precisely or approximately. */
        fun hasPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
    }
}
