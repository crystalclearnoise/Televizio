package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.local.PlaylistEntity
import com.example.data.local.ReminderEntity
import com.example.data.preferences.EpgSyncSettings
import com.example.data.preferences.UserPreferences
import com.example.data.repository.EpgSyncProgress
import com.example.firebase.getPersistedAppCheckDebugSecret
import com.example.firebase.saveManualAppCheckDebugSecret
import com.example.ui.DriveSyncUiState
import com.example.ui.components.CloudSyncSection
import com.example.ui.components.TimeFormatters
import com.example.ui.components.TvFocusButton
import com.example.ui.components.TvFocusIconButton
import com.example.ui.components.TvFocusToggle
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CharcoalElevated
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.DeepObsidian
import com.example.ui.theme.NeutralGray
import com.example.ui.theme.PureBlack
import com.example.ui.theme.PureWhite

@Composable
fun PlaylistsScreen(
    playlists: List<PlaylistEntity>,
    reminders: List<ReminderEntity>,
    preferences: UserPreferences,
    isImporting: Boolean,
    epgSyncSettings: EpgSyncSettings,
    epgSyncProgress: EpgSyncProgress,
    driveSyncUiState: DriveSyncUiState,
    onImportUrl: (name: String, url: String, epgUrl: String) -> Unit,
    onImportPaste: (name: String, rawM3u: String) -> Unit,
    onImportFile: (Uri, String) -> Unit,
    onSetEpgSourceUrl: (String) -> Unit,
    onSetEpgUseM3uHeaderUrls: (Boolean) -> Unit,
    onSetEpgChannelScope: (String) -> Unit,
    onSetEpgTimeOffsetMinutes: (Int) -> Unit,
    onSyncEpgNow: () -> Unit,
    onCancelEpgSync: () -> Unit,
    onClearEpgCache: () -> Unit,
    onStartDrivePairing: () -> Unit,
    onCancelDrivePairing: () -> Unit,
    onSyncDriveNow: () -> Unit,
    onSetAutoSyncEnabled: (Boolean) -> Unit,
    onDisconnectDrive: () -> Unit,
    onResetCloudSync: () -> Unit,
    onRefreshPlaylist: (PlaylistEntity) -> Unit,
    onTogglePlaylistEnabled: (PlaylistEntity) -> Unit,
    onDeletePlaylist: (PlaylistEntity) -> Unit,
    onRemoveReminder: (Long) -> Unit,
    onSetUse24HourClock: (Boolean) -> Unit,
    onClearHistory: () -> Unit,
    onShowMessage: (String) -> Unit,
    focusEntryTrigger: Int = 0,
    canReturnToRail: Boolean = false,
    onRequestRailFocus: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showUrlDialog by rememberSaveable { mutableStateOf(false) }
    var showPasteDialog by rememberSaveable { mutableStateOf(false) }
    var showAppCheckDialog by rememberSaveable { mutableStateOf(false) }
    var isEditingEpgUrl by rememberSaveable { mutableStateOf(false) }
    var showResetCloudDialog by rememberSaveable { mutableStateOf(false) }
    var showDisconnectDriveDialog by rememberSaveable { mutableStateOf(false) }
    var persistedDebugToken by remember {
        mutableStateOf(if (BuildConfig.DEBUG) getPersistedAppCheckDebugSecret(context) else null)
    }

    val entryFocusRequester = remember { FocusRequester() }
    val pasteM3uRequester = remember { FocusRequester() }
    val openFileRequester = remember { FocusRequester() }
    val epgSectionFirstRowRequester = remember { FocusRequester() }
    val epgSectionLastRowRequester = remember { FocusRequester() }
    val cloudSyncFirstRowRequester = remember { FocusRequester() }
    val cloudSyncLastRowRequester = remember { FocusRequester() }
    val clockToggleRequester = remember { FocusRequester() }
    val appCheckTokenRequester = remember { FocusRequester() }
    val clearHistoryRequester = remember { FocusRequester() }

    val playlistIdsKey = remember(playlists) { playlists.map { it.id } }
    val playlistToggleRequesters = remember(playlistIdsKey) { List(playlists.size) { FocusRequester() } }
    val playlistRefreshRequesters = remember(playlistIdsKey) { List(playlists.size) { FocusRequester() } }

    val reminderIdsKey = remember(reminders) { reminders.map { it.id } }
    val reminderRequesters = remember(reminderIdsKey) { List(reminders.size) { FocusRequester() } }

    val firstBelowCloudSyncRequester = when {
        playlistToggleRequesters.isNotEmpty() -> playlistToggleRequesters.first()
        reminderRequesters.isNotEmpty() -> reminderRequesters.first()
        else -> clockToggleRequester
    }

    val firstBelowPlaylistsRequester = when {
        reminderRequesters.isNotEmpty() -> reminderRequesters.first()
        else -> clockToggleRequester
    }

    val lastAboveClockRequester = when {
        reminderRequesters.isNotEmpty() -> reminderRequesters.last()
        playlistRefreshRequesters.isNotEmpty() -> playlistRefreshRequesters.last()
        else -> cloudSyncLastRowRequester
    }

    val isPairingDialogOpen = driveSyncUiState.isStartingPairing || driveSyncUiState.pairingSession != null
    val hasOpenDialog = showUrlDialog ||
        showPasteDialog ||
        showAppCheckDialog ||
        isEditingEpgUrl ||
        isPairingDialogOpen ||
        showResetCloudDialog ||
        showDisconnectDriveDialog

    val stepOutOneLayer: () -> Unit = {
        when {
            isPairingDialogOpen -> onCancelDrivePairing()
            showResetCloudDialog -> showResetCloudDialog = false
            showDisconnectDriveDialog -> showDisconnectDriveDialog = false
            isEditingEpgUrl -> isEditingEpgUrl = false
            showUrlDialog -> showUrlDialog = false
            showPasteDialog -> showPasteDialog = false
            showAppCheckDialog -> showAppCheckDialog = false
            else -> onRequestRailFocus()
        }
    }

    BackHandler(enabled = hasOpenDialog || canReturnToRail) {
        stepOutOneLayer()
    }

    LaunchedEffect(focusEntryTrigger) {
        if (focusEntryTrigger > 0) {
            withFrameNanos { }
            withFrameNanos { }
            runCatching { entryFocusRequester.requestFocus() }
        }
    }

    val openM3uFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val fileName = uri.lastPathSegment?.substringAfterLast('/') ?: "Local Playlist"
            onImportFile(uri, fileName)
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(PureBlack)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape &&
                    (hasOpenDialog || canReturnToRail)
                ) {
                    stepOutOneLayer()
                    true
                } else {
                    false
                }
            },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "header", contentType = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    color = PureWhite
                )
                Text(
                    text = "M3U playlists, XMLTV guide, Google Drive sync, reminders, and TV preferences",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeutralGray
                )
            }
        }

        if (isImporting) {
            item(key = "import_progress", contentType = "import_progress") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Syncing playlist or EPG feed…",
                        style = MaterialTheme.typography.labelLarge,
                        color = PureWhite
                    )
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = PureWhite,
                        trackColor = BorderSubtle
                    )
                }
            }
        }

        // M3U Playlist Import Actions
        item(key = "import_actions", contentType = "import_actions") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CharcoalSurface)
                    .border(1.dp, BorderSubtle, RectangleShape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Add M3U Playlist",
                    style = MaterialTheme.typography.titleMedium,
                    color = PureWhite
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TvFocusButton(
                        label = "M3U URL",
                        icon = Icons.Filled.AddLink,
                        selected = true,
                        onClick = { showUrlDialog = true },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(entryFocusRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown) {
                                    when (event.key) {
                                        Key.DirectionLeft -> {
                                            onRequestRailFocus()
                                            true
                                        }
                                        Key.DirectionRight -> {
                                            runCatching { pasteM3uRequester.requestFocus() }.isSuccess
                                        }
                                        Key.DirectionDown -> {
                                            runCatching { epgSectionFirstRowRequester.requestFocus() }.isSuccess
                                        }
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            }
                            .testTag("add_m3u_url_button")
                    )
                    TvFocusButton(
                        label = "Paste M3U",
                        icon = Icons.Filled.Code,
                        onClick = { showPasteDialog = true },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(pasteM3uRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown) {
                                    when (event.key) {
                                        Key.DirectionLeft -> {
                                            runCatching { entryFocusRequester.requestFocus() }.isSuccess
                                        }
                                        Key.DirectionRight -> {
                                            runCatching { openFileRequester.requestFocus() }.isSuccess
                                        }
                                        Key.DirectionDown -> {
                                            runCatching { epgSectionFirstRowRequester.requestFocus() }.isSuccess
                                        }
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            }
                            .testTag("paste_m3u_button")
                    )
                    TvFocusButton(
                        label = "Open File",
                        icon = Icons.Filled.FolderOpen,
                        onClick = { openM3uFileLauncher.launch(arrayOf("*/*")) },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(openFileRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown) {
                                    when (event.key) {
                                        Key.DirectionLeft -> {
                                            runCatching { pasteM3uRequester.requestFocus() }.isSuccess
                                        }
                                        Key.DirectionDown -> {
                                            runCatching { epgSectionFirstRowRequester.requestFocus() }.isSuccess
                                        }
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            }
                            .testTag("open_m3u_file_button")
                    )
                }
            }
        }

        // XMLTV EPG Sync Settings & Live Progress Section
        item(key = "xmltv_epg_sync", contentType = "xmltv_epg_sync") {
            XmltvEpgSection(
                settings = epgSyncSettings,
                progress = epgSyncProgress,
                use24HourClock = preferences.use24HourClock,
                isEditingUrl = isEditingEpgUrl,
                onSetEditingUrl = { isEditingEpgUrl = it },
                onSaveSourceUrl = onSetEpgSourceUrl,
                onSetUseM3uHeaderUrls = onSetEpgUseM3uHeaderUrls,
                onSetChannelScope = onSetEpgChannelScope,
                onSetTimeOffsetMinutes = onSetEpgTimeOffsetMinutes,
                onSyncNow = onSyncEpgNow,
                onCancelSync = onCancelEpgSync,
                onClearCache = onClearEpgCache,
                firstRowFocusRequester = epgSectionFirstRowRequester,
                lastRowFocusRequester = epgSectionLastRowRequester,
                upFromSectionFocusRequester = entryFocusRequester,
                downFromSectionFocusRequester = cloudSyncFirstRowRequester,
                onRequestRailFocus = onRequestRailFocus
            )
        }

        // Cloud Sync (Google Drive) Section
        item(key = "cloud_sync_section", contentType = "cloud_sync_section") {
            CloudSyncSection(
                uiState = driveSyncUiState,
                onStartPairing = onStartDrivePairing,
                onCancelPairing = onCancelDrivePairing,
                onSyncNow = onSyncDriveNow,
                onSetAutoSyncEnabled = onSetAutoSyncEnabled,
                onDisconnect = onDisconnectDrive,
                onResetCloudSync = onResetCloudSync,
                onShowMessage = onShowMessage,
                firstRowFocusRequester = cloudSyncFirstRowRequester,
                lastRowFocusRequester = cloudSyncLastRowRequester,
                upFromSectionFocusRequester = epgSectionLastRowRequester,
                downFromSectionFocusRequester = firstBelowCloudSyncRequester,
                onRequestRailFocus = onRequestRailFocus,
                isResetDialogOpen = showResetCloudDialog,
                onSetResetDialogOpen = { showResetCloudDialog = it },
                isDisconnectDialogOpen = showDisconnectDriveDialog,
                onSetDisconnectDialogOpen = { showDisconnectDriveDialog = it }
            )
        }

        item(key = "playlists_title", contentType = "section_title") {
            Text(
                text = "Active M3U Playlists (${playlists.size})",
                style = MaterialTheme.typography.titleMedium,
                color = PureWhite
            )
        }

        itemsIndexed(
            items = playlists,
            key = { _, playlist -> playlist.id },
            contentType = { _, _ -> "playlist_card" }
        ) { idx, playlist ->
            val toggleReq = playlistToggleRequesters[idx]
            val refreshReq = playlistRefreshRequesters[idx]
            val upFromCard = if (idx == 0) cloudSyncLastRowRequester else playlistRefreshRequesters[idx - 1]
            val downFromCard = if (idx < playlists.lastIndex) {
                playlistToggleRequesters[idx + 1]
            } else {
                firstBelowPlaylistsRequester
            }
            PlaylistRowCard(
                playlist = playlist,
                toggleFocusRequester = toggleReq,
                refreshFocusRequester = refreshReq,
                upFocusRequester = upFromCard,
                downFocusRequester = downFromCard,
                onRequestRailFocus = onRequestRailFocus,
                onToggleEnabled = { onTogglePlaylistEnabled(playlist) },
                onRefresh = { onRefreshPlaylist(playlist) },
                onDelete = { onDeletePlaylist(playlist) }
            )
        }

        // Reminders Section
        item(key = "reminders_section", contentType = "reminders_section") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Show Reminders (${reminders.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = PureWhite
                )
                if (reminders.isEmpty()) {
                    Text(
                        text = "No reminders saved. Select any show in TV Guide to add a reminder.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeutralGray,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CharcoalSurface)
                            .border(1.dp, BorderSubtle, RectangleShape)
                            .padding(14.dp)
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CharcoalSurface)
                            .border(1.dp, BorderSubtle, RectangleShape)
                    ) {
                        reminders.forEachIndexed { idx, rem ->
                            val upReq = when {
                                idx > 0 -> reminderRequesters[idx - 1]
                                playlistRefreshRequesters.isNotEmpty() -> playlistRefreshRequesters.last()
                                else -> cloudSyncLastRowRequester
                            }
                            val downReq = if (idx < reminders.lastIndex) {
                                reminderRequesters[idx + 1]
                            } else {
                                clockToggleRequester
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.NotificationsActive,
                                    contentDescription = null,
                                    tint = PureWhite,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = rem.programTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = PureWhite,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${rem.channelName} • ${TimeFormatters.formatClock(rem.startTimeMs, preferences.use24HourClock)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = NeutralGray
                                    )
                                }
                                TvFocusIconButton(
                                    icon = Icons.Filled.DeleteOutline,
                                    contentDescription = "Delete reminder",
                                    onClick = { onRemoveReminder(rem.id) },
                                    size = 44.dp,
                                    iconSize = 18.dp,
                                    modifier = Modifier
                                        .focusRequester(reminderRequesters[idx])
                                        .onPreviewKeyEvent { event ->
                                            if (event.type == KeyEventType.KeyDown) {
                                                when (event.key) {
                                                    Key.DirectionLeft -> {
                                                        onRequestRailFocus()
                                                        true
                                                    }
                                                    Key.DirectionUp -> {
                                                        runCatching { upReq.requestFocus() }.isSuccess
                                                    }
                                                    Key.DirectionDown -> {
                                                        runCatching { downReq.requestFocus() }.isSuccess
                                                    }
                                                    else -> false
                                                }
                                            } else {
                                                false
                                            }
                                        }
                                        .testTag("remove_reminder_${rem.id}")
                                )
                            }
                            if (idx < reminders.lastIndex) {
                                HorizontalDivider(color = BorderSubtle)
                            }
                        }
                    }
                }
            }
        }

        // General TV & Firebase AI Settings
        item(key = "general_settings", contentType = "general_settings") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CharcoalSurface)
                    .border(1.dp, BorderSubtle, RectangleShape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "TV & Playback Preferences",
                    style = MaterialTheme.typography.titleMedium,
                    color = PureWhite
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "24-Hour EPG Clock",
                            style = MaterialTheme.typography.titleSmall,
                            color = PureWhite
                        )
                        Text(
                            text = "Use 24-hour broadcast timestamps in TV Guide",
                            style = MaterialTheme.typography.bodySmall,
                            color = NeutralGray
                        )
                    }
                    TvFocusToggle(
                        checked = preferences.use24HourClock,
                        onCheckedChange = onSetUse24HourClock,
                        modifier = Modifier
                            .focusRequester(clockToggleRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown) {
                                    when (event.key) {
                                        Key.DirectionLeft -> {
                                            onRequestRailFocus()
                                            true
                                        }
                                        Key.DirectionUp -> {
                                            runCatching { lastAboveClockRequester.requestFocus() }.isSuccess
                                        }
                                        Key.DirectionDown -> {
                                            val nextReq = if (BuildConfig.DEBUG) {
                                                appCheckTokenRequester
                                            } else {
                                                clearHistoryRequester
                                            }
                                            runCatching { nextReq.requestFocus() }.isSuccess
                                        }
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            }
                            .testTag("setting_24h_clock")
                    )
                }

                HorizontalDivider(color = BorderSubtle)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Video Scaling Mode",
                            style = MaterialTheme.typography.titleSmall,
                            color = PureWhite
                        )
                        Text(
                            text = "Always Fit — full channel resolution stays visible",
                            style = MaterialTheme.typography.bodySmall,
                            color = NeutralGray
                        )
                    }
                    Text(
                        text = "FIT",
                        style = MaterialTheme.typography.labelMedium,
                        color = PureWhite,
                        modifier = Modifier
                            .background(CharcoalElevated)
                            .border(1.dp, BorderSubtle, RectangleShape)
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                HorizontalDivider(color = BorderSubtle)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Firebase AI App Check",
                            style = MaterialTheme.typography.titleSmall,
                            color = PureWhite
                        )
                        val debugToken = persistedDebugToken
                        Text(
                            text = if (BuildConfig.DEBUG) {
                                if (!debugToken.isNullOrBlank()) {
                                    "Debug token active (${debugToken.take(8)}…)"
                                } else {
                                    "Debug mode — no launch token cached yet"
                                }
                            } else if (BuildConfig.APPCHECK_RELEASE_DEBUG_TOKEN.isNotBlank()) {
                                "Release debug token fallback active"
                            } else {
                                "Release reCAPTCHA Enterprise attestation active"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = NeutralGray
                        )
                    }
                    if (BuildConfig.DEBUG) {
                        TvFocusButton(
                            label = "Set Token",
                            icon = Icons.Filled.Key,
                            onClick = { showAppCheckDialog = true },
                            modifier = Modifier
                                .focusRequester(appCheckTokenRequester)
                                .onPreviewKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyDown) {
                                        when (event.key) {
                                            Key.DirectionLeft -> {
                                                onRequestRailFocus()
                                                true
                                            }
                                            Key.DirectionUp -> {
                                                runCatching { clockToggleRequester.requestFocus() }.isSuccess
                                            }
                                            Key.DirectionDown -> {
                                                runCatching { clearHistoryRequester.requestFocus() }.isSuccess
                                            }
                                            else -> false
                                        }
                                    } else {
                                        false
                                    }
                                }
                                .testTag("settings_appcheck_token_button")
                        )
                    }
                }

                HorizontalDivider(color = BorderSubtle)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recently Watched History",
                        style = MaterialTheme.typography.titleSmall,
                        color = PureWhite
                    )
                    TvFocusButton(
                        label = "Clear",
                        onClick = onClearHistory,
                        modifier = Modifier
                            .focusRequester(clearHistoryRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown) {
                                    when (event.key) {
                                        Key.DirectionLeft -> {
                                            onRequestRailFocus()
                                            true
                                        }
                                        Key.DirectionUp -> {
                                            val prevReq = if (BuildConfig.DEBUG) {
                                                appCheckTokenRequester
                                            } else {
                                                clockToggleRequester
                                            }
                                            runCatching { prevReq.requestFocus() }.isSuccess
                                        }
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            }
                            .testTag("clear_history_button")
                    )
                }
            }
        }

        item(key = "bottom_space", contentType = "spacer") {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showUrlDialog) {
        var name by rememberSaveable { mutableStateOf("") }
        var url by rememberSaveable { mutableStateOf("") }
        var epgUrl by rememberSaveable { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            shape = RectangleShape,
            containerColor = DeepObsidian,
            title = { Text("Import M3U Playlist URL", color = PureWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    MonochromeDialogTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = "Playlist Name (optional)"
                    )
                    MonochromeDialogTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = "M3U / M3U8 URL",
                        placeholder = "https://example.com/playlist.m3u8",
                        modifier = Modifier.testTag("m3u_url_field")
                    )
                    MonochromeDialogTextField(
                        value = epgUrl,
                        onValueChange = { epgUrl = it },
                        label = "XMLTV EPG URL (optional)",
                        placeholder = "https://example.com/epg.xml.gz"
                    )
                }
            },
            confirmButton = {
                TvFocusButton(
                    label = "Import",
                    selected = true,
                    enabled = url.isNotBlank(),
                    onClick = {
                        showUrlDialog = false
                        onImportUrl(name, url, epgUrl)
                    },
                    modifier = Modifier.testTag("confirm_m3u_url_button")
                )
            },
            dismissButton = {
                TvFocusButton(label = "Cancel", onClick = { showUrlDialog = false })
            }
        )
    }

    if (showPasteDialog) {
        var name by rememberSaveable { mutableStateOf("My Custom M3U") }
        var rawM3u by rememberSaveable {
            mutableStateOf(
                "#EXTM3U\n#EXTINF:-1 tvg-id=\"demo.hls\" group-title=\"Custom\",Demo HD Stream\nhttps://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"
            )
        }

        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            shape = RectangleShape,
            containerColor = DeepObsidian,
            title = { Text("Paste Raw M3U Content", color = PureWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    MonochromeDialogTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = "Playlist Name"
                    )
                    OutlinedTextField(
                        value = rawM3u,
                        onValueChange = { rawM3u = it },
                        label = { Text("#EXTM3U Playlist Text") },
                        minLines = 4,
                        maxLines = 8,
                        shape = RectangleShape,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PureWhite,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = PureWhite,
                            unfocusedTextColor = PureWhite
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("paste_m3u_text_field")
                    )
                }
            },
            confirmButton = {
                TvFocusButton(
                    label = "Add Channels",
                    selected = true,
                    enabled = rawM3u.isNotBlank(),
                    onClick = {
                        showPasteDialog = false
                        onImportPaste(name, rawM3u)
                    },
                    modifier = Modifier.testTag("confirm_paste_m3u_button")
                )
            },
            dismissButton = {
                TvFocusButton(label = "Cancel", onClick = { showPasteDialog = false })
            }
        )
    }

    if (showAppCheckDialog) {
        var tokenInput by rememberSaveable { mutableStateOf(persistedDebugToken.orEmpty()) }
        AlertDialog(
            onDismissRequest = { showAppCheckDialog = false },
            shape = RectangleShape,
            containerColor = DeepObsidian,
            title = { Text("Firebase App Check Debug Token", color = PureWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "When running a debug build sideloaded on Google TV outside AI Studio, register this debug UUID in Firebase Console → App Check → Manage debug tokens, or paste a registered token below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeutralGray
                    )
                    MonochromeDialogTextField(
                        value = tokenInput,
                        onValueChange = { tokenInput = it },
                        label = "Debug Token UUID",
                        placeholder = "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"
                    )
                }
            },
            confirmButton = {
                TvFocusButton(
                    label = "Save Token",
                    selected = true,
                    enabled = tokenInput.isNotBlank(),
                    onClick = {
                        val ok = saveManualAppCheckDebugSecret(context, tokenInput)
                        persistedDebugToken = getPersistedAppCheckDebugSecret(context)
                        showAppCheckDialog = false
                        onShowMessage(
                            if (ok) "App Check debug token saved" else "Failed to save debug token"
                        )
                    }
                )
            },
            dismissButton = {
                TvFocusButton(label = "Cancel", onClick = { showAppCheckDialog = false })
            }
        )
    }
}

@Composable
private fun MonochromeDialogTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String = "",
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = if (placeholder.isNotEmpty()) {
            { Text(placeholder, color = NeutralGray) }
        } else {
            null
        },
        singleLine = true,
        shape = RectangleShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = PureWhite,
            unfocusedBorderColor = BorderSubtle,
            focusedTextColor = PureWhite,
            unfocusedTextColor = PureWhite
        ),
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
private fun PlaylistRowCard(
    playlist: PlaylistEntity,
    toggleFocusRequester: FocusRequester,
    refreshFocusRequester: FocusRequester,
    upFocusRequester: FocusRequester,
    downFocusRequester: FocusRequester,
    onRequestRailFocus: () -> Unit,
    onToggleEnabled: () -> Unit,
    onRefresh: () -> Unit,
    onDelete: () -> Unit
) {
    val deleteFocusRequester = remember(playlist.id) { FocusRequester() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(CharcoalSurface)
            .border(1.dp, BorderSubtle, RectangleShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = playlist.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = PureWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (playlist.isBundled) {
                        Text(
                            text = "BUILT-IN",
                            style = MaterialTheme.typography.labelSmall,
                            color = PureBlack,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .background(PureWhite)
                                .padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = "${playlist.channelCount} channels • Updated ${TimeFormatters.formatRelativeUpdated(playlist.lastUpdatedMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeutralGray
                )
            }

            TvFocusToggle(
                checked = playlist.isEnabled,
                onCheckedChange = { onToggleEnabled() },
                modifier = Modifier
                    .focusRequester(toggleFocusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.DirectionLeft -> {
                                    onRequestRailFocus()
                                    true
                                }
                                Key.DirectionUp -> {
                                    runCatching { upFocusRequester.requestFocus() }.isSuccess
                                }
                                Key.DirectionDown -> {
                                    runCatching { refreshFocusRequester.requestFocus() }.isSuccess
                                }
                                else -> false
                            }
                        } else {
                            false
                        }
                    }
                    .testTag("playlist_toggle_${playlist.id}")
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = playlist.sourceUrl,
                style = MaterialTheme.typography.labelSmall,
                color = NeutralGray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TvFocusIconButton(
                    icon = Icons.Filled.Refresh,
                    contentDescription = "Refresh playlist",
                    onClick = onRefresh,
                    size = 44.dp,
                    iconSize = 18.dp,
                    modifier = Modifier
                        .focusRequester(refreshFocusRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        onRequestRailFocus()
                                        true
                                    }
                                    Key.DirectionRight -> if (!playlist.isBundled) {
                                        runCatching { deleteFocusRequester.requestFocus() }.isSuccess
                                    } else {
                                        false
                                    }
                                    Key.DirectionUp -> {
                                        runCatching { toggleFocusRequester.requestFocus() }.isSuccess
                                    }
                                    Key.DirectionDown -> {
                                        runCatching { downFocusRequester.requestFocus() }.isSuccess
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        }
                        .testTag("playlist_refresh_${playlist.id}")
                )
                if (!playlist.isBundled) {
                    TvFocusIconButton(
                        icon = Icons.Filled.DeleteOutline,
                        contentDescription = "Delete playlist",
                        onClick = onDelete,
                        size = 44.dp,
                        iconSize = 18.dp,
                        modifier = Modifier
                            .focusRequester(deleteFocusRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown) {
                                    when (event.key) {
                                        Key.DirectionLeft -> {
                                            runCatching { refreshFocusRequester.requestFocus() }.isSuccess
                                        }
                                        Key.DirectionUp -> {
                                            runCatching { toggleFocusRequester.requestFocus() }.isSuccess
                                        }
                                        Key.DirectionDown -> {
                                            runCatching { downFocusRequester.requestFocus() }.isSuccess
                                        }
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            }
                            .testTag("playlist_delete_${playlist.id}")
                    )
                }
            }
        }
    }
}
