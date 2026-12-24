package dev.kagami.telemetry.geo

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import dev.kagami.telemetry.diagnostics.PermissionInspector

/**
 * Registers/unregisters Android's built-in low-power geofence (`LocationManager.addProximityAlert`)
 * for the user's compact home zone (35-55m). Uses 0% Google Play Services (GMS-free for CN ROMs).
 */
object GeoProximityRegistrar {

    const val ACTION_HOME_PROXIMITY: String = "dev.kagami.telemetry.action.HOME_PROXIMITY_ALERT"
    private const val REQUEST_CODE_HOME: Int = 7011
    const val MIN_HOME_PROXIMITY_RADIUS_M: Float = 35f
    const val MAX_HOME_PROXIMITY_RADIUS_M: Float = 60f

    @SuppressLint("MissingPermission")
    fun syncHomeGeofence(
        context: Context,
        enabled: Boolean,
        zones: List<GeoZone>
    ): Boolean {
        val appContext = context.applicationContext
        val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        val pendingIntent = buildPendingIntent(appContext)

        if (!enabled || !PermissionInspector.hasFineLocationPermission(appContext)) {
            runCatching { lm.removeProximityAlert(pendingIntent) }
            return false
        }

        val homeZone = zones.firstOrNull { it.category == GeoCategory.HOME || it.id == ZONE_ID_HOME }
        if (homeZone == null) {
            runCatching { lm.removeProximityAlert(pendingIntent) }
            return false
        }

        val center = GeoMath.geometryCenter(homeZone.geometry)
        val rawRadius = when (val g = homeZone.geometry) {
            is GeoGeometry.Circle -> g.radiusM.toFloat()
            else -> GeoJsonCodec.DEFAULT_HOME_RADIUS_M.toFloat()
        }
        val radiusM = rawRadius.coerceIn(MIN_HOME_PROXIMITY_RADIUS_M, MAX_HOME_PROXIMITY_RADIUS_M)

        return runCatching {
            lm.removeProximityAlert(pendingIntent)
            lm.addProximityAlert(center.lat, center.lon, radiusM, -1L, pendingIntent)
            true
        }.getOrDefault(false)
    }

    fun unregister(context: Context) {
        val appContext = context.applicationContext
        val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        runCatching { lm.removeProximityAlert(buildPendingIntent(appContext)) }
    }

    private fun buildPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, GeoProximityReceiver::class.java).apply {
            action = ACTION_HOME_PROXIMITY
        }
        // FLAG_MUTABLE is required so Android LocationManager can attach KEY_PROXIMITY_ENTERING extra.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        return PendingIntent.getBroadcast(context, REQUEST_CODE_HOME, intent, flags)
    }
}
