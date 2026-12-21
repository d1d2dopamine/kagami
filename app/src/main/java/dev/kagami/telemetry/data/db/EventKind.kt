package dev.kagami.telemetry.data.db

/**
 * Compact numeric event codes stored in `events.kind` and future `.jsonl.gz` cold archives.
 * Values are permanent protocol constants — never renumber existing codes.
 */
object EventKind {
    const val ACTIVITY_RESUMED: Int = 1
    const val ACTIVITY_PAUSED: Int = 2

    const val SCREEN_INTERACTIVE: Int = 10
    const val SCREEN_NON_INTERACTIVE: Int = 11
    const val KEYGUARD_SHOWN: Int = 12
    const val KEYGUARD_HIDDEN: Int = 13
    const val ORIENTATION_CHANGE: Int = 14

    const val DEVICE_SHUTDOWN: Int = 20
    const val DEVICE_STARTUP: Int = 21

    const val STEP_DELTA: Int = 30
    const val DEVICE_SNAPSHOT: Int = 40
    const val CHARGING_TRANSITION: Int = 41
    const val NOTIFICATION_PULSE: Int = 50

    const val MEDIA_SESSION: Int = 60
    const val MEDIA_QUEUE_DISCOVERY: Int = 61

    const val ZONE_TRANSITION: Int = 70
    const val TRIP_SUMMARY: Int = 71

    fun labelRu(kind: Int): String = when (kind) {
        ACTIVITY_RESUMED -> "Открыто приложение"
        ACTIVITY_PAUSED -> "Свернуто приложение"
        SCREEN_INTERACTIVE -> "Экран включён"
        SCREEN_NON_INTERACTIVE -> "Экран погашен"
        KEYGUARD_SHOWN -> "Блокировка экрана"
        KEYGUARD_HIDDEN -> "Разблокировка"
        ORIENTATION_CHANGE -> "Поворот экрана"
        DEVICE_SHUTDOWN -> "Выключение устройства"
        DEVICE_STARTUP -> "Запуск устройства"
        STEP_DELTA -> "Шаги (дельта)"
        DEVICE_SNAPSHOT -> "Срез состояния"
        CHARGING_TRANSITION -> "Зарядка (переход)"
        NOTIFICATION_PULSE -> "Уведомление (мета)"
        MEDIA_SESSION -> "Медиа-сессия"
        MEDIA_QUEUE_DISCOVERY -> "Трек из очереди плеера"
        ZONE_TRANSITION -> "Смена геозоны"
        TRIP_SUMMARY -> "Завершённый путь"
        else -> "Событие #$kind"
    }

    /**
     * Canonical machine-readable kind dictionary exported in manifest.json.
     */
    fun kindMap(): Map<String, String> = linkedMapOf(
        ACTIVITY_RESUMED.toString() to "activity_resumed",
        ACTIVITY_PAUSED.toString() to "activity_paused",
        SCREEN_INTERACTIVE.toString() to "screen_interactive",
        SCREEN_NON_INTERACTIVE.toString() to "screen_non_interactive",
        KEYGUARD_SHOWN.toString() to "keyguard_shown",
        KEYGUARD_HIDDEN.toString() to "keyguard_hidden",
        ORIENTATION_CHANGE.toString() to "orientation_change",
        DEVICE_SHUTDOWN.toString() to "device_shutdown",
        DEVICE_STARTUP.toString() to "device_startup",
        STEP_DELTA.toString() to "step_delta",
        DEVICE_SNAPSHOT.toString() to "device_snapshot",
        CHARGING_TRANSITION.toString() to "charging_transition",
        NOTIFICATION_PULSE.toString() to "notification_pulse",
        MEDIA_SESSION.toString() to "media_session",
        MEDIA_QUEUE_DISCOVERY.toString() to "media_queue_discovery",
        ZONE_TRANSITION.toString() to "zone_transition",
        TRIP_SUMMARY.toString() to "trip_summary"
    )
}

object SyncSource {
    const val USAGE_EVENTS: String = "usage_events"
    const val STEP_COUNTER: String = "step_counter"
    const val DEVICE_SNAPSHOT: String = "device_snapshot"
    const val COLD_ARCHIVER: String = "cold_archiver"
    const val MEDIA_SESSION: String = "media_session"
    const val GEO_TRACKING: String = "geo_tracking"
    const val NETWORK_TRAFFIC: String = "network_traffic"
}
