package com.dylandos.iptv.ultimate.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.dylandos.iptv.ultimate.data.db.dao.ChannelDao
import com.dylandos.iptv.ultimate.data.db.dao.DvrRecordingDao
import com.dylandos.iptv.ultimate.data.db.dao.EpgProgramDao
import com.dylandos.iptv.ultimate.data.db.dao.FavoriteDao
import com.dylandos.iptv.ultimate.data.db.dao.VodResumeDao
import com.dylandos.iptv.ultimate.data.db.dao.WatchHistoryDao
import com.dylandos.iptv.ultimate.data.db.entity.ChannelEntity
import com.dylandos.iptv.ultimate.data.db.entity.DvrRecordingEntity
import com.dylandos.iptv.ultimate.data.db.entity.EpgProgramEntity
import com.dylandos.iptv.ultimate.data.db.entity.FavoriteEntity
import com.dylandos.iptv.ultimate.data.db.entity.VodResumeEntity
import com.dylandos.iptv.ultimate.data.db.entity.WatchHistoryEntity

/**
 * DYLANDOS IPTV - Room Database
 *
 * Main database for caching channels, favorites, and watch history.
 *
 * v1 → v2: added WatchHistoryEntity + lastFetchedAt to ChannelEntity
 * v2 → v3: added categoryId index to ChannelEntity
 * v3 → v4: added DvrRecordingEntity for persistent DVR recording history
 * v4 → v5: added EpgProgramEntity for 7-day XMLTV EPG storage (Room-indexed)
 * v5 → v6: no schema change — migration protects dvr_recordings from destructive wipe
 *           on app update.  Channels/EPG are still allowed to reset (re-fetchable).
 * v6 → v7: added DVR indexes (status,startTimeMs) for faster Active/Completed tab queries.
 * v7 → v8: added vod_resume table for per-movie resume positions in the Movies section.
 */
@Database(
    entities = [
        ChannelEntity::class,
        FavoriteEntity::class,
        WatchHistoryEntity::class,
        DvrRecordingEntity::class,
        EpgProgramEntity::class,
        VodResumeEntity::class
    ],
    version = 8,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun channelDao(): ChannelDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun dvrRecordingDao(): DvrRecordingDao
    abstract fun epgProgramDao(): EpgProgramDao
    abstract fun vodResumeDao(): VodResumeDao

    companion object {
        /**
         * v5 → v6 migration: no schema changes in this release.
         * Declaring an explicit migration prevents Room's fallbackToDestructiveMigration()
         * from wiping the dvr_recordings table when the user updates from v1.9.1-BETA.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // No structural changes — migration is a no-op to preserve existing rows.
                // Future schema additions go here as ALTER TABLE statements.
            }
        }

        /** v6 → v7: add DVR indexes for faster sorted status queries. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_dvr_recordings_startTimeMs ON dvr_recordings(startTimeMs)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_dvr_recordings_status_startTimeMs ON dvr_recordings(status, startTimeMs)"
                )
            }
        }

        /** v7 → v8: add vod_resume table for per-movie resume positions. */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS vod_resume (
                        streamId    INTEGER NOT NULL PRIMARY KEY,
                        title       TEXT    NOT NULL,
                        positionMs  INTEGER NOT NULL DEFAULT 0,
                        durationMs  INTEGER NOT NULL DEFAULT 0,
                        lastWatchedAt INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
            }
        }
    }
}
