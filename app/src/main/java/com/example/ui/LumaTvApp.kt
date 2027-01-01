package com.example.ui

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarViewDay
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarViewDay
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.ChannelEntity
import com.example.data.local.EpgProgramEntity
import com.example.ui.components.MiniVideoSurface
import com.example.ui.components.TvMenuRow
import com.example.ui.screens.AiCuratorScreen
import com.example.ui.screens.ChannelsScreen
import com.example.ui.screens.CompactPreviewBanner
import com.example.ui.screens.EpgGuideScreen
import com.example.ui.screens.FullscreenPlayerScreen
import com.example.ui.screens.PlaylistsScreen
import com.example.ui.screens.RightPreviewAndEpgPanel
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.DeepObsidian
import com.example.ui.theme.PureBlack
import com.example.ui.theme.PureWhite
import kotlinx.coroutines.delay

@Composable
fun LumaTvApp(viewModel: LumaTvViewModel) {
    val snackbarHostState = remember { SnackbarHostState() }

    // Root ONLY collects navigation shell state so playback/EPG/clock updates NEVER recompose the entire app.
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val liveNavDepth by viewModel.liveNavDepth.collectAsStateWithLifecycle()
    val isFullscreen by viewModel.isFullscreenPlayer.collectAsStateWithLifecycle()

    val railFocusRequesters = remember { AppTab.entries.associateWith { FocusRequester() } }
    val keyboardController = LocalSoftwareKeyboardController.current
    val rootView = LocalView.current

    var isRailFocused by remember { mutableStateOf(true) }
    var categoriesFocusTrigger by remember { mutableIntStateOf(0) }
    var contentFocusTrigger by remember { mutableIntStateOf(0) }
    var showBootSplash by rememberSaveable { mutableStateOf(true) }

    val requestRailFocus: (AppTab) -> Unit = { tab ->
        keyboardController?.hide()
        val imm = rootView.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(rootView.windowToken, 0)
        if (tab == AppTab.LIVE && liveNavDepth != LiveNavDepth.RAIL) {
            viewModel.returnToLiveRail()
        }
        runCatching { railFocusRequesters.getValue(tab).requestFocus() }
    }

    LaunchedEffect(Unit) {
        if (showBootSplash) {
            delay(850)
            showBootSplash = false
        }
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var hasResumedOnce by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (hasResumedOnce) {
                    viewModel.checkEpgUpdatesQuietly()
                    viewModel.checkDriveSyncOnResumeQuietly()
                } else {
                    hasResumedOnce = true
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PureBlack)
    ) {
        if (isFullscreen) {
            FullscreenPlayerHost(
                viewModel = viewModel,
                onClose = {
                    viewModel.closeFullscreenPlayer()
                    if (selectedTab != AppTab.LIVE) {
                        contentFocusTrigger++
                    }
                }
            )
        } else {
            Scaffold(
                containerColor = PureBlack,
                contentWindowInsets = WindowInsets.safeDrawing
            ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(PureBlack)
        ) {
            val isWideTv = maxWidth >= 840.dp
            val isRailExpanded = if (isWideTv) {
                when (selectedTab) {
                    AppTab.LIVE -> liveNavDepth == LiveNavDepth.RAIL
                    else -> isRailFocused
                }
            } else {
                false
            }

            // Instant snapped rail width avoids multi-frame full-screen LazyColumn relayouts on Google TV.
            val railWidth = when {
                !isWideTv -> 72.dp
                isRailExpanded -> 184.dp
                else -> 56.dp
            }

            // Gate non-active rail tabs while focus is in content so D-pad Left lands directly on
            // selectedTab in a single frame with zero flash on any adjacent rail button.
            val isReturningFromContent = isWideTv && (
                !isRailFocused || (selectedTab == AppTab.LIVE && liveNavDepth != LiveNavDepth.RAIL)
            )

            // Focus Live TV rail tab on initial TV launch (and after boot splash dismisses)
            LaunchedEffect(isWideTv, showBootSplash) {
                if (!showBootSplash && isWideTv && selectedTab == AppTab.LIVE && liveNavDepth == LiveNavDepth.RAIL) {
                    runCatching { railFocusRequesters[AppTab.LIVE]?.requestFocus() }
                }
            }

            Row(modifier = Modifier.fillMaxSize()) {
                // Col 1: Seamless Left Vertical Navigation Rail
                Column(
                    modifier = Modifier
                        .width(railWidth)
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
                        .focusGroup()
                        .onFocusChanged { state ->
                            isRailFocused = state.hasFocus
                        }
                ) {
                    // Brand Mark + Wordmark (stays at top of Col 1, collapses to cat-in-TV icon)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .padding(horizontal = if (isRailExpanded) 14.dp else 4.dp),
                        contentAlignment = if (isRailExpanded) Alignment.CenterStart else Alignment.Center
                    ) {
                        if (isRailExpanded) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_launcher_cat_mark),
                                    contentDescription = "Televízio logo",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.size(26.dp)
                                )
                                Text(
                                    text = "Televízio",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = PureWhite,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Clip
                                )
                            }
                        } else {
                            Image(
                                painter = painterResource(id = R.drawable.ic_launcher_cat_mark),
                                contentDescription = "Televízio logo",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }

                    AppTab.entries.forEach { tab ->
                        val selected = tab == selectedTab
                        val railRequester = railFocusRequesters.getValue(tab)
                        val isLiveTab = tab == AppTab.LIVE

                        val rowModifier = Modifier
                            .focusRequester(railRequester)
                            .focusProperties {
                                canFocus = !isReturningFromContent || tab == selectedTab
                            }
                            .then(
                                if (isWideTv) {
                                    Modifier.onPreviewKeyEvent { event ->
                                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                                            if (isLiveTab) {
                                                viewModel.enterLiveCategories()
                                                categoriesFocusTrigger++
                                            } else {
                                                viewModel.selectTab(tab)
                                                contentFocusTrigger++
                                            }
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                } else {
                                    Modifier
                                }
                            )
                            .testTag("rail_tab_${tab.name.lowercase()}")

                        TvMenuRow(
                            onClick = {
                                if (isLiveTab) {
                                    viewModel.enterLiveCategories()
                                    categoriesFocusTrigger++
                                } else {
                                    viewModel.selectTab(tab)
                                    contentFocusTrigger++
                                }
                            },
                            onFocused = {
                                if (selectedTab == AppTab.LIVE && liveNavDepth != LiveNavDepth.RAIL) {
                                    viewModel.returnToLiveRail()
                                }
                            },
                            isSelectedParent = selected,
                            isDimmed = isWideTv && !isRailExpanded,
                            contentPadding = when {
                                isRailExpanded -> PaddingValues(horizontal = 16.dp, vertical = 14.dp)
                                isWideTv -> PaddingValues(horizontal = 0.dp, vertical = 14.dp)
                                else -> PaddingValues(horizontal = 4.dp, vertical = 10.dp)
                            },
                            modifier = rowModifier
                        ) { isFocused, contentColor ->
                            when {
                                isRailExpanded -> {
                                    Icon(
                                        imageVector = tabIcon(tab, selected || isFocused),
                                        contentDescription = tab.label,
                                        tint = contentColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = tab.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = contentColor,
                                        fontWeight = if (isFocused || selected) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                isWideTv -> {
                                    Box(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = tabIcon(tab, selected || isFocused),
                                            contentDescription = tab.label,
                                            tint = contentColor,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                else -> {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = tabIcon(tab, selected || isFocused),
                                            contentDescription = tab.label,
                                            tint = contentColor,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = tab.label.substringBefore(" "),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentColor,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Main Content Area — each tab collects ONLY its own state inside an isolated host scope
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    when (selectedTab) {
                        AppTab.LIVE -> LiveTabHost(
                            viewModel = viewModel,
                            isWideTv = isWideTv,
                            liveNavDepth = liveNavDepth,
                            categoriesFocusTrigger = categoriesFocusTrigger,
                            onEnterCategories = {
                                viewModel.enterLiveCategories()
                                categoriesFocusTrigger++
                            },
                            onRequestRailFocus = { requestRailFocus(AppTab.LIVE) }
                        )

                        AppTab.GUIDE -> GuideTabHost(
                            viewModel = viewModel,
                            contentFocusTrigger = contentFocusTrigger,
                            canReturnToRail = !isRailFocused,
                            onRequestRailFocus = { requestRailFocus(AppTab.GUIDE) },
                            onOpenAi = { contentFocusTrigger++ }
                        )

                        AppTab.AI -> AiTabHost(
                            viewModel = viewModel,
                            contentFocusTrigger = contentFocusTrigger,
                            canReturnToRail = !isRailFocused,
                            onRequestRailFocus = { requestRailFocus(AppTab.AI) }
                        )

                        AppTab.SETTINGS -> SettingsTabHost(
                            viewModel = viewModel,
                            contentFocusTrigger = contentFocusTrigger,
                            canReturnToRail = !isRailFocused,
                            onRequestRailFocus = { requestRailFocus(AppTab.SETTINGS) }
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = showBootSplash,
                exit = fadeOut(animationSpec = tween(durationMillis = 320)),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(PureBlack),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.televizio_splash_logo),
                        contentDescription = "Televízio",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(220.dp)
                    )
                }
            }
            }
            }
        }

        // Isolated corner mini-player overlay rendered above screen content and below snackbars/dialogs.
        PinnedMiniPlayerHost(
            viewModel = viewModel,
            modifier = Modifier.align(Alignment.BottomEnd)
        )

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
        )
    }
}

@Composable
private fun PinnedMiniPlayerHost(
    viewModel: LumaTvViewModel,
    modifier: Modifier = Modifier
) {
    val pinnedChannel by viewModel.pinnedChannel.collectAsStateWithLifecycle()
    val miniExoPlayer by viewModel.miniExoPlayer.collectAsStateWithLifecycle()
    val miniPlayerState by viewModel.miniPlayerState.collectAsStateWithLifecycle()
    val isFullscreen by viewModel.isFullscreenPlayer.collectAsStateWithLifecycle()
    val isOsdVisible by viewModel.isFullscreenOsdVisible.collectAsStateWithLifecycle()

    val channel = pinnedChannel ?: return
    val player = miniExoPlayer ?: return

    val width = if (isFullscreen) 240.dp else 208.dp
    val height = if (isFullscreen) 135.dp else 117.dp
    val endPadding = if (isFullscreen) 16.dp else 12.dp
    val bottomPadding = when {
        isFullscreen && isOsdVisible -> 184.dp
        isFullscreen -> 16.dp
        else -> 12.dp
    }

    Box(
        modifier = modifier
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(end = endPadding, bottom = bottomPadding)
            .size(width = width, height = height)
            .background(PureBlack, RectangleShape)
            .border(1.dp, PureWhite.copy(alpha = 0.70f), RectangleShape)
            .focusProperties { canFocus = false }
            .testTag("pinned_mini_player_overlay")
    ) {
        MiniVideoSurface(
            exoPlayer = player,
            modifier = Modifier.fillMaxSize()
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .background(PureBlack.copy(alpha = 0.68f))
                .padding(horizontal = 6.dp, vertical = 3.dp)
        ) {
            Text(
                text = "PINNED • MUTED • ${channel.name}",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    lineHeight = 12.sp
                ),
                color = PureWhite,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (miniPlayerState.isBuffering && miniPlayerState.errorMessage == null) {
            CircularProgressIndicator(
                color = PureWhite,
                strokeWidth = 2.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(18.dp)
            )
        }

        if (miniPlayerState.errorMessage != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(PureBlack.copy(alpha = 0.80f))
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Stream unavailable",
                    style = MaterialTheme.typography.labelSmall,
                    color = PureWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun FullscreenPlayerHost(
    viewModel: LumaTvViewModel,
    onClose: () -> Unit
) {
    val activeChannel by viewModel.activeChannel.collectAsStateWithLifecycle()
    val currentCh = activeChannel
    if (currentCh == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val allChannels by viewModel.allChannels.collectAsStateWithLifecycle()
    val programsByTvgId by viewModel.programsByTvgId.collectAsStateWithLifecycle()
    val currentProgramByTvgId by viewModel.currentProgramByTvgId.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val sleepTimerMinutes by viewModel.sleepTimerMinutesRemaining.collectAsStateWithLifecycle()
    val nowMs by viewModel.nowMs.collectAsStateWithLifecycle()
    val preferences by viewModel.userPreferences.collectAsStateWithLifecycle()
    val pinnedChannel by viewModel.pinnedChannel.collectAsStateWithLifecycle()

    FullscreenPlayerScreen(
        channel = currentCh,
        allChannels = allChannels,
        programsForChannel = programsByTvgId[currentCh.tvgId].orEmpty(),
        currentProgramByTvgId = currentProgramByTvgId,
        exoPlayer = viewModel.playerController.exoPlayer,
        playbackState = playbackState,
        sleepTimerMinutes = sleepTimerMinutes,
        nowMs = nowMs,
        use24HourClock = preferences.use24HourClock,
        pinnedChannel = pinnedChannel,
        onClose = onClose,
        onSelectChannel = { viewModel.tuneChannel(it, openFullscreen = true) },
        onNextChannel = viewModel::zapNextChannel,
        onPreviousChannel = viewModel::zapPreviousChannel,
        onTogglePlayPause = viewModel.playerController::togglePlayPause,
        onToggleMute = viewModel.playerController::toggleMute,
        onSelectAudioTrack = viewModel::selectAudioTrack,
        onSelectSubtitleTrack = viewModel::selectSubtitleTrack,
        onToggleFavorite = viewModel::toggleFavorite,
        onSetSleepTimer = viewModel::setSleepTimer,
        onRetry = viewModel.playerController::retry,
        onPinCurrentChannelToMini = viewModel::pinCurrentChannelToMiniAndOpenMenu,
        onReturnToPinnedChannel = viewModel::returnToPinnedChannel,
        onSwapPinnedChannel = viewModel::swapFullscreenAndPinned,
        onClosePinnedMini = viewModel::closePinnedMini,
        onOsdVisibilityChanged = viewModel::setFullscreenOsdVisible
    )
}

@Composable
private fun LiveTabHost(
    viewModel: LumaTvViewModel,
    isWideTv: Boolean,
    liveNavDepth: LiveNavDepth,
    categoriesFocusTrigger: Int,
    onEnterCategories: () -> Unit,
    onRequestRailFocus: () -> Unit
) {
    // Only subscribe to categories while sitting on the Rail at cold start; subscribe to channels & live
    // EPG once the channel column is actually visible.
    val shouldLoadChannels = if (isWideTv) {
        liveNavDepth != LiveNavDepth.RAIL
    } else {
        liveNavDepth == LiveNavDepth.CHANNELS
    }

    val isImporting by viewModel.isImporting.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val categoryCounts by viewModel.categoryCounts.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val pinnedChannel by viewModel.pinnedChannel.collectAsStateWithLifecycle()

    val isLivePreviewActive: Boolean
    val filteredChannels: List<ChannelEntity>
    val searchQuery: String
    val activeChannelId: Long?
    val currentProgramByTvgId: Map<String, EpgProgramEntity>
    val nowMsState: State<Long>?

    if (shouldLoadChannels) {
        isLivePreviewActive = viewModel.isLivePreviewActive.collectAsStateWithLifecycle().value
        filteredChannels = viewModel.filteredChannels.collectAsStateWithLifecycle().value
        searchQuery = viewModel.searchQuery.collectAsStateWithLifecycle().value
        activeChannelId = viewModel.activeChannelId.collectAsStateWithLifecycle().value
        currentProgramByTvgId = viewModel.currentProgramByTvgId.collectAsStateWithLifecycle().value
        nowMsState = viewModel.nowMs.collectAsStateWithLifecycle()
    } else {
        isLivePreviewActive = false
        filteredChannels = emptyList()
        searchQuery = ""
        activeChannelId = null
        currentProgramByTvgId = emptyMap()
        nowMsState = null
    }

    // Defer reading nowMsState.value strictly to drawBehind in LayeredChannelRow (zero clock recompositions).
    val nowMsProvider = remember(nowMsState) {
        { nowMsState?.value ?: System.currentTimeMillis() }
    }

    ChannelsScreen(
        isWideTv = isWideTv,
        liveNavDepth = liveNavDepth,
        isLivePreviewActive = isLivePreviewActive,
        isImporting = isImporting,
        categoriesFocusTrigger = categoriesFocusTrigger,
        channels = filteredChannels,
        categories = categories,
        categoryCounts = categoryCounts,
        selectedCategory = selectedCategory,
        searchQuery = searchQuery,
        activeChannelId = activeChannelId,
        pinnedChannel = pinnedChannel,
        currentProgramByTvgId = currentProgramByTvgId,
        nowMsProvider = nowMsProvider,
        onSelectCategory = viewModel::selectCategory,
        onEnterCategories = onEnterCategories,
        onEnterChannels = viewModel::enterLiveChannels,
        onStepBack = viewModel::stepBackLiveDepth,
        onRequestRailFocus = onRequestRailFocus,
        onSearchQueryChange = viewModel::updateSearchQuery,
        onChannelFocused = { ch -> viewModel.previewChannelInBackground(ch) },
        onChannelClick = { ch -> viewModel.tuneChannel(ch, openFullscreen = true) },
        onToggleFavorite = viewModel::toggleFavorite,
        onReturnToPinnedChannel = viewModel::returnToPinnedChannel,
        onClosePinnedMini = viewModel::closePinnedMini,
        widePreviewPane = { paneModifier ->
            LivePreviewPanelHost(
                viewModel = viewModel,
                isLivePreviewActive = isLivePreviewActive,
                modifier = paneModifier
            )
        },
        compactPreviewPane = {
            CompactLivePreviewHost(
                viewModel = viewModel,
                isLivePreviewActive = isLivePreviewActive
            )
        }
    )
}

@Composable
private fun LivePreviewPanelHost(
    viewModel: LumaTvViewModel,
    isLivePreviewActive: Boolean,
    modifier: Modifier = Modifier
) {
    val activeChannel by viewModel.activeChannel.collectAsStateWithLifecycle()
    val currentProgramByTvgId by viewModel.currentProgramByTvgId.collectAsStateWithLifecycle()
    val nextProgramByTvgId by viewModel.nextProgramByTvgId.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val nowMs by viewModel.nowMs.collectAsStateWithLifecycle()
    val preferences by viewModel.userPreferences.collectAsStateWithLifecycle()

    RightPreviewAndEpgPanel(
        isLivePreviewActive = isLivePreviewActive,
        activeChannel = activeChannel,
        currentProgram = activeChannel?.let { currentProgramByTvgId[it.tvgId] },
        nextProgram = activeChannel?.let { nextProgramByTvgId[it.tvgId] },
        exoPlayer = viewModel.playerController.exoPlayer,
        playbackState = playbackState,
        nowMs = nowMs,
        use24HourClock = preferences.use24HourClock,
        modifier = modifier
    )
}

@Composable
private fun CompactLivePreviewHost(
    viewModel: LumaTvViewModel,
    isLivePreviewActive: Boolean
) {
    val activeChannel by viewModel.activeChannel.collectAsStateWithLifecycle()
    val currentProgramByTvgId by viewModel.currentProgramByTvgId.collectAsStateWithLifecycle()
    val nextProgramByTvgId by viewModel.nextProgramByTvgId.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val preferences by viewModel.userPreferences.collectAsStateWithLifecycle()

    CompactPreviewBanner(
        isLivePreviewActive = isLivePreviewActive,
        activeChannel = activeChannel,
        currentProgram = activeChannel?.let { currentProgramByTvgId[it.tvgId] },
        nextProgram = activeChannel?.let { nextProgramByTvgId[it.tvgId] },
        exoPlayer = viewModel.playerController.exoPlayer,
        playbackState = playbackState,
        use24HourClock = preferences.use24HourClock
    )
}

@Composable
private fun GuideTabHost(
    viewModel: LumaTvViewModel,
    contentFocusTrigger: Int,
    canReturnToRail: Boolean,
    onRequestRailFocus: () -> Unit,
    onOpenAi: () -> Unit
) {
    val filteredChannels by viewModel.filteredChannels.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val programsByTvgId by viewModel.programsByTvgId.collectAsStateWithLifecycle()
    val reminders by viewModel.reminders.collectAsStateWithLifecycle()
    val activeChannelId by viewModel.activeChannelId.collectAsStateWithLifecycle()
    val nowMs by viewModel.nowMs.collectAsStateWithLifecycle()
    val preferences by viewModel.userPreferences.collectAsStateWithLifecycle()
    val selectedProgramDetail by viewModel.selectedProgramDetail.collectAsStateWithLifecycle()

    EpgGuideScreen(
        channels = filteredChannels,
        categories = categories,
        selectedCategory = selectedCategory,
        programsByTvgId = programsByTvgId,
        reminders = reminders,
        activeChannelId = activeChannelId,
        nowMs = nowMs,
        use24HourClock = preferences.use24HourClock,
        selectedProgramDetail = selectedProgramDetail,
        focusEntryTrigger = contentFocusTrigger,
        canReturnToRail = canReturnToRail,
        onRequestRailFocus = onRequestRailFocus,
        onSelectCategory = viewModel::selectCategory,
        onProgramClick = viewModel::openProgramDetails,
        onDismissProgramDetail = viewModel::dismissProgramDetails,
        onWatchChannel = { ch -> viewModel.tuneChannel(ch, openFullscreen = true) },
        onToggleReminder = viewModel::toggleReminder,
        onAskAiSimilar = { ch, program ->
            onOpenAi()
            viewModel.askAiSimilarToProgram(ch, program)
        }
    )
}

@Composable
private fun AiTabHost(
    viewModel: LumaTvViewModel,
    contentFocusTrigger: Int,
    canReturnToRail: Boolean,
    onRequestRailFocus: () -> Unit
) {
    val selectedMood by viewModel.selectedMood.collectAsStateWithLifecycle()
    val aiTurns by viewModel.aiTurns.collectAsStateWithLifecycle()
    val aiUiState by viewModel.aiUiState.collectAsStateWithLifecycle()
    val aiPendingQuery by viewModel.aiPendingQuery.collectAsStateWithLifecycle()
    val preferences by viewModel.userPreferences.collectAsStateWithLifecycle()

    AiCuratorScreen(
        isLiveGeminiEnabled = viewModel.isLiveGeminiEnabled,
        selectedMood = selectedMood,
        turns = aiTurns,
        uiState = aiUiState,
        pendingQuery = aiPendingQuery,
        use24HourClock = preferences.use24HourClock,
        focusEntryTrigger = contentFocusTrigger,
        canReturnToRail = canReturnToRail,
        onRequestRailFocus = onRequestRailFocus,
        onSelectMood = viewModel::selectMood,
        onSubmitQuestion = viewModel::askAiCurator,
        onWatchChannel = { ch -> viewModel.tuneChannel(ch, openFullscreen = true) },
        onClearConversation = viewModel::clearAiConversation
    )
}

@Composable
private fun SettingsTabHost(
    viewModel: LumaTvViewModel,
    contentFocusTrigger: Int,
    canReturnToRail: Boolean,
    onRequestRailFocus: () -> Unit
) {
    val context = LocalContext.current
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val reminders by viewModel.reminders.collectAsStateWithLifecycle()
    val preferences by viewModel.userPreferences.collectAsStateWithLifecycle()
    val isImporting by viewModel.isImporting.collectAsStateWithLifecycle()
    val epgSyncSettings by viewModel.epgSyncSettings.collectAsStateWithLifecycle()
    val epgSyncProgress by viewModel.epgSyncProgress.collectAsStateWithLifecycle()
    val driveSyncUiState by viewModel.driveSyncUiState.collectAsStateWithLifecycle()

    PlaylistsScreen(
        playlists = playlists,
        reminders = reminders,
        preferences = preferences,
        isImporting = isImporting,
        epgSyncSettings = epgSyncSettings,
        epgSyncProgress = epgSyncProgress,
        driveSyncUiState = driveSyncUiState,
        focusEntryTrigger = contentFocusTrigger,
        canReturnToRail = canReturnToRail,
        onRequestRailFocus = onRequestRailFocus,
        onImportUrl = viewModel::importM3uUrl,
        onImportPaste = viewModel::importM3uPaste,
        onImportFile = { uri, name ->
            viewModel.importM3uFile(context.contentResolver, uri, name)
        },
        onSetEpgSourceUrl = viewModel::setEpgSourceUrl,
        onSetEpgUseM3uHeaderUrls = viewModel::setEpgUseM3uHeaderUrls,
        onSetEpgChannelScope = viewModel::setEpgChannelScope,
        onSetEpgTimeOffsetMinutes = viewModel::setEpgTimeOffsetMinutes,
        onSyncEpgNow = viewModel::syncEpgNow,
        onCancelEpgSync = viewModel::cancelEpgSync,
        onClearEpgCache = viewModel::clearEpgCache,
        onStartDrivePairing = viewModel::startDrivePairing,
        onCancelDrivePairing = viewModel::cancelDrivePairing,
        onSyncDriveNow = viewModel::syncDriveNow,
        onSetAutoSyncEnabled = viewModel::setAutoSyncEnabled,
        onDisconnectDrive = viewModel::disconnectDrive,
        onResetCloudSync = viewModel::resetCloudSync,
        onRefreshPlaylist = viewModel::refreshPlaylist,
        onTogglePlaylistEnabled = viewModel::togglePlaylistEnabled,
        onDeletePlaylist = viewModel::deletePlaylist,
        onRemoveReminder = viewModel::removeReminder,
        onSetUse24HourClock = viewModel::setUse24HourClock,
        onClearHistory = viewModel::clearWatchHistory,
        onShowMessage = viewModel::showMessage
    )
}

private fun tabIcon(tab: AppTab, selected: Boolean) = when (tab) {
    AppTab.LIVE -> if (selected) Icons.Filled.LiveTv else Icons.Outlined.LiveTv
    AppTab.GUIDE -> if (selected) Icons.Filled.CalendarViewDay else Icons.Outlined.CalendarViewDay
    AppTab.AI -> if (selected) Icons.Filled.AutoAwesome else Icons.Outlined.AutoAwesome
    AppTab.SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
}
