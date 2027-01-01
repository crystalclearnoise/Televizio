package com.example.ui

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiCuratorTurn
import com.example.data.ai.AiCuratorUiState
import com.example.data.ai.AiRecommendationRepository
import com.example.data.ai.MoodPreset
import com.example.data.local.ChannelEntity
import com.example.data.local.EpgProgramEntity
import com.example.data.local.PlaylistEntity
import com.example.data.local.ReminderEntity
import com.example.data.preferences.EpgSyncSettings
import com.example.data.preferences.UserPreferences
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.EpgSyncProgress
import com.example.data.repository.LocalChangeType
import com.example.data.repository.TvRepository
import com.example.data.sync.ChannelSyncKey
import com.example.data.sync.DeviceAuthSession
import com.example.data.sync.DevicePollResult
import com.example.data.sync.DriveAuthManager
import com.example.data.sync.DriveSyncRepository
import androidx.media3.exoplayer.ExoPlayer
import com.example.player.AudioTrackOption
import com.example.player.LiveTvPlayerController
import com.example.player.MiniPlayerState
import com.example.player.PlayerPlaybackState
import com.example.player.SubtitleTrackOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AppTab(val label: String) {
    LIVE("Live TV"),
    GUIDE("TV Guide"),
    AI("AI Guide"),
    SETTINGS("Settings")
}

enum class LiveNavDepth {
    RAIL,
    CATEGORIES,
    CHANNELS
}

data class ProgramSelection(
    val channel: ChannelEntity,
    val program: EpgProgramEntity
)

data class DriveSyncUiState(
    val isConfigured: Boolean = false,
    val isConnected: Boolean = false,
    val isSyncing: Boolean = false,
    val autoSyncEnabled: Boolean = true,
    val lastSyncMs: Long = 0L,
    val lastError: String? = null,
    val lastSummary: String = "",
    val isStartingPairing: Boolean = false,
    val pairingSession: DeviceAuthSession? = null,
    val pairingError: String? = null
)

private data class DrivePairingUiState(
    val isStartingPairing: Boolean = false,
    val pairingSession: DeviceAuthSession? = null,
    val pairingError: String? = null
)

class LumaTvViewModel(
    private val tvRepository: TvRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val aiRepository: AiRecommendationRepository,
    private val driveAuthManager: DriveAuthManager,
    private val driveSyncRepository: DriveSyncRepository,
    val playerController: LiveTvPlayerController
) : ViewModel() {

    val isLiveGeminiEnabled: Boolean = aiRepository.isLiveGeminiEnabled

    private val _selectedTab = MutableStateFlow(AppTab.LIVE)
    val selectedTab: StateFlow<AppTab> = _selectedTab.asStateFlow()

    private val _selectedCategory = MutableStateFlow("All")
    val selectedCategory: StateFlow<String> = _selectedCategory.asStateFlow()

    private val _liveNavDepth = MutableStateFlow(LiveNavDepth.RAIL)
    val liveNavDepth: StateFlow<LiveNavDepth> = _liveNavDepth.asStateFlow()

    private val _isLivePreviewActive = MutableStateFlow(false)
    val isLivePreviewActive: StateFlow<Boolean> = _isLivePreviewActive.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _activeChannelId = MutableStateFlow<Long?>(null)
    val activeChannelId: StateFlow<Long?> = _activeChannelId.asStateFlow()
    private val _isFullscreenPlayer = MutableStateFlow(false)
    val isFullscreenPlayer: StateFlow<Boolean> = _isFullscreenPlayer.asStateFlow()

    private val _pinnedChannel = MutableStateFlow<ChannelEntity?>(null)
    val pinnedChannel: StateFlow<ChannelEntity?> = _pinnedChannel.asStateFlow()

    private val _isFullscreenOsdVisible = MutableStateFlow(false)
    val isFullscreenOsdVisible: StateFlow<Boolean> = _isFullscreenOsdVisible.asStateFlow()

    private val _selectedProgramDetail = MutableStateFlow<ProgramSelection?>(null)
    val selectedProgramDetail: StateFlow<ProgramSelection?> = _selectedProgramDetail.asStateFlow()

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    private val _sleepTimerMinutesRemaining = MutableStateFlow<Int?>(null)
    val sleepTimerMinutesRemaining: StateFlow<Int?> = _sleepTimerMinutesRemaining.asStateFlow()
    private var sleepTimerJob: Job? = null
    private var previewInfoDebounceJob: Job? = null
    private var previewDebounceJob: Job? = null
    private var epgSyncJob: Job? = null
    private var drivePairingJob: Job? = null
    private var drivePushDebounceJob: Job? = null
    private var driveSyncJob: Job? = null
    private var lastDriveResumeCheckMs: Long = 0L

    private val _drivePairingState = MutableStateFlow(DrivePairingUiState())

    private val _nowMs = MutableStateFlow(System.currentTimeMillis())
    val nowMs: StateFlow<Long> = _nowMs.asStateFlow()

    // AI Curator State
    private val _selectedMood = MutableStateFlow<MoodPreset?>(null)
    val selectedMood: StateFlow<MoodPreset?> = _selectedMood.asStateFlow()

    private val _aiTurns = MutableStateFlow<List<AiCuratorTurn>>(emptyList())
    val aiTurns: StateFlow<List<AiCuratorTurn>> = _aiTurns.asStateFlow()

    private val _aiUiState = MutableStateFlow<AiCuratorUiState>(AiCuratorUiState.Idle)
    val aiUiState: StateFlow<AiCuratorUiState> = _aiUiState.asStateFlow()

    private val _aiPendingQuery = MutableStateFlow<String?>(null)
    val aiPendingQuery: StateFlow<String?> = _aiPendingQuery.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    val playbackState: StateFlow<PlayerPlaybackState> = playerController.playbackState
    val miniPlayerState: StateFlow<MiniPlayerState> = playerController.miniPlayerState
    val miniExoPlayer: StateFlow<ExoPlayer?> = playerController.miniExoPlayer
    val epgSyncProgress: StateFlow<EpgSyncProgress> = tvRepository.epgSyncProgress

    val userPreferences: StateFlow<UserPreferences> = preferencesRepository.preferences.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = UserPreferences()
    )

    val driveSyncUiState: StateFlow<DriveSyncUiState> = combine(
        driveAuthManager.isConnected,
        driveSyncRepository.syncStatus,
        userPreferences,
        _drivePairingState
    ) { isConnected, syncStatus, prefs, pairing ->
        DriveSyncUiState(
            isConfigured = driveAuthManager.isConfigured(),
            isConnected = isConnected,
            isSyncing = syncStatus.isSyncing,
            autoSyncEnabled = prefs.autoSyncEnabled,
            lastSyncMs = prefs.lastSyncMs,
            lastError = prefs.lastSyncError,
            lastSummary = syncStatus.lastSummary,
            isStartingPairing = pairing.isStartingPairing,
            pairingSession = pairing.pairingSession,
            pairingError = pairing.pairingError
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DriveSyncUiState(
            isConfigured = driveAuthManager.isConfigured(),
            isConnected = driveAuthManager.isConnected.value
        )
    )

    val epgSyncSettings: StateFlow<EpgSyncSettings> = preferencesRepository.epgSyncSettings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = EpgSyncSettings()
    )

    val playlists: StateFlow<List<PlaylistEntity>> = tvRepository.playlists.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    val allChannels: StateFlow<List<ChannelEntity>> = tvRepository.channels.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Lazily,
        initialValue = emptyList()
    )

    private val epgWindowHourBucket: StateFlow<Long> = _nowMs
        .map { it / 3_600_000L }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(60_000),
            initialValue = System.currentTimeMillis() / 3_600_000L
        )

    // Tight 5-hour live EPG window ([now - 1h, now + 4h]) strictly for Live TV current/next program badges.
    // Much smaller SQLite read and memory footprint than the 30-hour TV Guide timeline.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val liveEpgPrograms: StateFlow<List<EpgProgramEntity>> = combine(
        tvRepository.epgCacheVersion,
        epgWindowHourBucket
    ) { _, _ ->
        System.currentTimeMillis()
    }.mapLatest { anchorMs ->
        val fromMs = anchorMs - 1L * 60L * 60L * 1000L
        val toMs = anchorMs + 4L * 60L * 60L * 1000L
        tvRepository.getProgramsInWindow(fromMs, toMs)
    }.flowOn(Dispatchers.IO).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(60_000),
        initialValue = emptyList()
    )

    private val liveProgramsByTvgId: StateFlow<Map<String, List<EpgProgramEntity>>> = liveEpgPrograms
        .map { programs -> programs.groupBy { it.channelTvgId } }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(60_000),
            initialValue = emptyMap()
        )

    // Bounded 30-hour EPG window ([now - 2h, now + 28h]) loaded lazily ONLY when TV Guide or Fullscreen
    // Player is subscribed — never queried during cold startup on Live TV.
    @OptIn(ExperimentalCoroutinesApi::class)
    val allPrograms: StateFlow<List<EpgProgramEntity>> = combine(
        tvRepository.epgCacheVersion,
        epgWindowHourBucket
    ) { _, _ ->
        System.currentTimeMillis()
    }.mapLatest { anchorMs ->
        val fromMs = anchorMs - 2L * 60L * 60L * 1000L
        val toMs = anchorMs + 28L * 60L * 60L * 1000L
        tvRepository.getProgramsInWindow(fromMs, toMs)
    }.flowOn(Dispatchers.IO).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(30_000),
        initialValue = emptyList()
    )

    val reminders: StateFlow<List<ReminderEntity>> = tvRepository.reminders.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(60_000),
        initialValue = emptyList()
    )

    // Single-pass pre-indexed category map computed off the main thread for O(1) category switching.
    private val channelsByCategory: StateFlow<Map<String, List<ChannelEntity>>> = allChannels
        .map { channels ->
            val favorites = ArrayList<ChannelEntity>()
            val recent = ArrayList<ChannelEntity>()
            val byGroup = HashMap<String, MutableList<ChannelEntity>>(64)
            for (ch in channels) {
                if (ch.isFavorite) favorites.add(ch)
                if (ch.lastWatchedMs > 0L) recent.add(ch)
                byGroup.getOrPut(ch.groupTitle) { ArrayList() }.add(ch)
            }
            recent.sortByDescending { it.lastWatchedMs }
            buildMap(byGroup.size + 3) {
                put("All", channels)
                put("Favorites", favorites)
                put("Recent", recent)
                putAll(byGroup)
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Lazily,
            initialValue = emptyMap()
        )

    val categories: StateFlow<List<String>> = channelsByCategory.map { indexed ->
        val groups = indexed.keys
            .filter { it != "All" && it != "Favorites" && it != "Recent" }
            .sorted()
        buildList(groups.size + 3) {
            add("All")
            add("Favorites")
            add("Recent")
            addAll(groups)
        }
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.Lazily,
        initialValue = listOf("All", "Favorites", "Recent")
    )

    val categoryCounts: StateFlow<Map<String, Int>> = channelsByCategory.map { indexed ->
        indexed.mapValues { (_, list) -> list.size }
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.Lazily,
        initialValue = emptyMap()
    )

    val programsByTvgId: StateFlow<Map<String, List<EpgProgramEntity>>> = allPrograms
        .map { programs -> programs.groupBy { it.channelTvgId } }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(30_000),
            initialValue = emptyMap()
        )

    val currentProgramByTvgId: StateFlow<Map<String, EpgProgramEntity>> =
        combine(liveProgramsByTvgId, _nowMs) { grouped, now ->
            grouped.mapNotNull { (tvgId, list) ->
                val active = list.firstOrNull { now in it.startTimeMs until it.endTimeMs }
                    ?: list.firstOrNull { it.endTimeMs > now }
                active?.let { tvgId to it }
            }.toMap()
        }.flowOn(Dispatchers.Default).stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(60_000),
            initialValue = emptyMap()
        )

    val nextProgramByTvgId: StateFlow<Map<String, EpgProgramEntity>> =
        combine(liveProgramsByTvgId, currentProgramByTvgId, _nowMs) { grouped, currentMap, now ->
            grouped.mapNotNull { (tvgId, list) ->
                val current = currentMap[tvgId]
                val next = if (current != null) {
                    list.firstOrNull { it.startTimeMs >= current.endTimeMs && it.id != current.id }
                        ?: list.firstOrNull { it.startTimeMs > current.startTimeMs && it.id != current.id }
                } else {
                    list.firstOrNull { it.startTimeMs > now }
                }
                next?.let { tvgId to it }
            }.toMap()
        }.flowOn(Dispatchers.Default).stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(60_000),
            initialValue = emptyMap()
        )

    val filteredChannels: StateFlow<List<ChannelEntity>> = combine(
        channelsByCategory,
        _selectedCategory,
        _searchQuery
    ) { byCategory, category, query ->
        val bucket = byCategory[category].orEmpty()
        val q = query.trim()
        if (q.isEmpty()) {
            bucket
        } else {
            val currentShows = currentProgramByTvgId.value
            bucket.filter { ch ->
                val show = currentShows[ch.tvgId]
                ch.name.contains(q, ignoreCase = true) ||
                    ch.groupTitle.contains(q, ignoreCase = true) ||
                    ch.number.toString().contains(q) ||
                    (show?.title?.contains(q, ignoreCase = true) == true) ||
                    (show?.description?.contains(q, ignoreCase = true) == true)
            }
        }
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(60_000),
        initialValue = emptyList()
    )

    private val channelsById: StateFlow<Map<Long, ChannelEntity>> = allChannels
        .map { list -> list.associateBy { it.id } }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Lazily,
            initialValue = emptyMap()
        )

    val activeChannel: StateFlow<ChannelEntity?> = combine(
        channelsById,
        allChannels,
        _activeChannelId
    ) { byId, channels, activeId ->
        activeId?.let { byId[it] } ?: channels.firstOrNull()
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(60_000),
        initialValue = null
    )

    init {
        viewModelScope.launch {
            _isImporting.value = true
            try {
                val syncedCount = tvRepository.ensureSeeded()
                if (syncedCount != null && syncedCount > 0) {
                    _snackbarMessages.tryEmit("Loaded $syncedCount channels from IPTV-org Global")
                }
            } catch (e: Exception) {
                Log.e("LumaTvViewModel", "Failed to load default IPTV-org playlist", e)
                _snackbarMessages.tryEmit("Unable to load IPTV-org playlist. Refresh it in Settings once online.")
            } finally {
                _isImporting.value = false
            }

            // Quietly sync with Google Drive right after initial seeding settles
            launch {
                if (driveAuthManager.isConnected.value &&
                    preferencesRepository.preferences.first().autoSyncEnabled
                ) {
                    lastDriveResumeCheckMs = System.currentTimeMillis()
                    try {
                        driveSyncRepository.syncNow(manual = false)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        Log.w("LumaTvViewModel", "Startup quiet Drive sync failed", e)
                    }
                }
            }

            // Quietly check for newer XMLTV EPG guide ~6s after initial startup settles
            launch {
                delay(6_000L)
                checkEpgUpdatesQuietly()
            }
        }

        // Debounced background push when local Room or syncable preferences change
        viewModelScope.launch {
            tvRepository.localChangeEvents.collect { changeType ->
                val delayMs = if (changeType == LocalChangeType.WATCH_HISTORY) {
                    DRIVE_PUSH_HISTORY_DEBOUNCE_MS
                } else {
                    DRIVE_PUSH_DEFAULT_DEBOUNCE_MS
                }
                scheduleDebouncedDrivePush(delayMs)
            }
        }
        viewModelScope.launch {
            preferencesRepository.syncPreferenceChanges.collect {
                scheduleDebouncedDrivePush(DRIVE_PUSH_DEFAULT_DEBOUNCE_MS)
            }
        }

        // Keep pinnedChannel cleared whenever the mini-player is stopped externally (e.g. app onStop pause)
        viewModelScope.launch {
            playerController.miniExoPlayer.collect { player ->
                if (player == null && _pinnedChannel.value != null) {
                    _pinnedChannel.value = null
                }
            }
        }

        // Update wall clock every 60s so EPG progress bars and live needle stay accurate with low CPU overhead.
        viewModelScope.launch {
            while (true) {
                delay(60_000L)
                _nowMs.value = System.currentTimeMillis()
            }
        }
    }

    fun selectTab(tab: AppTab) {
        _selectedTab.value = tab
        if (tab != AppTab.LIVE && !_isFullscreenPlayer.value) {
            previewInfoDebounceJob?.cancel()
            previewDebounceJob?.cancel()
            _liveNavDepth.value = LiveNavDepth.RAIL
            _isLivePreviewActive.value = false
            playerController.stopPreview()
        }
    }

    fun selectCategory(category: String) {
        if (_selectedCategory.value != category) {
            _selectedCategory.value = category
            _searchQuery.value = ""
        }
    }

    fun enterLiveCategories() {
        _selectedTab.value = AppTab.LIVE
        _liveNavDepth.value = LiveNavDepth.CATEGORIES
    }

    fun enterLiveChannels(category: String = _selectedCategory.value) {
        _selectedTab.value = AppTab.LIVE
        if (_selectedCategory.value != category) {
            _selectedCategory.value = category
            _searchQuery.value = ""
        }
        _liveNavDepth.value = LiveNavDepth.CHANNELS
        _isLivePreviewActive.value = true
        val matching = channelsByCategory.value[category].orEmpty()
        val targetChannel = matching.firstOrNull { it.id == _activeChannelId.value } ?: matching.firstOrNull()
        if (targetChannel != null) {
            previewChannelInBackground(targetChannel, immediate = true)
        }
    }

    fun stepBackLiveDepth() {
        when (_liveNavDepth.value) {
            LiveNavDepth.CHANNELS -> {
                // Keep isLivePreviewActive = true and keep the active preview playing seamlessly
                _liveNavDepth.value = LiveNavDepth.CATEGORIES
            }
            LiveNavDepth.CATEGORIES -> {
                previewInfoDebounceJob?.cancel()
                previewDebounceJob?.cancel()
                _liveNavDepth.value = LiveNavDepth.RAIL
                _isLivePreviewActive.value = false
                if (!_isFullscreenPlayer.value) {
                    playerController.stopPreview()
                }
            }
            LiveNavDepth.RAIL -> Unit
        }
    }

    fun returnToLiveRail() {
        previewInfoDebounceJob?.cancel()
        previewDebounceJob?.cancel()
        _liveNavDepth.value = LiveNavDepth.RAIL
        _isLivePreviewActive.value = false
        if (!_isFullscreenPlayer.value) {
            playerController.stopPreview()
        }
    }

    fun previewChannelInBackground(channel: ChannelEntity, immediate: Boolean = false) {
        previewInfoDebounceJob?.cancel()
        previewDebounceJob?.cancel()
        _isLivePreviewActive.value = true
        if (channel.id == _pinnedChannel.value?.id) {
            _activeChannelId.value = channel.id
            playerController.stopPreview()
            return
        }
        if (immediate) {
            _activeChannelId.value = channel.id
            playerController.playChannel(channel)
        } else {
            // Debounce right-panel channel selection slightly and stream tuning by 650ms so rapid
            // Up/Down D-pad scrolling across hundreds of channels stays silky-smooth on Google TV.
            previewInfoDebounceJob = viewModelScope.launch {
                delay(220L)
                _activeChannelId.value = channel.id
            }
            previewDebounceJob = viewModelScope.launch {
                delay(700L)
                _activeChannelId.value = channel.id
                playerController.playChannel(channel)
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun tuneChannel(channel: ChannelEntity, openFullscreen: Boolean = true) {
        previewInfoDebounceJob?.cancel()
        previewDebounceJob?.cancel()
        if (openFullscreen && channel.id == _pinnedChannel.value?.id) {
            closePinnedMini()
        }
        _activeChannelId.value = channel.id
        if (openFullscreen) {
            _isFullscreenPlayer.value = true
        }
        playerController.playChannel(channel)
        viewModelScope.launch {
            tvRepository.markWatched(channel.id)
            val resolvedSyncKey = channel.syncKey.ifBlank { tvRepository.getChannelSyncKey(channel.id) }
            preferencesRepository.setLastChannel(channel.id, resolvedSyncKey)
        }
    }

    fun closeFullscreenPlayer() {
        _isFullscreenOsdVisible.value = false
        _isFullscreenPlayer.value = false
        if (_selectedTab.value == AppTab.LIVE) {
            _liveNavDepth.value = LiveNavDepth.CHANNELS
            _isLivePreviewActive.value = true
        } else {
            _isLivePreviewActive.value = false
            playerController.stopPreview()
        }
    }

    fun setFullscreenOsdVisible(visible: Boolean) {
        _isFullscreenOsdVisible.value = visible
    }

    fun pinCurrentChannelToMiniAndOpenMenu() {
        val channel = activeChannel.value ?: return
        if (channel.streamUrl.isBlank()) return
        previewInfoDebounceJob?.cancel()
        previewDebounceJob?.cancel()
        playerController.playMiniChannel(channel)
        _pinnedChannel.value = channel
        playerController.stopPreview()
        _isFullscreenOsdVisible.value = false
        _isFullscreenPlayer.value = false
        _selectedTab.value = AppTab.LIVE
        _liveNavDepth.value = LiveNavDepth.CHANNELS
        _isLivePreviewActive.value = true
    }

    fun returnToPinnedChannel() {
        val pinned = _pinnedChannel.value ?: return
        closePinnedMini()
        tuneChannel(pinned, openFullscreen = true)
    }

    fun swapFullscreenAndPinned() {
        val current = activeChannel.value ?: return
        val pinned = _pinnedChannel.value ?: return
        if (current.id == pinned.id) {
            closePinnedMini()
            return
        }
        if (current.streamUrl.isBlank()) {
            closePinnedMini()
            tuneChannel(pinned, openFullscreen = true)
            return
        }
        playerController.playMiniChannel(current)
        _pinnedChannel.value = current
        tuneChannel(pinned, openFullscreen = true)
    }

    fun closePinnedMini() {
        _pinnedChannel.value = null
        playerController.stopMiniPlayer()
    }

    fun zapNextChannel() {
        val list = filteredChannels.value.ifEmpty { allChannels.value }
        if (list.isEmpty()) return
        val currentIdx = list.indexOfFirst { it.id == activeChannel.value?.id }
        val next = list[(currentIdx + 1) % list.size]
        tuneChannel(next, openFullscreen = _isFullscreenPlayer.value)
    }

    fun zapPreviousChannel() {
        val list = filteredChannels.value.ifEmpty { allChannels.value }
        if (list.isEmpty()) return
        val currentIdx = list.indexOfFirst { it.id == activeChannel.value?.id }
        val prevIdx = if (currentIdx <= 0) list.lastIndex else currentIdx - 1
        tuneChannel(list[prevIdx], openFullscreen = _isFullscreenPlayer.value)
    }

    fun selectAudioTrack(option: AudioTrackOption) {
        playerController.selectAudioTrack(option)
        _snackbarMessages.tryEmit("Audio: ${option.label}")
    }

    fun selectSubtitleTrack(option: SubtitleTrackOption?) {
        playerController.selectSubtitleTrack(option)
        val label = option?.label ?: "Off"
        _snackbarMessages.tryEmit("Subtitles: $label")
    }

    fun toggleFavorite(channel: ChannelEntity) {
        viewModelScope.launch {
            tvRepository.toggleFavorite(channel)
            val msg = if (channel.isFavorite) "Removed ${channel.name} from Favorites" else "Added ${channel.name} to Favorites"
            _snackbarMessages.tryEmit(msg)
        }
    }

    fun openProgramDetails(channel: ChannelEntity, program: EpgProgramEntity) {
        _selectedProgramDetail.value = ProgramSelection(channel, program)
    }

    fun dismissProgramDetails() {
        _selectedProgramDetail.value = null
    }

    fun toggleReminder(channel: ChannelEntity, program: EpgProgramEntity) {
        viewModelScope.launch {
            val channelSyncKey = channel.syncKey.ifBlank { tvRepository.getChannelSyncKey(channel.id) }
            val remKey = ChannelSyncKey.reminderSyncKey(
                channelSyncKey = channelSyncKey,
                startTimeMs = program.startTimeMs,
                programTitle = program.title
            )
            val exists = reminders.value.any {
                (program.id != 0L && it.programId == program.id) ||
                    (remKey.isNotBlank() && it.reminderSyncKey == remKey)
            }
            tvRepository.toggleReminder(channel, program, exists)
            val msg = if (exists) "Reminder removed for ${program.title}" else "Reminder set for ${program.title}"
            _snackbarMessages.tryEmit(msg)
        }
    }

    fun removeReminder(reminderId: Long) {
        viewModelScope.launch {
            tvRepository.removeReminder(reminderId)
            _snackbarMessages.tryEmit("Reminder removed")
        }
    }

    fun askAiSimilarToProgram(channel: ChannelEntity, program: EpgProgramEntity) {
        _selectedProgramDetail.value = null
        _isFullscreenOsdVisible.value = false
        _isFullscreenPlayer.value = false
        _liveNavDepth.value = LiveNavDepth.RAIL
        _isLivePreviewActive.value = false
        playerController.stopPreview()
        _selectedTab.value = AppTab.AI
        askAiCurator(
            question = "Recommend live channels similar to \"${program.title}\" (${program.category}) on ${channel.name}",
            moodOverride = null
        )
    }

    fun selectMood(mood: MoodPreset?) {
        _selectedMood.value = if (_selectedMood.value?.id == mood?.id) null else mood
    }

    fun askAiCurator(question: String, moodOverride: MoodPreset? = _selectedMood.value) {
        if (_aiUiState.value is AiCuratorUiState.Loading) return
        val mood = moodOverride
        val displayPrompt = question.trim().ifBlank { mood?.label ?: "Live channel recommendation" }
        viewModelScope.launch {
            _aiPendingQuery.value = displayPrompt
            _aiUiState.value = AiCuratorUiState.Loading
            try {
                val turn = aiRepository.recommendChannels(
                    userQuestion = question,
                    selectedMood = mood,
                    availableChannels = allChannels.value,
                    currentProgramsByTvgId = currentProgramByTvgId.value
                )
                _aiTurns.update { listOf(turn) + it }
                _aiPendingQuery.value = null
                _aiUiState.value = AiCuratorUiState.Idle
            } catch (e: TimeoutCancellationException) {
                Log.e("LumaTvViewModel", "AI recommendation timed out after fallback attempt", e)
                _aiPendingQuery.value = null
                _aiUiState.value = AiCuratorUiState.Error(
                    "AI recommendation timed out. Please try again."
                )
            } catch (e: CancellationException) {
                _aiPendingQuery.value = null
                throw e
            } catch (e: Exception) {
                Log.e("LumaTvViewModel", "AI recommendation failed", e)
                _aiPendingQuery.value = null
                _aiUiState.value = AiCuratorUiState.Error(
                    e.localizedMessage ?: "Unable to generate channel recommendations right now."
                )
            }
        }
    }

    fun clearAiConversation() {
        _aiTurns.value = emptyList()
        _selectedMood.value = null
        _aiPendingQuery.value = null
        _aiUiState.value = AiCuratorUiState.Idle
    }

    fun importM3uUrl(name: String, url: String, epgUrl: String) {
        viewModelScope.launch {
            _isImporting.value = true
            try {
                val result = tvRepository.importM3uFromUrl(name, url, epgUrl)
                _snackbarMessages.tryEmit("Imported ${result.importedChannels} channels from ${result.playlistName}")
            } catch (e: Exception) {
                _snackbarMessages.tryEmit(e.localizedMessage ?: "Failed to import M3U playlist.")
            } finally {
                _isImporting.value = false
            }
        }
    }

    fun importM3uPaste(name: String, rawM3u: String) {
        viewModelScope.launch {
            _isImporting.value = true
            try {
                val result = tvRepository.importM3uFromRawText(name, rawM3u)
                _snackbarMessages.tryEmit("Added ${result.importedChannels} channels to ${result.playlistName}")
            } catch (e: Exception) {
                _snackbarMessages.tryEmit(e.localizedMessage ?: "Could not parse M3U text.")
            } finally {
                _isImporting.value = false
            }
        }
    }

    fun importM3uFile(contentResolver: ContentResolver, uri: Uri, name: String) {
        viewModelScope.launch {
            _isImporting.value = true
            try {
                val result = tvRepository.importM3uFromUri(contentResolver, uri, name)
                _snackbarMessages.tryEmit("Imported ${result.importedChannels} channels from file")
            } catch (e: Exception) {
                _snackbarMessages.tryEmit(e.localizedMessage ?: "Failed to read M3U file.")
            } finally {
                _isImporting.value = false
            }
        }
    }

    fun setEpgSourceUrl(url: String) {
        viewModelScope.launch { preferencesRepository.setEpgSourceUrl(url) }
    }

    fun setEpgUseM3uHeaderUrls(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setEpgUseM3uHeaderUrls(enabled) }
    }

    fun setEpgChannelScope(scope: String) {
        viewModelScope.launch { preferencesRepository.setEpgChannelScope(scope) }
    }

    fun setEpgTimeOffsetMinutes(offsetMinutes: Int) {
        viewModelScope.launch { preferencesRepository.setEpgTimeOffsetMinutes(offsetMinutes) }
    }

    fun checkEpgUpdatesQuietly() {
        if (epgSyncJob?.isActive == true || epgSyncProgress.value.isRunning) return
        epgSyncJob = viewModelScope.launch {
            try {
                tvRepository.syncEpg(force = false)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w("LumaTvViewModel", "Quiet EPG update check failed", e)
            }
        }
    }

    fun syncEpgNow() {
        if (epgSyncJob?.isActive == true || epgSyncProgress.value.isRunning) return
        epgSyncJob = viewModelScope.launch {
            try {
                val result = tvRepository.syncEpg(force = true)
                if (result.summary.isNotBlank()) {
                    _snackbarMessages.tryEmit(result.summary)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val msg = "Sync failed: ${e.localizedMessage ?: "Unknown error"}"
                preferencesRepository.recordEpgSyncSummary(msg)
                _snackbarMessages.tryEmit(msg)
            }
        }
    }

    fun cancelEpgSync() {
        if (epgSyncJob?.isActive == true || epgSyncProgress.value.isRunning) {
            epgSyncJob?.cancel()
            epgSyncJob = null
            tvRepository.resetEpgSyncProgressOnCancel()
            _snackbarMessages.tryEmit("EPG sync canceled")
        }
    }

    fun clearEpgCache() {
        if (epgSyncJob?.isActive == true || epgSyncProgress.value.isRunning) return
        viewModelScope.launch {
            tvRepository.clearEpgCache()
            _snackbarMessages.tryEmit("EPG cache cleared")
        }
    }

    fun refreshPlaylist(playlist: PlaylistEntity) {
        viewModelScope.launch {
            _isImporting.value = true
            try {
                val count = tvRepository.refreshPlaylist(playlist)
                _snackbarMessages.tryEmit("Updated ${playlist.name} ($count channels)")
            } catch (e: Exception) {
                _snackbarMessages.tryEmit(e.localizedMessage ?: "Failed to refresh playlist.")
            } finally {
                _isImporting.value = false
            }
        }
    }

    fun togglePlaylistEnabled(playlist: PlaylistEntity) {
        viewModelScope.launch {
            tvRepository.togglePlaylistEnabled(playlist)
        }
    }

    fun deletePlaylist(playlist: PlaylistEntity) {
        viewModelScope.launch {
            tvRepository.deletePlaylist(playlist)
            _snackbarMessages.tryEmit("Deleted ${playlist.name}")
        }
    }

    fun setSleepTimer(minutes: Int?) {
        sleepTimerJob?.cancel()
        if (minutes == null || minutes <= 0) {
            _sleepTimerMinutesRemaining.value = null
            _snackbarMessages.tryEmit("Sleep timer turned off")
            return
        }
        _sleepTimerMinutesRemaining.value = minutes
        _snackbarMessages.tryEmit("Sleep timer set for $minutes min")
        sleepTimerJob = viewModelScope.launch {
            var remaining = minutes
            while (remaining > 0) {
                delay(60_000L)
                remaining -= 1
                _sleepTimerMinutesRemaining.value = if (remaining > 0) remaining else null
            }
            closePinnedMini()
            playerController.pause()
            _snackbarMessages.tryEmit("Sleep timer ended — playback paused")
        }
    }

    fun setUse24HourClock(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setUse24HourClock(enabled) }
    }

    fun clearWatchHistory() {
        viewModelScope.launch {
            tvRepository.clearWatchHistory()
            _snackbarMessages.tryEmit("Watch history cleared")
        }
    }

    fun checkDriveSyncOnResumeQuietly() {
        if (!driveAuthManager.isConnected.value) return
        val now = System.currentTimeMillis()
        if (now - lastDriveResumeCheckMs < DRIVE_RESUME_COOLDOWN_MS) return
        if (driveSyncJob?.isActive == true || driveSyncRepository.syncStatus.value.isSyncing) return
        driveSyncJob = viewModelScope.launch {
            if (!driveAuthManager.isConnected.value ||
                !preferencesRepository.preferences.first().autoSyncEnabled
            ) {
                return@launch
            }
            lastDriveResumeCheckMs = System.currentTimeMillis()
            try {
                driveSyncRepository.syncNow(manual = false)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w("LumaTvViewModel", "Quiet Drive resume sync failed", e)
            }
        }
    }

    fun syncDriveNow() {
        if (driveSyncJob?.isActive == true && driveSyncRepository.syncStatus.value.isSyncing) return
        drivePushDebounceJob?.cancel()
        driveSyncJob = viewModelScope.launch {
            lastDriveResumeCheckMs = System.currentTimeMillis()
            val result = driveSyncRepository.syncNow(manual = true)
            if (result.summary.isNotBlank()) {
                _snackbarMessages.tryEmit(result.summary)
            }
        }
    }

    fun setAutoSyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setAutoSyncEnabled(enabled)
            if (!enabled) {
                drivePushDebounceJob?.cancel()
            }
        }
    }

    fun startDrivePairing() {
        drivePairingJob?.cancel()
        _drivePairingState.value = DrivePairingUiState(isStartingPairing = true)
        drivePairingJob = viewModelScope.launch {
            try {
                val session = driveAuthManager.startDeviceAuthorization()
                _drivePairingState.value = DrivePairingUiState(
                    isStartingPairing = false,
                    pairingSession = session,
                    pairingError = null
                )
                when (val pollResult = driveAuthManager.pollForAuthorization(session)) {
                    DevicePollResult.Success -> {
                        _drivePairingState.value = DrivePairingUiState()
                        _snackbarMessages.tryEmit("Connected to Google Drive")
                        syncDriveNow()
                    }
                    DevicePollResult.Denied -> {
                        _drivePairingState.value = DrivePairingUiState(
                            pairingError = "Authorization was denied on your device."
                        )
                    }
                    DevicePollResult.Expired -> {
                        _drivePairingState.value = DrivePairingUiState(
                            pairingError = "Pairing code expired. Please try again."
                        )
                    }
                    is DevicePollResult.Error -> {
                        _drivePairingState.value = DrivePairingUiState(
                            pairingError = pollResult.message
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _drivePairingState.value = DrivePairingUiState(
                    isStartingPairing = false,
                    pairingSession = null,
                    pairingError = e.localizedMessage ?: "Failed to start Google Drive pairing."
                )
            }
        }
    }

    fun cancelDrivePairing() {
        drivePairingJob?.cancel()
        drivePairingJob = null
        _drivePairingState.value = DrivePairingUiState()
    }

    fun disconnectDrive() {
        drivePairingJob?.cancel()
        drivePairingJob = null
        drivePushDebounceJob?.cancel()
        drivePushDebounceJob = null
        driveSyncJob?.cancel()
        driveSyncJob = null
        _drivePairingState.value = DrivePairingUiState()
        viewModelScope.launch {
            driveAuthManager.disconnect(revokeRemote = true)
            preferencesRepository.clearSyncStatus()
            _snackbarMessages.tryEmit("Disconnected from Google Drive")
        }
    }

    fun resetCloudSync() {
        drivePushDebounceJob?.cancel()
        viewModelScope.launch {
            val result = driveSyncRepository.resetCloudSync()
            if (result.isSuccess) {
                _snackbarMessages.tryEmit("Cloud sync backup reset")
            } else {
                _snackbarMessages.tryEmit(
                    result.exceptionOrNull()?.localizedMessage ?: "Failed to reset cloud sync"
                )
            }
        }
    }

    private fun scheduleDebouncedDrivePush(delayMs: Long) {
        if (!driveAuthManager.isConnected.value) return
        drivePushDebounceJob?.cancel()
        drivePushDebounceJob = viewModelScope.launch {
            delay(delayMs)
            if (driveAuthManager.isConnected.value &&
                preferencesRepository.preferences.first().autoSyncEnabled
            ) {
                try {
                    driveSyncRepository.syncNow(manual = false)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Log.w("LumaTvViewModel", "Debounced Drive push failed", e)
                }
            }
        }
    }

    fun showMessage(message: String) {
        _snackbarMessages.tryEmit(message)
    }

    override fun onCleared() {
        super.onCleared()
        sleepTimerJob?.cancel()
        previewInfoDebounceJob?.cancel()
        previewDebounceJob?.cancel()
        epgSyncJob?.cancel()
        drivePairingJob?.cancel()
        drivePushDebounceJob?.cancel()
        driveSyncJob?.cancel()
        playerController.release()
    }

    companion object {
        private const val DRIVE_PUSH_DEFAULT_DEBOUNCE_MS = 4_000L
        private const val DRIVE_PUSH_HISTORY_DEBOUNCE_MS = 10_000L
        private const val DRIVE_RESUME_COOLDOWN_MS = 120_000L

        fun factory(container: com.example.di.AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return LumaTvViewModel(
                        tvRepository = container.tvRepository,
                        preferencesRepository = container.preferencesRepository,
                        aiRepository = container.aiRecommendationRepository,
                        driveAuthManager = container.driveAuthManager,
                        driveSyncRepository = container.driveSyncRepository,
                        playerController = container.createPlayerController()
                    ) as T
                }
            }
    }
}
