package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import com.example.data.local.ChannelEntity
import com.example.data.local.EpgProgramEntity
import com.example.player.AudioTrackOption
import com.example.player.PlayerPlaybackState
import com.example.player.SubtitleTrackOption
import com.example.ui.components.ChannelLogoAvatar
import com.example.ui.components.LivePulseBadge
import com.example.ui.components.LiveVideoSurface
import com.example.ui.components.TimeFormatters
import com.example.ui.components.TvFocusButton
import com.example.ui.components.TvFocusIconButton
import com.example.ui.components.TvMenuRow
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CharcoalElevated
import com.example.ui.theme.DeepObsidian
import com.example.ui.theme.MutedGray
import com.example.ui.theme.NeutralGray
import com.example.ui.theme.PureBlack
import com.example.ui.theme.PureWhite
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
private enum class FullscreenAspectMode(val label: String, val resizeMode: Int) {
    FIT("FIT", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    ZOOM("ZOOM", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    FILL("FILL", AspectRatioFrameLayout.RESIZE_MODE_FILL);

    fun next(): FullscreenAspectMode = entries[(ordinal + 1) % entries.size]
}

private val InfoSecondaryText = Color(0xFFCCCCCC)

@OptIn(UnstableApi::class)
@Composable
fun FullscreenPlayerScreen(
    channel: ChannelEntity,
    allChannels: List<ChannelEntity>,
    programsForChannel: List<EpgProgramEntity>,
    currentProgramByTvgId: Map<String, EpgProgramEntity>,
    exoPlayer: ExoPlayer,
    playbackState: PlayerPlaybackState,
    sleepTimerMinutes: Int?,
    nowMs: Long,
    use24HourClock: Boolean,
    pinnedChannel: ChannelEntity? = null,
    onClose: () -> Unit,
    onSelectChannel: (ChannelEntity) -> Unit,
    onNextChannel: () -> Unit,
    onPreviousChannel: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onToggleMute: () -> Unit,
    onSelectAudioTrack: (AudioTrackOption) -> Unit,
    onSelectSubtitleTrack: (SubtitleTrackOption?) -> Unit,
    onToggleFavorite: (ChannelEntity) -> Unit,
    onSetSleepTimer: (Int?) -> Unit,
    onRetry: () -> Unit,
    onPinCurrentChannelToMini: () -> Unit = {},
    onReturnToPinnedChannel: () -> Unit = {},
    onSwapPinnedChannel: () -> Unit = {},
    onClosePinnedMini: () -> Unit = {},
    onOsdVisibilityChanged: (Boolean) -> Unit = {}
) {
    var controlsVisible by remember { mutableStateOf(true) }
    var showInfoPanel by remember { mutableStateOf(false) }
    var showChannelDrawer by remember { mutableStateOf(false) }
    var showSoundDialog by remember { mutableStateOf(false) }
    var showSubtitlesDialog by remember { mutableStateOf(false) }
    var showSleepDialog by remember { mutableStateOf(false) }
    var showMiniDialog by remember { mutableStateOf(false) }
    var aspectMode by remember { mutableStateOf(FullscreenAspectMode.FIT) }
    var interactionTick by remember { mutableIntStateOf(0) }

    // Prevent Google TV screensaver / Ambient Mode while watching in fullscreen
    val context = LocalContext.current
    val hostView = LocalView.current
    DisposableEffect(context, hostView) {
        val window = context.findHostActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hostView.keepScreenOn = true
        onDispose {
            hostView.keepScreenOn = false
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Report OSD visibility so the bottom-right Pinned Mini-Player clears the bottom bar
    val isOsdCurrentlyVisible = controlsVisible && !showChannelDrawer
    LaunchedEffect(isOsdCurrentlyVisible) {
        onOsdVisibilityChanged(isOsdCurrentlyVisible)
    }
    DisposableEffect(Unit) {
        onDispose { onOsdVisibilityChanged(false) }
    }

    LaunchedEffect(pinnedChannel) {
        if (pinnedChannel == null && showMiniDialog) {
            showMiniDialog = false
        }
    }

    // Explicit FocusRequesters for guaranteed Google TV D-pad traversal
    val hiddenSurfaceFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val prevFocus = remember { FocusRequester() }
    val playPauseFocus = remember { FocusRequester() }
    val nextFocus = remember { FocusRequester() }
    val channelsFocus = remember { FocusRequester() }
    val miniFocus = remember { FocusRequester() }
    val infoFocus = remember { FocusRequester() }
    val soundFocus = remember { FocusRequester() }
    val muteFocus = remember { FocusRequester() }
    val subtitlesFocus = remember { FocusRequester() }
    val sleepFocus = remember { FocusRequester() }
    val aspectFocus = remember { FocusRequester() }
    val favoriteFocus = remember { FocusRequester() }
    val drawerActiveFocus = remember { FocusRequester() }
    val drawerListState = rememberLazyListState()

    val currentShow = remember(programsForChannel, nowMs) {
        programsForChannel.firstOrNull { nowMs in it.startTimeMs until it.endTimeMs }
    }
    val nextShow = remember(programsForChannel, currentShow, nowMs) {
        if (currentShow != null) {
            programsForChannel.firstOrNull { it.startTimeMs >= currentShow.endTimeMs }
        } else {
            programsForChannel.firstOrNull { it.startTimeMs > nowMs }
        }
    }

    val selectedSubtitle = remember(playbackState.subtitleTracks) {
        playbackState.subtitleTracks.firstOrNull { it.isSelected }
    }

    val hasOpenModal = showSoundDialog || showSubtitlesDialog || showSleepDialog || showMiniDialog

    // Request focus automatically whenever overlay/drawer state transitions
    LaunchedEffect(controlsVisible, showChannelDrawer, hasOpenModal) {
        if (hasOpenModal) return@LaunchedEffect
        if (showChannelDrawer) {
            val activeIdx = allChannels.indexOfFirst { it.id == channel.id }.coerceAtLeast(0)
            if (allChannels.isNotEmpty()) {
                drawerListState.scrollToItem(activeIdx)
            }
            withFrameNanos { }
            runCatching { drawerActiveFocus.requestFocus() }
        } else if (controlsVisible) {
            delay(50L)
            runCatching { playPauseFocus.requestFocus() }
        } else {
            delay(50L)
            runCatching { hiddenSurfaceFocus.requestFocus() }
        }
    }

    // Auto-hide controls after 5 seconds of inactivity (paused when panels/dialogs/errors are open)
    LaunchedEffect(
        controlsVisible,
        interactionTick,
        showChannelDrawer,
        showInfoPanel,
        showSoundDialog,
        showSubtitlesDialog,
        showSleepDialog,
        showMiniDialog,
        playbackState.errorMessage
    ) {
        if (controlsVisible &&
            !showChannelDrawer &&
            !showInfoPanel &&
            !showSoundDialog &&
            !showSubtitlesDialog &&
            !showSleepDialog &&
            !showMiniDialog &&
            playbackState.errorMessage == null
        ) {
            delay(5_000L)
            controlsVisible = false
        }
    }

    val stepOutOneLayer: () -> Unit = {
        when {
            showMiniDialog -> showMiniDialog = false
            showSoundDialog -> showSoundDialog = false
            showSubtitlesDialog -> showSubtitlesDialog = false
            showSleepDialog -> showSleepDialog = false
            showChannelDrawer -> showChannelDrawer = false
            showInfoPanel -> showInfoPanel = false
            controlsVisible -> controlsVisible = false
            else -> onClose()
        }
    }

    // Back priority: modal dialogs -> channel drawer -> info panel -> hide OSD -> exit fullscreen
    BackHandler {
        stepOutOneLayer()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PureBlack)
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                // Reset auto-hide timer on every remote interaction
                interactionTick++

                if (keyEvent.key == Key.Escape) {
                    stepOutOneLayer()
                    return@onPreviewKeyEvent true
                }

                if (hasOpenModal || showChannelDrawer) {
                    return@onPreviewKeyEvent false
                }

                // Hardware channel buttons always work when dialogs/drawer are closed
                if (keyEvent.key == Key.ChannelUp) {
                    onNextChannel()
                    controlsVisible = true
                    return@onPreviewKeyEvent true
                }
                if (keyEvent.key == Key.ChannelDown) {
                    onPreviousChannel()
                    controlsVisible = true
                    return@onPreviewKeyEvent true
                }

                // When OSD is hidden, ALL D-pad keys ONLY reveal the OSD (never zap on Up/Down)
                if (!controlsVisible) {
                    when (keyEvent.key) {
                        Key.DirectionUp,
                        Key.DirectionDown,
                        Key.DirectionLeft,
                        Key.DirectionRight,
                        Key.DirectionCenter,
                        Key.Enter,
                        Key.NumPadEnter,
                        Key.Menu -> {
                            controlsVisible = true
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
            .testTag("fullscreen_player_root")
    ) {
        // Non-focusable video surface supporting temporary FIT / ZOOM / FILL switching and centered subtitles
        LiveVideoSurface(
            exoPlayer = exoPlayer,
            resizeMode = aspectMode.resizeMode,
            isFirstFrameRendered = playbackState.isFirstFrameRendered,
            keepScreenOn = true,
            subtitleLines = playbackState.activeSubtitles,
            subtitleBottomPadding = if (controlsVisible && !showChannelDrawer) 128.dp else 36.dp,
            modifier = Modifier.fillMaxSize()
        )

        // Invisible focus anchor when OSD is hidden + touch tap layer
        Box(
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(hiddenSurfaceFocus)
                .focusable(enabled = !controlsVisible && !showChannelDrawer && !hasOpenModal)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    interactionTick++
                    if (showChannelDrawer) {
                        showChannelDrawer = false
                    } else {
                        controlsVisible = !controlsVisible
                    }
                }
        )

        if (playbackState.isBuffering && playbackState.errorMessage == null) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = PureWhite,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(44.dp)
                )
            }
        }

        // Stream Error Overlay
        if (playbackState.errorMessage != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(PureBlack.copy(alpha = 0.86f))
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .fillMaxWidth()
                        .background(DeepObsidian, RectangleShape)
                        .border(1.dp, BorderSubtle, RectangleShape)
                        .padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Stream Interrupted",
                        style = MaterialTheme.typography.titleLarge,
                        color = PureWhite
                    )
                    Text(
                        text = playbackState.errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NeutralGray
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvFocusButton(
                            label = "Retry",
                            icon = Icons.Filled.Refresh,
                            selected = true,
                            onClick = onRetry,
                            modifier = Modifier.testTag("fullscreen_retry_button")
                        )
                        TvFocusButton(
                            label = "Next Channel",
                            onClick = onNextChannel,
                            modifier = Modifier.testTag("fullscreen_error_next_button")
                        )
                    }
                }
            }
        }

        // Main Monochrome Broadcast OSD with Explicit D-Pad Focus Graph
        AnimatedVisibility(
            visible = controlsVisible && !showChannelDrawer,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                PureBlack.copy(alpha = 0.82f),
                                Color.Transparent,
                                Color.Transparent,
                                PureBlack.copy(alpha = 0.92f)
                            )
                        )
                    )
                    .windowInsetsPadding(WindowInsets.safeDrawing)
            ) {
                // TOP BAR: Clean Broadcast Header
                val topTechSubtitle = remember(
                    channel.groupTitle,
                    playbackState.resolutionBadge,
                    playbackState.videoFrameRate,
                    aspectMode,
                    sleepTimerMinutes
                ) {
                    buildList {
                        add(channel.groupTitle)
                        add(playbackState.resolutionBadge)
                        if (playbackState.videoFrameRate > 0f) {
                            add("${playbackState.videoFrameRate.roundToInt()}fps")
                        }
                        add(aspectMode.label)
                        if (sleepTimerMinutes != null) {
                            add("Sleep ${sleepTimerMinutes}m")
                        }
                    }.joinToString(" • ")
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TvFocusIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Exit fullscreen",
                        onClick = onClose,
                        modifier = Modifier
                            .focusRequester(backFocus)
                            .focusProperties {
                                down = playPauseFocus
                            }
                            .testTag("fullscreen_close_button")
                    )

                    ChannelLogoAvatar(channel = channel, size = 38.dp)

                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "${channel.number} • ${channel.name}",
                                style = MaterialTheme.typography.titleMedium,
                                color = PureWhite,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            LivePulseBadge()
                        }
                        Text(
                            text = topTechSubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = NeutralGray,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Text(
                        text = TimeFormatters.formatClock(nowMs, use24HourClock),
                        style = MaterialTheme.typography.titleMedium,
                        color = PureWhite,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }

                // CENTER TRANSPORT CONTROLS: 3 Circular Monochrome Controls
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularTransportButton(
                        icon = Icons.Filled.SkipPrevious,
                        contentDescription = "Previous channel",
                        onClick = onPreviousChannel,
                        size = 52.dp,
                        iconSize = 26.dp,
                        modifier = Modifier
                            .focusRequester(prevFocus)
                            .focusProperties {
                                up = backFocus
                                right = playPauseFocus
                                down = channelsFocus
                            }
                            .testTag("fullscreen_prev_channel_button")
                    )

                    CircularTransportButton(
                        icon = if (playbackState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                        onClick = onTogglePlayPause,
                        size = 64.dp,
                        iconSize = 34.dp,
                        modifier = Modifier
                            .focusRequester(playPauseFocus)
                            .focusProperties {
                                up = backFocus
                                left = prevFocus
                                right = nextFocus
                                down = muteFocus
                            }
                            .testTag("fullscreen_play_pause_button")
                    )

                    CircularTransportButton(
                        icon = Icons.Filled.SkipNext,
                        contentDescription = "Next channel",
                        onClick = onNextChannel,
                        size = 52.dp,
                        iconSize = 26.dp,
                        modifier = Modifier
                            .focusRequester(nextFocus)
                            .focusProperties {
                                up = backFocus
                                left = playPauseFocus
                                down = sleepFocus
                            }
                            .testTag("fullscreen_next_channel_button")
                    )
                }

                // BOTTOM AREA: EPG Strip / Info Panel + Seamless 8-Item Action Strip
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                ) {
                    if (showInfoPanel) {
                        StreamInfoOverlayPanel(
                            channel = channel,
                            currentShow = currentShow,
                            nextShow = nextShow,
                            playbackState = playbackState,
                            selectedSubtitle = selectedSubtitle,
                            nowMs = nowMs,
                            use24HourClock = use24HourClock,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                    } else if (currentShow != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = currentShow.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = PureWhite,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = TimeFormatters.formatTimeRange(
                                        currentShow.startTimeMs,
                                        currentShow.endTimeMs,
                                        use24HourClock
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = NeutralGray,
                                    maxLines = 1
                                )
                            }
                            LinearProgressIndicator(
                                progress = { TimeFormatters.programProgress(currentShow, nowMs) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp),
                                color = PureWhite,
                                trackColor = PureWhite.copy(alpha = 0.24f)
                            )
                            if (nextShow != null) {
                                Text(
                                    text = "Up Next (${TimeFormatters.formatClock(nextShow.startTimeMs, use24HourClock)}): ${nextShow.title}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NeutralGray,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Seamless Full-Width 8-Item Bottom Action Strip
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val isWideBar = maxWidth >= 680.dp
                        val barModifier = Modifier
                            .fillMaxWidth()
                            .background(PureBlack.copy(alpha = 0.88f))
                            .drawBehind {
                                val topStroke = 1.dp.toPx()
                                drawRect(
                                    color = PureWhite.copy(alpha = 0.12f),
                                    topLeft = Offset.Zero,
                                    size = Size(size.width, topStroke)
                                )
                            }

                        Column(modifier = barModifier) {
                            Row(
                                modifier = if (isWideBar) {
                                    Modifier.fillMaxWidth()
                                } else {
                                    Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val segmentSizeMod: Modifier = if (isWideBar) {
                                    Modifier.weight(1f)
                                } else {
                                    Modifier.widthIn(min = 84.dp)
                                }

                                // 1. Channels
                                OsdActionSegment(
                                    label = "Channels",
                                    icon = Icons.AutoMirrored.Filled.List,
                                    isActive = showChannelDrawer,
                                    showRightDivider = true,
                                    onClick = { showChannelDrawer = true },
                                    modifier = segmentSizeMod
                                        .focusRequester(channelsFocus)
                                        .focusProperties {
                                            up = prevFocus
                                            right = miniFocus
                                        }
                                        .testTag("fullscreen_channels_drawer_button")
                                )

                                // 2. Mini Player ("Ad Watch" Corner Preview)
                                OsdActionSegment(
                                    label = if (pinnedChannel == null) "Mini" else "Mini • ON",
                                    icon = Icons.Outlined.PictureInPictureAlt,
                                    isActive = pinnedChannel != null || showMiniDialog,
                                    showRightDivider = true,
                                    onClick = {
                                        if (pinnedChannel == null) {
                                            onPinCurrentChannelToMini()
                                        } else {
                                            showMiniDialog = true
                                        }
                                    },
                                    modifier = segmentSizeMod
                                        .focusRequester(miniFocus)
                                        .focusProperties {
                                            up = prevFocus
                                            left = channelsFocus
                                            right = infoFocus
                                        }
                                        .testTag("fullscreen_mini_button")
                                )

                                // 3. Info
                                OsdActionSegment(
                                    label = "Info",
                                    icon = Icons.Filled.Info,
                                    isActive = showInfoPanel,
                                    showRightDivider = true,
                                    onClick = { showInfoPanel = !showInfoPanel },
                                    modifier = segmentSizeMod
                                        .focusRequester(infoFocus)
                                        .focusProperties {
                                            up = prevFocus
                                            left = miniFocus
                                            right = soundFocus
                                        }
                                        .testTag("fullscreen_info_button")
                                )

                                // 3. Sound
                                OsdActionSegment(
                                    label = "Sound",
                                    icon = Icons.AutoMirrored.Filled.VolumeUp,
                                    isActive = showSoundDialog,
                                    showRightDivider = true,
                                    onClick = { showSoundDialog = true },
                                    modifier = segmentSizeMod
                                        .focusRequester(soundFocus)
                                        .focusProperties {
                                            up = playPauseFocus
                                            left = infoFocus
                                            right = muteFocus
                                        }
                                        .testTag("fullscreen_sound_button")
                                )

                                // 4. Mute
                                OsdActionSegment(
                                    label = if (playbackState.isMuted) "Muted" else "Mute",
                                    icon = if (playbackState.isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeMute,
                                    isActive = playbackState.isMuted,
                                    showRightDivider = true,
                                    onClick = onToggleMute,
                                    modifier = segmentSizeMod
                                        .focusRequester(muteFocus)
                                        .focusProperties {
                                            up = playPauseFocus
                                            left = soundFocus
                                            right = subtitlesFocus
                                        }
                                        .testTag("fullscreen_mute_button")
                                )

                                // 5. Subtitles
                                OsdActionSegment(
                                    label = "Subtitles",
                                    icon = if (selectedSubtitle != null) Icons.Filled.ClosedCaption else Icons.Outlined.ClosedCaption,
                                    isActive = selectedSubtitle != null,
                                    showRightDivider = true,
                                    onClick = { showSubtitlesDialog = true },
                                    modifier = segmentSizeMod
                                        .focusRequester(subtitlesFocus)
                                        .focusProperties {
                                            up = playPauseFocus
                                            left = muteFocus
                                            right = sleepFocus
                                        }
                                        .testTag("fullscreen_subtitles_button")
                                )

                                // 6. Sleep
                                OsdActionSegment(
                                    label = sleepTimerMinutes?.let { "Sleep ${it}m" } ?: "Sleep",
                                    icon = Icons.Filled.Bedtime,
                                    isActive = sleepTimerMinutes != null,
                                    showRightDivider = true,
                                    onClick = { showSleepDialog = true },
                                    modifier = segmentSizeMod
                                        .focusRequester(sleepFocus)
                                        .focusProperties {
                                            up = nextFocus
                                            left = subtitlesFocus
                                            right = aspectFocus
                                        }
                                        .testTag("fullscreen_sleep_button")
                                )

                                // 7. Aspect
                                OsdActionSegment(
                                    label = "Aspect (${aspectMode.label})",
                                    icon = Icons.Filled.AspectRatio,
                                    isActive = aspectMode != FullscreenAspectMode.FIT,
                                    showRightDivider = true,
                                    onClick = { aspectMode = aspectMode.next() },
                                    modifier = segmentSizeMod
                                        .focusRequester(aspectFocus)
                                        .focusProperties {
                                            up = nextFocus
                                            left = sleepFocus
                                            right = favoriteFocus
                                        }
                                        .testTag("fullscreen_aspect_button")
                                )

                                // 8. Favorite
                                OsdActionSegment(
                                    label = "Favorite",
                                    icon = if (channel.isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                    isActive = channel.isFavorite,
                                    showRightDivider = false,
                                    onClick = { onToggleFavorite(channel) },
                                    modifier = segmentSizeMod
                                        .focusRequester(favoriteFocus)
                                        .focusProperties {
                                            up = nextFocus
                                            left = aspectFocus
                                        }
                                        .testTag("fullscreen_favorite_button")
                                )
                            }

                            if (isWideBar) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .drawBehind {
                                            drawRect(
                                                color = PureWhite.copy(alpha = 0.08f),
                                                topLeft = Offset.Zero,
                                                size = Size(size.width, 1.dp.toPx())
                                            )
                                        }
                                        .padding(vertical = 5.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "←/→: Navigate  |  OK: Select  |  Back: Hide Overlay",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MutedGray,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Slide-out Quick Channel Drawer (seamless TvMenuRow styling)
        AnimatedVisibility(
            visible = showChannelDrawer,
            enter = slideInHorizontally(initialOffsetX = { -it }),
            exit = slideOutHorizontally(targetOffsetX = { -it }),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .width(340.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(PureBlack.copy(alpha = 0.94f))
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .drawBehind {
                        val strokePx = 1.dp.toPx()
                        drawLine(
                            color = BorderSubtle,
                            start = Offset(size.width - strokePx / 2f, 0f),
                            end = Offset(size.width - strokePx / 2f, size.height),
                            strokeWidth = strokePx
                        )
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            drawRect(
                                color = PureWhite.copy(alpha = 0.10f),
                                topLeft = Offset(0f, size.height - 1.dp.toPx()),
                                size = Size(size.width, 1.dp.toPx())
                            )
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Channels (${allChannels.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = PureWhite,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TvFocusIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = "Close channel drawer",
                        onClick = { showChannelDrawer = false },
                        size = 44.dp,
                        iconSize = 20.dp
                    )
                }

                LazyColumn(
                    state = drawerListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 12.dp)
                ) {
                    val activeIndex = allChannels.indexOfFirst { it.id == channel.id }.coerceAtLeast(0)
                    itemsIndexed(allChannels, key = { _, ch -> ch.id }) { index, item ->
                        val isSelected = item.id == channel.id
                        val show = currentProgramByTvgId[item.tvgId]
                        TvMenuRow(
                            onClick = {
                                onSelectChannel(item)
                                showChannelDrawer = false
                            },
                            isSelectedParent = isSelected,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = if (index == activeIndex) {
                                Modifier.focusRequester(drawerActiveFocus)
                            } else {
                                Modifier
                            }
                        ) { isFocused, contentColor ->
                            Text(
                                text = item.number.toString(),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isFocused) PureWhite else NeutralGray,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.width(34.dp)
                            )
                            ChannelLogoAvatar(channel = item, size = 30.dp, inverted = false)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = contentColor,
                                    fontWeight = if (isFocused || isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = show?.title ?: item.groupTitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isFocused) InfoSecondaryText else NeutralGray,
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
    }

    // Audio Tracks Dialog (Mute removed — dedicated Mute segment lives on bottom bar)
    if (showSoundDialog) {
        AlertDialog(
            onDismissRequest = { showSoundDialog = false },
            shape = RectangleShape,
            containerColor = DeepObsidian,
            title = { Text("Audio Tracks", color = PureWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (playbackState.audioTracks.isNotEmpty()) {
                        playbackState.audioTracks.forEach { track ->
                            TvFocusButton(
                                label = track.label,
                                selected = track.isSelected,
                                onClick = {
                                    onSelectAudioTrack(track)
                                    showSoundDialog = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    } else {
                        Text(
                            text = "Default stream audio track active.",
                            style = MaterialTheme.typography.bodySmall,
                            color = NeutralGray
                        )
                    }
                }
            },
            confirmButton = {
                TvFocusButton(
                    label = "Close",
                    onClick = { showSoundDialog = false }
                )
            }
        )
    }

    // Subtitles Dialog
    if (showSubtitlesDialog) {
        AlertDialog(
            onDismissRequest = { showSubtitlesDialog = false },
            shape = RectangleShape,
            containerColor = DeepObsidian,
            title = { Text("Subtitles", color = PureWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (playbackState.subtitleTracks.isEmpty()) {
                        Text(
                            text = "No subtitle tracks available for this stream.",
                            style = MaterialTheme.typography.bodySmall,
                            color = NeutralGray
                        )
                    } else {
                        TvFocusButton(
                            label = "Off",
                            selected = selectedSubtitle == null,
                            onClick = {
                                onSelectSubtitleTrack(null)
                                showSubtitlesDialog = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        playbackState.subtitleTracks.forEach { track ->
                            TvFocusButton(
                                label = track.label,
                                selected = track.isSelected,
                                onClick = {
                                    onSelectSubtitleTrack(track)
                                    showSubtitlesDialog = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TvFocusButton(
                    label = "Close",
                    onClick = { showSubtitlesDialog = false }
                )
            }
        )
    }

    // Sleep Timer Dialog
    if (showSleepDialog) {
        AlertDialog(
            onDismissRequest = { showSleepDialog = false },
            shape = RectangleShape,
            containerColor = DeepObsidian,
            title = { Text("Sleep Timer", color = PureWhite) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        null to "Off",
                        15 to "15 min",
                        30 to "30 min",
                        60 to "60 min"
                    ).forEach { (mins, label) ->
                        TvFocusButton(
                            label = label,
                            selected = sleepTimerMinutes == mins,
                            onClick = {
                                onSetSleepTimer(mins)
                                showSleepDialog = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                TvFocusButton(
                    label = "Close",
                    onClick = { showSleepDialog = false }
                )
            }
        )
    }

    // Pinned Mini-Player Actions Dialog
    val activePinned = pinnedChannel
    if (showMiniDialog && activePinned != null) {
        val miniReturnFocus = remember { FocusRequester() }
        val miniSwapFocus = remember { FocusRequester() }
        val miniCloseFocus = remember { FocusRequester() }
        val miniCancelFocus = remember { FocusRequester() }

        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { miniReturnFocus.requestFocus() }
        }

        AlertDialog(
            onDismissRequest = { showMiniDialog = false },
            shape = RectangleShape,
            containerColor = DeepObsidian,
            title = { Text("Mini Player", color = PureWhite) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(PureBlack, RectangleShape)
                        .border(1.dp, BorderSubtle, RectangleShape)
                ) {
                    TvMenuRow(
                        onClick = {
                            showMiniDialog = false
                            onReturnToPinnedChannel()
                        },
                        isSelectedParent = true,
                        modifier = Modifier
                            .focusRequester(miniReturnFocus)
                            .focusProperties { down = miniSwapFocus }
                            .testTag("mini_dialog_return_button")
                    ) { _, contentColor ->
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Return to ${activePinned.name}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentColor,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    TvMenuRow(
                        onClick = {
                            showMiniDialog = false
                            onSwapPinnedChannel()
                        },
                        modifier = Modifier
                            .focusRequester(miniSwapFocus)
                            .focusProperties {
                                up = miniReturnFocus
                                down = miniCloseFocus
                            }
                            .testTag("mini_dialog_swap_button")
                    ) { _, contentColor ->
                        Icon(
                            imageVector = Icons.Filled.SwapHoriz,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Swap Channels",
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    TvMenuRow(
                        onClick = {
                            showMiniDialog = false
                            onClosePinnedMini()
                        },
                        showBottomDivider = false,
                        modifier = Modifier
                            .focusRequester(miniCloseFocus)
                            .focusProperties {
                                up = miniSwapFocus
                                down = miniCancelFocus
                            }
                            .testTag("mini_dialog_close_button")
                    ) { _, contentColor ->
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Close Mini",
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            },
            confirmButton = {
                TvFocusButton(
                    label = "Cancel",
                    onClick = { showMiniDialog = false },
                    modifier = Modifier
                        .focusRequester(miniCancelFocus)
                        .focusProperties { up = miniCloseFocus }
                        .testTag("mini_dialog_cancel_button")
                )
            }
        )
    }
}

@Composable
private fun CircularTransportButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    size: Dp,
    iconSize: Dp,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }

    val fillColor = if (isFocused) {
        PureWhite.copy(alpha = 0.22f)
    } else {
        PureBlack.copy(alpha = 0.65f)
    }
    val borderWidth = if (isFocused) 2.dp else 1.dp
    val borderColor = if (isFocused) PureWhite else PureWhite.copy(alpha = 0.26f)

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(size)
            .clip(RectangleShape)
            .background(fillColor, RectangleShape)
            .border(borderWidth, borderColor, RectangleShape)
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
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = PureWhite,
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
private fun OsdActionSegment(
    label: String,
    icon: ImageVector,
    isActive: Boolean,
    showRightDivider: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }

    val bgColor = if (isFocused) PureWhite.copy(alpha = 0.18f) else Color.Transparent
    val fgColor = when {
        isFocused -> PureWhite
        isActive -> PureWhite.copy(alpha = 0.90f)
        else -> NeutralGray
    }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minHeight = 58.dp)
            .background(bgColor)
            .drawBehind {
                if (isFocused) {
                    drawRect(
                        color = PureWhite,
                        topLeft = Offset.Zero,
                        size = Size(size.width, 3.dp.toPx())
                    )
                }
                if (showRightDivider) {
                    val divPx = 1.dp.toPx()
                    drawRect(
                        color = PureWhite.copy(alpha = 0.10f),
                        topLeft = Offset(size.width - divPx, 8.dp.toPx()),
                        size = Size(divPx, (size.height - 16.dp.toPx()).coerceAtLeast(0f))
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
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = fgColor,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = fgColor,
                fontWeight = if (isFocused || isActive) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun StreamInfoOverlayPanel(
    channel: ChannelEntity,
    currentShow: EpgProgramEntity?,
    nextShow: EpgProgramEntity?,
    playbackState: PlayerPlaybackState,
    selectedSubtitle: SubtitleTrackOption?,
    nowMs: Long,
    use24HourClock: Boolean,
    modifier: Modifier = Modifier
) {
    val techLine = remember(playbackState, selectedSubtitle) {
        buildStreamTechnicalLine(playbackState, selectedSubtitle)
    }

    Column(
        modifier = modifier
            .background(PureBlack.copy(alpha = 0.88f), RectangleShape)
            .border(1.dp, BorderSubtle, RectangleShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "${channel.name} • ${currentShow?.title ?: channel.groupTitle}",
            style = MaterialTheme.typography.titleMedium,
            color = PureWhite,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        if (techLine.isNotEmpty()) {
            Text(
                text = techLine,
                style = MaterialTheme.typography.labelMedium,
                color = InfoSecondaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Text(
            text = currentShow?.description?.takeIf { it.isNotBlank() }
                ?: "No program description available.",
            style = MaterialTheme.typography.bodySmall,
            color = NeutralGray,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )

        if (currentShow != null) {
            val minsLeft = ((currentShow.endTimeMs - nowMs) / 60_000L).coerceAtLeast(1L)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${TimeFormatters.formatTimeRange(currentShow.startTimeMs, currentShow.endTimeMs, use24HourClock)} • $minsLeft min left",
                    style = MaterialTheme.typography.labelSmall,
                    color = InfoSecondaryText,
                    maxLines = 1
                )
                if (nextShow != null) {
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Next: ${TimeFormatters.formatClock(nextShow.startTimeMs, use24HourClock)} ${nextShow.title}",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeutralGray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            LinearProgressIndicator(
                progress = { TimeFormatters.programProgress(currentShow, nowMs) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp),
                color = PureWhite,
                trackColor = CharcoalElevated
            )
        } else if (nextShow != null) {
            Text(
                text = "Next: ${TimeFormatters.formatClock(nextShow.startTimeMs, use24HourClock)} ${nextShow.title}",
                style = MaterialTheme.typography.labelSmall,
                color = InfoSecondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun buildStreamTechnicalLine(
    playbackState: PlayerPlaybackState,
    selectedSubtitle: SubtitleTrackOption?
): String {
    val parts = mutableListOf<String>()

    if (playbackState.videoHeight > 0) {
        val fpsPart = if (playbackState.videoFrameRate > 0f) {
            " @ ${playbackState.videoFrameRate.roundToInt()}fps"
        } else {
            ""
        }
        parts += "${playbackState.resolutionBadge}$fpsPart"
    }

    val vCodec = playbackState.videoCodec?.takeIf { it.isNotBlank() }
    val vBitrate = formatBitrate(playbackState.videoBitrateBps)
    if (vCodec != null || vBitrate != null) {
        val videoText = when {
            vCodec != null && vBitrate != null -> "Video: $vCodec @ $vBitrate"
            vCodec != null -> "Video: $vCodec"
            else -> "Video: $vBitrate"
        }
        parts += videoText
    }

    val audioSpec = listOfNotNull(
        playbackState.audioCodec?.takeIf { it.isNotBlank() },
        playbackState.audioChannelsLabel?.takeIf { it.isNotBlank() }
    ).joinToString(" ")
    val audioLang = playbackState.audioLanguage?.takeIf { it.isNotBlank() }
    val audioText = when {
        audioLang != null && audioSpec.isNotEmpty() -> "Audio: $audioLang ($audioSpec)"
        audioLang != null -> "Audio: $audioLang"
        audioSpec.isNotEmpty() -> "Audio: $audioSpec"
        else -> null
    }
    if (audioText != null) {
        parts += audioText
    }

    val subLabel = selectedSubtitle?.label?.takeIf { it.isNotBlank() } ?: "Off"
    parts += "Subtitles: $subLabel"

    return parts.joinToString("  •  ")
}

private fun formatBitrate(bps: Int): String? {
    if (bps <= 0) return null
    return if (bps >= 1_000_000) {
        String.format(Locale.US, "%.1f Mbps", bps / 1_000_000f)
    } else {
        "${(bps / 1000).coerceAtLeast(1)} kbps"
    }
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

