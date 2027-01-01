package com.example.ui.screens

import android.content.Context
import android.graphics.Color as AndroidColor
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import androidx.media3.exoplayer.ExoPlayer
import com.example.R
import com.example.data.local.ChannelEntity
import com.example.data.local.EpgProgramEntity
import com.example.player.PlayerPlaybackState
import com.example.ui.LiveNavDepth
import com.example.ui.components.ChannelLogoAvatar
import com.example.ui.components.LivePulseBadge
import com.example.ui.components.LiveVideoSurface
import com.example.ui.components.TimeFormatters
import com.example.ui.components.TvFocusIconButton
import com.example.ui.components.TvMenuRow
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CharcoalElevated
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.DeepObsidian
import com.example.ui.theme.MutedGray
import com.example.ui.theme.NeutralGray
import com.example.ui.theme.PureBlack
import com.example.ui.theme.PureWhite
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val SecondaryLightGray = Color(0xFFCCCCCC)
private val SmartGroupTextColor = Color(0xFFE2E2E2)
private val SmartGroupDividerColor = Color(0x3DFFFFFF)
private val RowDividerColor = Color(0x14FFFFFF)
private val VerticalHairlineColor = Color(0x1AFFFFFF)
private val FocusedSegmentBg = Color(0x33FFFFFF)
private val DimmedIconColor = Color(0x739A9A9A)
private val ProgressTrackColor = Color(0x29FFFFFF)
private val ChannelRowHeight = 64.dp
private val SearchRowHeight = 50.dp
private val CategoryPaddingExpanded = PaddingValues(horizontal = 16.dp, vertical = 13.dp)
private val CategoryPaddingCompact = PaddingValues(horizontal = 12.dp, vertical = 13.dp)
private val SearchRowPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
private val ChannelRowPadding = PaddingValues(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)

private fun isSmartCategory(category: String): Boolean =
    category == "All" || category == "Favorites" || category == "Recent"

private fun smartCategoryIcon(category: String) = when (category) {
    "All" -> Icons.Filled.GridView
    "Favorites" -> Icons.Filled.Star
    "Recent" -> Icons.Filled.History
    else -> null
}

@Composable
fun ChannelsScreen(
    isWideTv: Boolean,
    liveNavDepth: LiveNavDepth,
    isLivePreviewActive: Boolean,
    isImporting: Boolean,
    categoriesFocusTrigger: Int,
    channels: List<ChannelEntity>,
    categories: List<String>,
    categoryCounts: Map<String, Int>,
    selectedCategory: String,
    searchQuery: String,
    activeChannelId: Long?,
    pinnedChannel: ChannelEntity? = null,
    currentProgramByTvgId: Map<String, EpgProgramEntity>,
    nowMsProvider: () -> Long,
    onSelectCategory: (String) -> Unit,
    onEnterCategories: () -> Unit,
    onEnterChannels: (String) -> Unit,
    onStepBack: () -> Unit,
    onRequestRailFocus: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onChannelFocused: (ChannelEntity) -> Unit,
    onChannelClick: (ChannelEntity) -> Unit,
    onToggleFavorite: (ChannelEntity) -> Unit,
    onReturnToPinnedChannel: () -> Unit = {},
    onClosePinnedMini: () -> Unit = {},
    widePreviewPane: @Composable (Modifier) -> Unit,
    compactPreviewPane: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    var isSearchEditing by remember { mutableStateOf(false) }
    var searchEditHasFocus by remember { mutableStateOf(false) }
    var wasSearchEditing by remember { mutableStateOf(false) }
    var lastFocusedChannelId by remember { mutableStateOf<Long?>(null) }

    val categoryListState = rememberLazyListState()
    val channelListState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val categoryFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val channelFocusRequesters = remember { mutableMapOf<Long, FocusRequester>() }
    val searchRowFocusRequester = remember { FocusRequester() }
    val pinnedReturnFocusRequester = remember { FocusRequester() }
    val pinnedCloseFocusRequester = remember { FocusRequester() }

    val latestChannels = rememberUpdatedState(channels)
    val latestLiveNavDepth = rememberUpdatedState(liveNavDepth)
    val latestOnSelectCategory = rememberUpdatedState(onSelectCategory)
    val latestOnEnterChannels = rememberUpdatedState(onEnterChannels)
    val latestOnChannelFocused = rememberUpdatedState(onChannelFocused)
    val latestOnChannelClick = rememberUpdatedState(onChannelClick)
    val latestOnToggleFavorite = rememberUpdatedState(onToggleFavorite)
    val latestOnStepBack = rememberUpdatedState(onStepBack)

    // Non-state holder so cancelling/assigning the category debounce job never triggers recomposition.
    val categoryPreviewJobHolder = remember { object { var job: Job? = null } }
    DisposableEffect(Unit) {
        onDispose { categoryPreviewJobHolder.job?.cancel() }
    }

    val jumpToSearch: (Boolean) -> Unit = remember {
        { openKeyboard ->
            if (openKeyboard) {
                isSearchEditing = true
            } else {
                runCatching { searchRowFocusRequester.requestFocus() }
            }
        }
    }

    val focusChannelAtIndex: (Int) -> Unit = remember(scope, channelListState) {
        { targetIdx ->
            val currentChannels = latestChannels.value
            if (targetIdx in currentChannels.indices) {
                val targetId = currentChannels[targetIdx].id
                val existing = channelFocusRequesters[targetId]
                if (existing != null) {
                    runCatching { existing.requestFocus() }
                } else {
                    scope.launch {
                        channelListState.scrollToItem(targetIdx)
                        withFrameNanos { }
                        runCatching { channelFocusRequesters[targetId]?.requestFocus() }
                    }
                }
            }
        }
    }

    val handleChannelFocused: (ChannelEntity) -> Unit = remember {
        { channel ->
            lastFocusedChannelId = channel.id
            if (latestLiveNavDepth.value == LiveNavDepth.CHANNELS) {
                latestOnChannelFocused.value(channel)
            }
        }
    }

    val handleChannelClick: (ChannelEntity) -> Unit = remember {
        { channel -> latestOnChannelClick.value(channel) }
    }

    val handleToggleFavorite: (ChannelEntity) -> Unit = remember {
        { channel -> latestOnToggleFavorite.value(channel) }
    }

    val handleStepBack: () -> Unit = remember {
        { latestOnStepBack.value() }
    }

    val handleMoveUpToLeftmost: (Int) -> Unit = remember(focusChannelAtIndex) {
        { index ->
            if (index == 0) {
                runCatching { searchRowFocusRequester.requestFocus() }
            } else {
                focusChannelAtIndex(index - 1)
            }
        }
    }

    val handleMoveDownToLeftmost: (Int) -> Unit = remember(focusChannelAtIndex) {
        { index ->
            if (index + 1 < latestChannels.value.size) {
                focusChannelAtIndex(index + 1)
            }
        }
    }

    // Exit inline search editing whenever leaving CHANNELS depth, and cancel pending category preview debounce
    LaunchedEffect(liveNavDepth) {
        if (liveNavDepth != LiveNavDepth.CATEGORIES) {
            categoryPreviewJobHolder.job?.cancel()
        }
        if (liveNavDepth != LiveNavDepth.CHANNELS) {
            searchEditHasFocus = false
            isSearchEditing = false
            wasSearchEditing = false
        }
    }

    // Restore focus cleanly when exiting inline search editing
    LaunchedEffect(isSearchEditing) {
        if (isSearchEditing) {
            wasSearchEditing = true
        } else if (wasSearchEditing) {
            searchEditHasFocus = false
            wasSearchEditing = false
            if (liveNavDepth == LiveNavDepth.CHANNELS && isWideTv) {
                withFrameNanos { }
                val firstMatch = channels.firstOrNull()
                if (searchQuery.isNotBlank() && firstMatch != null) {
                    runCatching { channelFocusRequesters[firstMatch.id]?.requestFocus() }
                } else {
                    runCatching { searchRowFocusRequester.requestFocus() }
                }
            }
        }
    }

    val stepOutOneLayer: () -> Unit = {
        when {
            isSearchEditing -> {
                searchEditHasFocus = false
                isSearchEditing = false
            }
            liveNavDepth == LiveNavDepth.CHANNELS -> onStepBack()
            liveNavDepth == LiveNavDepth.CATEGORIES -> {
                onStepBack()
                onRequestRailFocus()
            }
        }
    }

    // Back navigation: Search -> CHANNELS -> CATEGORIES (video stays playing) -> RAIL (stops preview)
    BackHandler(enabled = isSearchEditing || liveNavDepth != LiveNavDepth.RAIL) {
        stepOutOneLayer()
    }

    // Explicit focus restoration into CATEGORIES (Col 2)
    LaunchedEffect(liveNavDepth, categoriesFocusTrigger) {
        if (isWideTv && liveNavDepth == LiveNavDepth.CATEGORIES) {
            val targetCategory = selectedCategory.takeIf { it in categories } ?: categories.firstOrNull()
            if (targetCategory != null) {
                val idx = categories.indexOf(targetCategory)
                val isVisible = categoryListState.layoutInfo.visibleItemsInfo.any { it.index == idx }
                if (idx >= 0 && !isVisible) {
                    categoryListState.scrollToItem(idx)
                    withFrameNanos { }
                }
                withFrameNanos { }
                runCatching { categoryFocusRequesters[targetCategory]?.requestFocus() }
            }
        }
    }

    // Explicit focus restoration into CHANNELS (Col 3) using a single-pass target lookup
    LaunchedEffect(liveNavDepth, selectedCategory) {
        if (isWideTv && liveNavDepth == LiveNavDepth.CHANNELS && !isSearchEditing) {
            withFrameNanos { }
            var targetIdx = -1
            var activeFallbackIdx = -1
            for (i in channels.indices) {
                val id = channels[i].id
                if (id == lastFocusedChannelId) {
                    targetIdx = i
                    break
                }
                if (activeFallbackIdx < 0 && id == activeChannelId) {
                    activeFallbackIdx = i
                }
            }
            val resolvedIdx = when {
                targetIdx >= 0 -> targetIdx
                activeFallbackIdx >= 0 -> activeFallbackIdx
                channels.isNotEmpty() -> 0
                else -> -1
            }
            if (resolvedIdx >= 0) {
                val targetId = channels[resolvedIdx].id
                val isVisible = channelListState.layoutInfo.visibleItemsInfo.any { it.index == resolvedIdx }
                if (!isVisible) {
                    channelListState.scrollToItem(resolvedIdx)
                    withFrameNanos { }
                }
                runCatching { channelFocusRequesters[targetId]?.requestFocus() }
            } else {
                runCatching { searchRowFocusRequester.requestFocus() }
            }
        }
    }

    if (!isWideTv) {
        CompactChannelsLayout(
            liveNavDepth = liveNavDepth,
            isLivePreviewActive = isLivePreviewActive,
            isImporting = isImporting,
            categories = categories,
            categoryCounts = categoryCounts,
            selectedCategory = selectedCategory,
            channels = channels,
            searchQuery = searchQuery,
            isSearchEditing = isSearchEditing,
            activeChannelId = activeChannelId,
            pinnedChannel = pinnedChannel,
            currentProgramByTvgId = currentProgramByTvgId,
            nowMsProvider = nowMsProvider,
            compactPreviewPane = compactPreviewPane,
            onEnterChannels = onEnterChannels,
            onStepBack = onStepBack,
            onToggleSearchEdit = { editing ->
                if (!editing) searchEditHasFocus = false
                isSearchEditing = editing
            },
            onSearchQueryChange = onSearchQueryChange,
            onChannelClick = handleChannelClick,
            onToggleFavorite = handleToggleFavorite,
            onReturnToPinnedChannel = onReturnToPinnedChannel,
            onClosePinnedMini = onClosePinnedMini,
            modifier = modifier
        )
        return
    }

    // Wide TV Layered 3-Column + Fixed 360.dp Right Preview Layout
    // Instant snapped widths without offscreen GPU alpha layers eliminate relayout & FBO jank on Google TV.
    val categoryWidth = when (liveNavDepth) {
        LiveNavDepth.RAIL -> 240.dp
        LiveNavDepth.CATEGORIES -> 220.dp
        LiveNavDepth.CHANNELS -> 136.dp
    }

    Row(
        modifier = modifier
            .fillMaxSize()
            .background(PureBlack)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape &&
                    (isSearchEditing || liveNavDepth != LiveNavDepth.RAIL)
                ) {
                    stepOutOneLayer()
                    true
                } else {
                    false
                }
            }
    ) {
        // Col 2: Categories Column (dimmed purely via isDimmed colors — zero offscreen GPU alpha layer)
        Column(
            modifier = Modifier
                .width(categoryWidth)
                .fillMaxHeight()
                .background(DeepObsidian)
                .drawBehind {
                    val strokePx = 0.5.dp.toPx()
                    drawLine(
                        color = BorderSubtle,
                        start = Offset(size.width - strokePx / 2f, 0f),
                        end = Offset(size.width - strokePx / 2f, size.height),
                        strokeWidth = strokePx
                    )
                }
        ) {
            LazyColumn(
                state = categoryListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(
                    items = categories,
                    key = { it },
                    contentType = { if (isSmartCategory(it)) "smart_category" else "group_category" }
                ) { category ->
                    val requester = remember(category) { FocusRequester() }
                    DisposableEffect(category) {
                        categoryFocusRequesters[category] = requester
                        onDispose { categoryFocusRequesters.remove(category) }
                    }
                    val isSelectedCategory = category == selectedCategory
                    val count = categoryCounts[category] ?: 0
                    val showCount = liveNavDepth != LiveNavDepth.CHANNELS
                    val isSmart = isSmartCategory(category)
                    val smartIcon = smartCategoryIcon(category)

                    Column {
                        TvMenuRow(
                            onClick = {
                                categoryPreviewJobHolder.job?.cancel()
                                latestOnEnterChannels.value(category)
                            },
                            onFocused = {
                                if (latestLiveNavDepth.value == LiveNavDepth.RAIL) {
                                    onEnterCategories()
                                }
                                categoryPreviewJobHolder.job?.cancel()
                                categoryPreviewJobHolder.job = scope.launch {
                                    delay(120L)
                                    latestOnSelectCategory.value(category)
                                }
                            },
                            isSelectedParent = isSelectedCategory && liveNavDepth != LiveNavDepth.RAIL,
                            isDimmed = liveNavDepth != LiveNavDepth.CATEGORIES,
                            showBottomDivider = category != "Recent",
                            contentPadding = if (liveNavDepth == LiveNavDepth.CHANNELS) {
                                CategoryPaddingCompact
                            } else {
                                CategoryPaddingExpanded
                            },
                            modifier = Modifier
                                .focusRequester(requester)
                                .onPreviewKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyDown) {
                                        when (event.key) {
                                            Key.DirectionRight -> {
                                                categoryPreviewJobHolder.job?.cancel()
                                                latestOnEnterChannels.value(category)
                                                true
                                            }
                                            Key.DirectionLeft -> {
                                                categoryPreviewJobHolder.job?.cancel()
                                                onStepBack()
                                                onRequestRailFocus()
                                                true
                                            }
                                            else -> false
                                        }
                                    } else {
                                        false
                                    }
                                }
                                .testTag("category_row_${category.lowercase().replace(" ", "_")}")
                        ) { isFocused, contentColor ->
                            val rowTextColor = when {
                                isFocused -> PureWhite
                                isSmart && liveNavDepth == LiveNavDepth.CATEGORIES -> SmartGroupTextColor
                                else -> contentColor
                            }
                            if (smartIcon != null) {
                                Icon(
                                    imageVector = smartIcon,
                                    contentDescription = null,
                                    tint = rowTextColor,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(
                                text = category,
                                style = MaterialTheme.typography.titleSmall,
                                color = rowTextColor,
                                fontWeight = when {
                                    isSmart -> FontWeight.Bold
                                    isFocused || isSelectedCategory -> FontWeight.SemiBold
                                    else -> FontWeight.Normal
                                },
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (showCount) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = count.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isFocused || isSmart) rowTextColor else NeutralGray,
                                    fontWeight = if (isSmart) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        // Visual monochrome separator between pinned smart groups (All/Favorites/Recent) and M3U groups
                        if (category == "Recent" && categories.size > 3) {
                            HorizontalDivider(
                                thickness = 1.dp,
                                color = SmartGroupDividerColor,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        if (liveNavDepth == LiveNavDepth.RAIL) {
            // RAIL depth: Col 3 hidden (0.dp), remaining area is pure black empty background
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(PureBlack)
            )
        } else {
            // Col 3: Channels Column (dimmed purely via isDimmed colors — zero offscreen GPU alpha layer)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(PureBlack)
                    .drawBehind {
                        val strokePx = 0.5.dp.toPx()
                        drawLine(
                            color = BorderSubtle,
                            start = Offset(size.width - strokePx / 2f, 0f),
                            end = Offset(size.width - strokePx / 2f, size.height),
                            strokeWidth = strokePx
                        )
                    }
            ) {
                if (pinnedChannel != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(SearchRowHeight)
                            .background(DeepObsidian)
                            .drawBehind {
                                val dividerPx = 1.dp.toPx()
                                drawRect(
                                    color = RowDividerColor,
                                    topLeft = Offset(0f, size.height - dividerPx),
                                    size = Size(size.width, dividerPx)
                                )
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TvMenuRow(
                            onClick = {
                                if (liveNavDepth == LiveNavDepth.CHANNELS) {
                                    onReturnToPinnedChannel()
                                } else {
                                    onEnterChannels(selectedCategory)
                                }
                            },
                            isSelectedParent = true,
                            isDimmed = liveNavDepth != LiveNavDepth.CHANNELS,
                            showBottomDivider = false,
                            contentPadding = SearchRowPadding,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .focusRequester(pinnedReturnFocusRequester)
                                .focusProperties { canFocus = !searchEditHasFocus }
                                .onPreviewKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyDown) {
                                        when (event.key) {
                                            Key.DirectionLeft -> {
                                                onStepBack()
                                                true
                                            }
                                            Key.DirectionRight -> {
                                                runCatching { pinnedCloseFocusRequester.requestFocus() }
                                                true
                                            }
                                            Key.DirectionDown -> {
                                                runCatching { searchRowFocusRequester.requestFocus() }
                                                true
                                            }
                                            else -> false
                                        }
                                    } else {
                                        false
                                    }
                                }
                                .testTag("pinned_return_row")
                        ) { isFocused, contentColor ->
                            Icon(
                                imageVector = Icons.Outlined.PictureInPictureAlt,
                                contentDescription = "Return to pinned channel",
                                tint = contentColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Return to ${pinnedChannel.name}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (isFocused) PureWhite else contentColor,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        InlineRowIconSegment(
                            icon = Icons.Filled.Close,
                            contentDescription = "Close mini preview",
                            isActive = true,
                            isDimmed = liveNavDepth != LiveNavDepth.CHANNELS,
                            onClick = {
                                onClosePinnedMini()
                                runCatching { searchRowFocusRequester.requestFocus() }
                            },
                            modifier = Modifier
                                .width(48.dp)
                                .fillMaxHeight()
                                .focusRequester(pinnedCloseFocusRequester)
                                .focusProperties { canFocus = !searchEditHasFocus }
                                .onPreviewKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyDown) {
                                        when (event.key) {
                                            Key.DirectionLeft -> {
                                                runCatching { pinnedReturnFocusRequester.requestFocus() }
                                                true
                                            }
                                            Key.DirectionDown -> {
                                                runCatching { searchRowFocusRequester.requestFocus() }
                                                true
                                            }
                                            else -> false
                                        }
                                    } else {
                                        false
                                    }
                                }
                                .testTag("pinned_close_row_button")
                        )
                    }
                }

                // Top Search Row (pinned at top; accessible anytime via Menu/Search or -> from ★)
                // Keeping the search TvMenuRow mounted behind InlineSearchEditRow until EditText gains focus
                // prevents Compose from dropping focus to Categories/Rail during handoff.
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(SearchRowHeight)
                            .drawBehind {
                                val dividerPx = 1.dp.toPx()
                                drawRect(
                                    color = RowDividerColor,
                                    topLeft = Offset(0f, size.height - dividerPx),
                                    size = Size(size.width, dividerPx)
                                )
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TvMenuRow(
                            onClick = {
                                if (liveNavDepth == LiveNavDepth.CHANNELS) {
                                    isSearchEditing = true
                                } else {
                                    onEnterChannels(selectedCategory)
                                }
                            },
                            isSelectedParent = searchQuery.isNotBlank(),
                            isDimmed = liveNavDepth != LiveNavDepth.CHANNELS,
                            showBottomDivider = false,
                            contentPadding = SearchRowPadding,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .focusRequester(searchRowFocusRequester)
                                .focusProperties { canFocus = !searchEditHasFocus }
                                .onPreviewKeyEvent { event ->
                                    if (isSearchEditing) return@onPreviewKeyEvent false
                                    if (event.type == KeyEventType.KeyDown) {
                                        when (event.key) {
                                            Key.DirectionLeft -> {
                                                onStepBack()
                                                true
                                            }
                                            Key.DirectionUp -> {
                                                if (pinnedChannel != null) {
                                                    runCatching { pinnedReturnFocusRequester.requestFocus() }
                                                    true
                                                } else {
                                                    false
                                                }
                                            }
                                            Key.DirectionDown -> {
                                                if (channels.isNotEmpty()) {
                                                    focusChannelAtIndex(0)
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
                                .testTag("channel_search_row")
                        ) { isFocused, contentColor ->
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = "Search channels",
                                tint = contentColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = if (searchQuery.isBlank()) "Search channels…" else searchQuery,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (searchQuery.isNotBlank() || isFocused) PureWhite else contentColor,
                                fontWeight = if (isFocused) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (searchQuery.isNotBlank()) {
                                Text(
                                    text = "${channels.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NeutralGray,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            } else if (liveNavDepth == LiveNavDepth.CHANNELS) {
                                Text(
                                    text = "Menu / →→",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MutedGray,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        if (searchQuery.isNotBlank()) {
                            InlineRowIconSegment(
                                icon = Icons.Filled.Close,
                                contentDescription = "Clear search",
                                isActive = true,
                                isDimmed = liveNavDepth != LiveNavDepth.CHANNELS,
                                onClick = { onSearchQueryChange("") },
                                modifier = Modifier
                                    .width(48.dp)
                                    .fillMaxHeight()
                                    .focusProperties { canFocus = !searchEditHasFocus }
                                    .onPreviewKeyEvent { event ->
                                        if (event.type == KeyEventType.KeyDown) {
                                            when (event.key) {
                                                Key.DirectionLeft -> {
                                                    runCatching { searchRowFocusRequester.requestFocus() }
                                                    true
                                                }
                                                Key.DirectionUp -> {
                                                    if (pinnedChannel != null) {
                                                        runCatching { pinnedReturnFocusRequester.requestFocus() }
                                                        true
                                                    } else {
                                                        false
                                                    }
                                                }
                                                Key.DirectionDown -> {
                                                    if (channels.isNotEmpty()) {
                                                        focusChannelAtIndex(0)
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
                                    .testTag("clear_search_row_button")
                            )
                        }
                    }

                    if (isSearchEditing) {
                        InlineSearchEditRow(
                            searchQuery = searchQuery,
                            onSearchQueryChange = onSearchQueryChange,
                            onFocusGained = { searchEditHasFocus = true },
                            onDone = {
                                searchEditHasFocus = false
                                isSearchEditing = false
                            }
                        )
                    }
                }

                if (channels.isEmpty()) {
                    EmptyCategoryState(selectedCategory = selectedCategory, isLoading = isImporting)
                } else {
                    LazyColumn(
                        state = channelListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        itemsIndexed(
                            items = channels,
                            key = { _, it -> it.id },
                            contentType = { _, _ -> "channel_row" }
                        ) { index, channel ->
                            val rowRequester = remember(channel.id) { FocusRequester() }
                            val favRequester = remember(channel.id) { FocusRequester() }
                            DisposableEffect(channel.id) {
                                channelFocusRequesters[channel.id] = rowRequester
                                onDispose { channelFocusRequesters.remove(channel.id) }
                            }
                            val isPlayingThis = isLivePreviewActive && channel.id == activeChannelId
                            val currentShow = currentProgramByTvgId[channel.tvgId]

                            LayeredChannelRow(
                                index = index,
                                channel = channel,
                                currentProgram = currentShow,
                                isPlaying = isPlayingThis,
                                isDimmed = liveNavDepth != LiveNavDepth.CHANNELS,
                                nowMsProvider = nowMsProvider,
                                rowFocusRequester = rowRequester,
                                favoriteFocusRequester = favRequester,
                                onChannelFocused = handleChannelFocused,
                                onChannelClick = handleChannelClick,
                                onToggleFavorite = handleToggleFavorite,
                                onStepBack = handleStepBack,
                                onJumpToSearch = jumpToSearch,
                                onMoveUpToLeftmost = handleMoveUpToLeftmost,
                                onMoveDownToLeftmost = handleMoveDownToLeftmost
                            )
                        }
                    }
                }
            }

            // Col 4: Fixed 360.dp Right Video + EPG Detail Panel (isolated composition scope)
            // Same width and tree slot in CATEGORIES and CHANNELS so LiveVideoSurface NEVER resizes or flickers
            widePreviewPane(
                Modifier
                    .width(360.dp)
                    .fillMaxHeight()
            )
        }
    }
}

@Composable
private fun LayeredChannelRow(
    index: Int,
    channel: ChannelEntity,
    currentProgram: EpgProgramEntity?,
    isPlaying: Boolean,
    isDimmed: Boolean,
    nowMsProvider: () -> Long,
    rowFocusRequester: FocusRequester,
    favoriteFocusRequester: FocusRequester,
    onChannelFocused: (ChannelEntity) -> Unit,
    onChannelClick: (ChannelEntity) -> Unit,
    onToggleFavorite: (ChannelEntity) -> Unit,
    onStepBack: () -> Unit,
    onJumpToSearch: (openKeyboard: Boolean) -> Unit = {},
    onMoveUpToLeftmost: (Int) -> Unit = {},
    onMoveDownToLeftmost: (Int) -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ChannelRowHeight)
            .drawBehind {
                val dividerPx = 1.dp.toPx()
                drawRect(
                    color = RowDividerColor,
                    topLeft = Offset(0f, size.height - dividerPx),
                    size = Size(size.width, dividerPx)
                )
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        TvMenuRow(
            onClick = { onChannelClick(channel) },
            onFocused = { onChannelFocused(channel) },
            isSelectedParent = isPlaying,
            isDimmed = isDimmed,
            showBottomDivider = false,
            contentPadding = ChannelRowPadding,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .focusRequester(rowFocusRequester)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.DirectionRight -> {
                                runCatching { favoriteFocusRequester.requestFocus() }
                                true
                            }
                            Key.DirectionLeft -> {
                                onStepBack()
                                true
                            }
                            Key.Search -> {
                                onJumpToSearch(true)
                                true
                            }
                            Key.Menu, Key.PageUp, Key.MediaFastForward, Key.Bookmark -> {
                                onJumpToSearch(false)
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                }
                .testTag("channel_card_${channel.number}")
        ) { isFocused, contentColor ->
            Text(
                text = channel.number.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = if (isFocused) PureWhite else NeutralGray,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.width(34.dp)
            )

            ChannelLogoAvatar(
                channel = channel,
                size = 34.dp,
                inverted = false
            )

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = channel.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = contentColor,
                        fontWeight = if (isFocused || isPlaying) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isPlaying) {
                        LivePulseBadge(label = "LIVE", inverted = false)
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = currentProgram?.title ?: channel.groupTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isFocused) SecondaryLightGray else NeutralGray,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )

                if (currentProgram != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .drawBehind {
                                val progress = TimeFormatters
                                    .programProgress(currentProgram, nowMsProvider())
                                    .coerceIn(0f, 1f)
                                drawRect(color = ProgressTrackColor)
                                if (progress > 0f) {
                                    drawRect(
                                        color = PureWhite,
                                        size = Size(size.width * progress, size.height)
                                    )
                                }
                            }
                    )
                }
            }
        }

        // Seamless inline favorite star separated by a single vertical hairline.
        // D-pad Right from ★ jumps straight to the top Search bar; Up/Down always moves to the leftmost row cell.
        InlineRowIconSegment(
            icon = if (channel.isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
            contentDescription = if (channel.isFavorite) "Remove from favorites" else "Add to favorites",
            isActive = channel.isFavorite,
            isDimmed = isDimmed,
            onClick = { onToggleFavorite(channel) },
            modifier = Modifier
                .width(50.dp)
                .fillMaxHeight()
                .focusRequester(favoriteFocusRequester)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.DirectionLeft -> {
                                runCatching { rowFocusRequester.requestFocus() }
                                true
                            }
                            Key.DirectionRight -> {
                                onJumpToSearch(false)
                                true
                            }
                            Key.DirectionUp -> {
                                onMoveUpToLeftmost(index)
                                true
                            }
                            Key.DirectionDown -> {
                                onMoveDownToLeftmost(index)
                                true
                            }
                            Key.Search -> {
                                onJumpToSearch(true)
                                true
                            }
                            Key.Menu, Key.PageUp, Key.MediaFastForward, Key.Bookmark -> {
                                onJumpToSearch(false)
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                }
                .testTag("favorite_channel_${channel.number}")
        )
    }
}

@Composable
private fun InlineRowIconSegment(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    isActive: Boolean,
    isDimmed: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }

    val bgColor = if (isFocused) FocusedSegmentBg else Color.Transparent
    val iconColor = when {
        isFocused -> PureWhite
        isActive -> PureWhite
        isDimmed -> DimmedIconColor
        else -> NeutralGray
    }

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .background(bgColor)
            .drawBehind {
                val divPx = 1.dp.toPx()
                drawRect(
                    color = VerticalHairlineColor,
                    topLeft = Offset(0f, 8.dp.toPx()),
                    size = Size(divPx, (size.height - 16.dp.toPx()).coerceAtLeast(0f))
                )
                if (isFocused) {
                    drawRect(
                        color = PureWhite,
                        topLeft = Offset.Zero,
                        size = Size(size.width, 3.dp.toPx())
                    )
                }
            }
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconColor,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
internal fun RightPreviewAndEpgPanel(
    isLivePreviewActive: Boolean,
    activeChannel: ChannelEntity?,
    currentProgram: EpgProgramEntity?,
    nextProgram: EpgProgramEntity?,
    exoPlayer: ExoPlayer,
    playbackState: PlayerPlaybackState,
    nowMs: Long,
    use24HourClock: Boolean,
    modifier: Modifier = Modifier
) {
    if (!isLivePreviewActive || activeChannel == null) {
        Box(
            modifier = modifier.background(PureBlack)
        )
        return
    }

    Column(
        modifier = modifier.background(DeepObsidian)
    ) {
        // Top 16:9 Live Video Preview (RESIZE_MODE_FIT always)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(PureBlack)
        ) {
            LiveVideoSurface(
                exoPlayer = exoPlayer,
                isFirstFrameRendered = playbackState.isFirstFrameRendered,
                modifier = Modifier.fillMaxSize()
            )

            // Compact top-left monochrome badge: LIVE • <Channel Name>
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .background(PureBlack.copy(alpha = 0.76f), RectangleShape)
                    .border(0.5.dp, BorderSubtle, RectangleShape)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LivePulseBadge(label = "LIVE", inverted = false)
                Text(
                    text = activeChannel.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = PureWhite,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (playbackState.isBuffering) {
                CircularProgressIndicator(
                    color = PureWhite,
                    strokeWidth = 2.dp,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(28.dp)
                )
            }

            if (playbackState.errorMessage != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(PureBlack.copy(alpha = 0.82f))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = playbackState.errorMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = NeutralGray,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Bottom EPG Detail Block
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(DeepObsidian)
                .drawBehind {
                    val strokePx = 0.5.dp.toPx()
                    drawLine(
                        color = BorderSubtle,
                        start = Offset(0f, 0f),
                        end = Offset(size.width, 0f),
                        strokeWidth = strokePx
                    )
                }
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (currentProgram != null) {
                val minsLeft = ((currentProgram.endTimeMs - nowMs) / 60_000L).coerceAtLeast(1L)
                val timeRange = TimeFormatters.formatTimeRange(
                    currentProgram.startTimeMs,
                    currentProgram.endTimeMs,
                    use24HourClock
                )

                Text(
                    text = currentProgram.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = PureWhite,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = "$timeRange  •  ${activeChannel.name}  •  $minsLeft min left",
                    style = MaterialTheme.typography.labelSmall,
                    color = SecondaryLightGray,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )

                LinearProgressIndicator(
                    progress = { TimeFormatters.programProgress(currentProgram, nowMs) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp),
                    color = PureWhite,
                    trackColor = CharcoalElevated
                )

                if (currentProgram.description.isNotBlank()) {
                    Text(
                        text = currentProgram.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = NeutralGray,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Text(
                    text = activeChannel.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = PureWhite,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = activeChannel.groupTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = SecondaryLightGray,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "No program information available.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeutralGray
                )
                Text(
                    text = "Press OK for Fullscreen",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedGray
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            if (nextProgram != null) {
                Text(
                    text = "Next: ${TimeFormatters.formatClock(nextProgram.startTimeMs, use24HourClock)} ${nextProgram.title}",
                    style = MaterialTheme.typography.labelMedium,
                    color = SecondaryLightGray,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (currentProgram != null) {
                Text(
                    text = "Press OK for Fullscreen",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedGray,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun InlineSearchEditRow(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onFocusGained: () -> Unit = {},
    onDone: () -> Unit
) {
    val latestOnChange = rememberUpdatedState(onSearchQueryChange)
    val latestOnFocusGained = rememberUpdatedState(onFocusGained)
    val latestOnDone = rememberUpdatedState(onDone)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .background(CharcoalSurface)
            .border(2.dp, PureWhite, RectangleShape),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Filled.Search,
            contentDescription = "Search channels",
            tint = PureWhite,
            modifier = Modifier
                .padding(start = 12.dp, end = 8.dp)
                .size(18.dp)
        )

        // Native EditText guarantees full Google TV Gboard D-pad, touch, and physical keyboard IME reliability
        AndroidView(
            factory = { ctx ->
                val showKeyboardFor: (EditText) -> Unit = { target ->
                    target.requestFocus()
                    val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    val shown = imm?.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT) == true
                    if (!shown) {
                        @Suppress("DEPRECATION")
                        imm?.showSoftInput(target, InputMethodManager.SHOW_FORCED)
                    }
                }

                object : EditText(ctx) {
                    override fun onKeyPreIme(keyCode: Int, event: KeyEvent?): Boolean {
                        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                            if (event?.action == KeyEvent.ACTION_UP) {
                                val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                                imm?.hideSoftInputFromWindow(windowToken, 0)
                                latestOnDone.value()
                            }
                            return true
                        }
                        return super.onKeyPreIme(keyCode, event)
                    }
                }.apply {
                    hint = "Search channels…"
                    setText(searchQuery)
                    setSelection(searchQuery.length)
                    setTextColor(AndroidColor.WHITE)
                    setHintTextColor(AndroidColor.parseColor("#9A9A9A"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    background = null
                    isSingleLine = true
                    maxLines = 1
                    gravity = Gravity.CENTER_VERTICAL
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                    isFocusable = true
                    isFocusableInTouchMode = true
                    setPadding(0, 18, 8, 18)
                    runCatching { ResourcesCompat.getFont(ctx, R.font.outfit) }
                        .getOrNull()
                        ?.let { typeface = it }

                    setOnFocusChangeListener { _, hasFocus ->
                        if (hasFocus) {
                            latestOnFocusGained.value()
                        }
                    }

                    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(v: View) {
                            showKeyboardFor(this@apply)
                            postDelayed({
                                if (isAttachedToWindow) {
                                    showKeyboardFor(this@apply)
                                }
                            }, 120L)
                        }

                        override fun onViewDetachedFromWindow(v: View) = Unit
                    })

                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                        override fun afterTextChanged(s: Editable?) {
                            val next = s?.toString().orEmpty()
                            latestOnChange.value(next)
                        }
                    })

                    setOnEditorActionListener { v, actionId, event ->
                        val isSubmit = actionId == EditorInfo.IME_ACTION_SEARCH ||
                            actionId == EditorInfo.IME_ACTION_DONE ||
                            actionId == EditorInfo.IME_ACTION_GO ||
                            (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                        if (isSubmit) {
                            val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                            imm?.hideSoftInputFromWindow(v.windowToken, 0)
                            latestOnDone.value()
                            true
                        } else {
                            false
                        }
                    }

                    post {
                        if (isAttachedToWindow) {
                            showKeyboardFor(this)
                        }
                    }
                }
            },
            update = { editText ->
                val current = editText.text?.toString().orEmpty()
                if (current != searchQuery) {
                    editText.setText(searchQuery)
                    editText.setSelection(searchQuery.length)
                }
            },
            onRelease = { editText ->
                val imm = editText.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.hideSoftInputFromWindow(editText.windowToken, 0)
            },
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 48.dp)
                .testTag("channel_search_input")
        )

        if (searchQuery.isNotEmpty()) {
            InlineRowIconSegment(
                icon = Icons.Filled.Close,
                contentDescription = "Clear search",
                isActive = true,
                isDimmed = false,
                onClick = { onSearchQueryChange("") },
                modifier = Modifier
                    .width(48.dp)
                    .fillMaxHeight()
                    .testTag("clear_search_button")
            )
        }

        InlineRowIconSegment(
            icon = Icons.Filled.Check,
            contentDescription = "Finish search",
            isActive = true,
            isDimmed = false,
            onClick = onDone,
            modifier = Modifier
                .width(48.dp)
                .fillMaxHeight()
                .testTag("done_search_button")
        )
    }
}

@Composable
private fun EmptyCategoryState(selectedCategory: String, isLoading: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    color = PureWhite,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(28.dp)
                )
                Text(
                    text = "Loading IPTV-org Global playlist…",
                    style = MaterialTheme.typography.titleSmall,
                    color = PureWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Syncing live channels from iptv-org.github.io",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeutralGray
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.LiveTv,
                    contentDescription = null,
                    tint = NeutralGray,
                    modifier = Modifier.size(30.dp)
                )
                Text(
                    text = "No channels in $selectedCategory",
                    style = MaterialTheme.typography.titleSmall,
                    color = PureWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Try another group or import an M3U playlist in Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NeutralGray
                )
            }
        }
    }
}

@Composable
internal fun CompactPreviewBanner(
    isLivePreviewActive: Boolean,
    activeChannel: ChannelEntity?,
    currentProgram: EpgProgramEntity?,
    nextProgram: EpgProgramEntity?,
    exoPlayer: ExoPlayer,
    playbackState: PlayerPlaybackState,
    use24HourClock: Boolean
) {
    if (!isLivePreviewActive || activeChannel == null) return
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .background(PureBlack)
    ) {
        LiveVideoSurface(
            exoPlayer = exoPlayer,
            isFirstFrameRendered = playbackState.isFirstFrameRendered,
            modifier = Modifier.fillMaxSize()
        )
        if (playbackState.isBuffering) {
            CircularProgressIndicator(
                color = PureWhite,
                strokeWidth = 2.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(24.dp)
            )
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(DeepObsidian)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = currentProgram?.title ?: activeChannel.name,
            style = MaterialTheme.typography.titleSmall,
            color = PureWhite,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (nextProgram != null) {
            Text(
                text = "Next: ${TimeFormatters.formatClock(nextProgram.startTimeMs, use24HourClock)} ${nextProgram.title}",
                style = MaterialTheme.typography.labelSmall,
                color = NeutralGray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Clean single-column compact layout for phones / narrow screens (< 840.dp).
 */
@Composable
private fun CompactChannelsLayout(
    liveNavDepth: LiveNavDepth,
    isLivePreviewActive: Boolean,
    isImporting: Boolean,
    categories: List<String>,
    categoryCounts: Map<String, Int>,
    selectedCategory: String,
    channels: List<ChannelEntity>,
    searchQuery: String,
    isSearchEditing: Boolean,
    activeChannelId: Long?,
    pinnedChannel: ChannelEntity?,
    currentProgramByTvgId: Map<String, EpgProgramEntity>,
    nowMsProvider: () -> Long,
    compactPreviewPane: @Composable () -> Unit,
    onEnterChannels: (String) -> Unit,
    onStepBack: () -> Unit,
    onToggleSearchEdit: (Boolean) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onChannelClick: (ChannelEntity) -> Unit,
    onToggleFavorite: (ChannelEntity) -> Unit,
    onReturnToPinnedChannel: () -> Unit,
    onClosePinnedMini: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(PureBlack)
    ) {
        if (liveNavDepth != LiveNavDepth.CHANNELS) {
            Text(
                text = "Live TV",
                style = MaterialTheme.typography.titleLarge,
                color = PureWhite,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
            )
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(
                    items = categories,
                    key = { it },
                    contentType = { if (isSmartCategory(it)) "smart_category" else "group_category" }
                ) { category ->
                    val count = categoryCounts[category] ?: 0
                    val isSmart = isSmartCategory(category)
                    val smartIcon = smartCategoryIcon(category)
                    Column {
                        TvMenuRow(
                            onClick = { onEnterChannels(category) },
                            isSelectedParent = category == selectedCategory,
                            showBottomDivider = category != "Recent",
                            modifier = Modifier.testTag("category_row_${category.lowercase().replace(" ", "_")}")
                        ) { isFocused, contentColor ->
                            val rowColor = if (isSmart && !isFocused) SmartGroupTextColor else contentColor
                            if (smartIcon != null) {
                                Icon(
                                    imageVector = smartIcon,
                                    contentDescription = null,
                                    tint = rowColor,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(
                                text = category,
                                style = MaterialTheme.typography.titleSmall,
                                color = rowColor,
                                fontWeight = if (isSmart) FontWeight.Bold else if (isFocused) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = count.toString(),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isSmart) rowColor else NeutralGray
                            )
                        }
                        if (category == "Recent" && categories.size > 3) {
                            HorizontalDivider(
                                thickness = 1.dp,
                                color = SmartGroupDividerColor,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        } else {
            // Compact category header with back button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DeepObsidian)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TvFocusIconButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to categories",
                    onClick = onStepBack,
                    size = 44.dp,
                    iconSize = 20.dp
                )
                Text(
                    text = selectedCategory,
                    style = MaterialTheme.typography.titleMedium,
                    color = PureWhite,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            compactPreviewPane()

            if (pinnedChannel != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(SearchRowHeight)
                        .background(DeepObsidian)
                        .drawBehind {
                            val dividerPx = 1.dp.toPx()
                            drawRect(
                                color = RowDividerColor,
                                topLeft = Offset(0f, size.height - dividerPx),
                                size = Size(size.width, dividerPx)
                            )
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TvMenuRow(
                        onClick = onReturnToPinnedChannel,
                        isSelectedParent = true,
                        showBottomDivider = false,
                        contentPadding = SearchRowPadding,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .testTag("pinned_return_row")
                    ) { _, contentColor ->
                        Icon(
                            imageVector = Icons.Outlined.PictureInPictureAlt,
                            contentDescription = "Return to pinned channel",
                            tint = contentColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Return to ${pinnedChannel.name}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentColor,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    InlineRowIconSegment(
                        icon = Icons.Filled.Close,
                        contentDescription = "Close mini preview",
                        isActive = true,
                        isDimmed = false,
                        onClick = onClosePinnedMini,
                        modifier = Modifier
                            .width(48.dp)
                            .fillMaxHeight()
                            .testTag("pinned_close_row_button")
                    )
                }
            }

            if (isSearchEditing) {
                InlineSearchEditRow(
                    searchQuery = searchQuery,
                    onSearchQueryChange = onSearchQueryChange,
                    onDone = { onToggleSearchEdit(false) }
                )
            } else {
                TvMenuRow(
                    onClick = { onToggleSearchEdit(true) },
                    modifier = Modifier.testTag("channel_search_row")
                ) { _, contentColor ->
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = "Search channels",
                        tint = contentColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (searchQuery.isBlank()) "Search channels…" else searchQuery,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (channels.isEmpty()) {
                EmptyCategoryState(selectedCategory = selectedCategory, isLoading = isImporting)
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(channels, key = { _, ch -> ch.id }) { index, channel ->
                        val isPlaying = isLivePreviewActive && channel.id == activeChannelId
                        val currentShow = currentProgramByTvgId[channel.tvgId]
                        val dummyRowReq = remember(channel.id) { FocusRequester() }
                        val dummyFavReq = remember(channel.id) { FocusRequester() }

                        LayeredChannelRow(
                            index = index,
                            channel = channel,
                            currentProgram = currentShow,
                            isPlaying = isPlaying,
                            isDimmed = false,
                            nowMsProvider = nowMsProvider,
                            rowFocusRequester = dummyRowReq,
                            favoriteFocusRequester = dummyFavReq,
                            onChannelFocused = {},
                            onChannelClick = onChannelClick,
                            onToggleFavorite = onToggleFavorite,
                            onStepBack = onStepBack
                        )
                    }
                }
            }
        }
    }
}
