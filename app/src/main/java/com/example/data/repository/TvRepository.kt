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
                    Log.e(TAG, "EPG sync ran out of memory for $sourceUrl", oom)
                    sourceErrors += "Feed too large for device memory"
                    break
                } catch (e: Exception) {
                    Log.w(TAG, "EPG sync failed for $sourceUrl", e)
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
}
