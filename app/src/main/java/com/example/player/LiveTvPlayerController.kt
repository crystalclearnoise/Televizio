package com.example.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistTracker
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistTracker
import androidx.media3.exoplayer.source.BehindLiveWindowException
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import com.example.data.local.ChannelEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import java.util.Locale

data class AudioTrackOption(
    val id: String,
    val label: String,
    val groupIndex: Int,
    val trackIndex: Int,
    val isSelected: Boolean
)

data class SubtitleTrackOption(
    val id: String,
    val label: String,
    val groupIndex: Int,
    val trackIndex: Int,
    val isSelected: Boolean
)

data class PlayerPlaybackState(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isMuted: Boolean = false,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val errorMessage: String? = null,
    val streamUrl: String = "",
    val audioTracks: List<AudioTrackOption> = emptyList(),
    val subtitleTracks: List<SubtitleTrackOption> = emptyList(),
    val videoCodec: String? = null,
    val videoFrameRate: Float = 0f,
    val videoBitrateBps: Int = Format.NO_VALUE,
    val audioCodec: String? = null,
    val audioChannelsLabel: String? = null,
    val audioLanguage: String? = null,
    val isFirstFrameRendered: Boolean = false,
    val activeSubtitles: List<String> = emptyList()
) {
    val resolutionBadge: String
        get() = when {
            videoHeight >= 2160 -> "4K"
            videoHeight >= 1080 -> "1080p"
            videoHeight >= 720 -> "720p"
            videoHeight > 0 -> "${videoHeight}p"
            else -> "HLS"
        }
}

data class MiniPlayerState(
    val isBuffering: Boolean = false,
    val isPlaying: Boolean = false,
    val errorMessage: String? = null
)

@OptIn(UnstableApi::class)
class LiveTvPlayerController(
    context: Context,
    okHttpClient: OkHttpClient
) {
    private val appContext: Context = context.applicationContext
    private val mediaSourceFactory: DefaultMediaSourceFactory
    private val hlsMediaSourceFactory: HlsMediaSource.Factory
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _playbackState = MutableStateFlow(PlayerPlaybackState())
    val playbackState: StateFlow<PlayerPlaybackState> = _playbackState.asStateFlow()

    private val _miniPlayerState = MutableStateFlow(MiniPlayerState())
    val miniPlayerState: StateFlow<MiniPlayerState> = _miniPlayerState.asStateFlow()

    private val _miniExoPlayer = MutableStateFlow<ExoPlayer?>(null)
    val miniExoPlayer: StateFlow<ExoPlayer?> = _miniExoPlayer.asStateFlow()

    private var miniStreamUrl: String = ""
    private var mainLiveRecoveryAttempts: Int = 0
    private var miniLiveRecoveryAttempts: Int = 0
    private var pendingMainRecovery: Runnable? = null
    private var pendingMiniRecovery: Runnable? = null

    val exoPlayer: ExoPlayer

    private val miniListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                miniLiveRecoveryAttempts = 0
            }
            _miniPlayerState.update { current ->
                current.copy(
                    isBuffering = playbackState == Player.STATE_BUFFERING,
                    isPlaying = _miniExoPlayer.value?.isPlaying == true,
                    errorMessage = if (playbackState == Player.STATE_READY) null else current.errorMessage
                )
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _miniPlayerState.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (isRecoverableLiveStreamError(error) &&
                miniLiveRecoveryAttempts < MAX_MINI_RECOVERY_ATTEMPTS &&
                miniStreamUrl.isNotBlank() &&
                _miniExoPlayer.value != null
            ) {
                miniLiveRecoveryAttempts++
                val delayMs = if (isImmediateLiveRecoveryError(error)) 0L else 1_500L * miniLiveRecoveryAttempts
                val expectedUrl = miniStreamUrl
                _miniPlayerState.update {
                    it.copy(isBuffering = true, isPlaying = false, errorMessage = null)
                }
                cancelPendingMiniRecovery()
                val task = Runnable {
                    val player = _miniExoPlayer.value
                    if (player != null && miniStreamUrl == expectedUrl) {
                        player.volume = 0f
                        player.seekToDefaultPosition()
                        player.prepare()
                        player.playWhenReady = true
                    }
                }
                pendingMiniRecovery = task
                mainHandler.postDelayed(task, delayMs)
                return
            }

            _miniPlayerState.update {
                it.copy(
                    isBuffering = false,
                    isPlaying = false,
                    errorMessage = "Stream unavailable"
                )
            }
        }
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                mainLiveRecoveryAttempts = 0
            }
            _playbackState.update { current ->
                current.copy(
                    isBuffering = playbackState == Player.STATE_BUFFERING,
                    isPlaying = exoPlayer.isPlaying,
                    errorMessage = if (playbackState == Player.STATE_READY) null else current.errorMessage
                )
            }
            if (playbackState == Player.STATE_READY) {
                refreshTechnicalMetadata()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _playbackState.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                _playbackState.update {
                    it.copy(videoWidth = videoSize.width, videoHeight = videoSize.height)
                }
            }
            refreshTechnicalMetadata()
        }

        override fun onRenderedFirstFrame() {
            mainLiveRecoveryAttempts = 0
            _playbackState.update { it.copy(isFirstFrameRendered = true) }
        }

        override fun onCues(cueGroup: CueGroup) {
            val lines = cueGroup.cues
                .mapNotNull { it.text?.toString() }
                .flatMap { it.lines() }
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            _playbackState.update { it.copy(activeSubtitles = lines) }
        }

        override fun onTracksChanged(tracks: Tracks) {
            val audioOptions = mutableListOf<AudioTrackOption>()
            val subtitleOptions = mutableListOf<SubtitleTrackOption>()

            tracks.groups.forEachIndexed { groupIdx, group ->
                when (group.type) {
                    C.TRACK_TYPE_AUDIO -> {
                        for (trackIdx in 0 until group.length) {
                            if (!group.isTrackSupported(trackIdx)) continue
                            val format = group.getTrackFormat(trackIdx)
                            val langName = formatLanguageName(format.language)
                                ?: "Audio ${audioOptions.size + 1}"
                            val channelCountLabel = formatChannelsLabel(format.channelCount)
                            val display = listOfNotNull(
                                format.label?.takeIf { it.isNotBlank() } ?: langName,
                                channelCountLabel
                            ).joinToString(" • ")

                            audioOptions.add(
                                AudioTrackOption(
                                    id = "a_${groupIdx}_$trackIdx",
                                    label = display,
                                    groupIndex = groupIdx,
                                    trackIndex = trackIdx,
                                    isSelected = group.isTrackSelected(trackIdx)
                                )
                            )
                        }
                    }

                    C.TRACK_TYPE_TEXT -> {
                        for (trackIdx in 0 until group.length) {
                            if (!group.isTrackSupported(trackIdx)) continue
                            val format = group.getTrackFormat(trackIdx)
                            val langName = formatLanguageName(format.language)
                            val labelText = format.label?.takeIf { it.isNotBlank() }
                            val display = when {
                                labelText != null && langName != null &&
                                    !labelText.equals(langName, ignoreCase = true) -> "$langName ($labelText)"
                                labelText != null -> labelText
                                langName != null -> langName
                                else -> "Subtitles ${subtitleOptions.size + 1}"
                            }

                            subtitleOptions.add(
                                SubtitleTrackOption(
                                    id = "t_${groupIdx}_$trackIdx",
                                    label = display,
                                    groupIndex = groupIdx,
                                    trackIndex = trackIdx,
                                    isSelected = group.isTrackSelected(trackIdx)
                                )
                            )
                        }
                    }
                }
            }

            _playbackState.update {
                it.copy(
                    audioTracks = audioOptions,
                    subtitleTracks = subtitleOptions
                )
            }
            refreshTechnicalMetadata()
        }

        override fun onPlayerError(error: PlaybackException) {
            val currentUrl = _playbackState.value.streamUrl
            if (isRecoverableLiveStreamError(error) &&
                mainLiveRecoveryAttempts < MAX_MAIN_RECOVERY_ATTEMPTS &&
                currentUrl.isNotBlank()
            ) {
                mainLiveRecoveryAttempts++
                val delayMs = if (isImmediateLiveRecoveryError(error)) 0L else 1_500L * mainLiveRecoveryAttempts
                _playbackState.update {
                    it.copy(isBuffering = true, isPlaying = false, errorMessage = null)
                }
                cancelPendingMainRecovery()
                val task = Runnable {
                    if (_playbackState.value.streamUrl == currentUrl) {
                        exoPlayer.seekToDefaultPosition()
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = true
                    }
                }
                pendingMainRecovery = task
                mainHandler.postDelayed(task, delayMs)
                return
            }

            val httpError = findCause<HttpDataSource.InvalidResponseCodeException>(error)
            val isStuckOrReset = isRecoverableLiveStreamError(error)
            val friendly = when {
                httpError?.responseCode == 404 ->
                    "Stream not found (HTTP 404). This broadcaster link may be offline."
                httpError?.responseCode == 403 || httpError?.responseCode == 401 ->
                    "Stream access restricted or geo-blocked (HTTP ${httpError.responseCode})."
                httpError != null ->
                    "Stream unavailable (HTTP ${httpError.responseCode}). Try another channel."
                isStuckOrReset ->
                    "Live broadcast stalled or ended. Press Retry or try another channel."
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                    "Stream connection timed out. Check your network or try another channel."
                error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
                    "This broadcast stream is temporarily unavailable or geo-restricted."
                error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ->
                    "Unsupported stream format for this channel."
                else -> error.localizedMessage ?: "Unable to play this live stream right now."
            }
            _playbackState.update {
                it.copy(
                    isBuffering = false,
                    isPlaying = false,
                    errorMessage = friendly
                )
            }
        }
    }

    init {
        val httpFactory = OkHttpDataSource.Factory(okHttpClient)
            .setUserAgent(
                "Mozilla/5.0 (Linux; Android 13; Google TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
            )
        val dataSourceFactory = DefaultDataSource.Factory(appContext, httpFactory)
        val loadErrorPolicy = DefaultLoadErrorHandlingPolicy(5)
        mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
            .setLoadErrorHandlingPolicy(loadErrorPolicy)
        hlsMediaSourceFactory = HlsMediaSource.Factory(dataSourceFactory)
            .setLoadErrorHandlingPolicy(loadErrorPolicy)
            .setAllowChunklessPreparation(true)
            .setPlaylistTrackerFactory { hlsDataSourceFactory, policy, parserFactory ->
                DefaultHlsPlaylistTracker(
                    hlsDataSourceFactory,
                    policy,
                    parserFactory,
                    HLS_PLAYLIST_STUCK_COEFFICIENT
                )
            }

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(4_000, 12_000, 1_000, 2_000)
            .setTargetBufferBytes(12 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val renderersFactory = DefaultRenderersFactory(appContext)
            .setEnableDecoderFallback(true)

        exoPlayer = ExoPlayer.Builder(appContext, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build()
            .apply {
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                playWhenReady = true
                addListener(listener)
            }
    }

    fun playChannel(channel: ChannelEntity) {
        val url = channel.streamUrl.trim()
        if (url.isBlank()) return
        if (url == _playbackState.value.streamUrl && exoPlayer.isPlaying && _playbackState.value.errorMessage == null) {
            return
        }

        // Flush previous stream completely before preparing the new channel to prevent frame ghosting
        cancelPendingMainRecovery()
        mainLiveRecoveryAttempts = 0
        exoPlayer.stop()
        exoPlayer.clearMediaItems()

        // Clear stale audio/subtitle track overrides from previous channel
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()

        _playbackState.update {
            it.copy(
                isBuffering = true,
                isFirstFrameRendered = false,
                errorMessage = null,
                videoWidth = 0,
                videoHeight = 0,
                streamUrl = url,
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                activeSubtitles = emptyList(),
                videoCodec = null,
                videoFrameRate = 0f,
                videoBitrateBps = Format.NO_VALUE,
                audioCodec = null,
                audioChannelsLabel = null,
                audioLanguage = null
            )
        }

        prepareStream(exoPlayer, url)
    }

    fun stopPreview() {
        cancelPendingMainRecovery()
        mainLiveRecoveryAttempts = 0
        exoPlayer.pause()
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        _playbackState.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                isFirstFrameRendered = false,
                errorMessage = null,
                streamUrl = "",
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                activeSubtitles = emptyList(),
                videoCodec = null,
                videoFrameRate = 0f,
                videoBitrateBps = Format.NO_VALUE,
                audioCodec = null,
                audioChannelsLabel = null,
                audioLanguage = null
            )
        }
    }

    fun selectAudioTrack(option: AudioTrackOption) {
        val groups = exoPlayer.currentTracks.groups
        val group = groups.getOrNull(option.groupIndex) ?: return
        val override = TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex)
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .addOverride(override)
            .build()
        if (_playbackState.value.isMuted) {
            toggleMute()
        }
    }

    fun selectSubtitleTrack(option: SubtitleTrackOption?) {
        if (option == null) {
            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .build()
            _playbackState.update { it.copy(activeSubtitles = emptyList()) }
            return
        }
        val groups = exoPlayer.currentTracks.groups
        val group = groups.getOrNull(option.groupIndex) ?: return
        val override = TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex)
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .addOverride(override)
            .build()
    }

    fun retry() {
        val currentUrl = _playbackState.value.streamUrl
        if (currentUrl.isNotBlank()) {
            cancelPendingMainRecovery()
            mainLiveRecoveryAttempts = 0
            _playbackState.update { it.copy(isBuffering = true, errorMessage = null) }
            exoPlayer.seekToDefaultPosition()
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        }
    }

    fun togglePlayPause() {
        if (exoPlayer.isPlaying) {
            exoPlayer.pause()
        } else {
            if (exoPlayer.playbackState == Player.STATE_IDLE || exoPlayer.playbackState == Player.STATE_ENDED) {
                exoPlayer.prepare()
            }
            exoPlayer.play()
        }
    }

    fun playMiniChannel(channel: ChannelEntity) {
        val url = channel.streamUrl.trim()
        if (url.isBlank()) return

        val existing = _miniExoPlayer.value
        if (existing != null &&
            url == miniStreamUrl &&
            existing.isPlaying &&
            _miniPlayerState.value.errorMessage == null
        ) {
            existing.volume = 0f
            return
        }

        val player = if (existing != null) {
            existing.stop()
            existing.clearMediaItems()
            existing
        } else {
            val miniLoadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(2_500, 6_000, 1_000, 1_500)
                .setTargetBufferBytes(6 * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build()

            val miniRenderersFactory = DefaultRenderersFactory(appContext)
                .setEnableDecoderFallback(true)

            ExoPlayer.Builder(appContext, miniRenderersFactory)
                .setMediaSourceFactory(mediaSourceFactory)
                .setLoadControl(miniLoadControl)
                .setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus = */ false)
                .build()
                .apply {
                    videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                    volume = 0f
                    trackSelectionParameters = trackSelectionParameters
                        .buildUpon()
                        .setMaxVideoSize(640, 360)
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        .build()
                    addListener(miniListener)
                }
        }

        cancelPendingMiniRecovery()
        miniLiveRecoveryAttempts = 0
        player.volume = 0f
        miniStreamUrl = url
        _miniExoPlayer.value = player
        _miniPlayerState.value = MiniPlayerState(
            isBuffering = true,
            isPlaying = false,
            errorMessage = null
        )

        prepareStream(player, url)
    }

    fun stopMiniPlayer() {
        cancelPendingMiniRecovery()
        miniLiveRecoveryAttempts = 0
        val player = _miniExoPlayer.value
        _miniExoPlayer.value = null
        miniStreamUrl = ""
        _miniPlayerState.value = MiniPlayerState()
        if (player != null) {
            player.removeListener(miniListener)
            player.clearVideoSurface()
            player.stop()
            player.clearMediaItems()
            player.release()
        }
    }

    fun pause() {
        cancelPendingMainRecovery()
        exoPlayer.pause()
        stopMiniPlayer()
    }

    fun toggleMute() {
        val nextMuted = !_playbackState.value.isMuted
        exoPlayer.volume = if (nextMuted) 0f else 1f
        _playbackState.update { it.copy(isMuted = nextMuted) }
    }

    fun release() {
        cancelPendingMainRecovery()
        stopMiniPlayer()
        exoPlayer.removeListener(listener)
        exoPlayer.clearVideoSurface()
        exoPlayer.release()
    }

    private fun prepareStream(player: ExoPlayer, url: String) {
        val builder = MediaItem.Builder().setUri(url)
        when {
            url.contains(".m3u8", ignoreCase = true) -> builder.setMimeType(MimeTypes.APPLICATION_M3U8)
            url.contains(".mpd", ignoreCase = true) -> builder.setMimeType(MimeTypes.APPLICATION_MPD)
        }
        val mediaItem = builder.build()
        if (url.contains(".m3u8", ignoreCase = true)) {
            player.setMediaSource(hlsMediaSourceFactory.createMediaSource(mediaItem))
        } else {
            player.setMediaItem(mediaItem)
        }
        player.prepare()
        player.playWhenReady = true
    }

    private fun cancelPendingMainRecovery() {
        pendingMainRecovery?.let { mainHandler.removeCallbacks(it) }
        pendingMainRecovery = null
    }

    private fun cancelPendingMiniRecovery() {
        pendingMiniRecovery?.let { mainHandler.removeCallbacks(it) }
        pendingMiniRecovery = null
    }

    private fun isImmediateLiveRecoveryError(error: PlaybackException): Boolean {
        return error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW ||
            findCause<BehindLiveWindowException>(error) != null ||
            findCause<AudioSink.UnexpectedDiscontinuityException>(error) != null
    }

    private fun isRecoverableLiveStreamError(error: PlaybackException): Boolean {
        return isImmediateLiveRecoveryError(error) ||
            findCause<HlsPlaylistTracker.PlaylistStuckException>(error) != null ||
            findCause<HlsPlaylistTracker.PlaylistResetException>(error) != null
    }

    private inline fun <reified T : Throwable> findCause(error: Throwable): T? {
        var current: Throwable? = error.cause
        var depth = 0
        while (current != null && depth < 6) {
            if (current is T) return current
            current = current.cause
            depth++
        }
        return null
    }

    companion object {
        private const val HLS_PLAYLIST_STUCK_COEFFICIENT = 8.0
        private const val MAX_MAIN_RECOVERY_ATTEMPTS = 3
        private const val MAX_MINI_RECOVERY_ATTEMPTS = 2
    }

    private fun refreshTechnicalMetadata() {
        val vFormat = exoPlayer.videoFormat
        val aFormat = exoPlayer.audioFormat

        val vCodec = vFormat?.let { formatVideoCodecLabel(it) }
        val vFps = vFormat?.frameRate?.takeIf { it > 0f && it != Format.NO_VALUE.toFloat() } ?: 0f
        val vBitrate = vFormat?.let { fmt ->
            when {
                fmt.bitrate > 0 -> fmt.bitrate
                fmt.averageBitrate > 0 -> fmt.averageBitrate
                fmt.peakBitrate > 0 -> fmt.peakBitrate
                else -> Format.NO_VALUE
            }
        } ?: Format.NO_VALUE

        val aCodec = aFormat?.let { formatAudioCodecLabel(it) }
        val aChannels = aFormat?.let { formatChannelsLabel(it.channelCount) }
        val aLang = aFormat?.let {
            formatLanguageName(it.language) ?: it.label?.takeIf { label -> label.isNotBlank() }
        }

        _playbackState.update { current ->
            current.copy(
                videoWidth = if (vFormat != null && vFormat.width > 0) vFormat.width else current.videoWidth,
                videoHeight = if (vFormat != null && vFormat.height > 0) vFormat.height else current.videoHeight,
                videoCodec = vCodec ?: current.videoCodec,
                videoFrameRate = if (vFps > 0f) vFps else current.videoFrameRate,
                videoBitrateBps = if (vBitrate > 0) vBitrate else current.videoBitrateBps,
                audioCodec = aCodec ?: current.audioCodec,
                audioChannelsLabel = aChannels ?: current.audioChannelsLabel,
                audioLanguage = aLang ?: current.audioLanguage
            )
        }
    }

    private fun formatLanguageName(langCode: String?): String? {
        if (langCode.isNullOrBlank() || langCode.equals("und", ignoreCase = true)) return null
        val display = Locale.forLanguageTag(langCode).displayLanguage
        return display.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase() }
    }

    private fun formatChannelsLabel(channelCount: Int): String? = when (channelCount) {
        8 -> "7.1"
        6 -> "5.1"
        2 -> "Stereo"
        1 -> "Mono"
        else -> null
    }

    private fun formatVideoCodecLabel(format: Format): String? {
        val mime = format.sampleMimeType
        return when (mime) {
            MimeTypes.VIDEO_H264 -> "H.264"
            MimeTypes.VIDEO_H265 -> "HEVC"
            MimeTypes.VIDEO_VP9 -> "VP9"
            MimeTypes.VIDEO_AV1 -> "AV1"
            MimeTypes.VIDEO_VP8 -> "VP8"
            MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
            MimeTypes.VIDEO_MP4V -> "MPEG-4"
            else -> {
                val codecs = format.codecs?.lowercase().orEmpty()
                when {
                    codecs.contains("avc") -> "H.264"
                    codecs.contains("hvc") || codecs.contains("hev") -> "HEVC"
                    codecs.contains("av01") -> "AV1"
                    codecs.contains("vp09") || codecs.contains("vp9") -> "VP9"
                    else -> mime?.substringAfter('/')?.uppercase()?.takeIf { it.isNotBlank() }
                }
            }
        }
    }

    private fun formatAudioCodecLabel(format: Format): String? {
        val mime = format.sampleMimeType
        return when (mime) {
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_AC3 -> "AC-3"
            MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "E-AC-3"
            MimeTypes.AUDIO_MPEG -> "MP3"
            MimeTypes.AUDIO_OPUS -> "Opus"
            MimeTypes.AUDIO_FLAC -> "FLAC"
            MimeTypes.AUDIO_VORBIS -> "Vorbis"
            MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS"
            else -> {
                val codecs = format.codecs?.lowercase().orEmpty()
                when {
                    codecs.contains("mp4a") -> "AAC"
                    codecs.contains("ac-3") -> "AC-3"
                    codecs.contains("ec-3") -> "E-AC-3"
                    codecs.contains("opus") -> "Opus"
                    else -> mime?.substringAfter('/')?.uppercase()?.takeIf { it.isNotBlank() }
                }
            }
        }
    }
}
