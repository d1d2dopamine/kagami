package dev.kagami.telemetry.worker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Re-ensures periodic WorkManager schedules exist after device reboot or app update.
 * Performs zero heavy I/O or telemetry reading inside the receiver.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            KagamiWorkScheduler.ensureScheduled(context)
        }
    }
}
