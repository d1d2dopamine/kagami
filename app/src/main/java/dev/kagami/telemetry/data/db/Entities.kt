package dev.kagami.telemetry.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "packages",
    indices = [
        Index(value = ["pkg_name"], unique = true)
    ]
)
data class PackageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    @ColumnInfo(name = "pkg_name")
    val pkgName: String,
    @ColumnInfo(name = "label")
    val label: String? = null,
    @ColumnInfo(name = "category")
    val category: Int = -1
)

@Entity(
    tableName = "events",
    foreignKeys = [
        ForeignKey(
            entity = PackageEntity::class,
            parentColumns = ["id"],
            childColumns = ["pkg_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["ts_ms"]),
        Index(value = ["kind", "ts_ms"]),
        Index(value = ["pkg_id"])
    ]
)
data class EventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    @ColumnInfo(name = "ts_ms")
    val tsMs: Long,
    @ColumnInfo(name = "tz_offset_min")
    val tzOffsetMin: Int,
    @ColumnInfo(name = "kind")
    val kind: Int,
    @ColumnInfo(name = "pkg_id")
    val pkgId: Long? = null,
    @ColumnInfo(name = "val_int")
    val valInt: Long? = null,
    @ColumnInfo(name = "meta_json")
    val metaJson: String? = null
)

@Entity(tableName = "hourly_summary")
data class HourlySummaryEntity(
    @PrimaryKey
    @ColumnInfo(name = "hour_start_ms")
    val hourStartMs: Long,
    @ColumnInfo(name = "tz_offset_min")
    val tzOffsetMin: Int,
    @ColumnInfo(name = "screen_time_ms")
    val screenTimeMs: Long = 0L,
    @ColumnInfo(name = "unlock_count")
    val unlockCount: Int = 0,
    @ColumnInfo(name = "screen_on_count")
    val screenOnCount: Int = 0,
    @ColumnInfo(name = "app_switch_count")
    val appSwitchCount: Int = 0,
    @ColumnInfo(name = "steps")
    val steps: Int = 0,
    @ColumnInfo(name = "top_apps_json")
    val topAppsJson: String = "{}",
    @ColumnInfo(name = "avg_battery_pct")
    val avgBatteryPct: Int? = null,
    @ColumnInfo(name = "notification_count")
    val notificationCount: Int = 0,
    @ColumnInfo(name = "updated_ts_ms")
    val updatedTsMs: Long = 0L
)

@Entity(tableName = "daily_summary")
data class DailySummaryEntity(
    @PrimaryKey
    @ColumnInfo(name = "day_key")
    val dayKey: String,
    @ColumnInfo(name = "tz_offset_min")
    val tzOffsetMin: Int,
    @ColumnInfo(name = "screen_time_ms")
    val screenTimeMs: Long = 0L,
    @ColumnInfo(name = "unlock_count")
    val unlockCount: Int = 0,
    @ColumnInfo(name = "screen_on_count")
    val screenOnCount: Int = 0,
    @ColumnInfo(name = "app_switch_count")
    val appSwitchCount: Int = 0,
    @ColumnInfo(name = "steps")
    val steps: Int = 0,
    @ColumnInfo(name = "sleep_start_ms")
    val sleepStartMs: Long? = null,
    @ColumnInfo(name = "sleep_end_ms")
    val sleepEndMs: Long? = null,
    @ColumnInfo(name = "top_apps_json")
    val topAppsJson: String = "{}",
    @ColumnInfo(name = "avg_battery_pct")
    val avgBatteryPct: Int? = null,
    @ColumnInfo(name = "notification_count")
    val notificationCount: Int = 0,
    @ColumnInfo(name = "updated_ts_ms")
    val updatedTsMs: Long = 0L
)

@Entity(
    tableName = "mood_tags",
    indices = [
        Index(value = ["ts_ms"])
    ]
)
data class MoodTagEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    @ColumnInfo(name = "ts_ms")
    val tsMs: Long,
    @ColumnInfo(name = "tz_offset_min")
    val tzOffsetMin: Int,
    @ColumnInfo(name = "energy")
    val energy: Int? = null,
    @ColumnInfo(name = "anxiety")
    val anxiety: Int? = null,
    @ColumnInfo(name = "focus")
    val focus: Int? = null,
    @ColumnInfo(name = "tags_csv")
    val tagsCsv: String = "",
    @ColumnInfo(name = "note")
    val note: String? = null
)

@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey
    @ColumnInfo(name = "source")
    val source: String,
    @ColumnInfo(name = "last_ts_ms")
    val lastTsMs: Long = 0L,
    @ColumnInfo(name = "last_val")
    val lastVal: Long = 0L,
    @ColumnInfo(name = "last_run_ts_ms")
    val lastRunTsMs: Long = 0L,
    @ColumnInfo(name = "last_run_status")
    val lastRunStatus: String = "never",
    @ColumnInfo(name = "last_error")
    val lastError: String? = null
)

@Entity(tableName = "archive_index")
data class ArchiveIndexEntity(
    @PrimaryKey
    @ColumnInfo(name = "month_key")
    val monthKey: String,
    @ColumnInfo(name = "file_name")
    val fileName: String,
    @ColumnInfo(name = "event_count")
    val eventCount: Int,
    @ColumnInfo(name = "size_bytes")
    val sizeBytes: Long,
    @ColumnInfo(name = "sha256")
    val sha256: String,
    @ColumnInfo(name = "created_ts_ms")
    val createdTsMs: Long
)
