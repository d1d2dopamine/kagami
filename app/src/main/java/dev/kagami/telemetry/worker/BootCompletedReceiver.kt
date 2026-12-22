package dev.kagami.telemetry.worker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.kagami.telemetry.diagnostics.PermissionInspector

/**
 * Re-ensures periodic WorkManager schedules and NotificationListenerService rebind exist after
 * device reboot or app update (crucial on ColorOS/realme UI where NLS drops after reboot/install).
 * Performs zero heavy I/O or telemetry reading inside the receiver.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            KagamiWorkScheduler.ensureScheduled(context)
            PermissionInspector.requestMediaListenerRebindIfGranted(context, force = true)
        }
    }
}
