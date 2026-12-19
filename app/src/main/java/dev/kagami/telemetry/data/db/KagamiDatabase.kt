package dev.kagami.telemetry.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        PackageEntity::class,
        EventEntity::class,
        HourlySummaryEntity::class,
        DailySummaryEntity::class,
        MoodTagEntity::class,
        SyncStateEntity::class,
        ArchiveIndexEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class KagamiDatabase : RoomDatabase() {
    abstract fun packageDao(): PackageDao
    abstract fun eventDao(): EventDao
    abstract fun syncStateDao(): SyncStateDao
    abstract fun summaryDao(): SummaryDao
    abstract fun moodTagDao(): MoodTagDao
    abstract fun archiveIndexDao(): ArchiveIndexDao

    companion object {
        const val DB_NAME: String = "kagami_telemetry.db"

        @Volatile
        private var instance: KagamiDatabase? = null

        fun getInstance(context: Context): KagamiDatabase {
            return instance ?: synchronized(this) {
                instance ?: buildDatabase(context.applicationContext).also { instance = it }
            }
        }

        private fun buildDatabase(appContext: Context): KagamiDatabase {
            return Room.databaseBuilder(
                appContext,
                KagamiDatabase::class.java,
                DB_NAME
            )
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        // Enable incremental auto_vacuum from day 1 for Stage 2 cold archiving.
                        runCatching { db.execSQL("PRAGMA auto_vacuum = INCREMENTAL") }
                    }
                })
                .build()
        }
    }
}
