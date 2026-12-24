package dev.kagami.telemetry.geo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import dev.kagami.telemetry.KagamiApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Receives Android framework `LocationManager.addProximityAlert` enter/exit broadcasts
 * for the user's compact home geofence. Runs a bounded async check with zero continuous GPS.
 */
class GeoProximityReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != GeoProximityRegistrar.ACTION_HOME_PROXIMITY) return
        val app = context.applicationContext as? KagamiApplication ?: return
        if (!app.prefsStore.settings.value.geoTrackingEnabled) return

        val entering = intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, false)
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(12_000L) {
                    app.geoCollector.onProximityAlertEvent(entering = entering)
                }
            } catch (_: Exception) {
                // Keep receiver resilient against OEM power restrictions
            } finally {
                pendingResult.finish()
            }
        }
    }
}
