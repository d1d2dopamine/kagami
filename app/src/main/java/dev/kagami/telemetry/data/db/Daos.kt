package dev.kagami.telemetry.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

data class EventKeyRow(
    @ColumnInfo(name = "ts_ms") val tsMs: Long,
    @ColumnInfo(name = "kind") val kind: Int,
    @ColumnInfo(name = "pkg_id") val pkgId: Long?
)

data class AppDurationRow(
    @ColumnInfo(name = "pkg_id") val pkgId: Long,
    @ColumnInfo(name = "pkg_name") val pkgName: String,
    @ColumnInfo(name = "label") val label: String?,
    @ColumnInfo(name = "total_ms") val totalMs: Long
)

data class MediaSessionEventRow(
    @ColumnInfo(name = "ts_ms") val tsMs: Long,
    @ColumnInfo(name = "pkg_name") val pkgName: String?,
    @ColumnInfo(name = "label") val label: String?,
    @ColumnInfo(name = "val_int") val valInt: Long?,
    @ColumnInfo(name = "meta_json") val metaJson: String?
)

data class DayTimelineEventRow(
    @ColumnInfo(name = "ts_ms") val tsMs: Long,
    @ColumnInfo(name = "kind") val kind: Int,
    @ColumnInfo(name = "pkg_id") val pkgId: Long?,
    @ColumnInfo(name = "pkg_name") val pkgName: String?,
    @ColumnInfo(name = "val_int") val valInt: Long?,
    @ColumnInfo(name = "meta_json") val metaJson: String? = null
)

data class LastOpenSessionRow(
    @ColumnInfo(name = "ts_ms") val tsMs: Long,
    @ColumnInfo(name = "kind") val kind: Int,
    @ColumnInfo(name = "pkg_name") val pkgName: String?
)

data class EventBoundsRow(
    @ColumnInfo(name = "min_ts") val minTs: Long?,
    @ColumnInfo(name = "max_ts") val maxTs: Long?,
    @ColumnInfo(name = "total_count") val totalCount: Long
)

@Dao
interface PackageDao {
    @Query("SELECT * FROM packages WHERE pkg_name = :pkgName LIMIT 1")
    suspend fun findByName(pkgName: String): PackageEntity?

    @Query("SELECT * FROM packages")
    suspend fun getAll(): List<PackageEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: PackageEntity): Long

    @Query("UPDATE packages SET label = :label, category = :category WHERE id = :id")
    suspend fun updateMetadata(id: Long, label: String?, category: Int)

    @Query("SELECT * FROM packages ORDER BY label ASC, pkg_name ASC")
    fun observeAll(): Flow<List<PackageEntity>>

    @Query("SELECT COUNT(*) FROM packages")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM packages")
    suspend fun getCount(): Int
}

@Dao
interface EventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(events: List<EventEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(event: EventEntity): Long

    @Query("SELECT * FROM events ORDER BY ts_ms ASC, id ASC")
    suspend fun getAllOrdered(): List<EventEntity>

    @Query("SELECT * FROM events WHERE id > :afterId ORDER BY id ASC LIMIT :limit")
    suspend fun getEventsAfterId(afterId: Long, limit: Int): List<EventEntity>

    @Query("SELECT * FROM events WHERE ts_ms >= :fromTsMs AND ts_ms < :toTsMs ORDER BY ts_ms ASC, id ASC")
    suspend fun getRangeOrdered(fromTsMs: Long, toTsMs: Long): List<EventEntity>

    @Query("DELETE FROM events WHERE ts_ms >= :fromTsMs AND ts_ms < :toTsMs")
    suspend fun deleteRange(fromTsMs: Long, toTsMs: Long): Int

    @Query("SELECT ts_ms, kind, pkg_id FROM events WHERE ts_ms >= :fromTsMs")
    suspend fun getKeysFrom(fromTsMs: Long): List<EventKeyRow>

    @Query(
        """
        SELECT e.ts_ms, e.kind, p.pkg_name
        FROM events e
        LEFT JOIN packages p ON e.pkg_id = p.id
        WHERE e.ts_ms < :beforeTsMs AND e.kind IN (1, 2, 11, 12, 20, 21)
        ORDER BY e.ts_ms DESC, e.id DESC
        LIMIT 1
        """
    )
    suspend fun getLastSessionBoundaryBefore(beforeTsMs: Long): LastOpenSessionRow?

    @Query(
        """
        SELECT e.ts_ms, e.kind, p.pkg_name
        FROM events e
        LEFT JOIN packages p ON e.pkg_id = p.id
        WHERE e.ts_ms < :beforeTsMs AND e.kind IN (1, 2, 11, 12, 20, 21)
        ORDER BY e.ts_ms DESC, e.id DESC
        LIMIT :limit
        """
    )
    suspend fun getRecentSessionBoundariesBefore(beforeTsMs: Long, limit: Int = 60): List<LastOpenSessionRow>

    @Query("SELECT COUNT(*) FROM events WHERE kind = :kind AND ts_ms >= :fromTsMs AND ts_ms < :toTsMs")
    suspend fun countKindInRange(kind: Int, fromTsMs: Long, toTsMs: Long): Int

    @Query("SELECT * FROM events WHERE kind = :kind ORDER BY ts_ms DESC LIMIT 1")
    fun observeLatestByKind(kind: Int): Flow<EventEntity?>

    @Query("SELECT * FROM events WHERE kind = :kind ORDER BY ts_ms DESC, id DESC LIMIT 1")
    suspend fun getLatestByKind(kind: Int): EventEntity?

    @Query("SELECT MIN(ts_ms) FROM events WHERE kind = :kind")
    suspend fun getEarliestTimestampByKind(kind: Int): Long?

    @Query("SELECT MIN(ts_ms) AS min_ts, MAX(ts_ms) AS max_ts, COUNT(*) AS total_count FROM events")
    suspend fun getEventBounds(): EventBoundsRow

    @Query("SELECT MAX(id) FROM events")
    suspend fun latestId(): Long?

    @Query("SELECT ts_ms FROM events WHERE id > :after AND id <= :through")
    suspend fun insertedTimestamps(after: Long, through: Long): List<Long>

    @Query("SELECT ts_ms FROM events ORDER BY ts_ms ASC")
    suspend fun getAllEventTimestamps(): List<Long>

    @Query("SELECT COUNT(*) FROM events")
    fun observeTotalCount(): Flow<Long>

    @Query(
        """
        SELECT e.ts_ms, e.kind, e.pkg_id, p.pkg_name, e.val_int, e.meta_json
        FROM events e
        LEFT JOIN packages p ON e.pkg_id = p.id
        WHERE e.ts_ms >= :fromTsMs AND e.ts_ms < :toTsMs
        ORDER BY e.ts_ms ASC, e.id ASC
        """
    )
    suspend fun getTimelineEventsInRange(fromTsMs: Long, toTsMs: Long): List<DayTimelineEventRow>

    @Query(
        """
        SELECT e.ts_ms, e.kind, e.pkg_id, p.pkg_name, e.val_int, e.meta_json
        FROM events e
        LEFT JOIN packages p ON e.pkg_id = p.id
        WHERE e.ts_ms >= :fromTsMs AND e.ts_ms < :toTsMs
        ORDER BY e.ts_ms ASC, e.id ASC
        """
    )
    fun observeTimelineEventsInRange(fromTsMs: Long, toTsMs: Long): Flow<List<DayTimelineEventRow>>

    @Query(
        """
        SELECT e.pkg_id AS pkg_id, p.pkg_name AS pkg_name, p.label AS label, COALESCE(SUM(e.val_int), 0) AS total_ms
        FROM events e
        INNER JOIN packages p ON e.pkg_id = p.id
        WHERE e.kind = :pausedKind AND e.ts_ms >= :fromTsMs AND e.ts_ms < :toTsMs
          AND e.val_int IS NOT NULL AND e.val_int > 0
        GROUP BY e.pkg_id
        ORDER BY total_ms DESC
        """
    )
    fun observeAppDurationsInRange(
        pausedKind: Int,
        fromTsMs: Long,
        toTsMs: Long
    ): Flow<List<AppDurationRow>>

    @Query(
        """
        SELECT e.ts_ms AS ts_ms, p.pkg_name AS pkg_name, p.label AS label, e.val_int AS val_int, e.meta_json AS meta_json
        FROM events e
        LEFT JOIN packages p ON e.pkg_id = p.id
        WHERE e.kind = :mediaKind AND e.ts_ms >= :fromTsMs AND e.ts_ms < :toTsMs
        ORDER BY e.ts_ms DESC, e.id DESC
        """
    )
    fun observeMediaSessionsInRange(
        mediaKind: Int,
        fromTsMs: Long,
        toTsMs: Long
    ): Flow<List<MediaSessionEventRow>>

    @Query(
        """
        SELECT * FROM events
        WHERE kind = :kind AND ts_ms >= :fromTsMs AND ts_ms < :toTsMs
        ORDER BY ts_ms ASC, id ASC
        """
    )
    fun observeEventsByKindInRange(
        kind: Int,
        fromTsMs: Long,
        toTsMs: Long
    ): Flow<List<EventEntity>>
}

@Dao
interface SyncStateDao {
    @Query("SELECT * FROM sync_state WHERE source = :source LIMIT 1")
    suspend fun get(source: String): SyncStateEntity?

    @Upsert
    suspend fun upsert(state: SyncStateEntity)

    @Query("DELETE FROM sync_state WHERE source LIKE 'summary:%' AND source != :active")
    suspend fun clearOtherSummaryZones(active: String)

    @Query("SELECT * FROM sync_state ORDER BY source ASC")
    fun observeAll(): Flow<List<SyncStateEntity>>
}

@Dao
interface SummaryDao {
    @Upsert
    suspend fun upsertHourly(entity: HourlySummaryEntity)

    @Upsert
    suspend fun upsertHourlyAll(entities: List<HourlySummaryEntity>)

    @Upsert
    suspend fun upsertDaily(entity: DailySummaryEntity)

    @Upsert
    suspend fun upsertDailyAll(entities: List<DailySummaryEntity>)

    @Query("SELECT * FROM hourly_summary ORDER BY hour_start_ms ASC")
    suspend fun getAllHourly(): List<HourlySummaryEntity>

    @Query("SELECT * FROM daily_summary ORDER BY day_key ASC")
    suspend fun getAllDaily(): List<DailySummaryEntity>

    @Query("SELECT * FROM daily_summary WHERE day_key = :dayKey LIMIT 1")
    fun observeDaily(dayKey: String): Flow<DailySummaryEntity?>

    @Query("SELECT * FROM daily_summary WHERE day_key >= :fromDayKey AND day_key <= :toDayKey ORDER BY day_key ASC")
    fun observeDailyRange(fromDayKey: String, toDayKey: String): Flow<List<DailySummaryEntity>>

    @Query("SELECT * FROM hourly_summary WHERE hour_start_ms >= :fromMs AND hour_start_ms < :toMs ORDER BY hour_start_ms ASC")
    fun observeHourlyRange(fromMs: Long, toMs: Long): Flow<List<HourlySummaryEntity>>

    @Query("SELECT day_key FROM daily_summary ORDER BY day_key DESC")
    fun observeAvailableDayKeys(): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM daily_summary")
    suspend fun getDailyCount(): Int
}

@Dao
interface MoodTagDao {
    @Insert
    suspend fun insert(entity: MoodTagEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(entities: List<MoodTagEntity>): List<Long>

    @Query("SELECT * FROM mood_tags ORDER BY ts_ms ASC")
    suspend fun getAllOrdered(): List<MoodTagEntity>

    @Query("SELECT * FROM mood_tags WHERE ts_ms >= :fromTsMs AND ts_ms < :toTsMs ORDER BY ts_ms DESC")
    fun observeInRange(fromTsMs: Long, toTsMs: Long): Flow<List<MoodTagEntity>>
}

@Dao
interface ArchiveIndexDao {
    @Upsert
    suspend fun upsert(entity: ArchiveIndexEntity)

    @Query("SELECT * FROM archive_index ORDER BY month_key DESC")
    suspend fun getAll(): List<ArchiveIndexEntity>

    @Query("SELECT * FROM archive_index ORDER BY month_key DESC")
    fun observeAll(): Flow<List<ArchiveIndexEntity>>

    @Query("SELECT * FROM archive_index WHERE month_key = :monthKey LIMIT 1")
    suspend fun find(monthKey: String): ArchiveIndexEntity?
}
