package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        PlaylistEntity::class,
        ChannelEntity::class,
        EpgProgramEntity::class,
        ReminderEntity::class,
        SyncRecordEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class LumaDatabase : RoomDatabase() {
    abstract fun playlistDao(): PlaylistDao
    abstract fun channelDao(): ChannelDao
    abstract fun epgProgramDao(): EpgProgramDao
    abstract fun reminderDao(): ReminderDao
    abstract fun syncRecordDao(): SyncRecordDao

    companion object {
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE channels ADD COLUMN syncKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_channels_syncKey ON channels (syncKey)")
                db.execSQL("ALTER TABLE reminders ADD COLUMN channelSyncKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE reminders ADD COLUMN reminderSyncKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("DROP INDEX IF EXISTS index_reminders_programId")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_reminders_programId ON reminders (programId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_reminders_reminderSyncKey ON reminders (reminderSyncKey)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_records` (
                        `entityType` TEXT NOT NULL,
                        `syncKey` TEXT NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        `deleted` INTEGER NOT NULL,
                        PRIMARY KEY(`entityType`, `syncKey`)
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var instance: LumaDatabase? = null

        fun getInstance(context: Context): LumaDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LumaDatabase::class.java,
                    "lumatv.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
