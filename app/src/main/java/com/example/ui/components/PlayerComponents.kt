package com.example.ui.components

import android.view.LayoutInflater
import android.view.View
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.example.R
import com.example.data.local.ChannelEntity
import com.example.ui.theme.BorderMedium
import com.example.ui.theme.CharcoalElevated
import com.example.ui.theme.OffWhite
import com.example.ui.theme.PureBlack
import com.example.ui.theme.PureWhite

/**
 * Media3 video surface configured for Google TV:
 * - Inflates TextureView-backed PlayerView so Compose overlays never suffer SurfaceView frame ghosting.
 * - Explicitly detaches player onRelease and hides stale frames under a black shutter until first frame renders.
 * - Renders subtitles strictly centered at the bottom in crisp monochrome Outfit typography.
 * - Strictly non-focusable so Compose owns 100% of D-pad navigation cleanly.
 */
@OptIn(UnstableApi::class)
@Composable
fun LiveVideoSurface(
    exoPlayer: ExoPlayer,
    modifier: Modifier = Modifier,
    resizeMode: Int = AspectRatioFrameLayout.RESIZE_MODE_FIT,
    isFirstFrameRendered: Boolean = true,
    keepScreenOn: Boolean = false,
    subtitleLines: List<String> = emptyList(),
    subtitleBottomPadding: Dp = 36.dp
) {
    val playerViewHolder = remember { arrayOfNulls<PlayerView>(1) }
    DisposableEffect(Unit) {
        onDispose {
            playerViewHolder[0]?.let { view ->
                view.keepScreenOn = false
                view.player = null
            }
            playerViewHolder[0] = null
        }
    }

    Box(
        modifier = modifier.background(PureBlack)
    ) {
        AndroidView(
            factory = { ctx ->
                val playerView = LayoutInflater.from(ctx)
                    .inflate(R.layout.view_televizio_player, null, false) as PlayerView
                playerView.apply {
                    useController = false
                    isFocusable = false
                    isFocusableInTouchMode = false
                    this.keepScreenOn = keepScreenOn
                    setKeepContentOnPlayerReset(false)
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    subtitleView?.visibility = View.GONE
                    this.resizeMode = resizeMode
                    player = exoPlayer
                }.also { playerViewHolder[0] = it }
            },
            update = { view ->
                playerViewHolder[0] = view
                if (view.player !== exoPlayer) {
                    view.player = exoPlayer
                }
                if (view.resizeMode != resizeMode) {
                    view.resizeMode = resizeMode
                }
                if (view.keepScreenOn != keepScreenOn) {
                    view.keepScreenOn = keepScreenOn
                }
                if (view.subtitleView?.visibility != View.GONE) {
                    view.subtitleView?.visibility = View.GONE
                }
                if (view.isFocusable) {
                    view.isFocusable = false
                    view.isFocusableInTouchMode = false
                }
            },
            onRelease = { view ->
                view.keepScreenOn = false
                view.player = null
                if (playerViewHolder[0] === view) {
                    playerViewHolder[0] = null
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Solid black shutter until the newly selected channel renders its first video frame
        if (!isFirstFrameRendered) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(PureBlack)
            )
        }

        // Centered monochrome broadcast subtitles
        if (subtitleLines.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = 32.dp, end = 32.dp, bottom = subtitleBottomPadding),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    subtitleLines.forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 20.sp,
                                lineHeight = 26.sp
                            ),
                            color = PureWhite,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .background(PureBlack.copy(alpha = 0.82f))
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Lightweight TextureView-backed Media3 video surface for the pinned corner mini-player.
 * Strictly non-focusable so Compose D-pad focus never enters the corner preview.
 */
@OptIn(UnstableApi::class)
@Composable
fun MiniVideoSurface(
    exoPlayer: ExoPlayer,
    modifier: Modifier = Modifier
) {
    val playerViewHolder = remember { arrayOfNulls<PlayerView>(1) }
    DisposableEffect(Unit) {
        onDispose {
            playerViewHolder[0]?.player = null
            playerViewHolder[0] = null
        }
    }

    AndroidView(
        factory = { ctx ->
            val playerView = LayoutInflater.from(ctx)
                .inflate(R.layout.view_mini_texture_player, null, false) as PlayerView
            playerView.apply {
                useController = false
                isFocusable = false
                isFocusableInTouchMode = false
                setKeepContentOnPlayerReset(false)
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                subtitleView?.visibility = View.GONE
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                player = exoPlayer
            }.also { playerViewHolder[0] = it }
        },
        update = { view ->
            playerViewHolder[0] = view
            if (view.player !== exoPlayer) {
                view.player = exoPlayer
            }
            if (view.resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FIT) {
                view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
            if (view.subtitleView?.visibility != View.GONE) {
                view.subtitleView?.visibility = View.GONE
            }
            if (view.isFocusable) {
                view.isFocusable = false
                view.isFocusableInTouchMode = false
            }
        },
        onRelease = { view ->
            view.player = null
            if (playerViewHolder[0] === view) {
                playerViewHolder[0] = null
            }
        },
        modifier = modifier.background(PureBlack)
    )
}


@Composable
fun LivePulseBadge(
    label: String = "LIVE",
    inverted: Boolean = false,
    modifier: Modifier = Modifier
) {
    val bg = if (inverted) PureBlack else PureWhite
    val fg = if (inverted) PureWhite else PureBlack

    Row(
        modifier = modifier
            .background(bg, RectangleShape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .background(fg, RectangleShape)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun ChannelLogoAvatar(
    channel: ChannelEntity,
    size: Dp = 40.dp,
    inverted: Boolean = false,
    modifier: Modifier = Modifier
) {
    val bgColor = if (inverted) PureBlack.copy(alpha = 0.12f) else CharcoalElevated
    val borderColor = if (inverted) PureBlack.copy(alpha = 0.35f) else BorderMedium
    val textColor = if (inverted) PureBlack else OffWhite

    Box(
        modifier = modifier
            .size(size)
            .background(bgColor, RectangleShape)
            .border(1.dp, borderColor, RectangleShape),
        contentAlignment = Alignment.Center
    ) {
        if (channel.logoUrl.isNotBlank()) {
            val context = LocalContext.current
            val sizePx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(32) }
            val imageRequest = remember(channel.logoUrl, sizePx, context) {
                ImageRequest.Builder(context)
                    .data(channel.logoUrl)
                    .size(sizePx, sizePx)
                    .allowRgb565(true)
                    .allowHardware(true)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = imageRequest,
                contentDescription = "${channel.name} logo",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp)
            )
        } else {
            val initials = remember(channel.name) {
                channel.name
                    .split(" ", "-", "&")
                    .filter { it.isNotBlank() }
                    .take(2)
                    .joinToString("") { it.first().uppercase() }
                    .ifBlank { "TV" }
            }
            Text(
                text = initials,
                style = MaterialTheme.typography.labelLarge,
                color = textColor,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
