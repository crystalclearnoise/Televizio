package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val sourceUrl: String,
    val epgUrl: String = "",
    val channelCount: Int = 0,
    val lastUpdatedMs: Long = System.currentTimeMillis(),
    val isEnabled: Boolean = true,
    val isBundled: Boolean = false
)

@Entity(
    tableName = "channels",
    indices = [
        Index(value = ["playlistId"]),
        Index(value = ["groupTitle"]),
        Index(value = ["tvgId"]),
        Index(value = ["syncKey"])
    ]
)
data class ChannelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val playlistId: Long,
    val tvgId: String,
    val name: String,
    val number: Int,
    val groupTitle: String,
    val logoUrl: String = "",
    val streamUrl: String,
    val language: String = "English",
    val country: String = "International",
    val description: String = "",
    val moodTags: String = "",
    val isFavorite: Boolean = false,
    val isCatchupSupported: Boolean = false,
    val lastWatchedMs: Long = 0L,
    val syncKey: String = ""
)

@Entity(
    tableName = "epg_programs",
    indices = [
        Index(value = ["channelTvgId"]),
        Index(value = ["startTimeMs"]),
        Index(value = ["endTimeMs"])
    ]
)
data class EpgProgramEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val channelTvgId: String,
    val title: String,
    val description: String,
    val category: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val rating: String = "TV-PG"
)

@Entity(
    tableName = "reminders",
    indices = [
        Index(value = ["programId"]),
        Index(value = ["reminderSyncKey"])
    ]
)
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val programId: Long,
    val channelId: Long,
    val channelName: String,
    val programTitle: String,
    val startTimeMs: Long,
    val channelSyncKey: String = "",
    val reminderSyncKey: String = ""
)

object SyncEntityType {
    const val PLAYLIST = "PLAYLIST"
    const val FAVORITE = "FAVORITE"
    const val REMINDER = "REMINDER"
    const val HISTORY_CLEAR = "HISTORY_CLEAR"
}

@Entity(
    tableName = "sync_records",
    primaryKeys = ["entityType", "syncKey"]
)
data class SyncRecordEntity(
    val entityType: String,
    val syncKey: String,
    val updatedAtMs: Long,
    val deleted: Boolean = false
)
