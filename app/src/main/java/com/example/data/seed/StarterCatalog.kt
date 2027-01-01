package com.example.data.seed

import com.example.data.local.PlaylistEntity

object StarterCatalog {
    const val DEFAULT_PLAYLIST_NAME = "IPTV-org Global"
    const val DEFAULT_PLAYLIST_URL = "https://iptv-org.github.io/iptv/index.m3u"

    fun createDefaultPlaylist(channelCount: Int = 0, epgUrl: String = ""): PlaylistEntity = PlaylistEntity(
        name = DEFAULT_PLAYLIST_NAME,
        sourceUrl = DEFAULT_PLAYLIST_URL,
        epgUrl = epgUrl,
        channelCount = channelCount,
        lastUpdatedMs = System.currentTimeMillis(),
        isEnabled = true,
        isBundled = true
    )
}
