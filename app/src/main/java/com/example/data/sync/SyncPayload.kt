package com.example.data.sync

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

const val SYNC_SCHEMA_VERSION: Int = 1
const val MAX_SYNCED_HISTORY_ITEMS: Int = 50

data class SyncPlaylistItem(
    val syncKey: String,
    val sourceUrl: String,
    val name: String,
    val epgUrl: String = "",
    val isEnabled: Boolean = true,
    val isBundled: Boolean = false,
    val updatedAtMs: Long = 0L,
    val deleted: Boolean = false
)

data class SyncFavoriteItem(
    val syncKey: String,
    val isFavorite: Boolean,
    val updatedAtMs: Long,
    val playlistSourceUrl: String = "",
    val tvgId: String = "",
    val channelName: String = ""
)

data class SyncHistoryItem(
    val syncKey: String,
    val lastWatchedMs: Long,
    val playlistSourceUrl: String = "",
    val tvgId: String = "",
    val channelName: String = ""
)

data class SyncReminderItem(
    val reminderSyncKey: String,
    val channelSyncKey: String,
    val channelName: String,
    val programTitle: String,
    val startTimeMs: Long,
    val updatedAtMs: Long,
    val deleted: Boolean = false,
    val playlistSourceUrl: String = "",
    val tvgId: String = ""
)

data class SyncPreferencesItem(
    val use24HourClock: Boolean = true,
    val use24HourClockUpdatedAtMs: Long = 0L,
    val autoPlayLastChannel: Boolean = true,
    val autoPlayLastChannelUpdatedAtMs: Long = 0L,
    val lastChannelSyncKey: String = "",
    val lastChannelUpdatedAtMs: Long = 0L,
    val lastChannelPlaylistUrl: String = "",
    val lastChannelTvgId: String = "",
    val lastChannelName: String = ""
)

data class SyncEpgSettingsItem(
    val epgSourceUrl: String = "",
    val epgUseM3uHeaderUrls: Boolean = false,
    val epgChannelScope: String = DEFAULT_EPG_CHANNEL_SCOPE,
    val epgTimeOffsetMinutes: Int = 0,
    val updatedAtMs: Long = 0L
) {
    companion object {
        const val DEFAULT_EPG_CHANNEL_SCOPE: String = "ENABLED_PLAYLISTS"
    }
}

data class SyncPayload(
    val schemaVersion: Int = SYNC_SCHEMA_VERSION,
    val deviceId: String = "",
    val updatedAtMs: Long = 0L,
    val historyClearedAtMs: Long = 0L,
    val playlists: List<SyncPlaylistItem> = emptyList(),
    val favorites: List<SyncFavoriteItem> = emptyList(),
    val watchHistory: List<SyncHistoryItem> = emptyList(),
    val reminders: List<SyncReminderItem> = emptyList(),
    val preferences: SyncPreferencesItem = SyncPreferencesItem(),
    val epgSettings: SyncEpgSettingsItem = SyncEpgSettingsItem()
) {
    /**
     * Compares only the synced user content (ignoring volatile [deviceId] and top-level
     * [updatedAtMs]), using canonical ordering for all lists so equivalent payloads match
     * regardless of input order.
     */
    fun contentEquals(other: SyncPayload): Boolean {
        return historyClearedAtMs == other.historyClearedAtMs &&
            playlists.sortedBy { it.syncKey } == other.playlists.sortedBy { it.syncKey } &&
            favorites.sortedBy { it.syncKey } == other.favorites.sortedBy { it.syncKey } &&
            watchHistory.sortedWith(HISTORY_COMPARATOR) == other.watchHistory.sortedWith(HISTORY_COMPARATOR) &&
            reminders.sortedBy { it.reminderSyncKey } == other.reminders.sortedBy { it.reminderSyncKey } &&
            preferences == other.preferences &&
            epgSettings == other.epgSettings
    }

    /**
     * Serializes this payload to deterministic JSON with canonically sorted arrays.
     */
    fun toJsonString(): String {
        val root = JSONObject()
        root.put(KEY_SCHEMA_VERSION, schemaVersion)
        root.put(KEY_DEVICE_ID, deviceId)
        root.put(KEY_UPDATED_AT_MS, updatedAtMs)
        root.put(KEY_HISTORY_CLEARED_AT_MS, historyClearedAtMs)

        val playlistsArray = JSONArray()
        for (item in playlists.sortedBy { it.syncKey }) {
            playlistsArray.put(
                JSONObject()
                    .put(KEY_SYNC_KEY, item.syncKey)
                    .put(KEY_SOURCE_URL, item.sourceUrl)
                    .put(KEY_NAME, item.name)
                    .put(KEY_EPG_URL, item.epgUrl)
                    .put(KEY_IS_ENABLED, item.isEnabled)
                    .put(KEY_IS_BUNDLED, item.isBundled)
                    .put(KEY_UPDATED_AT_MS, item.updatedAtMs)
                    .put(KEY_DELETED, item.deleted)
            )
        }
        root.put(KEY_PLAYLISTS, playlistsArray)

        val favoritesArray = JSONArray()
        for (item in favorites.sortedBy { it.syncKey }) {
            favoritesArray.put(
                JSONObject()
                    .put(KEY_SYNC_KEY, item.syncKey)
                    .put(KEY_IS_FAVORITE, item.isFavorite)
                    .put(KEY_UPDATED_AT_MS, item.updatedAtMs)
                    .put(KEY_PLAYLIST_SOURCE_URL, item.playlistSourceUrl)
                    .put(KEY_TVG_ID, item.tvgId)
                    .put(KEY_CHANNEL_NAME, item.channelName)
            )
        }
        root.put(KEY_FAVORITES, favoritesArray)

        val historyArray = JSONArray()
        for (item in watchHistory.sortedWith(HISTORY_COMPARATOR)) {
            historyArray.put(
                JSONObject()
                    .put(KEY_SYNC_KEY, item.syncKey)
                    .put(KEY_LAST_WATCHED_MS, item.lastWatchedMs)
                    .put(KEY_PLAYLIST_SOURCE_URL, item.playlistSourceUrl)
                    .put(KEY_TVG_ID, item.tvgId)
                    .put(KEY_CHANNEL_NAME, item.channelName)
            )
        }
        root.put(KEY_WATCH_HISTORY, historyArray)

        val remindersArray = JSONArray()
        for (item in reminders.sortedBy { it.reminderSyncKey }) {
            remindersArray.put(
                JSONObject()
                    .put(KEY_REMINDER_SYNC_KEY, item.reminderSyncKey)
                    .put(KEY_CHANNEL_SYNC_KEY, item.channelSyncKey)
                    .put(KEY_CHANNEL_NAME, item.channelName)
                    .put(KEY_PROGRAM_TITLE, item.programTitle)
                    .put(KEY_START_TIME_MS, item.startTimeMs)
                    .put(KEY_UPDATED_AT_MS, item.updatedAtMs)
                    .put(KEY_DELETED, item.deleted)
                    .put(KEY_PLAYLIST_SOURCE_URL, item.playlistSourceUrl)
                    .put(KEY_TVG_ID, item.tvgId)
            )
        }
        root.put(KEY_REMINDERS, remindersArray)

        root.put(
            KEY_PREFERENCES,
            JSONObject()
                .put(KEY_USE_24_HOUR_CLOCK, preferences.use24HourClock)
                .put(KEY_USE_24_HOUR_CLOCK_UPDATED_AT_MS, preferences.use24HourClockUpdatedAtMs)
                .put(KEY_AUTO_PLAY_LAST_CHANNEL, preferences.autoPlayLastChannel)
                .put(KEY_AUTO_PLAY_LAST_CHANNEL_UPDATED_AT_MS, preferences.autoPlayLastChannelUpdatedAtMs)
                .put(KEY_LAST_CHANNEL_SYNC_KEY, preferences.lastChannelSyncKey)
                .put(KEY_LAST_CHANNEL_UPDATED_AT_MS, preferences.lastChannelUpdatedAtMs)
                .put(KEY_LAST_CHANNEL_PLAYLIST_URL, preferences.lastChannelPlaylistUrl)
                .put(KEY_LAST_CHANNEL_TVG_ID, preferences.lastChannelTvgId)
                .put(KEY_LAST_CHANNEL_NAME, preferences.lastChannelName)
        )

        root.put(
            KEY_EPG_SETTINGS,
            JSONObject()
                .put(KEY_EPG_SOURCE_URL, epgSettings.epgSourceUrl)
                .put(KEY_EPG_USE_M3U_HEADER_URLS, epgSettings.epgUseM3uHeaderUrls)
                .put(KEY_EPG_CHANNEL_SCOPE, epgSettings.epgChannelScope)
                .put(KEY_EPG_TIME_OFFSET_MINUTES, epgSettings.epgTimeOffsetMinutes)
                .put(KEY_UPDATED_AT_MS, epgSettings.updatedAtMs)
        )

        return root.toString()
    }

    companion object {
        internal val HISTORY_COMPARATOR: Comparator<SyncHistoryItem> =
            compareByDescending<SyncHistoryItem> { it.lastWatchedMs }.thenBy { it.syncKey }

        private const val KEY_SCHEMA_VERSION = "schemaVersion"
        private const val KEY_DEVICE_ID = "deviceId"
        private const val KEY_UPDATED_AT_MS = "updatedAtMs"
        private const val KEY_HISTORY_CLEARED_AT_MS = "historyClearedAtMs"
        private const val KEY_PLAYLISTS = "playlists"
        private const val KEY_FAVORITES = "favorites"
        private const val KEY_WATCH_HISTORY = "watchHistory"
        private const val KEY_REMINDERS = "reminders"
        private const val KEY_PREFERENCES = "preferences"
        private const val KEY_EPG_SETTINGS = "epgSettings"

        private const val KEY_SYNC_KEY = "syncKey"
        private const val KEY_SOURCE_URL = "sourceUrl"
        private const val KEY_NAME = "name"
        private const val KEY_EPG_URL = "epgUrl"
        private const val KEY_IS_ENABLED = "isEnabled"
        private const val KEY_IS_BUNDLED = "isBundled"
        private const val KEY_DELETED = "deleted"

        private const val KEY_IS_FAVORITE = "isFavorite"
        private const val KEY_PLAYLIST_SOURCE_URL = "playlistSourceUrl"
        private const val KEY_TVG_ID = "tvgId"
        private const val KEY_CHANNEL_NAME = "channelName"

        private const val KEY_LAST_WATCHED_MS = "lastWatchedMs"

        private const val KEY_REMINDER_SYNC_KEY = "reminderSyncKey"
        private const val KEY_CHANNEL_SYNC_KEY = "channelSyncKey"
        private const val KEY_PROGRAM_TITLE = "programTitle"
        private const val KEY_START_TIME_MS = "startTimeMs"

        private const val KEY_USE_24_HOUR_CLOCK = "use24HourClock"
        private const val KEY_USE_24_HOUR_CLOCK_UPDATED_AT_MS = "use24HourClockUpdatedAtMs"
        private const val KEY_AUTO_PLAY_LAST_CHANNEL = "autoPlayLastChannel"
        private const val KEY_AUTO_PLAY_LAST_CHANNEL_UPDATED_AT_MS = "autoPlayLastChannelUpdatedAtMs"
        private const val KEY_LAST_CHANNEL_SYNC_KEY = "lastChannelSyncKey"
        private const val KEY_LAST_CHANNEL_UPDATED_AT_MS = "lastChannelUpdatedAtMs"
        private const val KEY_LAST_CHANNEL_PLAYLIST_URL = "lastChannelPlaylistUrl"
        private const val KEY_LAST_CHANNEL_TVG_ID = "lastChannelTvgId"
        private const val KEY_LAST_CHANNEL_NAME = "lastChannelName"

        private const val KEY_EPG_SOURCE_URL = "epgSourceUrl"
        private const val KEY_EPG_USE_M3U_HEADER_URLS = "epgUseM3uHeaderUrls"
        private const val KEY_EPG_CHANNEL_SCOPE = "epgChannelScope"
        private const val KEY_EPG_TIME_OFFSET_MINUTES = "epgTimeOffsetMinutes"

        /**
         * Parses a JSON string into a [SyncPayload], filling missing optional fields with
         * backward-compatible defaults.
         *
         * @throws IllegalArgumentException if [raw] is blank, malformed JSON, or uses an
         * unsupported [schemaVersion] (`<= 0` or `> SYNC_SCHEMA_VERSION`).
         */
        fun fromJsonString(raw: String): SyncPayload {
            if (raw.isBlank()) {
                throw IllegalArgumentException("Sync payload JSON must not be blank")
            }
            val root = try {
                JSONObject(raw)
            } catch (e: JSONException) {
                throw IllegalArgumentException("Malformed sync payload JSON: ${e.message}", e)
            }

            val schemaVersion = if (root.has(KEY_SCHEMA_VERSION) && !root.isNull(KEY_SCHEMA_VERSION)) {
                try {
                    root.getInt(KEY_SCHEMA_VERSION)
                } catch (e: JSONException) {
                    throw IllegalArgumentException("Invalid schemaVersion in sync payload", e)
                }
            } else {
                SYNC_SCHEMA_VERSION
            }

            if (schemaVersion <= 0 || schemaVersion > SYNC_SCHEMA_VERSION) {
                throw IllegalArgumentException(
                    "Unsupported sync schemaVersion=$schemaVersion (max supported=$SYNC_SCHEMA_VERSION)"
                )
            }

            return SyncPayload(
                schemaVersion = schemaVersion,
                deviceId = root.optSafeString(KEY_DEVICE_ID),
                updatedAtMs = root.optLong(KEY_UPDATED_AT_MS, 0L),
                historyClearedAtMs = root.optLong(KEY_HISTORY_CLEARED_AT_MS, 0L),
                playlists = parsePlaylists(root.optJSONArray(KEY_PLAYLISTS)),
                favorites = parseFavorites(root.optJSONArray(KEY_FAVORITES)),
                watchHistory = parseWatchHistory(root.optJSONArray(KEY_WATCH_HISTORY)),
                reminders = parseReminders(root.optJSONArray(KEY_REMINDERS)),
                preferences = parsePreferences(root.optJSONObject(KEY_PREFERENCES)),
                epgSettings = parseEpgSettings(root.optJSONObject(KEY_EPG_SETTINGS))
            )
        }

        private fun parsePlaylists(array: JSONArray?): List<SyncPlaylistItem> {
            if (array == null) return emptyList()
            val result = ArrayList<SyncPlaylistItem>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                result.add(
                    SyncPlaylistItem(
                        syncKey = obj.optSafeString(KEY_SYNC_KEY),
                        sourceUrl = obj.optSafeString(KEY_SOURCE_URL),
                        name = obj.optSafeString(KEY_NAME),
                        epgUrl = obj.optSafeString(KEY_EPG_URL),
                        isEnabled = obj.optBoolean(KEY_IS_ENABLED, true),
                        isBundled = obj.optBoolean(KEY_IS_BUNDLED, false),
                        updatedAtMs = obj.optLong(KEY_UPDATED_AT_MS, 0L),
                        deleted = obj.optBoolean(KEY_DELETED, false)
                    )
                )
            }
            return result
        }

        private fun parseFavorites(array: JSONArray?): List<SyncFavoriteItem> {
            if (array == null) return emptyList()
            val result = ArrayList<SyncFavoriteItem>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                result.add(
                    SyncFavoriteItem(
                        syncKey = obj.optSafeString(KEY_SYNC_KEY),
                        isFavorite = obj.optBoolean(KEY_IS_FAVORITE, false),
                        updatedAtMs = obj.optLong(KEY_UPDATED_AT_MS, 0L),
                        playlistSourceUrl = obj.optSafeString(KEY_PLAYLIST_SOURCE_URL),
                        tvgId = obj.optSafeString(KEY_TVG_ID),
                        channelName = obj.optSafeString(KEY_CHANNEL_NAME)
                    )
                )
            }
            return result
        }

        private fun parseWatchHistory(array: JSONArray?): List<SyncHistoryItem> {
            if (array == null) return emptyList()
            val result = ArrayList<SyncHistoryItem>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                result.add(
                    SyncHistoryItem(
                        syncKey = obj.optSafeString(KEY_SYNC_KEY),
                        lastWatchedMs = obj.optLong(KEY_LAST_WATCHED_MS, 0L),
                        playlistSourceUrl = obj.optSafeString(KEY_PLAYLIST_SOURCE_URL),
                        tvgId = obj.optSafeString(KEY_TVG_ID),
                        channelName = obj.optSafeString(KEY_CHANNEL_NAME)
                    )
                )
            }
            return result
        }

        private fun parseReminders(array: JSONArray?): List<SyncReminderItem> {
            if (array == null) return emptyList()
            val result = ArrayList<SyncReminderItem>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                result.add(
                    SyncReminderItem(
                        reminderSyncKey = obj.optSafeString(KEY_REMINDER_SYNC_KEY),
                        channelSyncKey = obj.optSafeString(KEY_CHANNEL_SYNC_KEY),
                        channelName = obj.optSafeString(KEY_CHANNEL_NAME),
                        programTitle = obj.optSafeString(KEY_PROGRAM_TITLE),
                        startTimeMs = obj.optLong(KEY_START_TIME_MS, 0L),
                        updatedAtMs = obj.optLong(KEY_UPDATED_AT_MS, 0L),
                        deleted = obj.optBoolean(KEY_DELETED, false),
                        playlistSourceUrl = obj.optSafeString(KEY_PLAYLIST_SOURCE_URL),
                        tvgId = obj.optSafeString(KEY_TVG_ID)
                    )
                )
            }
            return result
        }

        private fun parsePreferences(obj: JSONObject?): SyncPreferencesItem {
            if (obj == null) return SyncPreferencesItem()
            return SyncPreferencesItem(
                use24HourClock = obj.optBoolean(KEY_USE_24_HOUR_CLOCK, true),
                use24HourClockUpdatedAtMs = obj.optLong(KEY_USE_24_HOUR_CLOCK_UPDATED_AT_MS, 0L),
                autoPlayLastChannel = obj.optBoolean(KEY_AUTO_PLAY_LAST_CHANNEL, true),
                autoPlayLastChannelUpdatedAtMs = obj.optLong(KEY_AUTO_PLAY_LAST_CHANNEL_UPDATED_AT_MS, 0L),
                lastChannelSyncKey = obj.optSafeString(KEY_LAST_CHANNEL_SYNC_KEY),
                lastChannelUpdatedAtMs = obj.optLong(KEY_LAST_CHANNEL_UPDATED_AT_MS, 0L),
                lastChannelPlaylistUrl = obj.optSafeString(KEY_LAST_CHANNEL_PLAYLIST_URL),
                lastChannelTvgId = obj.optSafeString(KEY_LAST_CHANNEL_TVG_ID),
                lastChannelName = obj.optSafeString(KEY_LAST_CHANNEL_NAME)
            )
        }

        private fun parseEpgSettings(obj: JSONObject?): SyncEpgSettingsItem {
            if (obj == null) return SyncEpgSettingsItem()
            val scope = obj.optSafeString(KEY_EPG_CHANNEL_SCOPE, SyncEpgSettingsItem.DEFAULT_EPG_CHANNEL_SCOPE)
                .ifBlank { SyncEpgSettingsItem.DEFAULT_EPG_CHANNEL_SCOPE }
            return SyncEpgSettingsItem(
                epgSourceUrl = obj.optSafeString(KEY_EPG_SOURCE_URL),
                epgUseM3uHeaderUrls = obj.optBoolean(KEY_EPG_USE_M3U_HEADER_URLS, false),
                epgChannelScope = scope,
                epgTimeOffsetMinutes = obj.optInt(KEY_EPG_TIME_OFFSET_MINUTES, 0),
                updatedAtMs = obj.optLong(KEY_UPDATED_AT_MS, 0L)
            )
        }

        private fun JSONObject.optSafeString(key: String, default: String = ""): String {
            return if (!has(key) || isNull(key)) default else optString(key, default)
        }
    }
}
