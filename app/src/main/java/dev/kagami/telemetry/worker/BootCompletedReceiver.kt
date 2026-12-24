package dev.kagami.telemetry.worker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.diagnostics.PermissionInspector
import dev.kagami.telemetry.geo.GeoProximityRegistrar

/**
 * Re-ensures periodic WorkManager schedules, NotificationListenerService rebind, and
 * framework home proximity alert exist after device reboot or app update (crucial on
 * ColorOS/realme UI where NLS and proximity alerts drop after reboot/install).
 * Performs zero heavy I/O or telemetry reading inside the receiver.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            KagamiWorkScheduler.ensureScheduled(context)
            PermissionInspector.requestMediaListenerRebindIfGranted(context, force = true)
            val app = context.applicationContext as? KagamiApplication
            if (app != null && app.prefsStore.settings.value.geoTrackingEnabled) {
                KagamiWorkScheduler.ensureGeoScheduled(context)
                GeoProximityRegistrar.syncHomeGeofence(context, true, app.geoZoneStore.zones.value)
            }
        }
    }
}
