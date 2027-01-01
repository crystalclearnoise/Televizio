package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.ChannelEntity
import com.example.data.local.EpgProgramEntity
import com.example.data.local.ReminderEntity
import com.example.ui.ProgramSelection
import com.example.ui.components.ChannelLogoAvatar
import com.example.ui.components.LivePulseBadge
import com.example.ui.components.TimeFormatters
import com.example.ui.components.TvFocusButton
import com.example.ui.components.TvMonochromeChip
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.DeepObsidian
import com.example.ui.theme.NeutralGray
import com.example.ui.theme.OffWhite
import com.example.ui.theme.PureBlack
import com.example.ui.theme.PureWhite
import kotlinx.coroutines.launch
import java.util.Calendar

private const val MINUTES_PER_SLOT = 30
private val CHANNEL_COLUMN_WIDTH = 144.dp
private val ROW_HEIGHT = 68.dp
private val DP_PER_MINUTE = 4.2f

private val EpgRowDividerColor = Color(0x14FFFFFF)
private val EpgSideHairlineColor = Color(0x26FFFFFF)
private val EpgChannelRightDividerColor = Color(0x24FFFFFF)
private val EpgLiveTintColor = Color(0x10FFFFFF)
private val EpgFocusedFillColor = Color(0x33FFFFFF)
private val EpgProgressTrackColor = Color(0x29FFFFFF)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpgGuideScreen(
    channels: List<ChannelEntity>,
    categories: List<String>,
    selectedCategory: String,
    programsByTvgId: Map<String, List<EpgProgramEntity>>,
    reminders: List<ReminderEntity>,
    activeChannelId: Long?,
    nowMs: Long,
    use24HourClock: Boolean,
    selectedProgramDetail: ProgramSelection?,
    onSelectCategory: (String) -> Unit,
    onProgramClick: (ChannelEntity, EpgProgramEntity) -> Unit,
    onDismissProgramDetail: () -> Unit,
    onWatchChannel: (ChannelEntity) -> Unit,
    onToggleReminder: (ChannelEntity, EpgProgramEntity) -> Unit,
    onAskAiSimilar: (ChannelEntity, EpgProgramEntity) -> Unit,
    focusEntryTrigger: Int = 0,
    canReturnToRail: Boolean = false,
    onRequestRailFocus: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val reminderIds = remember(reminders) { reminders.map { it.programId }.toSet() }
    val entryFocusRequester = remember { FocusRequester() }
    val firstCategoryFocusRequester = remember { FocusRequester() }
    val nowProgramFocusRequesters = remember { mutableMapOf<Long, FocusRequester>() }
    val epgListState = rememberLazyListState()

    BackHandler(enabled = selectedProgramDetail != null || canReturnToRail) {
        if (selectedProgramDetail != null) {
            onDismissProgramDetail()
        } else {
            onRequestRailFocus()
        }
    }

    LaunchedEffect(focusEntryTrigger) {
        if (focusEntryTrigger > 0) {
            withFrameNanos { }
            withFrameNanos { }
            runCatching { entryFocusRequester.requestFocus() }
        }
    }

    val timelineStartMs = remember(nowMs / 1_800_000L) {
        Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.HOUR_OF_DAY, -1)
        }.timeInMillis
    }
    val totalSlots = 24
    val totalMinutes = totalSlots * MINUTES_PER_SLOT
    val timelineEndMs = timelineStartMs + totalMinutes * 60_000L
    val timelineTotalWidth = (totalMinutes * DP_PER_MINUTE).dp
    val nowOffsetDp = (((nowMs - timelineStartMs).coerceAtLeast(0L) / 60_000f) * DP_PER_MINUTE).dp

    val horizontalScrollState = rememberScrollState()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val nowScrollTargetPx = remember(nowOffsetDp, density) {
        with(density) { (nowOffsetDp - 28.dp).coerceAtLeast(0.dp).roundToPx() }
    }

    val jumpToNow: () -> Unit = {
        scope.launch { horizontalScrollState.animateScrollTo(nowScrollTargetPx) }
    }

    val focusNowProgramAtRow: (Int) -> Unit = { targetIndex ->
        if (targetIndex in channels.indices) {
            val targetChannelId = channels[targetIndex].id
            scope.launch {
                // Keep horizontal timeline aligned around "Now" when stepping vertically between rows
                if (kotlin.math.abs(horizontalScrollState.value - nowScrollTargetPx) > 120) {
                    horizontalScrollState.scrollTo(nowScrollTargetPx)
                }
                val visible = epgListState.layoutInfo.visibleItemsInfo.any { it.index == targetIndex }
                if (!visible) {
                    epgListState.scrollToItem(targetIndex)
                    withFrameNanos { }
                }
                val req = nowProgramFocusRequesters[targetChannelId]
                if (req != null) {
                    runCatching { req.requestFocus() }
                } else {
                    epgListState.scrollToItem(targetIndex)
                    withFrameNanos { }
                    runCatching { nowProgramFocusRequesters[targetChannelId]?.requestFocus() }
                }
            }
        }
    }

    LaunchedEffect(timelineStartMs) {
        horizontalScrollState.scrollTo(nowScrollTargetPx)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(PureBlack)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    if (selectedProgramDetail != null) {
                        onDismissProgramDetail()
                        true
                    } else if (canReturnToRail) {
                        onRequestRailFocus()
                        true
                    } else {
                        false
                    }
                } else {
                    false
                }
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "TV Guide",
                    style = MaterialTheme.typography.headlineMedium,
                    color = PureWhite
                )
                Text(
                    text = "Select any programme for details, reminders, or live playback",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeutralGray
                )
            }

            TvFocusButton(
                label = "Now",
                icon = Icons.Filled.Schedule,
                selected = true,
                onClick = jumpToNow,
                modifier = Modifier
                    .focusRequester(entryFocusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.DirectionLeft -> {
                                    onRequestRailFocus()
                                    true
                                }
                                Key.DirectionDown -> {
                                    if (categories.isNotEmpty()) {
                                        runCatching { firstCategoryFocusRequester.requestFocus() }
                                        true
                                    } else if (channels.isNotEmpty()) {
                                        focusNowProgramAtRow(0)
                                        true
                                    } else {
                                        false
                                    }
                                }
                                else -> false
                            }
                        } else {
                            false
                        }
                    }
                    .testTag("epg_jump_now_button")
            )
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(bottom = 8.dp)
        ) {
            itemsIndexed(
                items = categories,
                key = { _, it -> it },
                contentType = { _, _ -> "epg_category" }
            ) { index, cat ->
                TvMonochromeChip(
                    label = cat,
                    selected = cat == selectedCategory,
                    onClick = { onSelectCategory(cat) },
                    modifier = Modifier
                        .then(if (index == 0) Modifier.focusRequester(firstCategoryFocusRequester) else Modifier)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                when (event.key) {
                                    Key.DirectionLeft -> {
                                        if (index == 0) {
                                            onRequestRailFocus()
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                    Key.DirectionUp -> {
                                        runCatching { entryFocusRequester.requestFocus() }
                                        true
                                    }
                                    Key.DirectionDown -> {
                                        if (channels.isNotEmpty()) {
                                            focusNowProgramAtRow(0)
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        }
                )
            }
        }

        // Minimalist Sticky Time Ruler Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(CharcoalSurface)
                .drawBehind {
                    val linePx = 1.dp.toPx()
                    drawRect(
                        color = EpgRowDividerColor,
                        topLeft = Offset(0f, 0f),
                        size = Size(size.width, linePx)
                    )
                    drawRect(
                        color = EpgSideHairlineColor,
                        topLeft = Offset(0f, size.height - linePx),
                        size = Size(size.width, linePx)
                    )
                }
        ) {
            Box(
                modifier = Modifier
                    .width(CHANNEL_COLUMN_WIDTH)
                    .fillMaxHeight()
                    .drawBehind {
                        val linePx = 1.dp.toPx()
                        drawRect(
                            color = EpgChannelRightDividerColor,
                            topLeft = Offset(size.width - linePx, 0f),
                            size = Size(linePx, size.height)
                        )
                    }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = "CHANNELS",
                    style = MaterialTheme.typography.labelSmall,
                    color = NeutralGray,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .horizontalScroll(horizontalScrollState)
            ) {
                Row(modifier = Modifier.width(timelineTotalWidth)) {
                    for (slot in 0 until totalSlots) {
                        val slotTime = timelineStartMs + slot * MINUTES_PER_SLOT * 60_000L
                        Box(
                            modifier = Modifier
                                .width((MINUTES_PER_SLOT * DP_PER_MINUTE).dp)
                                .fillMaxHeight()
                                .drawBehind {
                                    val linePx = 1.dp.toPx()
                                    drawRect(
                                        color = EpgRowDividerColor,
                                        topLeft = Offset(0f, 8.dp.toPx()),
                                        size = Size(linePx, size.height - 16.dp.toPx())
                                    )
                                }
                                .padding(start = 8.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = TimeFormatters.formatClock(slotTime, use24HourClock),
                                style = MaterialTheme.typography.labelMedium,
                                color = NeutralGray
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .offset(x = nowOffsetDp)
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(PureWhite)
                )
            }
        }

        LazyColumn(
            state = epgListState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            itemsIndexed(
                items = channels,
                key = { _, it -> it.id },
                contentType = { _, _ -> "epg_channel_row" }
            ) { rowIndex, channel ->
                val isCurrent = channel.id == activeChannelId
                val shows = remember(channel.tvgId, programsByTvgId, timelineStartMs, timelineEndMs) {
                    programsByTvgId[channel.tvgId].orEmpty()
                        .filter { it.endTimeMs > timelineStartMs && it.startTimeMs < timelineEndMs }
                }
                val nowProgramId = remember(shows, nowMs) {
                    shows.firstOrNull { nowMs in it.startTimeMs until it.endTimeMs }?.id
                        ?: shows.firstOrNull { it.endTimeMs > nowMs }?.id
                        ?: shows.firstOrNull()?.id
                }

                val nowSlotRequester = remember(channel.id) { FocusRequester() }
                val channelCellRequester = remember(channel.id) { FocusRequester() }
                DisposableEffect(channel.id) {
                    nowProgramFocusRequesters[channel.id] = nowSlotRequester
                    onDispose { nowProgramFocusRequesters.remove(channel.id) }
                }

                val onMoveUp = {
                    if (rowIndex > 0) {
                        focusNowProgramAtRow(rowIndex - 1)
                    } else if (categories.isNotEmpty()) {
                        runCatching { firstCategoryFocusRequester.requestFocus() }
                    } else {
                        runCatching { entryFocusRequester.requestFocus() }
                    }
                    Unit
                }
                val onMoveDown = {
                    if (rowIndex + 1 < channels.size) {
                        focusNowProgramAtRow(rowIndex + 1)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ROW_HEIGHT)
                        .background(PureBlack)
                        .drawBehind {
                            val dividerPx = 1.dp.toPx()
                            drawRect(
                                color = EpgRowDividerColor,
                                topLeft = Offset(0f, size.height - dividerPx),
                                size = Size(size.width, dividerPx)
                            )
                        }
                ) {
                    MinimalEpgChannelCell(
                        channel = channel,
                        isCurrent = isCurrent,
                        onClick = { onWatchChannel(channel) },
                        modifier = Modifier
                            .width(CHANNEL_COLUMN_WIDTH)
                            .fillMaxHeight()
                            .focusRequester(channelCellRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown) {
                                    when (event.key) {
                                        Key.DirectionLeft -> {
                                            onRequestRailFocus()
                                            true
                                        }
                                        Key.DirectionRight -> {
                                            runCatching { nowSlotRequester.requestFocus() }
                                            true
                                        }
                                        Key.DirectionUp -> {
                                            onMoveUp()
                                            true
                                        }
                                        Key.DirectionDown -> {
                                            onMoveDown()
                                            true
                                        }
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            }
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .horizontalScroll(horizontalScrollState)
                            .background(PureBlack)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(timelineTotalWidth)
                                .fillMaxHeight()
                        ) {
                            if (shows.isEmpty()) {
                                MinimalEpgEmptySlot(
                                    channelName = channel.name,
                                    onClick = { onWatchChannel(channel) },
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .focusRequester(nowSlotRequester)
                                        .onPreviewKeyEvent { event ->
                                            if (event.type == KeyEventType.KeyDown) {
                                                when (event.key) {
                                                    Key.DirectionLeft -> {
                                                        runCatching { channelCellRequester.requestFocus() }
                                                        true
                                                    }
                                                    Key.DirectionUp -> {
                                                        onMoveUp()
                                                        true
                                                    }
                                                    Key.DirectionDown -> {
                                                        onMoveDown()
                                                        true
                                                    }
                                                    else -> false
                                                }
                                            } else {
                                                false
                                            }
                                        }
                                )
                            } else {
                                shows.forEachIndexed { showIdx, program ->
                                    val clippedStart = maxOf(program.startTimeMs, timelineStartMs)
                                    val clippedEnd = minOf(program.endTimeMs, timelineEndMs)
                                    val offsetMin = (clippedStart - timelineStartMs) / 60_000f
                                    val durMin = ((clippedEnd - clippedStart) / 60_000f).coerceAtLeast(15f)
                                    val isLiveNow = nowMs in program.startTimeMs until program.endTimeMs
                                    val hasReminder = reminderIds.contains(program.id)
                                    val isNowTarget = program.id == nowProgramId

                                    MinimalEpgProgramSlot(
                                        program = program,
                                        isLiveNow = isLiveNow,
                                        hasReminder = hasReminder,
                                        nowMs = nowMs,
                                        use24HourClock = use24HourClock,
                                        drawRightHairline = showIdx == shows.lastIndex,
                                        onClick = { onProgramClick(channel, program) },
                                        modifier = Modifier
                                            .offset(x = (offsetMin * DP_PER_MINUTE).dp)
                                            .width((durMin * DP_PER_MINUTE).coerceAtLeast(64f).dp)
                                            .fillMaxHeight()
                                            .then(if (isNowTarget) Modifier.focusRequester(nowSlotRequester) else Modifier)
                                            .onPreviewKeyEvent { event ->
                                                if (event.type == KeyEventType.KeyDown) {
                                                    when (event.key) {
                                                        Key.DirectionLeft -> {
                                                            if (showIdx == 0) {
                                                                runCatching { channelCellRequester.requestFocus() }
                                                                true
                                                            } else {
                                                                false
                                                            }
                                                        }
                                                        Key.DirectionUp -> {
                                                            onMoveUp()
                                                            true
                                                        }
                                                        Key.DirectionDown -> {
                                                            onMoveDown()
                                                            true
                                                        }
                                                        else -> false
                                                    }
                                                } else {
                                                    false
                                                }
                                            }
                                            .testTag("epg_program_${program.id}")
                                    )
                                }
                            }

                            // Crisp vertical "Now" timeline indicator
                            Box(
                                modifier = Modifier
                                    .offset(x = nowOffsetDp)
                                    .width(1.5.dp)
                                    .fillMaxHeight()
                                    .background(PureWhite.copy(alpha = 0.85f))
                            )
                        }
                    }
                }
            }
        }
    }

    if (selectedProgramDetail != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val channel = selectedProgramDetail.channel
        val program = selectedProgramDetail.program
        val isLive = nowMs in program.startTimeMs until program.endTimeMs
        val hasReminder = reminderIds.contains(program.id)

        ModalBottomSheet(
            onDismissRequest = onDismissProgramDetail,
            sheetState = sheetState,
            shape = RectangleShape,
            dragHandle = null,
            containerColor = DeepObsidian
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ChannelLogoAvatar(channel = channel, size = 44.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "${channel.number} • ${channel.name}",
                                style = MaterialTheme.typography.labelLarge,
                                color = NeutralGray
                            )
                            if (isLive) LivePulseBadge()
                        }
                        Text(
                            text = program.title,
                            style = MaterialTheme.typography.headlineSmall,
                            color = PureWhite
                        )
                    }
                }

                Text(
                    text = "${TimeFormatters.formatTimeRange(program.startTimeMs, program.endTimeMs, use24HourClock)} • ${TimeFormatters.formatDurationMinutes(program.startTimeMs, program.endTimeMs)} • ${program.category} • ${program.rating}",
                    style = MaterialTheme.typography.labelMedium,
                    color = NeutralGray
                )

                if (isLive) {
                    LinearProgressIndicator(
                        progress = { TimeFormatters.programProgress(program, nowMs) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = PureWhite,
                        trackColor = BorderSubtle
                    )
                }

                Text(
                    text = program.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = NeutralGray
                )

                TvFocusButton(
                    label = "Watch ${channel.name} Live",
                    icon = Icons.Filled.PlayArrow,
                    selected = true,
                    onClick = {
                        onDismissProgramDetail()
                        onWatchChannel(channel)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("epg_watch_channel_button")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TvFocusButton(
                        label = if (hasReminder) "Reminder Saved" else "Remind Me",
                        icon = if (hasReminder) Icons.Filled.NotificationsActive else Icons.Filled.NotificationsNone,
                        selected = hasReminder,
                        onClick = { onToggleReminder(channel, program) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("epg_reminder_button")
                    )
                    TvFocusButton(
                        label = "AI Similar",
                        icon = Icons.Filled.AutoAwesome,
                        onClick = { onAskAiSimilar(channel, program) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("epg_ask_ai_similar_button")
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun MinimalEpgChannelCell(
    channel: ChannelEntity,
    isCurrent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }

    val bgColor = when {
        isFocused -> EpgFocusedFillColor
        isCurrent -> EpgLiveTintColor
        else -> DeepObsidian
    }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .background(bgColor)
            .drawBehind {
                val divPx = 1.dp.toPx()
                drawRect(
                    color = EpgChannelRightDividerColor,
                    topLeft = Offset(size.width - divPx, 0f),
                    size = Size(divPx, size.height)
                )
                if (isFocused) {
                    drawRect(
                        color = PureWhite,
                        topLeft = Offset.Zero,
                        size = Size(4.dp.toPx(), size.height)
                    )
                }
            }
            .onFocusChanged { isFocused = it.isFocused }
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyUp &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter)
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            .focusable()
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ChannelLogoAvatar(channel = channel, size = 30.dp, inverted = false)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = channel.number.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isFocused) PureWhite else NeutralGray,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = channel.name,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isFocused || isCurrent) PureWhite else OffWhite,
                    fontWeight = if (isFocused || isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Minimalist borderless EPG programme slot separated solely by clean vertical side hairlines
 * (matching Live TV favorite dividers and the Fullscreen OSD action bar).
 */
@Composable
private fun MinimalEpgProgramSlot(
    program: EpgProgramEntity,
    isLiveNow: Boolean,
    hasReminder: Boolean,
    nowMs: Long,
    use24HourClock: Boolean,
    drawRightHairline: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }

    val bgColor = when {
        isFocused -> EpgFocusedFillColor
        isLiveNow -> EpgLiveTintColor
        else -> Color.Transparent
    }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .background(bgColor)
            .drawBehind {
                val divPx = 1.dp.toPx()
                val insetPx = 8.dp.toPx()
                val lineHeight = (size.height - insetPx * 2f).coerceAtLeast(0f)

                // Left vertical hairline separating adjacent programmes
                drawRect(
                    color = EpgSideHairlineColor,
                    topLeft = Offset(0f, insetPx),
                    size = Size(divPx, lineHeight)
                )
                if (drawRightHairline) {
                    drawRect(
                        color = EpgSideHairlineColor,
                        topLeft = Offset(size.width - divPx, insetPx),
                        size = Size(divPx, lineHeight)
                    )
                }
                if (isFocused) {
                    drawRect(
                        color = PureWhite,
                        topLeft = Offset.Zero,
                        size = Size(size.width, 3.dp.toPx())
                    )
                }
            }
            .onFocusChanged { isFocused = it.isFocused }
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyUp &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter)
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            .focusable()
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = program.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (isFocused || isLiveNow) PureWhite else OffWhite,
                    fontWeight = if (isFocused || isLiveNow) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (hasReminder) {
                    Icon(
                        imageVector = Icons.Filled.NotificationsActive,
                        contentDescription = "Reminder set",
                        tint = PureWhite,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
            Text(
                text = "${TimeFormatters.formatTimeRange(program.startTimeMs, program.endTimeMs, use24HourClock)} • ${program.category}",
                style = MaterialTheme.typography.labelSmall,
                color = if (isFocused) PureWhite.copy(alpha = 0.85f) else NeutralGray,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            if (isLiveNow) {
                LinearProgressIndicator(
                    progress = { TimeFormatters.programProgress(program, nowMs) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = PureWhite,
                    trackColor = EpgProgressTrackColor
                )
            }
        }
    }
}

@Composable
private fun MinimalEpgEmptySlot(
    channelName: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .background(if (isFocused) EpgFocusedFillColor else Color.Transparent)
            .drawBehind {
                if (isFocused) {
                    drawRect(
                        color = PureWhite,
                        topLeft = Offset.Zero,
                        size = Size(size.width, 3.dp.toPx())
                    )
                }
            }
            .onFocusChanged { isFocused = it.isFocused }
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyUp &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter)
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            .focusable()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            text = "$channelName — Live Broadcast",
            style = MaterialTheme.typography.bodySmall,
            color = if (isFocused) PureWhite else NeutralGray,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
