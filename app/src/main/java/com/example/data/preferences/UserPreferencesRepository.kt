package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.lumaDataStore: DataStore<Preferences> by preferencesDataStore(name = "luma_tv_prefs")

enum class AspectRatioMode(val label: String) {
    FIT("Fit"),
    FILL("Fill"),
    ZOOM("Zoom")
}

enum class EpgChannelScope(val value: String, val label: String) {
    ENABLED_PLAYLISTS("ENABLED_PLAYLISTS", "Enabled Playlists"),
    FAVORITES_ONLY("FAVORITES_ONLY", "Favorites Only");

    companion object {
        fun fromValue(raw: String?): EpgChannelScope =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) } ?: ENABLED_PLAYLISTS
    }
}

data class EpgSyncSettings(
    val epgSourceUrl: String = DEFAULT_EPG_URL,
    val epgUseM3uHeaderUrls: Boolean = false,
    val epgChannelScope: String = EpgChannelScope.ENABLED_PLAYLISTS.value,
    val epgTimeOffsetMinutes: Int = 0,
    val epgLastSyncMs: Long = 0L,
    val epgLastCheckMs: Long = 0L,
    val epgLastEtag: String = "",
    val epgLastModified: String = "",
    val epgLastSyncedUrl: String = "",
    val epgLastSummary: String = "",
    val epgSettingsUpdatedAtMs: Long = 0L
) {
    val scopeEnum: EpgChannelScope
        get() = EpgChannelScope.fromValue(epgChannelScope)

    companion object {
        const val DEFAULT_EPG_URL = "https://crystalclearnoise.github.io/televizio_epg/guide.xml.gz"
        val SUPPORTED_TIME_OFFSETS_MINUTES = listOf(-120, -60, 0, 60, 120)
    }
}

data class UserPreferences(
    val use24HourClock: Boolean = true,
    val aspectRatioMode: AspectRatioMode = AspectRatioMode.FIT,
    val autoPlayLastChannel: Boolean = true,
    val darkTheme: Boolean = true,
    val lastChannelId: Long = -1L,
    val lastChannelSyncKey: String = "",
    val use24HourClockUpdatedAtMs: Long = 0L,
    val autoPlayLastChannelUpdatedAtMs: Long = 0L,
    val lastChannelUpdatedAtMs: Long = 0L,
    val autoSyncEnabled: Boolean = true,
    val lastSyncMs: Long = 0L,
    val lastSyncError: String? = null
)

class UserPreferencesRepository(private val context: Context) {
    private object Keys {
        val USE_24_HOUR_CLOCK = booleanPreferencesKey("use_24_hour_clock")
        val ASPECT_RATIO_MODE = stringPreferencesKey("aspect_ratio_mode")
        val AUTO_PLAY_LAST = booleanPreferencesKey("auto_play_last")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val LAST_CHANNEL_ID = longPreferencesKey("last_channel_id")
        val LAST_CHANNEL_SYNC_KEY = stringPreferencesKey("last_channel_sync_key")
        val USE_24_HOUR_CLOCK_UPDATED_AT_MS = longPreferencesKey("use_24_hour_clock_updated_at_ms")
        val AUTO_PLAY_LAST_UPDATED_AT_MS = longPreferencesKey("auto_play_last_updated_at_ms")
        val LAST_CHANNEL_UPDATED_AT_MS = longPreferencesKey("last_channel_updated_at_ms")
        val AUTO_SYNC_ENABLED = booleanPreferencesKey("auto_sync_enabled")
        val LAST_SYNC_MS = longPreferencesKey("last_sync_ms")
        val LAST_SYNC_ERROR = stringPreferencesKey("last_sync_error")
        val SYNC_DEVICE_ID = stringPreferencesKey("sync_device_id")

        // XMLTV EPG Sync keys
        val EPG_SOURCE_URL = stringPreferencesKey("epg_source_url")
        val EPG_USE_M3U_HEADER_URLS = booleanPreferencesKey("epg_use_m3u_header_urls")
        val EPG_CHANNEL_SCOPE = stringPreferencesKey("epg_channel_scope")
        val EPG_TIME_OFFSET_MINUTES = intPreferencesKey("epg_time_offset_minutes")
        val EPG_SETTINGS_UPDATED_AT_MS = longPreferencesKey("epg_settings_updated_at_ms")
        val EPG_LAST_SYNC_MS = longPreferencesKey("epg_last_sync_ms")
        val EPG_LAST_CHECK_MS = longPreferencesKey("epg_last_check_ms")
        val EPG_LAST_ETAG = stringPreferencesKey("epg_last_etag")
        val EPG_LAST_MODIFIED = stringPreferencesKey("epg_last_modified")
        val EPG_LAST_SYNCED_URL = stringPreferencesKey("epg_last_synced_url")
        val EPG_LAST_SUMMARY = stringPreferencesKey("epg_last_summary")
    }

    private val _syncPreferenceChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val syncPreferenceChanges: SharedFlow<Unit> = _syncPreferenceChanges.asSharedFlow()

    val preferences: Flow<UserPreferences> = context.lumaDataStore.data.map { prefs ->
        val aspectName = prefs[Keys.ASPECT_RATIO_MODE] ?: AspectRatioMode.FIT.name
        val aspect = AspectRatioMode.entries.firstOrNull { it.name == aspectName } ?: AspectRatioMode.FIT
        UserPreferences(
            use24HourClock = prefs[Keys.USE_24_HOUR_CLOCK] ?: true,
            aspectRatioMode = aspect,
            autoPlayLastChannel = prefs[Keys.AUTO_PLAY_LAST] ?: true,
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            lastChannelId = prefs[Keys.LAST_CHANNEL_ID] ?: -1L,
            lastChannelSyncKey = prefs[Keys.LAST_CHANNEL_SYNC_KEY] ?: "",
            use24HourClockUpdatedAtMs = prefs[Keys.USE_24_HOUR_CLOCK_UPDATED_AT_MS] ?: 0L,
            autoPlayLastChannelUpdatedAtMs = prefs[Keys.AUTO_PLAY_LAST_UPDATED_AT_MS] ?: 0L,
            lastChannelUpdatedAtMs = prefs[Keys.LAST_CHANNEL_UPDATED_AT_MS] ?: 0L,
            autoSyncEnabled = prefs[Keys.AUTO_SYNC_ENABLED] ?: true,
            lastSyncMs = prefs[Keys.LAST_SYNC_MS] ?: 0L,
            lastSyncError = prefs[Keys.LAST_SYNC_ERROR]
        )
    }

    val epgSyncSettings: Flow<EpgSyncSettings> = context.lumaDataStore.data.map { prefs ->
        val savedOffset = prefs[Keys.EPG_TIME_OFFSET_MINUTES] ?: 0
        val safeOffset = if (savedOffset in EpgSyncSettings.SUPPORTED_TIME_OFFSETS_MINUTES) savedOffset else 0
        EpgSyncSettings(
            epgSourceUrl = prefs[Keys.EPG_SOURCE_URL] ?: EpgSyncSettings.DEFAULT_EPG_URL,
            epgUseM3uHeaderUrls = prefs[Keys.EPG_USE_M3U_HEADER_URLS] ?: false,
            epgChannelScope = EpgChannelScope.fromValue(prefs[Keys.EPG_CHANNEL_SCOPE]).value,
            epgTimeOffsetMinutes = safeOffset,
            epgLastSyncMs = prefs[Keys.EPG_LAST_SYNC_MS] ?: 0L,
            epgLastCheckMs = prefs[Keys.EPG_LAST_CHECK_MS] ?: 0L,
            epgLastEtag = prefs[Keys.EPG_LAST_ETAG] ?: "",
            epgLastModified = prefs[Keys.EPG_LAST_MODIFIED] ?: "",
            epgLastSyncedUrl = prefs[Keys.EPG_LAST_SYNCED_URL] ?: "",
            epgLastSummary = prefs[Keys.EPG_LAST_SUMMARY] ?: "",
            epgSettingsUpdatedAtMs = prefs[Keys.EPG_SETTINGS_UPDATED_AT_MS] ?: 0L
        )
    }

    suspend fun getOrCreateSyncDeviceId(): String {
        var resolved = ""
        context.lumaDataStore.edit { prefs ->
            val existing = prefs[Keys.SYNC_DEVICE_ID]?.trim().orEmpty()
            if (existing.isNotEmpty()) {
                resolved = existing
            } else {
                val created = UUID.randomUUID().toString()
                prefs[Keys.SYNC_DEVICE_ID] = created
                resolved = created
            }
        }
        return resolved
    }

    suspend fun setUse24HourClock(enabled: Boolean) {
        val now = System.currentTimeMillis()
        context.lumaDataStore.edit { prefs ->
            prefs[Keys.USE_24_HOUR_CLOCK] = enabled
            prefs[Keys.USE_24_HOUR_CLOCK_UPDATED_AT_MS] = now
        }
        _syncPreferenceChanges.tryEmit(Unit)
    }

    suspend fun setAspectRatioMode(mode: AspectRatioMode) {
        context.lumaDataStore.edit { it[Keys.ASPECT_RATIO_MODE] = mode.name }
    }

    suspend fun setAutoPlayLastChannel(enabled: Boolean) {
        val now = System.currentTimeMillis()
        context.lumaDataStore.edit { prefs ->
            prefs[Keys.AUTO_PLAY_LAST] = enabled
            prefs[Keys.AUTO_PLAY_LAST_UPDATED_AT_MS] = now
        }
        _syncPreferenceChanges.tryEmit(Unit)
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.lumaDataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    suspend fun setLastChannelId(channelId: Long) {
        context.lumaDataStore.edit { it[Keys.LAST_CHANNEL_ID] = channelId }
    }

    suspend fun setLastChannel(channelId: Long, channelSyncKey: String) {
        val now = System.currentTimeMillis()
        context.lumaDataStore.edit { prefs ->
            prefs[Keys.LAST_CHANNEL_ID] = channelId
            if (channelSyncKey.isNotBlank()) {
                prefs[Keys.LAST_CHANNEL_SYNC_KEY] = channelSyncKey
                prefs[Keys.LAST_CHANNEL_UPDATED_AT_MS] = now
            }
        }
    }

    suspend fun applySyncedPreferences(
        use24HourClock: Boolean?,
        use24HourClockUpdatedAtMs: Long?,
        autoPlayLastChannel: Boolean?,
        autoPlayLastChannelUpdatedAtMs: Long?,
        lastChannelId: Long?,
        lastChannelSyncKey: String?,
        lastChannelUpdatedAtMs: Long?
    ) {
        context.lumaDataStore.edit { prefs ->
            if (use24HourClock != null) {
                prefs[Keys.USE_24_HOUR_CLOCK] = use24HourClock
            }
            if (use24HourClockUpdatedAtMs != null) {
                prefs[Keys.USE_24_HOUR_CLOCK_UPDATED_AT_MS] = use24HourClockUpdatedAtMs
            }
            if (autoPlayLastChannel != null) {
                prefs[Keys.AUTO_PLAY_LAST] = autoPlayLastChannel
            }
            if (autoPlayLastChannelUpdatedAtMs != null) {
                prefs[Keys.AUTO_PLAY_LAST_UPDATED_AT_MS] = autoPlayLastChannelUpdatedAtMs
            }
            if (lastChannelId != null) {
                prefs[Keys.LAST_CHANNEL_ID] = lastChannelId
            }
            if (lastChannelSyncKey != null) {
                prefs[Keys.LAST_CHANNEL_SYNC_KEY] = lastChannelSyncKey
            }
            if (lastChannelUpdatedAtMs != null) {
                prefs[Keys.LAST_CHANNEL_UPDATED_AT_MS] = lastChannelUpdatedAtMs
            }
        }
    }

    suspend fun setAutoSyncEnabled(enabled: Boolean) {
        context.lumaDataStore.edit { it[Keys.AUTO_SYNC_ENABLED] = enabled }
    }

    suspend fun recordSyncSuccess(timestampMs: Long) {
        context.lumaDataStore.edit { prefs ->
            prefs[Keys.LAST_SYNC_MS] = timestampMs
            prefs.remove(Keys.LAST_SYNC_ERROR)
        }
    }

    suspend fun recordSyncError(error: String?) {
        context.lumaDataStore.edit { prefs ->
            if (error.isNullOrBlank()) {
                prefs.remove(Keys.LAST_SYNC_ERROR)
            } else {
                prefs[Keys.LAST_SYNC_ERROR] = error
            }
        }
    }

    suspend fun clearSyncStatus() {
        context.lumaDataStore.edit { prefs ->
            prefs[Keys.LAST_SYNC_MS] = 0L
            prefs.remove(Keys.LAST_SYNC_ERROR)
        }
    }

    suspend fun setEpgSourceUrl(url: String) {
        val now = System.currentTimeMillis()
        context.lumaDataStore.edit { prefs ->
            prefs[Keys.EPG_SOURCE_URL] = url.trim()
            prefs[Keys.EPG_SETTINGS_UPDATED_AT_MS] = now
            prefs.clearEpgHttpCacheInPlace()
        }
        _syncPreferenceChanges.tryEmit(Unit)
    }

    suspend fun setEpgUseM3uHeaderUrls(enabled: Boolean) {
        val now = System.currentTimeMillis()
        context.lumaDataStore.edit { prefs ->
            prefs[Keys.EPG_USE_M3U_HEADER_URLS] = enabled
            prefs[Keys.EPG_SETTINGS_UPDATED_AT_MS] = now
            prefs.clearEpgHttpCacheInPlace()
        }
        _syncPreferenceChanges.tryEmit(Unit)
    }

    suspend fun setEpgChannelScope(scope: String) {
        val now = System.currentTimeMillis()
        val normalized = EpgChannelScope.fromValue(scope).value
        context.lumaDataStore.edit { prefs ->
            prefs[Keys.EPG_CHANNEL_SCOPE] = normalized
            prefs[Keys.EPG_SETTINGS_UPDATED_AT_MS] = now
            prefs.clearEpgHttpCacheInPlace()
        }
        _syncPreferenceChanges.tryEmit(Unit)
    }

    suspend fun setEpgTimeOffsetMinutes(offsetMinutes: Int) {
        val now = System.currentTimeMillis()
        val safeOffset = if (offsetMinutes in EpgSyncSettings.SUPPORTED_TIME_OFFSETS_MINUTES) offsetMinutes else 0
        context.lumaDataStore.edit { prefs ->
            prefs[Keys.EPG_TIME_OFFSET_MINUTES] = safeOffset
            prefs[Keys.EPG_SETTINGS_UPDATED_AT_MS] = now
            prefs.clearEpgHttpCacheInPlace()
        }
        _syncPreferenceChanges.tryEmit(Unit)
    }

    suspend fun applySyncedEpgSettings(
        sourceUrl: String,
        useM3uHeaderUrls: Boolean,
        channelScope: String,
        timeOffsetMinutes: Int,
        updatedAtMs: Long
    ) {
        val cleanUrl = sourceUrl.trim()
        val normalizedScope = EpgChannelScope.fromValue(channelScope).value
        val safeOffset = if (timeOffsetMinutes in EpgSyncSettings.SUPPORTED_TIME_OFFSETS_MINUTES) {
            timeOffsetMinutes
        } else {
            0
        }
        context.lumaDataStore.edit { prefs ->
            val prevUrl = prefs[Keys.EPG_SOURCE_URL] ?: EpgSyncSettings.DEFAULT_EPG_URL
            val prevUseM3u = prefs[Keys.EPG_USE_M3U_HEADER_URLS] ?: false
            val prevScope = EpgChannelScope.fromValue(prefs[Keys.EPG_CHANNEL_SCOPE]).value
            val prevOffsetRaw = prefs[Keys.EPG_TIME_OFFSET_MINUTES] ?: 0
            val prevOffset = if (prevOffsetRaw in EpgSyncSettings.SUPPORTED_TIME_OFFSETS_MINUTES) prevOffsetRaw else 0

            val changed = prevUrl != cleanUrl ||
                prevUseM3u != useM3uHeaderUrls ||
                prevScope != normalizedScope ||
                prevOffset != safeOffset

            prefs[Keys.EPG_SOURCE_URL] = cleanUrl
            prefs[Keys.EPG_USE_M3U_HEADER_URLS] = useM3uHeaderUrls
            prefs[Keys.EPG_CHANNEL_SCOPE] = normalizedScope
            prefs[Keys.EPG_TIME_OFFSET_MINUTES] = safeOffset
            prefs[Keys.EPG_SETTINGS_UPDATED_AT_MS] = updatedAtMs

            if (changed) {
                prefs.clearEpgHttpCacheInPlace()
            }
        }
    }

    suspend fun clearEpgHttpCache() {
        context.lumaDataStore.edit { prefs ->
            prefs.clearEpgHttpCacheInPlace()
        }
    }

    suspend fun recordEpgCheckTimestamp(checkMs: Long) {
        context.lumaDataStore.edit { prefs ->
            prefs[Keys.EPG_LAST_CHECK_MS] = checkMs
        }
    }

    suspend fun recordEpgSyncSuccess(
        lastSyncMs: Long,
        lastCheckMs: Long,
        syncedUrl: String,
        etag: String,
        lastModified: String,
        summary: String
    ) {
        context.lumaDataStore.edit { prefs ->
            prefs[Keys.EPG_LAST_SYNC_MS] = lastSyncMs
            prefs[Keys.EPG_LAST_CHECK_MS] = lastCheckMs
            prefs[Keys.EPG_LAST_SYNCED_URL] = syncedUrl
            prefs[Keys.EPG_LAST_ETAG] = etag
            prefs[Keys.EPG_LAST_MODIFIED] = lastModified
            prefs[Keys.EPG_LAST_SUMMARY] = summary
        }
    }

    suspend fun recordEpgSyncSummary(summary: String) {
        context.lumaDataStore.edit { prefs ->
            prefs[Keys.EPG_LAST_SUMMARY] = summary
        }
    }

    suspend fun clearEpgSyncSummary() {
        context.lumaDataStore.edit { prefs ->
            prefs[Keys.EPG_LAST_SYNC_MS] = 0L
            prefs[Keys.EPG_LAST_SYNCED_URL] = ""
            prefs[Keys.EPG_LAST_SUMMARY] = ""
            prefs.clearEpgHttpCacheInPlace()
        }
    }

    private fun MutablePreferences.clearEpgHttpCacheInPlace() {
        this[Keys.EPG_LAST_ETAG] = ""
        this[Keys.EPG_LAST_MODIFIED] = ""
        this[Keys.EPG_LAST_CHECK_MS] = 0L
    }
}
