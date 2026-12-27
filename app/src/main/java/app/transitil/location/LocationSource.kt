package app.transitil.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import app.transitil.data.GeoPoint
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

interface LocationSource {
    fun hasPermission(): Boolean
    fun isEnabled(): Boolean
    /** Emits while collected, and stops the GPS when collection ends. Emits nothing without permission. */
    fun updates(): Flow<GeoPoint>
}

/** Uses Android's own location service, so the app also works on phones without Google services. */
class AndroidLocationSource(private val context: Context) : LocationSource {
    private val manager = context.getSystemService(LocationManager::class.java)

    override fun hasPermission() = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    override fun isEnabled() = LocationManagerCompat.isLocationEnabled(manager)

    @SuppressLint("MissingPermission")
    override fun updates(): Flow<GeoPoint> = callbackFlow {
        if (!hasPermission()) {
            close()
            return@callbackFlow
        }
        val all = manager.allProviders
        val providers = if (Build.VERSION.SDK_INT >= 31 && LocationManager.FUSED_PROVIDER in all) {
            listOf(LocationManager.FUSED_PROVIDER)
        } else {
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { it in all }
        }
        val listener = LocationListenerCompat { trySend(GeoPoint(it.latitude, it.longitude)) }
        try {
            // An old position would list the wrong stops, so only the last two minutes count.
            providers.mapNotNull { manager.getLastKnownLocation(it) }
                .filter { System.currentTimeMillis() - it.time < 120_000 }
                .maxByOrNull { it.time }?.let { trySend(GeoPoint(it.latitude, it.longitude)) }
            val request = LocationRequestCompat.Builder(5_000)
                // "Balanced" skips the GPS, so a phone without network positioning would wait forever.
                // The cost is small: this runs only while a screen that needs it is open.
                .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
                .setMinUpdateDistanceMeters(10f).build()
            providers.forEach {
                LocationManagerCompat.requestLocationUpdates(manager, it, request, listener, context.mainLooper)
            }
        } catch (e: SecurityException) {
            close()
        }
        awaitClose { LocationManagerCompat.removeUpdates(manager, listener) }
    }
}
