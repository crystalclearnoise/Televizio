package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY isBundled DESC, lastUpdatedMs DESC")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists")
    suspend fun getAllPlaylists(): List<PlaylistEntity>

    @Query("SELECT * FROM playlists WHERE id = :id LIMIT 1")
    suspend fun getPlaylistById(id: Long): PlaylistEntity?

    @Query("SELECT * FROM playlists WHERE LOWER(sourceUrl) = LOWER(:sourceUrl) LIMIT 1")
    suspend fun getPlaylistBySourceUrl(sourceUrl: String): PlaylistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Update
    suspend fun updatePlaylist(playlist: PlaylistEntity)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)
}

@Dao
interface ChannelDao {
    @Query(
        """
        SELECT c.* FROM channels c
        INNER JOIN playlists p ON c.playlistId = p.id
        WHERE p.isEnabled = 1
        ORDER BY c.number ASC, c.name ASC
        """
    )
    fun observeEnabledChannels(): Flow<List<ChannelEntity>>

    @Query(
        """
        SELECT c.* FROM channels c
        INNER JOIN playlists p ON c.playlistId = p.id
        WHERE p.isEnabled = 1
        ORDER BY c.number ASC, c.name ASC
        """
    )
    suspend fun getEnabledChannels(): List<ChannelEntity>

    @Query(
        """
        SELECT c.* FROM channels c
        INNER JOIN playlists p ON c.playlistId = p.id
        WHERE p.isEnabled = 1 AND c.isFavorite = 1
        ORDER BY c.number ASC, c.name ASC
        """
    )
    suspend fun getEnabledFavoriteChannels(): List<ChannelEntity>

    @Query("SELECT * FROM channels")
    suspend fun getAllChannels(): List<ChannelEntity>

    @Query("SELECT * FROM channels WHERE id = :channelId LIMIT 1")
    suspend fun getChannelById(channelId: Long): ChannelEntity?

    @Query("SELECT * FROM channels WHERE syncKey = :syncKey LIMIT 1")
    suspend fun getChannelBySyncKey(syncKey: String): ChannelEntity?

    @Query("SELECT * FROM channels WHERE syncKey = ''")
    suspend fun getChannelsMissingSyncKey(): List<ChannelEntity>

    @Query("SELECT * FROM channels WHERE playlistId = :playlistId")
    suspend fun getChannelsByPlaylist(playlistId: Long): List<ChannelEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChannels(channels: List<ChannelEntity>)

    @Query("DELETE FROM channels WHERE playlistId = :playlistId")
    suspend fun deleteChannelsForPlaylist(playlistId: Long)

    @Query("UPDATE channels SET syncKey = :syncKey WHERE id = :channelId")
    suspend fun updateSyncKey(channelId: Long, syncKey: String)

    @Query("UPDATE channels SET isFavorite = :isFavorite WHERE id = :channelId")
    suspend fun setFavorite(channelId: Long, isFavorite: Boolean)

    @Query("UPDATE channels SET isFavorite = :isFavorite WHERE syncKey = :syncKey")
    suspend fun setFavoriteBySyncKey(syncKey: String, isFavorite: Boolean)

    @Query("UPDATE channels SET lastWatchedMs = :timestampMs WHERE id = :channelId")
    suspend fun updateLastWatched(channelId: Long, timestampMs: Long)

    @Query("UPDATE channels SET lastWatchedMs = :timestampMs WHERE syncKey = :syncKey")
    suspend fun updateLastWatchedBySyncKey(syncKey: String, timestampMs: Long)

    @Query("SELECT * FROM channels WHERE isFavorite = 1")
    suspend fun getFavoriteChannels(): List<ChannelEntity>

    @Query("SELECT * FROM channels WHERE lastWatchedMs > 0 ORDER BY lastWatchedMs DESC LIMIT :limit")
    suspend fun getRecentlyWatchedChannels(limit: Int = 50): List<ChannelEntity>

    @Query("UPDATE channels SET lastWatchedMs = 0")
    suspend fun clearWatchHistory()

    @Query("SELECT COUNT(*) FROM channels")
    suspend fun countChannels(): Int
}

@Dao
interface EpgProgramDao {
    @Query("SELECT * FROM epg_programs WHERE endTimeMs >= :fromMs AND startTimeMs <= :toMs ORDER BY startTimeMs ASC")
    fun observeProgramsInWindow(fromMs: Long, toMs: Long): Flow<List<EpgProgramEntity>>

    @Query("SELECT * FROM epg_programs WHERE endTimeMs >= :fromMs AND startTimeMs <= :toMs ORDER BY startTimeMs ASC")
    suspend fun getProgramsInWindow(fromMs: Long, toMs: Long): List<EpgProgramEntity>

    @Query("SELECT * FROM epg_programs ORDER BY startTimeMs ASC")
    fun observeAllPrograms(): Flow<List<EpgProgramEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPrograms(programs: List<EpgProgramEntity>)

    @Query("DELETE FROM epg_programs WHERE channelTvgId IN (:tvgIds)")
    suspend fun deleteProgramsForChannels(tvgIds: List<String>)

    @Query("DELETE FROM epg_programs WHERE endTimeMs < :olderThanMs")
    suspend fun pruneExpiredPrograms(olderThanMs: Long)

    @Query("DELETE FROM epg_programs")
    suspend fun deleteAllPrograms()

    @Query("SELECT COUNT(*) FROM epg_programs")
    suspend fun countPrograms(): Int
}

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders ORDER BY startTimeMs ASC")
    fun observeReminders(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders ORDER BY startTimeMs ASC")
    suspend fun getAllReminders(): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE id = :reminderId LIMIT 1")
    suspend fun getReminderById(reminderId: Long): ReminderEntity?

    @Query("SELECT * FROM reminders WHERE programId = :programId LIMIT 1")
    suspend fun getReminderByProgramId(programId: Long): ReminderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReminder(reminder: ReminderEntity)

    @Query("DELETE FROM reminders WHERE programId = :programId")
    suspend fun deleteByProgramId(programId: Long)

    @Query("DELETE FROM reminders WHERE id = :reminderId")
    suspend fun deleteById(reminderId: Long)

    @Query("DELETE FROM reminders WHERE reminderSyncKey = :reminderSyncKey")
    suspend fun deleteBySyncKey(reminderSyncKey: String)

    @Query("UPDATE reminders SET channelSyncKey = :channelSyncKey, reminderSyncKey = :reminderSyncKey WHERE id = :reminderId")
    suspend fun updateSyncKeys(reminderId: Long, channelSyncKey: String, reminderSyncKey: String)

    @Query("DELETE FROM reminders WHERE startTimeMs < :olderThanMs")
    suspend fun pruneExpiredReminders(olderThanMs: Long)
}

@Dao
interface SyncRecordDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: SyncRecordEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(records: List<SyncRecordEntity>)

    @Query("SELECT * FROM sync_records WHERE entityType = :entityType")
    suspend fun getByType(entityType: String): List<SyncRecordEntity>

    @Query("SELECT * FROM sync_records WHERE entityType = :entityType AND syncKey = :syncKey LIMIT 1")
    suspend fun getRecord(entityType: String, syncKey: String): SyncRecordEntity?

    @Query("SELECT * FROM sync_records")
    suspend fun getAll(): List<SyncRecordEntity>

    @Query("DELETE FROM sync_records WHERE entityType = :entityType AND syncKey = :syncKey")
    suspend fun delete(entityType: String, syncKey: String)

    @Query("DELETE FROM sync_records WHERE deleted = 1 AND updatedAtMs < :olderThanMs")
    suspend fun pruneDeletedOlderThan(olderThanMs: Long)
}
