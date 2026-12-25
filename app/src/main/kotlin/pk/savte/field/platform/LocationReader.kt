package pk.savte.field.platform

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.core.content.ContextCompat
import pk.savte.field.domain.model.GeoPoint

/** The phone's last known position, from Android itself. No Google services are involved. */
class LocationReader(private val context: Context) {
    fun allowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun last(maxAgeMs: Long = 5 * 60_000): GeoPoint? {
        if (!allowed()) return null
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return manager.getProviders(true).mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < maxAgeMs }
            .minByOrNull { it.accuracy }
            ?.let { GeoPoint(it.latitude, it.longitude) }
    }
}
