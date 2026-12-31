package app.transitil.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import app.transitil.data.GeoPoint
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.Instant

/** [accuracy] is in meters. */
data class Position(val point: GeoPoint, val at: Instant, val accuracy: Float) {
    /** How far away the user may be by now. A bus in the city covers about 15 meters in a second. */
    fun error(now: Instant) = accuracy + maxOf(0L, Duration.between(at, now).toMillis()) / 1000.0 * 15
}

/**
 * Where the user is now, to start a route from. The phone first gives the last position it knows, which may be from a few stops ago,
 * so this waits a little for a better one. Indoors a better one may never come, and then the best of what came is used.
 */
suspend fun Flow<Position>.current(patience: Duration = Duration.ofSeconds(8), now: () -> Instant = Instant::now): Position {
    var best: Position? = null
    val good = withTimeoutOrNull(patience.toMillis()) {
        first {
            if (best.let { old -> old == null || it.error(now()) <= old.error(now()) }) best = it
            it.error(now()) <= 150
        }
    }
    return good ?: best ?: first()
}

interface LocationSource {
    fun hasPermission(): Boolean
    fun isEnabled(): Boolean
    /** Emits while collected, and stops the GPS when collection ends. Emits nothing without permission. */
    fun updates(): Flow<Position>
}

/** Uses Android's own location service, so the app also works on phones without Google services. */
class AndroidLocationSource(private val context: Context) : LocationSource {
    private val manager = context.getSystemService(LocationManager::class.java)

    override fun hasPermission() = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    override fun isEnabled() = LocationManagerCompat.isLocationEnabled(manager)

    @SuppressLint("MissingPermission")
    override fun updates(): Flow<Position> = callbackFlow {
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
        val listener = LocationListenerCompat { trySend(it.position()) }
        try {
            // An old position would list the wrong stops, so only the last two minutes count.
            providers.mapNotNull { manager.getLastKnownLocation(it) }
                .filter { it.ageMillis() < 120_000 }
                .minByOrNull { it.ageMillis() }?.let { trySend(it.position()) }
            val request = LocationRequestCompat.Builder(5_000)
                // "Balanced" skips the GPS, so a phone without network positioning would wait forever.
                // The cost is small: this runs only while a screen that needs it is open.
                // No minimum distance: someone who stands still must also get new positions, or theirs would look old.
                .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY).build()
            providers.forEach {
                LocationManagerCompat.requestLocationUpdates(manager, it, request, listener, context.mainLooper)
            }
        } catch (e: SecurityException) {
            close()
        }
        awaitClose { LocationManagerCompat.removeUpdates(manager, listener) }
    }

    /** By the time since the phone started, because its clock may be changed. */
    private fun Location.ageMillis() = (SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos) / 1_000_000
    private fun Location.position() =
        Position(GeoPoint(latitude, longitude), Instant.now().minusMillis(ageMillis()), if (hasAccuracy()) accuracy else 1_000f)
}
