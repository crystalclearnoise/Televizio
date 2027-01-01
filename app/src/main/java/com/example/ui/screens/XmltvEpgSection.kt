package com.example.ui.screens

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.preferences.EpgChannelScope
import com.example.data.preferences.EpgSyncSettings
import com.example.data.repository.EpgSyncProgress
import com.example.ui.components.TimeFormatters
import com.example.ui.components.TvFocusButton
import com.example.ui.components.TvFocusContainer
import com.example.ui.components.TvMonochromeChip
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CharcoalElevated
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.DeepObsidian
import com.example.ui.theme.MutedGray
import com.example.ui.theme.NeutralGray
import com.example.ui.theme.PureWhite
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun XmltvEpgSection(
    settings: EpgSyncSettings,
    progress: EpgSyncProgress,
    use24HourClock: Boolean,
    isEditingUrl: Boolean,
    onSetEditingUrl: (Boolean) -> Unit,
    onSaveSourceUrl: (String) -> Unit,
    onSetUseM3uHeaderUrls: (Boolean) -> Unit,
    onSetChannelScope: (String) -> Unit,
    onSetTimeOffsetMinutes: (Int) -> Unit,
    onSyncNow: () -> Unit,
    onCancelSync: () -> Unit,
    onClearCache: () -> Unit,
    firstRowFocusRequester: FocusRequester = remember { FocusRequester() },
    lastRowFocusRequester: FocusRequester = remember { FocusRequester() },
    upFromSectionFocusRequester: FocusRequester? = null,
    downFromSectionFocusRequester: FocusRequester? = null,
    onRequestRailFocus: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var draftUrl by rememberSaveable(settings.epgSourceUrl) { mutableStateOf(settings.epgSourceUrl) }
    var wasEditingUrl by remember { mutableStateOf(false) }

    val editUrlButtonFocusRequester = remember { FocusRequester() }
    val urlInputFocusRequester = remember { FocusRequester() }
    val firstScopeChipRequester = remember { FocusRequester() }
    val firstOffsetChipRequester = remember { FocusRequester() }
    val m3uHeadersOffRequester = remember { FocusRequester() }
    val m3uHeadersOnRequester = remember { FocusRequester() }
    val clearCacheButtonRequester = remember { FocusRequester() }

    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val view = LocalView.current

    val hideKeyboard: () -> Unit = {
        keyboardController?.hide()
        val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    val closeEditMode: (Boolean) -> Unit = { save ->
        hideKeyboard()
        focusManager.clearFocus(force = true)
        if (save) {
            onSaveSourceUrl(draftUrl.trim())
        } else {
            draftUrl = settings.epgSourceUrl
        }
        onSetEditingUrl(false)
    }

    LaunchedEffect(isEditingUrl) {
        if (isEditingUrl) {
            wasEditingUrl = true
            draftUrl = settings.epgSourceUrl
            withFrameNanos { }
            runCatching { urlInputFocusRequester.requestFocus() }
        } else if (wasEditingUrl) {
            wasEditingUrl = false
            hideKeyboard()
            withFrameNanos { }
            runCatching { firstRowFocusRequester.requestFocus() }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(CharcoalSurface)
            .border(1.dp, BorderSubtle, RectangleShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Section Header
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "XMLTV EPG Guide Sync",
                style = MaterialTheme.typography.titleMedium,
                color = PureWhite
            )
            Text(
                text = "Stream .xml or .xml.gz schedules filtered directly to your active channels",
                style = MaterialTheme.typography.bodySmall,
                color = NeutralGray
            )
        }

        HorizontalDivider(color = BorderSubtle)

        // EPG Source URL (non-trapping D-pad row + OK-activated inline edit mode)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "EPG Source URL",
                style = MaterialTheme.typography.labelLarge,
                color = PureWhite
            )

            if (isEditingUrl) {
                OutlinedTextField(
                    value = draftUrl,
                    onValueChange = { draftUrl = it },
                    placeholder = {
                        Text(
                            text = EpgSyncSettings.DEFAULT_EPG_URL,
                            color = NeutralGray
                        )
                    },
                    singleLine = true,
                    shape = RectangleShape,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { closeEditMode(true) }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DeepObsidian,
                        unfocusedContainerColor = DeepObsidian,
                        focusedBorderColor = PureWhite,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = PureWhite,
                        unfocusedTextColor = PureWhite
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(urlInputFocusRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                when (event.key) {
                                    Key.Escape -> {
                                        closeEditMode(false)
                                        true
                                    }
                                    Key.Enter, Key.NumPadEnter -> {
                                        closeEditMode(true)
                                        true
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        }
                        .testTag("epg_source_url_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TvFocusButton(
                        label = "Save",
                        icon = Icons.Filled.Check,
                        selected = true,
                        onClick = { closeEditMode(true) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("epg_source_url_save_button")
                    )
                    TvFocusButton(
                        label = "Cancel",
                        icon = Icons.Filled.Close,
                        onClick = { closeEditMode(false) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("epg_source_url_cancel_button")
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TvFocusContainer(
                        onClick = { onSetEditingUrl(true) },
                        unfocusedBackground = DeepObsidian,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(firstRowFocusRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown) {
                                    when (event.key) {
                                        Key.DirectionLeft -> {
                                            onRequestRailFocus()
                                            true
                                        }
                                        Key.DirectionRight -> {
                                            runCatching { editUrlButtonFocusRequester.requestFocus() }.isSuccess
                                        }
                                        Key.DirectionUp -> {
                                            upFromSectionFocusRequester?.let {
                                                runCatching { it.requestFocus() }.isSuccess
                                            } ?: false
                                        }
                                        Key.DirectionDown -> {
                                            runCatching { firstScopeChipRequester.requestFocus() }.isSuccess
                                        }
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            }
                            .testTag("epg_source_url_display_row")
                    ) { _, contentColor ->
                        Text(
                            text = settings.epgSourceUrl.ifBlank {
                                "Not set — enter .xml or .xml.gz URL"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (settings.epgSourceUrl.isBlank()) NeutralGray else contentColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TvFocusButton(
                        label = "Edit EPG URL",
                        icon = Icons.Filled.Edit,
                        onClick = { onSetEditingUrl(true) },
                        modifier = Modifier
                            .focusRequester(editUrlButtonFocusRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown) {
                                    when (event.key) {
                                        Key.DirectionLeft -> {
                                            runCatching { firstRowFocusRequester.requestFocus() }.isSuccess
                                        }
                                        Key.DirectionUp -> {
                                            upFromSectionFocusRequester?.let {
                                                runCatching { it.requestFocus() }.isSuccess
                                            } ?: false
                                        }
                                        Key.DirectionDown -> {
                                            runCatching { firstScopeChipRequester.requestFocus() }.isSuccess
                                        }
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            }
                            .testTag("epg_edit_url_button")
                    )
                }
            }
        }

        // Channel Scope
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Channel Scope",
                style = MaterialTheme.typography.labelLarge,
                color = PureWhite
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EpgChannelScope.entries.forEachIndexed { idx, scope ->
                    TvMonochromeChip(
                        label = scope.label,
                        selected = settings.scopeEnum == scope,
                        onClick = { onSetChannelScope(scope.value) },
                        modifier = Modifier
                            .then(if (idx == 0) Modifier.focusRequester(firstScopeChipRequester) else Modifier)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown) {
                                    when (event.key) {
                                        Key.DirectionLeft -> if (idx == 0) {
                                            onRequestRailFocus()
                                            true
                                        } else {
                                            false
                                        }
                                        Key.DirectionUp -> {
                                            runCatching { firstRowFocusRequester.requestFocus() }.isSuccess
                                        }
                                        Key.DirectionDown -> {
                                            runCatching { firstOffsetChipRequester.requestFocus() }.isSuccess
                                        }
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            }
                            .testTag("xmltv_scope_${scope.value.lowercase()}")
                    )
                }
            }
        }

        // Time Offset
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Time Offset",
                style = MaterialTheme.typography.labelLarge,
                color = PureWhite
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EpgSyncSettings.SUPPORTED_TIME_OFFSETS_MINUTES.forEachIndexed { idx, offsetMin ->
                    val hours = offsetMin / 60
                    val label = when {
                        hours > 0 -> "+${hours}h"
                        hours < 0 -> "${hours}h"
                        else -> "0h"
                    }
                    TvMonochromeChip(
                        label = label,
                        selected = settings.epgTimeOffsetMinutes == offsetMin,
                        onClick = { onSetTimeOffsetMinutes(offsetMin) },
                        modifier = Modifier
                            .then(if (idx == 0) Modifier.focusRequester(firstOffsetChipRequester) else Modifier)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown) {
                                    when (event.key) {
                                        Key.DirectionLeft -> if (idx == 0) {
                                            onRequestRailFocus()
                                            true
                                        } else {
                                            false
                                        }
                                        Key.DirectionUp -> {
                                            runCatching { firstScopeChipRequester.requestFocus() }.isSuccess
                                        }
                                        Key.DirectionDown -> {
                                            runCatching { m3uHeadersOffRequester.requestFocus() }.isSuccess
                                        }
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            }
                            .testTag("xmltv_offset_$offsetMin")
                    )
                }
            }
        }

        // Use M3U Header URLs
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
                    text = "Use M3U Header URLs",
                    style = MaterialTheme.typography.labelLarge,
                    color = PureWhite
                )
                Text(
                    text = "Also sync url-tvg / x-tvg-url feeds declared in enabled M3U playlists",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeutralGray
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TvMonochromeChip(
                    label = "Off",
                    selected = !settings.epgUseM3uHeaderUrls,
                    onClick = { onSetUseM3uHeaderUrls(false) },
                    modifier = Modifier
                        .focusRequester(m3uHeadersOffRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        onRequestRailFocus()
                                        true
                                    }
                                    Key.DirectionRight -> {
                                        runCatching { m3uHeadersOnRequester.requestFocus() }.isSuccess
                                    }
                                    Key.DirectionUp -> {
                                        runCatching { firstOffsetChipRequester.requestFocus() }.isSuccess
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
                        .testTag("xmltv_m3u_headers_off")
                )
                TvMonochromeChip(
                    label = "On",
                    selected = settings.epgUseM3uHeaderUrls,
                    onClick = { onSetUseM3uHeaderUrls(true) },
                    modifier = Modifier
                        .focusRequester(m3uHeadersOnRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        runCatching { m3uHeadersOffRequester.requestFocus() }.isSuccess
                                    }
                                    Key.DirectionUp -> {
                                        runCatching { firstOffsetChipRequester.requestFocus() }.isSuccess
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
                        .testTag("xmltv_m3u_headers_on")
                )
            }
        }

        HorizontalDivider(color = BorderSubtle)

        // Action Buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TvFocusButton(
                label = if (progress.isRunning) "Syncing EPG…" else "Sync EPG Now",
                icon = Icons.Filled.Sync,
                selected = !progress.isRunning,
                enabled = !progress.isRunning,
                onClick = onSyncNow,
                modifier = Modifier
                    .weight(1f)
                    .then(if (!progress.isRunning) Modifier.focusRequester(lastRowFocusRequester) else Modifier)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.DirectionLeft -> {
                                    onRequestRailFocus()
                                    true
                                }
                                Key.DirectionRight -> {
                                    runCatching { clearCacheButtonRequester.requestFocus() }.isSuccess
                                }
                                Key.DirectionUp -> {
                                    runCatching { m3uHeadersOffRequester.requestFocus() }.isSuccess
                                }
                                Key.DirectionDown -> {
                                    downFromSectionFocusRequester?.let {
                                        runCatching { it.requestFocus() }.isSuccess
                                    } ?: false
                                }
                                else -> false
                            }
                        } else {
                            false
                        }
                    }
                    .testTag("xmltv_sync_now_button")
            )
            if (progress.isRunning) {
                TvFocusButton(
                    label = "Cancel",
                    icon = Icons.Filled.Close,
                    onClick = onCancelSync,
                    modifier = Modifier
                        .focusRequester(lastRowFocusRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        onRequestRailFocus()
                                        true
                                    }
                                    Key.DirectionUp -> {
                                        runCatching { m3uHeadersOffRequester.requestFocus() }.isSuccess
                                    }
                                    Key.DirectionDown -> {
                                        downFromSectionFocusRequester?.let {
                                            runCatching { it.requestFocus() }.isSuccess
                                        } ?: false
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        }
                        .testTag("xmltv_cancel_sync_button")
                )
            }
            TvFocusButton(
                label = "Clear EPG",
                icon = Icons.Filled.DeleteSweep,
                enabled = !progress.isRunning,
                onClick = onClearCache,
                modifier = Modifier
                    .focusRequester(clearCacheButtonRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.DirectionLeft -> {
                                    runCatching { lastRowFocusRequester.requestFocus() }.isSuccess
                                }
                                Key.DirectionUp -> {
                                    runCatching { m3uHeadersOffRequester.requestFocus() }.isSuccess
                                }
                                Key.DirectionDown -> {
                                    downFromSectionFocusRequester?.let {
                                        runCatching { it.requestFocus() }.isSuccess
                                    } ?: false
                                }
                                else -> false
                            }
                        } else {
                            false
                        }
                    }
                    .testTag("xmltv_clear_cache_button")
            )
        }

        Text(
            text = "Updates automatically when a newer guide is published.",
            style = MaterialTheme.typography.bodySmall,
            color = MutedGray
        )

        // Live Progress & Diagnostics
        if (progress.isRunning) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (progress.totalSources > 1) {
                    val fraction = (progress.sourcesProcessed.toFloat() / progress.totalSources.toFloat())
                        .coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = PureWhite,
                        trackColor = BorderSubtle
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = PureWhite,
                        trackColor = BorderSubtle
                    )
                }

                val formattedPrograms = NumberFormat.getIntegerInstance(Locale.US)
                    .format(progress.programsImported)
                val statusText = progress.statusMessage.ifBlank { "Syncing EPG…" }
                val progressLine = if (progress.matchedChannels > 0) {
                    "$statusText • ${progress.matchedChannels} channels • $formattedPrograms programs"
                } else {
                    "$statusText • $formattedPrograms programs"
                }
                Text(
                    text = progressLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = PureWhite,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("xmltv_live_progress")
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val lastSyncedText = if (settings.epgLastSyncMs > 0L) {
                    val datePart = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.US)
                        .format(Date(settings.epgLastSyncMs))
                    val timePart = TimeFormatters.formatClock(settings.epgLastSyncMs, use24HourClock)
                    "$datePart • $timePart"
                } else {
                    "Never"
                }
                Text(
                    text = "Last synced: $lastSyncedText",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeutralGray,
                    modifier = Modifier.testTag("xmltv_last_synced")
                )

                val diagnosticSummary = settings.epgLastSummary.ifBlank {
                    progress.errorMessage.orEmpty()
                }
                if (diagnosticSummary.isNotBlank()) {
                    val isErrorSummary = diagnosticSummary.startsWith("Sync failed", ignoreCase = true) ||
                        diagnosticSummary.startsWith("No ", ignoreCase = true) ||
                        progress.errorMessage != null
                    Text(
                        text = diagnosticSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isErrorSummary) PureWhite else MutedGray,
                        fontWeight = if (isErrorSummary) FontWeight.Medium else FontWeight.Normal,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (isErrorSummary) {
                                    Modifier
                                        .background(CharcoalElevated)
                                        .border(1.dp, PureWhite.copy(alpha = 0.35f), RectangleShape)
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                } else {
                                    Modifier
                                }
                            )
                            .testTag("xmltv_last_summary")
                    )
                }
            }
        }
    }
}
