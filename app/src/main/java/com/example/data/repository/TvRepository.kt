package com.example.data.repository

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import com.example.data.local.ChannelDao
import com.example.data.local.ChannelEntity
import com.example.data.local.EpgProgramDao
import com.example.data.local.EpgProgramEntity
import com.example.data.local.PlaylistDao
import com.example.data.local.PlaylistEntity
import com.example.data.local.ReminderDao
import com.example.data.local.ReminderEntity
import com.example.data.local.SyncEntityType
import com.example.data.local.SyncRecordDao
import com.example.data.local.SyncRecordEntity
import com.example.data.parser.M3uParser
import com.example.data.parser.ParsedM3uPlaylist
import com.example.data.parser.XmltvParser
import com.example.data.preferences.EpgChannelScope
import com.example.data.preferences.EpgSyncSettings
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.seed.StarterCatalog
import com.example.data.sync.ChannelSyncKey
import com.example.data.sync.MAX_SYNCED_HISTORY_ITEMS
import com.example.data.sync.SYNC_SCHEMA_VERSION
import com.example.data.sync.SyncEpgSettingsItem
import com.example.data.sync.SyncFavoriteItem
import com.example.data.sync.SyncHistoryItem
import com.example.data.sync.SyncMerger
import com.example.data.sync.SyncPayload
import com.example.data.sync.SyncPlaylistItem
import com.example.data.sync.SyncPreferencesItem
import com.example.data.sync.SyncReminderItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class PlaylistImportResult(
    val playlistName: String,
    val importedChannels: Int,
    val detectedEpgUrl: String
)

data class EpgSyncProgress(
    val isRunning: Boolean = false,
    val statusMessage: String = "",
    val sourcesProcessed: Int = 0,
    val totalSources: Int = 0,
    val matchedChannels: Int = 0,
    val programsImported: Int = 0,
    val errorMessage: String? = null
)

data class EpgSyncResult(
    val success: Boolean,
    val matchedChannels: Int,
    val programsImported: Int,
    val summary: String,
    val errorMessage: String? = null,
    val skipped: Boolean = false,
    val notModified: Boolean = false
)

enum class LocalChangeType {
    PLAYLIST,
    FAVORITE,
    WATCH_HISTORY,
    REMINDER
}

data class SyncApplySummary(
    val playlistsAdded: Int,
    val playlistsRemoved: Int,
    val playlistsFailed: Int,
    val favoritesUpdated: Int,
    val historyUpdated: Int,
    val remindersUpdated: Int,
    val epgSettingsUpdated: Boolean
)

private sealed class SourceSyncOutcome {
    data object NotModified : SourceSyncOutcome()
    data class Updated(
        val etag: String,
        val lastModified: String,
        val programsEmitted: Int
    ) : SourceSyncOutcome()
}

private const val TAG = "TvRepository"
private const val CHANNEL_INSERT_BATCH_SIZE = 500
private const val EPG_INSERT_BATCH_SIZE = 1000
private const val EPG_PROGRESS_THROTTLE_MS = 350L
private const val EPG_READ_TIMEOUT_SECONDS = 60L
private const val EPG_CHECK_COOLDOWN_MS = 60L * 60L * 1000L
private const val EPG_FALLBACK_REFRESH_INTERVAL_MS = 12L * 60L * 60L * 1000L
private const val TELEVIZIO_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 13; Google TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

class TvRepository(
    private val playlistDao: PlaylistDao,
    private val channelDao: ChannelDao,
    private val epgProgramDao: EpgProgramDao,
    private val reminderDao: ReminderDao,
    private val syncRecordDao: SyncRecordDao,
    private val preferencesRepository: UserPreferencesRepository,
    private val okHttpClient: OkHttpClient
) {
    val playlists: Flow<List<PlaylistEntity>> = playlistDao.observePlaylists()
    val channels: Flow<List<ChannelEntity>> = channelDao.observeEnabledChannels()
    val programs: Flow<List<EpgProgramEntity>> = epgProgramDao.observeAllPrograms()
    val reminders: Flow<List<ReminderEntity>> = reminderDao.observeReminders()

    private val _localChangeEvents = MutableSharedFlow<LocalChangeType>(extraBufferCapacity = 32)
    val localChangeEvents: SharedFlow<LocalChangeType> = _localChangeEvents.asSharedFlow()

    private val _epgSyncProgress = MutableStateFlow(EpgSyncProgress())
    val epgSyncProgress: StateFlow<EpgSyncProgress> = _epgSyncProgress.asStateFlow()

    private val _epgCacheVersion = MutableStateFlow(0L)
    val epgCacheVersion: StateFlow<Long> = _epgCacheVersion.asStateFlow()

    private val seedMutex = Mutex()
    private val epgSyncMutex = Mutex()
    private val metadataBackfilled = AtomicBoolean(false)

    private val epgHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .readTimeout(EPG_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    suspend fun getProgramsInWindow(fromMs: Long, toMs: Long): List<EpgProgramEntity> =
        withContext(Dispatchers.IO) {
            epgProgramDao.getProgramsInWindow(fromMs, toMs)
        }

    /**
     * Ensures any legacy hardcoded LumaTV/built-in playlist is removed and that the default
     * https://iptv-org.github.io/iptv/index.m3u playlist is always provisioned and synced.
     * Also backfills missing sync keys and seeds initial sync records idempotently.
     * Returns the number of channels freshly synced, or null if already up to date.
     */
    suspend fun ensureSeeded(): Int? = seedMutex.withLock {
        withContext(Dispatchers.IO) {
        val existingPlaylists = playlistDao.getAllPlaylists()

        // Remove any legacy hardcoded built-in LumaTV / Televízio starter playlist
        val legacyBundled = existingPlaylists.filter {
            it.isBundled && !it.sourceUrl.equals(StarterCatalog.DEFAULT_PLAYLIST_URL, ignoreCase = true)
        }
        for (legacy in legacyBundled) {
            val legacyChannels = channelDao.getChannelsByPlaylist(legacy.id)
            if (legacyChannels.isNotEmpty()) {
                legacyChannels.map { it.tvgId }.distinct().chunked(200).forEach { chunk ->
                    epgProgramDao.deleteProgramsForChannels(chunk)
                }
            }
            channelDao.deleteChannelsForPlaylist(legacy.id)
            playlistDao.deletePlaylist(legacy.id)
        }

        val currentDefault = playlistDao.getAllPlaylists().firstOrNull {
            it.sourceUrl.equals(StarterCatalog.DEFAULT_PLAYLIST_URL, ignoreCase = true)
        }

        if (currentDefault != null && currentDefault.channelCount > 0) {
            ensureSyncMetadataInitialized()
            return@withContext null
        }

        val playlistId = currentDefault?.id
            ?: playlistDao.insertPlaylist(StarterCatalog.createDefaultPlaylist())

        val playlistEntity = currentDefault ?: StarterCatalog.createDefaultPlaylist().copy(id = playlistId)
        try {
            val parsed = downloadAndParseM3u(
                url = StarterCatalog.DEFAULT_PLAYLIST_URL,
                playlistId = playlistId,
                startingChannelNumber = 1
            )
            if (parsed.channels.isEmpty()) {
                Log.w(TAG, "Default IPTV-org playlist returned zero playable channels.")
                ensureSyncMetadataInitialized()
                return@withContext 0
            }
            channelDao.deleteChannelsForPlaylist(playlistId)
            insertChannelsInBatches(parsed.channels)
            playlistDao.updatePlaylist(
                playlistEntity.copy(
                    name = StarterCatalog.DEFAULT_PLAYLIST_NAME,
                    sourceUrl = StarterCatalog.DEFAULT_PLAYLIST_URL,
                    epgUrl = playlistEntity.epgUrl.ifBlank { parsed.detectedEpgUrl },
                    channelCount = parsed.channels.size,
                    lastUpdatedMs = System.currentTimeMillis(),
                    isBundled = true
                )
            )
            ensureSyncMetadataInitialized()
            return@withContext parsed.channels.size
        } catch (e: Exception) {
            Log.e(TAG, "Failed to fetch default IPTV-org playlist on startup", e)
            runCatching { ensureSyncMetadataInitialized() }
            throw e
        }
        }
    }

    /**
     * Idempotently backfills missing syncKey values for channels and reminders belonging to
     * syncable HTTP/HTTPS playlists, and seeds missing initial SyncRecordEntity entries without
     * overwriting existing timestamps or tombstones.
     */
    suspend fun ensureSyncMetadataInitialized() = withContext(Dispatchers.IO) {
        if (!metadataBackfilled.compareAndSet(false, true)) return@withContext
        val allPlaylists = playlistDao.getAllPlaylists()
        val playlistsById = allPlaylists.associateBy { it.id }

        // 1. Backfill missing channel sync keys for syncable URL playlists
        val missingSyncKeyChannels = channelDao.getChannelsMissingSyncKey()
        for (channel in missingSyncKeyChannels) {
            val parentPlaylist = playlistsById[channel.playlistId] ?: continue
            val key = ChannelSyncKey.channelSyncKey(parentPlaylist.sourceUrl, channel.streamUrl)
            if (key.isNotBlank()) {
                channelDao.updateSyncKey(channel.id, key)
            }
        }

        // 2. Backfill missing reminder sync keys
        val existingReminders = reminderDao.getAllReminders()
        for (reminder in existingReminders) {
            if (reminder.channelSyncKey.isBlank() || reminder.reminderSyncKey.isBlank()) {
                val chKey = reminder.channelSyncKey.ifBlank { getChannelSyncKey(reminder.channelId) }
                if (chKey.isNotBlank()) {
                    val remKey = ChannelSyncKey.reminderSyncKey(
                        channelSyncKey = chKey,
                        startTimeMs = reminder.startTimeMs,
                        programTitle = reminder.programTitle
                    )
                    if (remKey.isNotBlank()) {
                        reminderDao.updateSyncKeys(reminder.id, chKey, remKey)
                    }
                }
            }
        }

        // 3. Seed missing initial sync records (only when absent so existing timestamps/tombstones stay intact)
        val now = System.currentTimeMillis()
        val recordsToSeed = mutableListOf<SyncRecordEntity>()

        for (playlist in allPlaylists) {
            val playlistKey = ChannelSyncKey.playlistSyncKey(playlist.sourceUrl)
            if (playlistKey.isNotBlank() &&
                syncRecordDao.getRecord(SyncEntityType.PLAYLIST, playlistKey) == null
            ) {
                recordsToSeed += SyncRecordEntity(
                    entityType = SyncEntityType.PLAYLIST,
                    syncKey = playlistKey,
                    updatedAtMs = playlist.lastUpdatedMs.takeIf { it > 0L } ?: now,
                    deleted = false
                )
            }
        }

        val favoriteChannels = channelDao.getFavoriteChannels()
        for (favorite in favoriteChannels) {
            val chKey = favorite.syncKey.ifBlank { resolveChannelSyncKey(favorite) }
            if (chKey.isNotBlank() &&
                syncRecordDao.getRecord(SyncEntityType.FAVORITE, chKey) == null
            ) {
                recordsToSeed += SyncRecordEntity(
                    entityType = SyncEntityType.FAVORITE,
                    syncKey = chKey,
                    updatedAtMs = now,
                    deleted = false
                )
            }
        }

        val refreshedReminders = reminderDao.getAllReminders()
        for (reminder in refreshedReminders) {
            val remKey = reminder.reminderSyncKey
            if (remKey.isNotBlank() &&
                syncRecordDao.getRecord(SyncEntityType.REMINDER, remKey) == null
            ) {
                recordsToSeed += SyncRecordEntity(
                    entityType = SyncEntityType.REMINDER,
                    syncKey = remKey,
                    updatedAtMs = now,
                    deleted = false
                )
            }
        }

        if (recordsToSeed.isNotEmpty()) {
            syncRecordDao.upsertAll(recordsToSeed)
        }
    }

    suspend fun importM3uFromUrl(
        name: String,
        url: String,
        optionalEpgUrl: String = ""
    ): PlaylistImportResult = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim()
        require(ChannelSyncKey.isSyncablePlaylistUrl(cleanUrl)) {
            "Playlist URL must start with http:// or https://"
        }

        val normalizedUrl = ChannelSyncKey.playlistSyncKey(cleanUrl)
        val duplicatePlaylist = playlistDao.getPlaylistBySourceUrl(cleanUrl)
            ?: playlistDao.getAllPlaylists().firstOrNull {
                ChannelSyncKey.playlistSyncKey(it.sourceUrl) == normalizedUrl
            }
        if (duplicatePlaylist != null) {
            throw IllegalStateException("This playlist URL is already added.")
        }

        val existingCount = channelDao.countChannels()
        val resolvedName = name.trim().ifBlank {
            cleanUrl.substringAfterLast('/').substringBefore('?').ifBlank { "Custom Playlist" }
        }
        val tempPlaylist = PlaylistEntity(
            name = resolvedName,
            sourceUrl = cleanUrl,
            epgUrl = optionalEpgUrl.trim(),
            channelCount = 0,
            lastUpdatedMs = System.currentTimeMillis(),
            isEnabled = true,
            isBundled = false
        )
        val playlistId = playlistDao.insertPlaylist(tempPlaylist)
        val parsed = try {
            downloadAndParseM3u(
                url = cleanUrl,
                playlistId = playlistId,
                startingChannelNumber = existingCount + 1
            )
        } catch (e: Exception) {
            playlistDao.deletePlaylist(playlistId)
            throw e
        }

        if (parsed.channels.isEmpty()) {
            playlistDao.deletePlaylist(playlistId)
            throw IllegalArgumentException("No valid playable stream URLs were found in this M3U playlist.")
        }

        val now = System.currentTimeMillis()
        val resolvedEpgUrl = optionalEpgUrl.trim().ifBlank { parsed.detectedEpgUrl }
        insertChannelsInBatches(parsed.channels)
        playlistDao.updatePlaylist(
            tempPlaylist.copy(
                id = playlistId,
                epgUrl = resolvedEpgUrl,
                channelCount = parsed.channels.size,
                lastUpdatedMs = now
            )
        )

        if (normalizedUrl.isNotBlank()) {
            syncRecordDao.upsert(
                SyncRecordEntity(
                    entityType = SyncEntityType.PLAYLIST,
                    syncKey = normalizedUrl,
                    updatedAtMs = now,
                    deleted = false
                )
            )
            _localChangeEvents.tryEmit(LocalChangeType.PLAYLIST)
        }

        if (resolvedEpgUrl.startsWith("http://", ignoreCase = true) ||
            resolvedEpgUrl.startsWith("https://", ignoreCase = true)
        ) {
            runCatching { syncDirectXmltvUrl(resolvedEpgUrl) }
        }

        PlaylistImportResult(
            playlistName = resolvedName,
            importedChannels = parsed.channels.size,
            detectedEpgUrl = resolvedEpgUrl
        )
    }

    suspend fun importM3uFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
        name: String
    ): PlaylistImportResult = withContext(Dispatchers.IO) {
        val rawText = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: throw IllegalStateException("Unable to read selected M3U file.")
        importM3uFromRawText(
            name = name.ifBlank { "Local M3U File" },
            rawM3u = rawText,
            sourceLabel = "file://${uri.lastPathSegment ?: "playlist.m3u"}",
            optionalEpgUrl = ""
        )
    }

    suspend fun importM3uFromRawText(
        name: String,
        rawM3u: String,
        sourceLabel: String = "manual://pasted-m3u",
        optionalEpgUrl: String = ""
    ): PlaylistImportResult = withContext(Dispatchers.IO) {
        require(rawM3u.isNotBlank()) { "M3U playlist content is empty." }

        val existingCount = channelDao.countChannels()
        val tempPlaylist = PlaylistEntity(
            name = name.trim().ifBlank { "Custom M3U Playlist" },
            sourceUrl = sourceLabel,
            epgUrl = optionalEpgUrl.trim(),
            channelCount = 0,
            lastUpdatedMs = System.currentTimeMillis(),
            isEnabled = true,
            isBundled = false
        )
        val playlistId = playlistDao.insertPlaylist(tempPlaylist)
        val parsed = M3uParser.parse(
            content = rawM3u,
            playlistId = playlistId,
            startingChannelNumber = existingCount + 1
        )
        if (parsed.channels.isEmpty()) {
            playlistDao.deletePlaylist(playlistId)
            throw IllegalArgumentException("No valid playable stream URLs were found in this M3U playlist.")
        }

        val resolvedEpgUrl = optionalEpgUrl.trim().ifBlank { parsed.detectedEpgUrl }
        insertChannelsInBatches(parsed.channels)
        playlistDao.updatePlaylist(
            tempPlaylist.copy(
                id = playlistId,
                epgUrl = resolvedEpgUrl,
                channelCount = parsed.channels.size,
                lastUpdatedMs = System.currentTimeMillis()
            )
        )

        if (resolvedEpgUrl.startsWith("http://", ignoreCase = true) ||
            resolvedEpgUrl.startsWith("https://", ignoreCase = true)
        ) {
            runCatching { syncDirectXmltvUrl(resolvedEpgUrl) }
        }

        PlaylistImportResult(
            playlistName = tempPlaylist.name,
            importedChannels = parsed.channels.size,
            detectedEpgUrl = resolvedEpgUrl
        )
    }

    suspend fun refreshPlaylist(playlist: PlaylistEntity): Int = withContext(Dispatchers.IO) {
        if (!ChannelSyncKey.isSyncablePlaylistUrl(playlist.sourceUrl)) {
            throw IllegalStateException("Only remote HTTP/HTTPS playlists can be refreshed from URL.")
        }

        val existingChannels = channelDao.getChannelsByPlaylist(playlist.id)
        val existingFavBySyncKey = existingChannels
            .filter { it.isFavorite && it.syncKey.isNotBlank() }
            .map { it.syncKey }
            .toSet()
        val existingFavByUrl = existingChannels
            .filter { it.isFavorite }
            .map { it.streamUrl }
            .toSet()
        val existingWatchedBySyncKey = existingChannels
            .filter { it.lastWatchedMs > 0L && it.syncKey.isNotBlank() }
            .associate { it.syncKey to it.lastWatchedMs }
        val existingWatchedByUrl = existingChannels
            .filter { it.lastWatchedMs > 0L }
            .associate { it.streamUrl to it.lastWatchedMs }

        val parsed = downloadAndParseM3u(
            url = playlist.sourceUrl,
            playlistId = playlist.id,
            startingChannelNumber = 1
        )
        if (parsed.channels.isEmpty()) {
            throw IllegalStateException("Refreshed M3U returned zero playable channels.")
        }

        val mergedChannels = parsed.channels.map { ch ->
            val fav = (ch.syncKey.isNotBlank() && existingFavBySyncKey.contains(ch.syncKey)) ||
                existingFavByUrl.contains(ch.streamUrl)
            val watched = (if (ch.syncKey.isNotBlank()) existingWatchedBySyncKey[ch.syncKey] else null)
                ?: existingWatchedByUrl[ch.streamUrl]
                ?: 0L
            if (fav || watched > 0L) {
                ch.copy(isFavorite = fav, lastWatchedMs = watched)
            } else {
                ch
            }
        }
        channelDao.deleteChannelsForPlaylist(playlist.id)
        insertChannelsInBatches(mergedChannels)
        playlistDao.updatePlaylist(
            playlist.copy(
                channelCount = mergedChannels.size,
                epgUrl = playlist.epgUrl.ifBlank { parsed.detectedEpgUrl },
                lastUpdatedMs = System.currentTimeMillis()
            )
        )
        return@withContext mergedChannels.size
    }

    suspend fun syncEpg(force: Boolean = false): EpgSyncResult = withContext(Dispatchers.IO) {
        if (!epgSyncMutex.tryLock()) {
            return@withContext EpgSyncResult(
                success = true,
                matchedChannels = 0,
                programsImported = 0,
                summary = "EPG sync already running",
                skipped = true
            )
        }

        var clearedFullCache = false
        var totalProgramsImported = 0
        var sourcesProcessed = 0
        val totalMatchedChannels = LinkedHashSet<String>()
        var totalSourcesCount = 0

        try {
            val settings = preferencesRepository.epgSyncSettings.first()
            val urls = discoverEpgSourceUrls(settings)
            totalSourcesCount = urls.size
            if (urls.isEmpty()) {
                val msg = "No EPG source URL configured"
                if (force) {
                    preferencesRepository.recordEpgSyncSummary(msg)
                    _epgSyncProgress.value = EpgSyncProgress(
                        isRunning = false,
                        statusMessage = msg,
                        errorMessage = msg
                    )
                }
                return@withContext EpgSyncResult(
                    success = !force,
                    matchedChannels = 0,
                    programsImported = 0,
                    summary = if (force) msg else "",
                    errorMessage = if (force) msg else null,
                    skipped = !force
                )
            }

            val targetChannels = when (settings.scopeEnum) {
                EpgChannelScope.ENABLED_PLAYLISTS -> channelDao.getEnabledChannels()
                EpgChannelScope.FAVORITES_ONLY -> channelDao.getEnabledFavoriteChannels()
            }
            if (targetChannels.isEmpty()) {
                val msg = if (settings.scopeEnum == EpgChannelScope.FAVORITES_ONLY) {
                    "No favorite channels found to match EPG"
                } else {
                    "No active channels found to match EPG"
                }
                if (force) {
                    preferencesRepository.recordEpgSyncSummary(msg)
                    _epgSyncProgress.value = EpgSyncProgress(
                        isRunning = false,
                        statusMessage = msg,
                        errorMessage = msg
                    )
                }
                return@withContext EpgSyncResult(
                    success = !force,
                    matchedChannels = 0,
                    programsImported = 0,
                    summary = if (force) msg else "",
                    errorMessage = if (force) msg else null,
                    skipped = !force
                )
            }

            val nowMs = System.currentTimeMillis()
            val primaryUrl = urls.first()
            val isSamePrimary = settings.epgLastSyncedUrl.equals(primaryUrl, ignoreCase = true)
            val hasValidators = settings.epgLastEtag.isNotBlank() || settings.epgLastModified.isNotBlank()

            if (!force && settings.epgLastSyncMs > 0L && isSamePrimary) {
                if ((nowMs - settings.epgLastCheckMs) < EPG_CHECK_COOLDOWN_MS) {
                    return@withContext EpgSyncResult(
                        success = true,
                        matchedChannels = 0,
                        programsImported = 0,
                        summary = settings.epgLastSummary,
                        skipped = true
                    )
                }
                if (!hasValidators && (nowMs - settings.epgLastSyncMs) < EPG_FALLBACK_REFRESH_INTERVAL_MS) {
                    preferencesRepository.recordEpgCheckTimestamp(nowMs)
                    return@withContext EpgSyncResult(
                        success = true,
                        matchedChannels = 0,
                        programsImported = 0,
                        summary = settings.epgLastSummary,
                        skipped = true
                    )
                }
            }

            val clearedTvgIds = HashSet<String>()
            val sourceErrors = mutableListOf<String>()
            var primaryNotModified = false
            var primaryEtag = settings.epgLastEtag
            var primaryLastModified = settings.epgLastModified
            var lastProgressEmitMs = 0L

            _epgSyncProgress.value = EpgSyncProgress(
                isRunning = true,
                statusMessage = if (force) "Preparing EPG sync…" else "Checking for guide updates…",
                sourcesProcessed = 0,
                totalSources = urls.size,
                matchedChannels = 0,
                programsImported = 0,
                errorMessage = null
            )

            for ((index, sourceUrl) in urls.withIndex()) {
                currentCoroutineContext().ensureActive()
                val label = sourceDisplayName(sourceUrl)
                val sendConditionals = !force && index == 0 && settings.epgLastSyncMs > 0L &&
                    isSamePrimary && hasValidators

                _epgSyncProgress.value = EpgSyncProgress(
                    isRunning = true,
                    statusMessage = if (sendConditionals) {
                        "Checking $label…"
                    } else {
                        "Downloading $label (${index + 1}/${urls.size})…"
                    },
                    sourcesProcessed = sourcesProcessed,
                    totalSources = urls.size,
                    matchedChannels = totalMatchedChannels.size,
                    programsImported = totalProgramsImported,
                    errorMessage = null
                )

                try {
                    val outcome = streamAndCommitXmltvSource(
                        url = sourceUrl,
                        sourceLabel = label,
                        sourceIndex = index,
                        totalSources = urls.size,
                        targetChannels = targetChannels,
                        timeOffsetMinutes = settings.epgTimeOffsetMinutes,
                        nowMs = nowMs,
                        ifNoneMatch = if (sendConditionals) settings.epgLastEtag.ifBlank { null } else null,
                        ifModifiedSince = if (sendConditionals) settings.epgLastModified.ifBlank { null } else null,
                        onBatchReady = { batch ->
                            if (!clearedFullCache) {
                                // Atomically wipe stale EPG rows ONCE as soon as the first valid batch arrives,
                                // avoiding per-batch DELETE queries and preserving old cache if download fails.
                                epgProgramDao.deleteAllPrograms()
                                clearedFullCache = true
                            } else if (index > 0) {
                                val unClearedIds = batch.asSequence()
                                    .map { it.channelTvgId }
                                    .filter { it !in clearedTvgIds }
                                    .distinct()
                                    .toList()
                                if (unClearedIds.isNotEmpty()) {
                                    unClearedIds.chunked(200).forEach { chunk ->
                                        epgProgramDao.deleteProgramsForChannels(chunk)
                                    }
                                    clearedTvgIds.addAll(unClearedIds)
                                }
                            }
                            epgProgramDao.insertPrograms(batch)
                            for (program in batch) {
                                totalMatchedChannels.add(program.channelTvgId)
                                if (index == 0) {
                                    clearedTvgIds.add(program.channelTvgId)
                                }
                            }
                            totalProgramsImported += batch.size
                            val nowTick = System.currentTimeMillis()
                            if (nowTick - lastProgressEmitMs >= EPG_PROGRESS_THROTTLE_MS) {
                                lastProgressEmitMs = nowTick
                                _epgSyncProgress.value = EpgSyncProgress(
                                    isRunning = true,
                                    statusMessage = "Parsing $label…",
                                    sourcesProcessed = sourcesProcessed,
                                    totalSources = urls.size,
                                    matchedChannels = totalMatchedChannels.size,
                                    programsImported = totalProgramsImported,
                                    errorMessage = null
                                )
                            }
                        }
                    )

                    if (index == 0) {
                        when (outcome) {
                            SourceSyncOutcome.NotModified -> {
                                primaryNotModified = true
                                preferencesRepository.recordEpgCheckTimestamp(nowMs)
                                if (!force && (nowMs - settings.epgLastSyncMs) < EPG_FALLBACK_REFRESH_INTERVAL_MS) {
                                    break
                                }
                            }
                            is SourceSyncOutcome.Updated -> {
                                primaryEtag = outcome.etag
                                primaryLastModified = outcome.lastModified
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (oom: OutOfMemoryError) {
                    Log.e(TAG, "EPG sync ran out of memory for ${redactUrlForLog(sourceUrl)}", oom)
                    sourceErrors += "Feed too large for device memory"
                    break
                } catch (e: Exception) {
                    Log.w(TAG, "EPG sync failed for ${redactUrlForLog(sourceUrl)}", e)
                    sourceErrors += (e.localizedMessage ?: "Download failed")
                }

                sourcesProcessed++
                _epgSyncProgress.value = EpgSyncProgress(
                    isRunning = true,
                    statusMessage = "Completed $sourcesProcessed of ${urls.size} source(s)…",
                    sourcesProcessed = sourcesProcessed,
                    totalSources = urls.size,
                    matchedChannels = totalMatchedChannels.size,
                    programsImported = totalProgramsImported,
                    errorMessage = null
                )
            }

            if (totalProgramsImported > 0) {
                val formattedCount = NumberFormat.getIntegerInstance(Locale.US).format(totalProgramsImported)
                val baseSummary = "Matched ${totalMatchedChannels.size} channels • $formattedCount programs"
                val summary = if (sourceErrors.isNotEmpty()) {
                    "$baseSummary (${sourceErrors.size} source failed)"
                } else {
                    baseSummary
                }
                preferencesRepository.recordEpgSyncSuccess(
                    lastSyncMs = nowMs,
                    lastCheckMs = nowMs,
                    syncedUrl = primaryUrl,
                    etag = primaryEtag,
                    lastModified = primaryLastModified,
                    summary = summary
                )
                _epgSyncProgress.value = EpgSyncProgress(
                    isRunning = false,
                    statusMessage = summary,
                    sourcesProcessed = sourcesProcessed,
                    totalSources = urls.size,
                    matchedChannels = totalMatchedChannels.size,
                    programsImported = totalProgramsImported,
                    errorMessage = null
                )
                return@withContext EpgSyncResult(
                    success = true,
                    matchedChannels = totalMatchedChannels.size,
                    programsImported = totalProgramsImported,
                    summary = summary
                )
            } else if (primaryNotModified && sourceErrors.isEmpty()) {
                _epgSyncProgress.value = EpgSyncProgress()
                return@withContext EpgSyncResult(
                    success = true,
                    matchedChannels = 0,
                    programsImported = 0,
                    summary = settings.epgLastSummary,
                    notModified = true
                )
            } else {
                val errorSummary = if (sourceErrors.isNotEmpty()) {
                    "Sync failed: ${sourceErrors.first()}"
                } else {
                    "No matching channels found in EPG"
                }
                preferencesRepository.recordEpgSyncSummary(errorSummary)
                _epgSyncProgress.value = EpgSyncProgress(
                    isRunning = false,
                    statusMessage = errorSummary,
                    sourcesProcessed = sourcesProcessed,
                    totalSources = urls.size,
                    matchedChannels = 0,
                    programsImported = 0,
                    errorMessage = errorSummary
                )
                return@withContext EpgSyncResult(
                    success = false,
                    matchedChannels = 0,
                    programsImported = 0,
                    summary = errorSummary,
                    errorMessage = errorSummary
                )
            }
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                runCatching { preferencesRepository.recordEpgSyncSummary("EPG sync canceled") }
            }
            _epgSyncProgress.value = EpgSyncProgress(
                isRunning = false,
                statusMessage = "EPG sync canceled",
                sourcesProcessed = sourcesProcessed,
                totalSources = totalSourcesCount,
                matchedChannels = totalMatchedChannels.size,
                programsImported = totalProgramsImported,
                errorMessage = null
            )
            throw ce
        } finally {
            if (clearedFullCache || totalProgramsImported > 0) {
                _epgCacheVersion.value = _epgCacheVersion.value + 1L
            }
            epgSyncMutex.unlock()
        }
    }

    private suspend fun syncDirectXmltvUrl(epgUrl: String) {
        val urls = splitHttpUrls(epgUrl)
        if (urls.isEmpty()) return
        val targetChannels = channelDao.getEnabledChannels()
        if (targetChannels.isEmpty()) return

        val settings = preferencesRepository.epgSyncSettings.first()
        val nowMs = System.currentTimeMillis()
        val pruneBeforeMs = nowMs - 24L * 60L * 60L * 1000L
        var prunedExpired = false
        val clearedTvgIds = HashSet<String>()

        for ((index, url) in urls.withIndex()) {
            streamAndCommitXmltvSource(
                url = url,
                sourceLabel = sourceDisplayName(url),
                sourceIndex = index,
                totalSources = urls.size,
                targetChannels = targetChannels,
                timeOffsetMinutes = settings.epgTimeOffsetMinutes,
                nowMs = nowMs,
                ifNoneMatch = null,
                ifModifiedSince = null,
                onBatchReady = { batch ->
                    if (!prunedExpired) {
                        epgProgramDao.pruneExpiredPrograms(pruneBeforeMs)
                        prunedExpired = true
                    }
                    val unClearedIds = batch.asSequence()
                        .map { it.channelTvgId }
                        .filter { it !in clearedTvgIds }
                        .distinct()
                        .toList()
                    if (unClearedIds.isNotEmpty()) {
                        unClearedIds.chunked(200).forEach { chunk ->
                            epgProgramDao.deleteProgramsForChannels(chunk)
                        }
                        clearedTvgIds.addAll(unClearedIds)
                    }
                    epgProgramDao.insertPrograms(batch)
                }
            )
        }
        _epgCacheVersion.value = _epgCacheVersion.value + 1L
    }

    suspend fun clearEpgCache() = epgSyncMutex.withLock {
        withContext(Dispatchers.IO) {
            epgProgramDao.deleteAllPrograms()
            preferencesRepository.clearEpgSyncSummary()
            _epgSyncProgress.value = EpgSyncProgress()
            _epgCacheVersion.value = _epgCacheVersion.value + 1L
        }
    }

    fun resetEpgSyncProgressOnCancel() {
        _epgSyncProgress.value = _epgSyncProgress.value.copy(
            isRunning = false,
            statusMessage = "EPG sync canceled"
        )
    }

    private suspend fun discoverEpgSourceUrls(settings: EpgSyncSettings): List<String> {
        val seenLower = LinkedHashSet<String>()
        val result = ArrayList<String>()

        fun addFromRaw(raw: String) {
            for (url in splitHttpUrls(raw)) {
                if (seenLower.add(url.lowercase(Locale.ROOT))) {
                    result.add(url)
                }
            }
        }

        addFromRaw(settings.epgSourceUrl)
        if (settings.epgUseM3uHeaderUrls) {
            val enabledPlaylists = playlistDao.getAllPlaylists().filter { it.isEnabled }
            for (playlist in enabledPlaylists) {
                addFromRaw(playlist.epgUrl)
            }
        }
        return result
    }

    private fun splitHttpUrls(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return raw.split(',')
            .map { it.trim() }
            .filter {
                it.startsWith("http://", ignoreCase = true) ||
                    it.startsWith("https://", ignoreCase = true)
            }
    }

    private fun sourceDisplayName(url: String): String {
        val fileName = url.substringBefore('?').substringAfterLast('/').trim()
        return fileName.ifBlank { url.removePrefix("https://").removePrefix("http://").substringBefore('/') }
    }

    private suspend fun streamAndCommitXmltvSource(
        url: String,
        sourceLabel: String,
        sourceIndex: Int,
        totalSources: Int,
        targetChannels: List<ChannelEntity>,
        timeOffsetMinutes: Int,
        nowMs: Long,
        ifNoneMatch: String?,
        ifModifiedSince: String?,
        onBatchReady: suspend (List<EpgProgramEntity>) -> Unit
    ): SourceSyncOutcome {
        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", TELEVIZIO_USER_AGENT)
        if (!ifNoneMatch.isNullOrBlank()) {
            requestBuilder.header("If-None-Match", ifNoneMatch)
        }
        if (!ifModifiedSince.isNullOrBlank()) {
            requestBuilder.header("If-Modified-Since", ifModifiedSince)
        }

        val call = epgHttpClient.newCall(requestBuilder.build())
        val cancelRegistration = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                call.cancel()
            }
        }

        return try {
            call.execute().use { response ->
                if (response.code == 304) {
                    return@use SourceSyncOutcome.NotModified
                }
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code}")
                }
                val body = response.body ?: throw IllegalStateException("Empty EPG response body")
                val freshEtag = response.header("ETag").orEmpty().trim()
                val freshLastModified = response.header("Last-Modified").orEmpty().trim()
                _epgSyncProgress.value = _epgSyncProgress.value.copy(
                    statusMessage = "Parsing $sourceLabel (${sourceIndex + 1}/$totalSources)…"
                )
                val stats = XmltvParser.parseStreaming(
                    inputStream = body.byteStream(),
                    targetChannels = targetChannels,
                    timeOffsetMinutes = timeOffsetMinutes,
                    nowMs = nowMs,
                    batchSize = EPG_INSERT_BATCH_SIZE,
                    onBatch = onBatchReady
                )
                SourceSyncOutcome.Updated(
                    etag = freshEtag,
                    lastModified = freshLastModified,
                    programsEmitted = stats.programsEmitted
                )
            }
        } finally {
            cancelRegistration?.dispose()
        }
    }

    suspend fun togglePlaylistEnabled(playlist: PlaylistEntity) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        playlistDao.updatePlaylist(playlist.copy(isEnabled = !playlist.isEnabled))
        if (ChannelSyncKey.isSyncablePlaylistUrl(playlist.sourceUrl)) {
            val syncKey = ChannelSyncKey.playlistSyncKey(playlist.sourceUrl)
            if (syncKey.isNotBlank()) {
                syncRecordDao.upsert(
                    SyncRecordEntity(
                        entityType = SyncEntityType.PLAYLIST,
                        syncKey = syncKey,
                        updatedAtMs = now,
                        deleted = false
                    )
                )
                _localChangeEvents.tryEmit(LocalChangeType.PLAYLIST)
            }
        }
    }

    suspend fun deletePlaylist(playlist: PlaylistEntity) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val channels = channelDao.getChannelsByPlaylist(playlist.id)
        if (channels.isNotEmpty()) {
            channels.map { it.tvgId }.distinct().chunked(200).forEach { chunk ->
                epgProgramDao.deleteProgramsForChannels(chunk)
            }
            _epgCacheVersion.value = _epgCacheVersion.value + 1L
        }
        channelDao.deleteChannelsForPlaylist(playlist.id)
        playlistDao.deletePlaylist(playlist.id)

        if (ChannelSyncKey.isSyncablePlaylistUrl(playlist.sourceUrl) && !playlist.isBundled) {
            val syncKey = ChannelSyncKey.playlistSyncKey(playlist.sourceUrl)
            if (syncKey.isNotBlank()) {
                syncRecordDao.upsert(
                    SyncRecordEntity(
                        entityType = SyncEntityType.PLAYLIST,
                        syncKey = syncKey,
                        updatedAtMs = now,
                        deleted = true
                    )
                )
                _localChangeEvents.tryEmit(LocalChangeType.PLAYLIST)
            }
        }
    }

    suspend fun toggleFavorite(channel: ChannelEntity) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val newFavorite = !channel.isFavorite
        val syncKey = channel.syncKey.ifBlank { resolveChannelSyncKey(channel) }
        channelDao.setFavorite(channel.id, newFavorite)
        if (syncKey.isNotBlank()) {
            syncRecordDao.upsert(
                SyncRecordEntity(
                    entityType = SyncEntityType.FAVORITE,
                    syncKey = syncKey,
                    updatedAtMs = now,
                    deleted = !newFavorite
                )
            )
            _localChangeEvents.tryEmit(LocalChangeType.FAVORITE)
        }
    }

    suspend fun markWatched(channelId: Long) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        channelDao.updateLastWatched(channelId, now)
        val syncKey = getChannelSyncKey(channelId)
        if (syncKey.isNotBlank()) {
            _localChangeEvents.tryEmit(LocalChangeType.WATCH_HISTORY)
        }
    }

    suspend fun clearWatchHistory() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        channelDao.clearWatchHistory()
        syncRecordDao.upsert(
            SyncRecordEntity(
                entityType = SyncEntityType.HISTORY_CLEAR,
                syncKey = "global",
                updatedAtMs = now,
                deleted = false
            )
        )
        _localChangeEvents.tryEmit(LocalChangeType.WATCH_HISTORY)
    }

    suspend fun toggleReminder(channel: ChannelEntity, program: EpgProgramEntity, currentlySet: Boolean) =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val channelSyncKey = channel.syncKey.ifBlank { resolveChannelSyncKey(channel) }
            val reminderSyncKey = ChannelSyncKey.reminderSyncKey(
                channelSyncKey = channelSyncKey,
                startTimeMs = program.startTimeMs,
                programTitle = program.title
            )
            if (currentlySet) {
                reminderDao.deleteByProgramId(program.id)
                if (reminderSyncKey.isNotBlank()) {
                    reminderDao.deleteBySyncKey(reminderSyncKey)
                    syncRecordDao.upsert(
                        SyncRecordEntity(
                            entityType = SyncEntityType.REMINDER,
                            syncKey = reminderSyncKey,
                            updatedAtMs = now,
                            deleted = true
                        )
                    )
                    _localChangeEvents.tryEmit(LocalChangeType.REMINDER)
                }
            } else {
                reminderDao.deleteByProgramId(program.id)
                if (reminderSyncKey.isNotBlank()) {
                    reminderDao.deleteBySyncKey(reminderSyncKey)
                }
                reminderDao.insertReminder(
                    ReminderEntity(
                        programId = program.id,
                        channelId = channel.id,
                        channelName = channel.name,
                        programTitle = program.title,
                        startTimeMs = program.startTimeMs,
                        channelSyncKey = channelSyncKey,
                        reminderSyncKey = reminderSyncKey
                    )
                )
                if (reminderSyncKey.isNotBlank()) {
                    syncRecordDao.upsert(
                        SyncRecordEntity(
                            entityType = SyncEntityType.REMINDER,
                            syncKey = reminderSyncKey,
                            updatedAtMs = now,
                            deleted = false
                        )
                    )
                    _localChangeEvents.tryEmit(LocalChangeType.REMINDER)
                }
            }
        }

    suspend fun removeReminder(reminderId: Long) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val existing = reminderDao.getReminderById(reminderId)
        reminderDao.deleteById(reminderId)
        val reminderSyncKey = existing?.reminderSyncKey.orEmpty()
        if (reminderSyncKey.isNotBlank()) {
            syncRecordDao.upsert(
                SyncRecordEntity(
                    entityType = SyncEntityType.REMINDER,
                    syncKey = reminderSyncKey,
                    updatedAtMs = now,
                    deleted = true
                )
            )
            _localChangeEvents.tryEmit(LocalChangeType.REMINDER)
        }
    }

    suspend fun getChannelSyncKey(channelId: Long): String = withContext(Dispatchers.IO) {
        val channel = channelDao.getChannelById(channelId) ?: return@withContext ""
        resolveChannelSyncKey(channel)
    }

    suspend fun buildLocalSyncSnapshot(deviceId: String, nowMs: Long): SyncPayload =
        withContext(Dispatchers.IO) {
            ensureSyncMetadataInitialized()

            val allPlaylists = playlistDao.getAllPlaylists()
            val playlistsById = allPlaylists.associateBy { it.id }
            val syncablePlaylistIds = allPlaylists
                .filter { ChannelSyncKey.isSyncablePlaylistUrl(it.sourceUrl) }
                .map { it.id }
                .toSet()

            val allChannels = channelDao.getAllChannels()
            val channelsById = allChannels.associateBy { it.id }
            val syncableChannelsByKey = LinkedHashMap<String, ChannelEntity>()
            for (ch in allChannels) {
                if (ch.playlistId in syncablePlaylistIds && ch.syncKey.isNotBlank()) {
                    syncableChannelsByKey.putIfAbsent(ch.syncKey, ch)
                }
            }

            val allReminders = reminderDao.getAllReminders()
            val allSyncRecords = syncRecordDao.getAll()
            val syncRecordsByPair = allSyncRecords.associateBy { it.entityType to it.syncKey }

            val userPrefs = preferencesRepository.preferences.first()
            val epgSettings = preferencesRepository.epgSyncSettings.first()

            // 1. Playlists (syncable URLs + non-bundled deletion tombstones)
            val playlistItems = LinkedHashMap<String, SyncPlaylistItem>()
            for (playlist in allPlaylists) {
                if (!ChannelSyncKey.isSyncablePlaylistUrl(playlist.sourceUrl)) continue
                val syncKey = ChannelSyncKey.playlistSyncKey(playlist.sourceUrl)
                if (syncKey.isBlank()) continue
                val record = syncRecordsByPair[SyncEntityType.PLAYLIST to syncKey]
                val updatedAt = record?.updatedAtMs?.takeIf { it > 0L }
                    ?: playlist.lastUpdatedMs.takeIf { it > 0L }
                    ?: nowMs
                playlistItems[syncKey] = SyncPlaylistItem(
                    syncKey = syncKey,
                    sourceUrl = playlist.sourceUrl,
                    name = playlist.name,
                    epgUrl = playlist.epgUrl,
                    isEnabled = playlist.isEnabled,
                    isBundled = playlist.isBundled,
                    updatedAtMs = updatedAt,
                    deleted = false
                )
            }
            for (record in allSyncRecords) {
                if (record.entityType != SyncEntityType.PLAYLIST || !record.deleted) continue
                if (record.syncKey.isBlank() || playlistItems.containsKey(record.syncKey)) continue
                if (!ChannelSyncKey.isSyncablePlaylistUrl(record.syncKey)) continue
                if (record.syncKey.equals(StarterCatalog.DEFAULT_PLAYLIST_URL, ignoreCase = true)) continue
                playlistItems[record.syncKey] = SyncPlaylistItem(
                    syncKey = record.syncKey,
                    sourceUrl = record.syncKey,
                    name = "",
                    epgUrl = "",
                    isEnabled = false,
                    isBundled = false,
                    updatedAtMs = record.updatedAtMs,
                    deleted = true
                )
            }

            // 2. Favorites (active syncable channels + removal tombstones)
            val favoriteItems = LinkedHashMap<String, SyncFavoriteItem>()
            for (ch in allChannels) {
                if (!ch.isFavorite || ch.syncKey.isBlank() || ch.playlistId !in syncablePlaylistIds) continue
                val playlistUrl = playlistsById[ch.playlistId]?.sourceUrl.orEmpty()
                val record = syncRecordsByPair[SyncEntityType.FAVORITE to ch.syncKey]
                val updatedAt = record?.updatedAtMs?.takeIf { it > 0L } ?: nowMs
                favoriteItems[ch.syncKey] = SyncFavoriteItem(
                    syncKey = ch.syncKey,
                    isFavorite = true,
                    updatedAtMs = updatedAt,
                    playlistSourceUrl = playlistUrl,
                    tvgId = ch.tvgId,
                    channelName = ch.name
                )
            }
            for (record in allSyncRecords) {
                if (record.entityType != SyncEntityType.FAVORITE || !record.deleted) continue
                if (record.syncKey.isBlank() || favoriteItems.containsKey(record.syncKey)) continue
                val ch = syncableChannelsByKey[record.syncKey]
                val playlistUrl = ch?.let { playlistsById[it.playlistId]?.sourceUrl }.orEmpty()
                favoriteItems[record.syncKey] = SyncFavoriteItem(
                    syncKey = record.syncKey,
                    isFavorite = false,
                    updatedAtMs = record.updatedAtMs,
                    playlistSourceUrl = playlistUrl,
                    tvgId = ch?.tvgId.orEmpty(),
                    channelName = ch?.name.orEmpty()
                )
            }

            // 3. Watch History (top 50 syncable channels desc + global clear timestamp)
            val historyClearedAtMs = syncRecordsByPair[SyncEntityType.HISTORY_CLEAR to "global"]?.updatedAtMs ?: 0L
            val historyByKey = LinkedHashMap<String, SyncHistoryItem>()
            for (ch in allChannels) {
                if (ch.lastWatchedMs <= 0L || ch.syncKey.isBlank() || ch.playlistId !in syncablePlaylistIds) continue
                val existing = historyByKey[ch.syncKey]
                if (existing == null || ch.lastWatchedMs > existing.lastWatchedMs) {
                    historyByKey[ch.syncKey] = SyncHistoryItem(
                        syncKey = ch.syncKey,
                        lastWatchedMs = ch.lastWatchedMs,
                        playlistSourceUrl = playlistsById[ch.playlistId]?.sourceUrl.orEmpty(),
                        tvgId = ch.tvgId,
                        channelName = ch.name
                    )
                }
            }
            val watchHistory = historyByKey.values
                .sortedWith(compareByDescending<SyncHistoryItem> { it.lastWatchedMs }.thenBy { it.syncKey })
                .take(MAX_SYNCED_HISTORY_ITEMS)

            // 4. Reminders (active reminders with reminderSyncKey + deletion tombstones)
            val reminderItems = LinkedHashMap<String, SyncReminderItem>()
            for (rem in allReminders) {
                if (rem.reminderSyncKey.isBlank()) continue
                val ch = channelsById[rem.channelId]?.takeIf { it.playlistId in syncablePlaylistIds }
                    ?: syncableChannelsByKey[rem.channelSyncKey]
                val playlistUrl = ch?.let { playlistsById[it.playlistId]?.sourceUrl }.orEmpty()
                val record = syncRecordsByPair[SyncEntityType.REMINDER to rem.reminderSyncKey]
                val updatedAt = record?.updatedAtMs?.takeIf { it > 0L } ?: nowMs
                reminderItems[rem.reminderSyncKey] = SyncReminderItem(
                    reminderSyncKey = rem.reminderSyncKey,
                    channelSyncKey = rem.channelSyncKey,
                    channelName = rem.channelName,
                    programTitle = rem.programTitle,
                    startTimeMs = rem.startTimeMs,
                    updatedAtMs = updatedAt,
                    deleted = false,
                    playlistSourceUrl = playlistUrl,
                    tvgId = ch?.tvgId.orEmpty()
                )
            }
            for (record in allSyncRecords) {
                if (record.entityType != SyncEntityType.REMINDER || !record.deleted) continue
                if (record.syncKey.isBlank() || reminderItems.containsKey(record.syncKey)) continue
                reminderItems[record.syncKey] = SyncReminderItem(
                    reminderSyncKey = record.syncKey,
                    channelSyncKey = "",
                    channelName = "",
                    programTitle = "",
                    startTimeMs = record.updatedAtMs,
                    updatedAtMs = record.updatedAtMs,
                    deleted = true
                )
            }

            // 5. Preferences & EPG Settings
            val lastChFromId = if (userPrefs.lastChannelId > 0L) {
                channelsById[userPrefs.lastChannelId]?.takeIf { it.playlistId in syncablePlaylistIds }
            } else {
                null
            }
            val resolvedLastSyncKey = userPrefs.lastChannelSyncKey.ifBlank { lastChFromId?.syncKey.orEmpty() }
            val lastChannel = syncableChannelsByKey[resolvedLastSyncKey] ?: lastChFromId
            val lastChannelPlaylistUrl = lastChannel?.let { playlistsById[it.playlistId]?.sourceUrl }.orEmpty()

            val preferencesItem = SyncPreferencesItem(
                use24HourClock = userPrefs.use24HourClock,
                use24HourClockUpdatedAtMs = userPrefs.use24HourClockUpdatedAtMs,
                autoPlayLastChannel = userPrefs.autoPlayLastChannel,
                autoPlayLastChannelUpdatedAtMs = userPrefs.autoPlayLastChannelUpdatedAtMs,
                lastChannelSyncKey = resolvedLastSyncKey,
                lastChannelUpdatedAtMs = userPrefs.lastChannelUpdatedAtMs,
                lastChannelPlaylistUrl = lastChannelPlaylistUrl,
                lastChannelTvgId = lastChannel?.tvgId.orEmpty(),
                lastChannelName = lastChannel?.name.orEmpty()
            )

            val epgSettingsItem = SyncEpgSettingsItem(
                epgSourceUrl = epgSettings.epgSourceUrl,
                epgUseM3uHeaderUrls = epgSettings.epgUseM3uHeaderUrls,
                epgChannelScope = epgSettings.epgChannelScope,
                epgTimeOffsetMinutes = epgSettings.epgTimeOffsetMinutes,
                updatedAtMs = epgSettings.epgSettingsUpdatedAtMs
            )

            SyncPayload(
                schemaVersion = SYNC_SCHEMA_VERSION,
                deviceId = deviceId,
                updatedAtMs = nowMs,
                historyClearedAtMs = historyClearedAtMs,
                playlists = playlistItems.values.toList(),
                favorites = favoriteItems.values.toList(),
                watchHistory = watchHistory,
                reminders = reminderItems.values.toList(),
                preferences = preferencesItem,
                epgSettings = epgSettingsItem
            )
        }

    /**
     * Silently applies a merged [SyncPayload] to Room and DataStore without emitting
     * [_localChangeEvents] or preference-change events (preventing any sync feedback loop).
     */
    suspend fun applyMergedSyncPayload(merged: SyncPayload, nowMs: Long): SyncApplySummary =
        withContext(Dispatchers.IO) {
            ensureSyncMetadataInitialized()

            var playlistsAdded = 0
            var playlistsRemoved = 0
            var playlistsFailed = 0
            var favoritesUpdated = 0
            var historyUpdated = 0
            var remindersUpdated = 0
            var epgSettingsUpdated = false
            var epgCacheDirty = false

            // Step A: Playlists first
            val existingByKey = LinkedHashMap<String, PlaylistEntity>()
            for (playlist in playlistDao.getAllPlaylists()) {
                val key = ChannelSyncKey.playlistSyncKey(playlist.sourceUrl)
                if (key.isNotBlank()) {
                    existingByKey[key] = playlist
                }
            }

            for (item in merged.playlists) {
                val candidateUrl = item.sourceUrl.trim().ifBlank { item.syncKey.trim() }
                if (!ChannelSyncKey.isSyncablePlaylistUrl(candidateUrl)) continue
                val normalizedKey = ChannelSyncKey.playlistSyncKey(candidateUrl)
                if (normalizedKey.isBlank()) continue

                val existing = existingByKey[normalizedKey]
                val isBundledTarget = item.isBundled ||
                    existing?.isBundled == true ||
                    normalizedKey.equals(StarterCatalog.DEFAULT_PLAYLIST_URL, ignoreCase = true)

                if (item.deleted && !isBundledTarget) {
                    if (existing != null) {
                        val existingChannels = channelDao.getChannelsByPlaylist(existing.id)
                        if (existingChannels.isNotEmpty()) {
                            existingChannels.map { it.tvgId }.distinct().chunked(200).forEach { chunk ->
                                epgProgramDao.deleteProgramsForChannels(chunk)
                            }
                            epgCacheDirty = true
                        }
                        channelDao.deleteChannelsForPlaylist(existing.id)
                        playlistDao.deletePlaylist(existing.id)
                        existingByKey.remove(normalizedKey)
                        playlistsRemoved++
                    }
                    syncRecordDao.upsert(
                        SyncRecordEntity(
                            entityType = SyncEntityType.PLAYLIST,
                            syncKey = normalizedKey,
                            updatedAtMs = item.updatedAtMs,
                            deleted = true
                        )
                    )
                } else if (existing != null) {
                    val targetName = if (existing.isBundled || isBundledTarget) {
                        existing.name
                    } else {
                        item.name.trim().ifBlank { existing.name }
                    }
                    val targetEpgUrl = item.epgUrl.trim()
                    if (existing.isEnabled != item.isEnabled ||
                        existing.epgUrl != targetEpgUrl ||
                        existing.name != targetName
                    ) {
                        val updated = existing.copy(
                            name = targetName,
                            epgUrl = targetEpgUrl,
                            isEnabled = item.isEnabled
                        )
                        playlistDao.updatePlaylist(updated)
                        existingByKey[normalizedKey] = updated
                    }
                    syncRecordDao.upsert(
                        SyncRecordEntity(
                            entityType = SyncEntityType.PLAYLIST,
                            syncKey = normalizedKey,
                            updatedAtMs = item.updatedAtMs,
                            deleted = false
                        )
                    )
                } else if (!isBundledTarget) {
                    val resolvedName = item.name.trim().ifBlank {
                        candidateUrl.substringAfterLast('/').substringBefore('?').ifBlank { "Synced Playlist" }
                    }
                    val importResult = runCatching {
                        val existingCount = channelDao.countChannels()
                        val tempPlaylist = PlaylistEntity(
                            name = resolvedName,
                            sourceUrl = candidateUrl,
                            epgUrl = item.epgUrl.trim(),
                            channelCount = 0,
                            lastUpdatedMs = item.updatedAtMs.takeIf { it > 0L } ?: nowMs,
                            isEnabled = item.isEnabled,
                            isBundled = false
                        )
                        val newPlaylistId = playlistDao.insertPlaylist(tempPlaylist)
                        val parsed = try {
                            downloadAndParseM3u(
                                url = candidateUrl,
                                playlistId = newPlaylistId,
                                startingChannelNumber = existingCount + 1
                            )
                        } catch (e: Exception) {
                            playlistDao.deletePlaylist(newPlaylistId)
                            throw e
                        }
                        if (parsed.channels.isEmpty()) {
                            playlistDao.deletePlaylist(newPlaylistId)
                            throw IllegalArgumentException("Synced playlist returned zero playable channels")
                        }
                        insertChannelsInBatches(parsed.channels)
                        val finalPlaylist = tempPlaylist.copy(
                            id = newPlaylistId,
                            epgUrl = item.epgUrl.trim().ifBlank { parsed.detectedEpgUrl },
                            channelCount = parsed.channels.size,
                            lastUpdatedMs = item.updatedAtMs.takeIf { it > 0L } ?: nowMs
                        )
                        playlistDao.updatePlaylist(finalPlaylist)
                        finalPlaylist
                    }

                    importResult.onSuccess { imported ->
                        existingByKey[normalizedKey] = imported
                        playlistsAdded++
                        syncRecordDao.upsert(
                            SyncRecordEntity(
                                entityType = SyncEntityType.PLAYLIST,
                                syncKey = normalizedKey,
                                updatedAtMs = item.updatedAtMs,
                                deleted = false
                            )
                        )
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                        Log.w(TAG, "Failed to silently import synced playlist ${redactUrlForLog(candidateUrl)}", err)
                        playlistsFailed++
                    }
                }
            }

            if (epgCacheDirty) {
                _epgCacheVersion.value = _epgCacheVersion.value + 1L
            }

            // Step B: Two-Tier Channel Resolver
            val refreshedPlaylists = playlistDao.getAllPlaylists()
            val normalizedUrlByPlaylistId = HashMap<Long, String>(refreshedPlaylists.size)
            for (playlist in refreshedPlaylists) {
                val normUrl = ChannelSyncKey.playlistSyncKey(playlist.sourceUrl)
                if (normUrl.isNotBlank()) {
                    normalizedUrlByPlaylistId[playlist.id] = normUrl
                }
            }

            val allChannels = channelDao.getAllChannels()
            val channelBySyncKey = HashMap<String, ChannelEntity>(allChannels.size)
            val byPlaylistTvgName = HashMap<Triple<String, String, String>, MutableList<ChannelEntity>>()
            val byPlaylistTvg = HashMap<Pair<String, String>, MutableList<ChannelEntity>>()

            for (ch in allChannels) {
                val normUrl = normalizedUrlByPlaylistId[ch.playlistId] ?: continue
                if (ch.syncKey.isNotBlank()) {
                    channelBySyncKey.putIfAbsent(ch.syncKey, ch)
                }
                val normTvg = ch.tvgId.trim().lowercase(Locale.ROOT)
                val normName = ch.name.trim().lowercase(Locale.ROOT)
                if (normName.isNotBlank()) {
                    byPlaylistTvgName
                        .getOrPut(Triple(normUrl, normTvg, normName)) { ArrayList(2) }
                        .add(ch)
                }
                if (normTvg.isNotBlank()) {
                    byPlaylistTvg
                        .getOrPut(Pair(normUrl, normTvg)) { ArrayList(2) }
                        .add(ch)
                }
            }

            fun resolveChannel(
                syncKey: String,
                playlistSourceUrl: String,
                tvgId: String,
                channelName: String
            ): ChannelEntity? {
                if (syncKey.isNotBlank()) {
                    channelBySyncKey[syncKey]?.let { return it }
                }
                val normPlaylist = ChannelSyncKey.playlistSyncKey(playlistSourceUrl)
                if (normPlaylist.isBlank()) return null

                val normTvg = tvgId.trim().lowercase(Locale.ROOT)
                val normName = channelName.trim().lowercase(Locale.ROOT)
                if (normName.isNotBlank()) {
                    val exactNameMatches = byPlaylistTvgName[Triple(normPlaylist, normTvg, normName)]
                    if (exactNameMatches != null && exactNameMatches.size == 1) {
                        return exactNameMatches[0]
                    }
                }
                if (normTvg.isNotBlank()) {
                    val tvgMatches = byPlaylistTvg[Pair(normPlaylist, normTvg)]
                    if (tvgMatches != null && tvgMatches.size == 1) {
                        return tvgMatches[0]
                    }
                }
                return null
            }

            // Step C: Favorites
            val currentFavoriteStateById = HashMap<Long, Boolean>()
            for (fav in merged.favorites) {
                if (fav.syncKey.isBlank()) continue
                syncRecordDao.upsert(
                    SyncRecordEntity(
                        entityType = SyncEntityType.FAVORITE,
                        syncKey = fav.syncKey,
                        updatedAtMs = fav.updatedAtMs,
                        deleted = !fav.isFavorite
                    )
                )
                val resolved = resolveChannel(
                    syncKey = fav.syncKey,
                    playlistSourceUrl = fav.playlistSourceUrl,
                    tvgId = fav.tvgId,
                    channelName = fav.channelName
                ) ?: continue
                val currentFav = currentFavoriteStateById[resolved.id] ?: resolved.isFavorite
                if (currentFav != fav.isFavorite) {
                    channelDao.setFavorite(resolved.id, fav.isFavorite)
                    currentFavoriteStateById[resolved.id] = fav.isFavorite
                    favoritesUpdated++
                }
            }

            // Step D: Watch History
            val localClearedAt = syncRecordDao.getRecord(SyncEntityType.HISTORY_CLEAR, "global")?.updatedAtMs ?: 0L
            val currentWatchedById = HashMap<Long, Long>()
            if (merged.historyClearedAtMs > localClearedAt) {
                for (ch in allChannels) {
                    if (ch.syncKey.isNotBlank() &&
                        ch.playlistId in normalizedUrlByPlaylistId &&
                        ch.lastWatchedMs in 1L..merged.historyClearedAtMs
                    ) {
                        channelDao.updateLastWatched(ch.id, 0L)
                        currentWatchedById[ch.id] = 0L
                        historyUpdated++
                    }
                }
                syncRecordDao.upsert(
                    SyncRecordEntity(
                        entityType = SyncEntityType.HISTORY_CLEAR,
                        syncKey = "global",
                        updatedAtMs = merged.historyClearedAtMs,
                        deleted = false
                    )
                )
            }
            for (hist in merged.watchHistory) {
                if (hist.lastWatchedMs <= 0L) continue
                val resolved = resolveChannel(
                    syncKey = hist.syncKey,
                    playlistSourceUrl = hist.playlistSourceUrl,
                    tvgId = hist.tvgId,
                    channelName = hist.channelName
                ) ?: continue
                val currentWatched = currentWatchedById[resolved.id] ?: resolved.lastWatchedMs
                if (hist.lastWatchedMs > currentWatched) {
                    channelDao.updateLastWatched(resolved.id, hist.lastWatchedMs)
                    currentWatchedById[resolved.id] = hist.lastWatchedMs
                    historyUpdated++
                }
            }

            // Step E: Reminders
            val existingRemindersByKey = LinkedHashMap<String, ReminderEntity>()
            for (rem in reminderDao.getAllReminders()) {
                if (rem.reminderSyncKey.isNotBlank()) {
                    existingRemindersByKey[rem.reminderSyncKey] = rem
                }
            }
            val expiredReminderCutoffMs = nowMs - SyncMerger.EXPIRED_REMINDER_GRACE_MS
            for (rem in merged.reminders) {
                if (rem.reminderSyncKey.isBlank()) continue
                syncRecordDao.upsert(
                    SyncRecordEntity(
                        entityType = SyncEntityType.REMINDER,
                        syncKey = rem.reminderSyncKey,
                        updatedAtMs = rem.updatedAtMs,
                        deleted = rem.deleted
                    )
                )
                if (rem.deleted) {
                    if (existingRemindersByKey.remove(rem.reminderSyncKey) != null) {
                        reminderDao.deleteBySyncKey(rem.reminderSyncKey)
                        remindersUpdated++
                    }
                } else if (rem.startTimeMs >= expiredReminderCutoffMs &&
                    !existingRemindersByKey.containsKey(rem.reminderSyncKey)
                ) {
                    val resolvedChannel = resolveChannel(
                        syncKey = rem.channelSyncKey,
                        playlistSourceUrl = rem.playlistSourceUrl,
                        tvgId = rem.tvgId,
                        channelName = rem.channelName
                    )
                    val newReminder = ReminderEntity(
                        programId = 0L,
                        channelId = resolvedChannel?.id ?: 0L,
                        channelName = rem.channelName.ifBlank { resolvedChannel?.name.orEmpty() },
                        programTitle = rem.programTitle,
                        startTimeMs = rem.startTimeMs,
                        channelSyncKey = rem.channelSyncKey,
                        reminderSyncKey = rem.reminderSyncKey
                    )
                    reminderDao.insertReminder(newReminder)
                    existingRemindersByKey[rem.reminderSyncKey] = newReminder
                    remindersUpdated++
                }
            }
            reminderDao.pruneExpiredReminders(expiredReminderCutoffMs)

            // Step F: Preferences & EPG Settings
            val localPrefs = preferencesRepository.preferences.first()
            val mergedPrefs = merged.preferences
            val applyUse24 = mergedPrefs.use24HourClockUpdatedAtMs > localPrefs.use24HourClockUpdatedAtMs
            val applyAutoPlay = mergedPrefs.autoPlayLastChannelUpdatedAtMs > localPrefs.autoPlayLastChannelUpdatedAtMs
            val applyLastChannel = mergedPrefs.lastChannelUpdatedAtMs > localPrefs.lastChannelUpdatedAtMs

            if (applyUse24 || applyAutoPlay || applyLastChannel) {
                val resolvedLastChannelId = if (applyLastChannel && mergedPrefs.lastChannelSyncKey.isNotBlank()) {
                    resolveChannel(
                        syncKey = mergedPrefs.lastChannelSyncKey,
                        playlistSourceUrl = mergedPrefs.lastChannelPlaylistUrl,
                        tvgId = mergedPrefs.lastChannelTvgId,
                        channelName = mergedPrefs.lastChannelName
                    )?.id
                } else {
                    null
                }
                preferencesRepository.applySyncedPreferences(
                    use24HourClock = if (applyUse24) mergedPrefs.use24HourClock else null,
                    use24HourClockUpdatedAtMs = if (applyUse24) mergedPrefs.use24HourClockUpdatedAtMs else null,
                    autoPlayLastChannel = if (applyAutoPlay) mergedPrefs.autoPlayLastChannel else null,
                    autoPlayLastChannelUpdatedAtMs = if (applyAutoPlay) mergedPrefs.autoPlayLastChannelUpdatedAtMs else null,
                    lastChannelId = resolvedLastChannelId,
                    lastChannelSyncKey = if (applyLastChannel) mergedPrefs.lastChannelSyncKey else null,
                    lastChannelUpdatedAtMs = if (applyLastChannel) mergedPrefs.lastChannelUpdatedAtMs else null
                )
            }

            val localEpg = preferencesRepository.epgSyncSettings.first()
            val mergedEpg = merged.epgSettings
            if (mergedEpg.updatedAtMs > localEpg.epgSettingsUpdatedAtMs) {
                preferencesRepository.applySyncedEpgSettings(
                    sourceUrl = mergedEpg.epgSourceUrl,
                    useM3uHeaderUrls = mergedEpg.epgUseM3uHeaderUrls,
                    channelScope = mergedEpg.epgChannelScope,
                    timeOffsetMinutes = mergedEpg.epgTimeOffsetMinutes,
                    updatedAtMs = mergedEpg.updatedAtMs
                )
                epgSettingsUpdated = true
            }

            // Step G: Prune expired sync tombstones
            syncRecordDao.pruneDeletedOlderThan(nowMs - SyncMerger.TOMBSTONE_RETENTION_MS)

            SyncApplySummary(
                playlistsAdded = playlistsAdded,
                playlistsRemoved = playlistsRemoved,
                playlistsFailed = playlistsFailed,
                favoritesUpdated = favoritesUpdated,
                historyUpdated = historyUpdated,
                remindersUpdated = remindersUpdated,
                epgSettingsUpdated = epgSettingsUpdated
            )
        }

    private suspend fun resolveChannelSyncKey(channel: ChannelEntity): String {
        if (channel.syncKey.isNotBlank()) return channel.syncKey
        val playlist = playlistDao.getPlaylistById(channel.playlistId) ?: return ""
        val computed = ChannelSyncKey.channelSyncKey(playlist.sourceUrl, channel.streamUrl)
        if (computed.isNotBlank()) {
            channelDao.updateSyncKey(channel.id, computed)
        }
        return computed
    }

    private fun downloadAndParseM3u(
        url: String,
        playlistId: Long,
        startingChannelNumber: Int
    ): ParsedM3uPlaylist {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", TELEVIZIO_USER_AGENT)
            .build()

        return okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Failed to download M3U (HTTP ${response.code})")
            }
            val body = response.body ?: throw IllegalStateException("Empty M3U response body.")
            body.charStream().buffered().use { reader ->
                M3uParser.parse(
                    reader = reader,
                    playlistId = playlistId,
                    startingChannelNumber = startingChannelNumber,
                    playlistSourceUrl = url
                )
            }
        }
    }

    private suspend fun insertChannelsInBatches(channels: List<ChannelEntity>) {
        channels.chunked(CHANNEL_INSERT_BATCH_SIZE).forEach { batch ->
            channelDao.insertChannels(batch)
        }
    }

    private fun redactUrlForLog(url: String): String {
        return runCatching {
            val parsed = java.net.URI(url.trim())
            val scheme = parsed.scheme
            val host = parsed.host
            if (!scheme.isNullOrBlank() && !host.isNullOrBlank()) {
                val portPart = if (parsed.port > 0) ":${parsed.port}" else ""
                "$scheme://$host$portPart"
            } else {
                "<redacted-url>"
            }
        }.getOrDefault("<redacted-url>")
    }
}
