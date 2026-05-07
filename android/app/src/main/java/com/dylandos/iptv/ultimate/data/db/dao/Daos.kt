package com.dylandos.iptv.ultimate.data.db.dao

import androidx.room.*
import com.dylandos.iptv.ultimate.data.db.entity.ChannelEntity
import com.dylandos.iptv.ultimate.data.db.entity.DvrRecordingEntity
import com.dylandos.iptv.ultimate.data.db.entity.EpgProgramEntity
import com.dylandos.iptv.ultimate.data.db.entity.FavoriteEntity
import com.dylandos.iptv.ultimate.data.db.entity.VodResumeEntity
import com.dylandos.iptv.ultimate.data.db.entity.WatchHistoryEntity
import kotlinx.coroutines.flow.Flow

/**
 * DYLANDOS IPTV - Data Access Objects
 */

@Dao
interface ChannelDao {
    @Query("SELECT * FROM channels ORDER BY name ASC")
    fun getAllChannels(): Flow<List<ChannelEntity>>

    @Query("SELECT * FROM channels WHERE categoryId = :categoryId ORDER BY name ASC")
    fun getChannelsByCategory(categoryId: String): Flow<List<ChannelEntity>>

    @Query("SELECT * FROM channels ORDER BY name ASC")
    suspend fun getAllChannelsOnce(): List<ChannelEntity>

    /** Returns the most recent lastFetchedAt across all channels (0 if table is empty). */
    @Query("SELECT COALESCE(MAX(lastFetchedAt), 0) FROM channels")
    suspend fun getLastFetchedAt(): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(channels: List<ChannelEntity>)

    @Query("DELETE FROM channels")
    suspend fun deleteAll()
}

@Dao
interface FavoriteDao {
    @Query("SELECT * FROM favorites ORDER BY addedAt DESC")
    fun getAllFavorites(): Flow<List<FavoriteEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE streamId = :streamId AND streamType = :streamType)")
    fun isFavorite(streamId: Int, streamType: String): Flow<Boolean>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(favorite: FavoriteEntity)

    @Delete
    suspend fun delete(favorite: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE streamId = :streamId AND streamType = :streamType")
    suspend fun deleteByStreamId(streamId: Int, streamType: String)
}

@Dao
interface WatchHistoryDao {
    /** All episodes for a given series, sorted most recently watched first. */
    @Query("SELECT * FROM watch_history WHERE seriesId = :seriesId ORDER BY lastWatchedAt DESC")
    suspend fun getForSeries(seriesId: Int): List<WatchHistoryEntity>

    /** The single most-recently-watched episode for a series (for "Resume from Ep X" button). */
    @Query("SELECT * FROM watch_history WHERE seriesId = :seriesId ORDER BY lastWatchedAt DESC LIMIT 1")
    suspend fun getLastWatched(seriesId: Int): WatchHistoryEntity?

    @Query("SELECT * FROM watch_history WHERE episodeId = :episodeId LIMIT 1")
    suspend fun getForEpisode(episodeId: String): WatchHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: WatchHistoryEntity)

    @Query("DELETE FROM watch_history WHERE seriesId = :seriesId")
    suspend fun deleteForSeries(seriesId: Int)

    /** Prune entries older than [cutoffMs] UTC epoch millis. Used by WatchHistoryPruneWorker. */
    @Query("DELETE FROM watch_history WHERE lastWatchedAt < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)
}

@Dao
interface VodResumeDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: VodResumeEntity)

    @Query("SELECT * FROM vod_resume WHERE streamId = :streamId LIMIT 1")
    suspend fun getForMovie(streamId: Int): VodResumeEntity?

    /** Load all resume entries as a map of streamId → positionMs for the poster grid overlay. */
    @Query("SELECT * FROM vod_resume WHERE lastWatchedAt > :sinceMs")
    suspend fun getRecentlyWatched(sinceMs: Long): List<VodResumeEntity>

    @Query("DELETE FROM vod_resume WHERE streamId = :streamId")
    suspend fun deleteForMovie(streamId: Int)

    /** Prune entries older than 90 days. */
    @Query("DELETE FROM vod_resume WHERE lastWatchedAt < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long)
}

@Dao
interface DvrRecordingDao {
    /** Ordered newest-first for the Completed tab. */
    @Query("SELECT * FROM dvr_recordings ORDER BY startTimeMs DESC")
    fun getAllFlow(): Flow<List<DvrRecordingEntity>>

    @Query("SELECT * FROM dvr_recordings ORDER BY startTimeMs DESC")
    suspend fun getAll(): List<DvrRecordingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(recording: DvrRecordingEntity)

    @Query("UPDATE dvr_recordings SET status = :status, endTimeMs = :endTimeMs, fileSizeBytes = :fileSizeBytes WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, endTimeMs: Long, fileSizeBytes: Long)

    /** Stores the permanent file path / content:// URI once the output location is known. */
    @Query("UPDATE dvr_recordings SET filePath = :filePath WHERE id = :id")
    suspend fun updateFilePath(id: String, filePath: String)

    /** Updates the recorded file size (polled every 30 s while actively recording). */
    @Query("UPDATE dvr_recordings SET fileSizeBytes = :bytes WHERE id = :id")
    suspend fun updateFileSizeBytes(id: String, bytes: Long)

    @Query("DELETE FROM dvr_recordings WHERE id = :id")
    suspend fun deleteById(id: String)
}

/**
 * EpgProgramDao — 7-day XMLTV EPG storage.
 *
 * Indexed on (channelId, startTime) so time-window queries are O(log N).
 * Indexed on endTime for fast purge of stale entries.
 */
@Dao
interface EpgProgramDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(programs: List<EpgProgramEntity>)

    /**
     * Fetch all programs for [channelId] that overlap [windowStart]..[windowEnd].
     * A program overlaps if it has not ended before the window starts
     * AND it has not started after the window ends.
     */
    @Query("""
        SELECT * FROM epg_programs
        WHERE channelId = :channelId
          AND endTime   > :windowStart
          AND startTime < :windowEnd
        ORDER BY startTime ASC
    """)
    suspend fun getProgramsForWindow(
        channelId: String,
        windowStart: Long,
        windowEnd: Long
    ): List<EpgProgramEntity>

    /** Delete programs whose endTime is before [cutoffTime] (UTC epoch millis). */
    @Query("DELETE FROM epg_programs WHERE endTime < :cutoffTime")
    suspend fun deleteOlderThan(cutoffTime: Long)

    /** Count total programs — used to decide whether to trigger a XMLTV refresh. */
    @Query("SELECT COUNT(*) FROM epg_programs")
    suspend fun count(): Int
}
