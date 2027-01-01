package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.sync.DeviceAuthSession
import com.example.ui.DriveSyncUiState
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CharcoalElevated
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.DeepObsidian
import com.example.ui.theme.NeutralGray
import com.example.ui.theme.PureBlack
import com.example.ui.theme.PureWhite
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun CloudSyncSection(
    uiState: DriveSyncUiState,
    onStartPairing: () -> Unit,
    onCancelPairing: () -> Unit,
    onSyncNow: () -> Unit,
    onSetAutoSyncEnabled: (Boolean) -> Unit,
    onDisconnect: () -> Unit,
    onResetCloudSync: () -> Unit,
    onShowMessage: (String) -> Unit,
    firstRowFocusRequester: FocusRequester,
    lastRowFocusRequester: FocusRequester,
    upFromSectionFocusRequester: FocusRequester,
    downFromSectionFocusRequester: FocusRequester,
    onRequestRailFocus: () -> Unit,
    isResetDialogOpen: Boolean,
    onSetResetDialogOpen: (Boolean) -> Unit,
    isDisconnectDialogOpen: Boolean,
    onSetDisconnectDialogOpen: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val resetCloudRequester = remember { FocusRequester() }
    val disconnectRequester = remember { FocusRequester() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(CharcoalSurface)
            .border(1.dp, BorderSubtle, RectangleShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Cloud Sync (Google Drive)",
                style = MaterialTheme.typography.titleMedium,
                color = PureWhite
            )
            if (uiState.isConnected) {
                Text(
                    text = "CONNECTED",
                    style = MaterialTheme.typography.labelSmall,
                    color = PureBlack,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .background(PureWhite)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .testTag("cloud_sync_status_badge")
                )
            } else {
                Text(
                    text = "OFF",
                    style = MaterialTheme.typography.labelSmall,
                    color = NeutralGray,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .background(CharcoalElevated)
                        .border(1.dp, BorderSubtle, RectangleShape)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .testTag("cloud_sync_status_badge")
                )
            }
        }

        if (!uiState.isConnected) {
            // Disconnected State
            Text(
                text = if (!uiState.isConfigured) {
                    "Not configured — add DRIVE_CLIENT_ID and DRIVE_CLIENT_SECRET to .env and rebuild."
                } else {
                    "Sync URL playlists, favorites, watch history, reminders, and EPG settings across Google TV devices. Local file/pasted M3U playlists stay device-only."
                },
                style = MaterialTheme.typography.bodySmall,
                color = NeutralGray
            )

            val latestError = uiState.pairingError?.takeIf { it.isNotBlank() }
                ?: uiState.lastError?.takeIf { it.isNotBlank() }
            if (latestError != null) {
                Text(
                    text = latestError,
                    style = MaterialTheme.typography.bodySmall,
                    color = PureWhite,
                    modifier = Modifier.testTag("cloud_sync_error_text")
                )
            }

            TvFocusButton(
                label = if (uiState.isStartingPairing) "Starting…" else "Connect Google Drive",
                icon = Icons.Filled.CloudSync,
                selected = uiState.isConfigured,
                enabled = true,
                onClick = {
                    if (!uiState.isConfigured) {
                        onShowMessage("Google Drive sync is not configured (.env credentials missing)")
                    } else if (!uiState.isStartingPairing) {
                        onStartPairing()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(firstRowFocusRequester)
                    .focusRequester(lastRowFocusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.DirectionLeft -> {
                                    onRequestRailFocus()
                                    true
                                }
                                Key.DirectionUp -> {
                                    runCatching { upFromSectionFocusRequester.requestFocus() }.isSuccess
                                }
                                Key.DirectionDown -> {
                                    runCatching { downFromSectionFocusRequester.requestFocus() }.isSuccess
                                }
                                else -> false
                            }
                        } else {
                            false
                        }
                    }
                    .testTag("cloud_sync_connect_button")
            )
        } else {
            // Connected State — Status / Progress block
            if (uiState.isSyncing) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = PureWhite,
                        trackColor = BorderSubtle
                    )
                    Text(
                        text = "Syncing with Google Drive…",
                        style = MaterialTheme.typography.labelMedium,
                        color = PureWhite,
                        modifier = Modifier.testTag("cloud_sync_progress_text")
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val lastSyncedLabel = if (uiState.lastSyncMs > 0L) {
                        TimeFormatters.formatRelativeUpdated(uiState.lastSyncMs)
                    } else {
                        "Never"
                    }
                    Text(
                        text = "Last synced: $lastSyncedLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeutralGray,
                        modifier = Modifier.testTag("cloud_sync_last_synced")
                    )
                    if (uiState.lastSummary.isNotBlank()) {
                        Text(
                            text = uiState.lastSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = NeutralGray,
                            modifier = Modifier.testTag("cloud_sync_last_summary")
                        )
                    }
                    if (!uiState.lastError.isNullOrBlank()) {
                        Text(
                            text = "Error: ${uiState.lastError}",
                            style = MaterialTheme.typography.bodySmall,
                            color = PureWhite,
                            modifier = Modifier.testTag("cloud_sync_error_text")
                        )
                    }
                }
            }

            HorizontalDivider(color = BorderSubtle)

            // Row 1 — Auto-sync toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Auto-sync",
                        style = MaterialTheme.typography.titleSmall,
                        color = PureWhite
                    )
                    Text(
                        text = "Sync on startup, wake, and after changes",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeutralGray
                    )
                }
                TvFocusToggle(
                    checked = uiState.autoSyncEnabled,
                    onCheckedChange = onSetAutoSyncEnabled,
                    modifier = Modifier
                        .focusRequester(firstRowFocusRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        onRequestRailFocus()
                                        true
                                    }
                                    Key.DirectionUp -> {
                                        runCatching { upFromSectionFocusRequester.requestFocus() }.isSuccess
                                    }
                                    Key.DirectionDown -> {
                                        runCatching { lastRowFocusRequester.requestFocus() }.isSuccess
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        }
                        .testTag("cloud_sync_auto_toggle")
                )
            }

            // Row 2 — Action buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TvFocusButton(
                    label = if (uiState.isSyncing) "Syncing…" else "Sync Now",
                    icon = Icons.Filled.Sync,
                    selected = true,
                    enabled = true,
                    onClick = {
                        if (!uiState.isSyncing) onSyncNow()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(lastRowFocusRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        onRequestRailFocus()
                                        true
                                    }
                                    Key.DirectionRight -> {
                                        runCatching { resetCloudRequester.requestFocus() }.isSuccess
                                    }
                                    Key.DirectionUp -> {
                                        runCatching { firstRowFocusRequester.requestFocus() }.isSuccess
                                    }
                                    Key.DirectionDown -> {
                                        runCatching { downFromSectionFocusRequester.requestFocus() }.isSuccess
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        }
                        .testTag("cloud_sync_now_button")
                )
                TvFocusButton(
                    label = "Reset Cloud",
                    icon = Icons.Filled.DeleteOutline,
                    enabled = true,
                    onClick = {
                        if (!uiState.isSyncing) onSetResetDialogOpen(true)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(resetCloudRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        runCatching { lastRowFocusRequester.requestFocus() }.isSuccess
                                    }
                                    Key.DirectionRight -> {
                                        runCatching { disconnectRequester.requestFocus() }.isSuccess
                                    }
                                    Key.DirectionUp -> {
                                        runCatching { firstRowFocusRequester.requestFocus() }.isSuccess
                                    }
                                    Key.DirectionDown -> {
                                        runCatching { downFromSectionFocusRequester.requestFocus() }.isSuccess
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        }
                        .testTag("cloud_sync_reset_button")
                )
                TvFocusButton(
                    label = "Disconnect",
                    icon = Icons.Filled.LinkOff,
                    enabled = true,
                    onClick = { onSetDisconnectDialogOpen(true) },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(disconnectRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        runCatching { resetCloudRequester.requestFocus() }.isSuccess
                                    }
                                    Key.DirectionUp -> {
                                        runCatching { firstRowFocusRequester.requestFocus() }.isSuccess
                                    }
                                    Key.DirectionDown -> {
                                        runCatching { downFromSectionFocusRequester.requestFocus() }.isSuccess
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        }
                        .testTag("cloud_sync_disconnect_button")
                )
            }
        }
    }

    if (uiState.isStartingPairing || uiState.pairingSession != null) {
        DrivePairingDialog(
            session = uiState.pairingSession,
            onCancel = onCancelPairing
        )
    }

    if (isResetDialogOpen) {
        ResetCloudSyncConfirmDialog(
            onDismiss = { onSetResetDialogOpen(false) },
            onConfirm = {
                onSetResetDialogOpen(false)
                onResetCloudSync()
            }
        )
    }

    if (isDisconnectDialogOpen) {
        DisconnectDriveConfirmDialog(
            onDismiss = { onSetDisconnectDialogOpen(false) },
            onConfirm = {
                onSetDisconnectDialogOpen(false)
                onDisconnect()
            }
        )
    }
}

@Composable
fun DrivePairingDialog(
    session: DeviceAuthSession?,
    onCancel: () -> Unit
) {
    val cancelFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { cancelFocusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onCancel,
        shape = RectangleShape,
        containerColor = DeepObsidian,
        title = {
            Text(
                text = "Connect Google Drive",
                style = MaterialTheme.typography.titleLarge,
                color = PureWhite
            )
        },
        text = {
            if (session == null) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = PureWhite,
                        trackColor = BorderSubtle
                    )
                    Text(
                        text = "Requesting pairing code from Google…",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeutralGray
                    )
                }
            } else {
                var remainingSeconds by remember(session.expiresAtMs) {
                    mutableLongStateOf(
                        ((session.expiresAtMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
                    )
                }
                LaunchedEffect(session.expiresAtMs) {
                    while (true) {
                        val secs = ((session.expiresAtMs - System.currentTimeMillis()) / 1000L)
                            .coerceAtLeast(0L)
                        remainingSeconds = secs
                        if (secs == 0L) break
                        delay(1_000L)
                    }
                }
                val formattedCountdown = String.format(
                    Locale.US,
                    "%02d:%02d",
                    remainingSeconds / 60L,
                    remainingSeconds % 60L
                )
                val displayUrl = session.verificationUrl
                    .removePrefix("https://")
                    .removePrefix("http://")

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "1. Open this address on your phone or computer:",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeutralGray
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CharcoalSurface)
                            .border(1.dp, BorderSubtle, RectangleShape)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = displayUrl,
                            style = MaterialTheme.typography.titleMedium,
                            color = PureWhite,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("drive_pairing_url")
                        )
                    }

                    Text(
                        text = "2. Sign in and enter this code:",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeutralGray
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(CharcoalElevated)
                            .border(1.dp, PureWhite, RectangleShape)
                            .padding(horizontal = 12.dp, vertical = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = session.userCode,
                            style = MaterialTheme.typography.headlineMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 4.sp,
                            color = PureWhite,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.testTag("drive_pairing_code")
                        )
                    }

                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = PureWhite,
                        trackColor = BorderSubtle
                    )
                    Text(
                        text = "Waiting for approval… expires in $formattedCountdown",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeutralGray,
                        modifier = Modifier.testTag("drive_pairing_countdown")
                    )
                    Text(
                        text = "If Google warns this app isn't verified, choose Advanced → Continue.",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeutralGray
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TvFocusButton(
                label = "Cancel",
                selected = true,
                onClick = onCancel,
                modifier = Modifier
                    .focusRequester(cancelFocusRequester)
                    .testTag("drive_pairing_cancel_button")
            )
        }
    )
}

@Composable
private fun ResetCloudSyncConfirmDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val cancelFocusRequester = remember { FocusRequester() }
    val confirmFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { cancelFocusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RectangleShape,
        containerColor = DeepObsidian,
        title = {
            Text(
                text = "Reset Cloud Sync?",
                style = MaterialTheme.typography.titleLarge,
                color = PureWhite
            )
        },
        text = {
            Text(
                text = "This deletes the remote televizio-sync.json file from Google Drive. All local playlists, favorites, watch history, and reminders on this TV stay untouched.",
                style = MaterialTheme.typography.bodySmall,
                color = NeutralGray
            )
        },
        confirmButton = {
            TvFocusButton(
                label = "Reset Cloud",
                selected = true,
                onClick = onConfirm,
                modifier = Modifier
                    .focusRequester(confirmFocusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) {
                            runCatching { cancelFocusRequester.requestFocus() }.isSuccess
                        } else {
                            false
                        }
                    }
                    .testTag("reset_cloud_confirm_button")
            )
        },
        dismissButton = {
            TvFocusButton(
                label = "Cancel",
                onClick = onDismiss,
                modifier = Modifier
                    .focusRequester(cancelFocusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                            runCatching { confirmFocusRequester.requestFocus() }.isSuccess
                        } else {
                            false
                        }
                    }
                    .testTag("reset_cloud_cancel_button")
            )
        }
    )
}

@Composable
private fun DisconnectDriveConfirmDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val cancelFocusRequester = remember { FocusRequester() }
    val confirmFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { cancelFocusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RectangleShape,
        containerColor = DeepObsidian,
        title = {
            Text(
                text = "Disconnect Google Drive?",
                style = MaterialTheme.typography.titleLarge,
                color = PureWhite
            )
        },
        text = {
            Text(
                text = "This signs this TV out of Google Drive sync and revokes the access token. All local playlists, favorites, watch history, and reminders stay untouched.",
                style = MaterialTheme.typography.bodySmall,
                color = NeutralGray
            )
        },
        confirmButton = {
            TvFocusButton(
                label = "Disconnect",
                selected = true,
                onClick = onConfirm,
                modifier = Modifier
                    .focusRequester(confirmFocusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) {
                            runCatching { cancelFocusRequester.requestFocus() }.isSuccess
                        } else {
                            false
                        }
                    }
                    .testTag("disconnect_drive_confirm_button")
            )
        },
        dismissButton = {
            TvFocusButton(
                label = "Cancel",
                onClick = onDismiss,
                modifier = Modifier
                    .focusRequester(cancelFocusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                            runCatching { confirmFocusRequester.requestFocus() }.isSuccess
                        } else {
                            false
                        }
                    }
                    .testTag("disconnect_drive_cancel_button")
            )
        }
    )
}
