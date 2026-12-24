package dev.kagami.telemetry.diagnostics

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.kagami.telemetry.KagamiApplication
import dev.kagami.telemetry.collector.KagamiNotificationListenerService

data class PermissionAudit(
    val usageStatsGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val activityRecognitionGranted: Boolean,
    val stepCounterHardwarePresent: Boolean,
    val notificationAccessGranted: Boolean = false,
    val fineLocationGranted: Boolean = false,
    val backgroundLocationGranted: Boolean = false
) {
    val coreReady: Boolean
        get() = usageStatsGranted && batteryOptimizationIgnored
}

object PermissionInspector {
    fun audit(context: Context): PermissionAudit {
        val hasStepSensor = runCatching {
            val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null
        }.getOrDefault(false)
        return PermissionAudit(
            usageStatsGranted = hasUsageStatsPermission(context),
            batteryOptimizationIgnored = isIgnoringBatteryOptimizations(context),
            activityRecognitionGranted = hasActivityRecognitionPermission(context),
            stepCounterHardwarePresent = hasStepSensor,
            notificationAccessGranted = hasNotificationListenerPermission(context),
            fineLocationGranted = hasFineLocationPermission(context),
            backgroundLocationGranted = hasBackgroundLocationPermission(context)
        )
    }

    fun hasUsageStatsPermission(context: Context): Boolean {
        return runCatching {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return false
            val mode = appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
            if (mode == AppOpsManager.MODE_DEFAULT) {
                context.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) ==
                    PackageManager.PERMISSION_GRANTED
            } else {
                mode == AppOpsManager.MODE_ALLOWED
            }
        }.getOrDefault(false)
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
            pm.isIgnoringBatteryOptimizations(context.packageName)
        }.getOrDefault(false)
    }

    fun hasActivityRecognitionPermission(context: Context): Boolean {
        return runCatching {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACTIVITY_RECOGNITION
            ) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun hasNotificationListenerPermission(context: Context): Boolean {
        return runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(context)
                .contains(context.packageName)
        }.getOrDefault(false)
    }

    fun hasFineLocationPermission(context: Context): Boolean {
        return runCatching {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun hasBackgroundLocationPermission(context: Context): Boolean {
        return runCatching {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun openNotificationListenerSettings(context: Context) {
        val primary = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startSafely(context, primary, fallback)
    }

    /**
     * Nudges Android to rebind the NotificationListenerService AND attaches the app-owned
     * [dev.kagami.telemetry.collector.MediaSessionEngine] directly so playback capture works
     * immediately even if ColorOS/realme UI leaves the NLS service unbound.
     */
    fun requestMediaListenerRebindIfGranted(context: Context, force: Boolean = false) {
        if (!hasNotificationListenerPermission(context)) return
        val app = context.applicationContext as? KagamiApplication
        runCatching {
            app?.mediaSessionEngine?.ensureAttached()
        }
        // Check actual NotificationListenerService bind status — NOT listenerConnected, which
        // ensureAttached() sets to true even when ColorOS has dropped the NLS bind and is about
        // to freeze or kill the process in background.
        if (!force && app?.mediaSessionEngine?.isServiceBound == true) return
        runCatching {
            val component = ComponentName(context.applicationContext, KagamiNotificationListenerService::class.java)
            NotificationListenerService.requestRebind(component)
        }
    }

    fun openUsageAccessSettings(context: Context) {
        val direct = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val fallback = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startSafely(context, direct, fallback)
    }

    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizations(context: Context) {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startSafely(context, direct, fallback)
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun startSafely(context: Context, primary: Intent, fallback: Intent) {
        runCatching { context.startActivity(primary) }
            .onFailure {
                runCatching { context.startActivity(fallback) }
                    .onFailure { openAppDetailsSettings(context) }
            }
    }
}
