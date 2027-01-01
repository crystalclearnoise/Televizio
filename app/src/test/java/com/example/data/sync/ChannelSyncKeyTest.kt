package com.example.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelSyncKeyTest {

    @Test
    fun isSyncablePlaylistUrl_acceptsHttpAndHttpsWithWhitespaceAndMixedCase() {
        assertTrue(ChannelSyncKey.isSyncablePlaylistUrl("http://example.com/list.m3u"))
        assertTrue(ChannelSyncKey.isSyncablePlaylistUrl("https://iptv-org.github.io/iptv/index.m3u"))
        assertTrue(ChannelSyncKey.isSyncablePlaylistUrl("  HTTP://EXAMPLE.COM/Playlist.m3u  "))
        assertTrue(ChannelSyncKey.isSyncablePlaylistUrl("\tHtTpS://MyHost.org/tv.m3u8\n"))
    }

    @Test
    fun isSyncablePlaylistUrl_rejectsLocalAndBlankUrls() {
        assertFalse(ChannelSyncKey.isSyncablePlaylistUrl(""))
        assertFalse(ChannelSyncKey.isSyncablePlaylistUrl("   "))
        assertFalse(ChannelSyncKey.isSyncablePlaylistUrl("file:///sdcard/playlist.m3u"))
        assertFalse(ChannelSyncKey.isSyncablePlaylistUrl("FILE://playlist.m3u"))
        assertFalse(ChannelSyncKey.isSyncablePlaylistUrl("manual://pasted-m3u"))
        assertFalse(ChannelSyncKey.isSyncablePlaylistUrl("MANUAL://pasted-m3u"))
        assertFalse(ChannelSyncKey.isSyncablePlaylistUrl("rtmp://stream.example.com/live"))
    }

    @Test
    fun normalizeUrl_lowercasesSchemeAndHostWhilePreservingPathAndQueryCase() {
        val normalized = ChannelSyncKey.normalizeUrl(
            "  HTTPS://Media.Example.COM:8443/Live/ChannelA.m3u8?Token=AbCdEf&Id=42  "
        )
        assertEquals(
            "https://media.example.com:8443/Live/ChannelA.m3u8?Token=AbCdEf&Id=42",
            normalized
        )
    }

    @Test
    fun channelSyncKey_isDeterministicAndNormalizesSchemeHostCase() {
        val key1 = ChannelSyncKey.channelSyncKey(
            playlistSourceUrl = "https://iptv-org.github.io/iptv/index.m3u",
            streamUrl = "https://stream.example.com/Live/Ch1.m3u8?id=1"
        )
        val key2 = ChannelSyncKey.channelSyncKey(
            playlistSourceUrl = "  HTTPS://IPTV-ORG.GITHUB.IO/iptv/index.m3u ",
            streamUrl = "HTTPS://STREAM.EXAMPLE.COM/Live/Ch1.m3u8?id=1"
        )

        assertEquals(64, key1.length)
        assertTrue(key1.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(key1, key2)
    }

    @Test
    fun channelSyncKey_preservesQueryAndPathCaseDifferences() {
        val playlistUrl = "https://example.com/list.m3u"
        val keyId1 = ChannelSyncKey.channelSyncKey(playlistUrl, "https://cdn.example.com/live.m3u8?id=1")
        val keyId2 = ChannelSyncKey.channelSyncKey(playlistUrl, "https://cdn.example.com/live.m3u8?id=2")
        val keyUpperToken = ChannelSyncKey.channelSyncKey(playlistUrl, "https://cdn.example.com/live.m3u8?token=ABC")
        val keyLowerToken = ChannelSyncKey.channelSyncKey(playlistUrl, "https://cdn.example.com/live.m3u8?token=abc")

        assertNotEquals(keyId1, keyId2)
        assertNotEquals(keyUpperToken, keyLowerToken)
    }

    @Test
    fun channelSyncKey_returnsEmptyForLocalPlaylistsOrBlankStream() {
        assertEquals("", ChannelSyncKey.channelSyncKey("file://playlist.m3u", "https://cdn.example.com/a.m3u8"))
        assertEquals("", ChannelSyncKey.channelSyncKey("manual://pasted-m3u", "https://cdn.example.com/a.m3u8"))
        assertEquals("", ChannelSyncKey.channelSyncKey("", "https://cdn.example.com/a.m3u8"))
        assertEquals("", ChannelSyncKey.channelSyncKey("https://example.com/list.m3u", "   "))
    }

    @Test
    fun reminderSyncKey_normalizesWhitespaceAndCasingAndRejectsBlankChannelKey() {
        val channelKey = ChannelSyncKey.channelSyncKey(
            "https://example.com/list.m3u",
            "https://cdn.example.com/news.m3u8"
        )
        val startMs = 1_735_600_000_000L

        val key1 = ChannelSyncKey.reminderSyncKey(channelKey, startMs, "  Evening   World\tNews  ")
        val key2 = ChannelSyncKey.reminderSyncKey(channelKey, startMs, "evening world news")
        val keyDifferentTime = ChannelSyncKey.reminderSyncKey(channelKey, startMs + 60_000L, "evening world news")

        assertEquals(64, key1.length)
        assertEquals(key1, key2)
        assertNotEquals(key1, keyDifferentTime)
        assertEquals("", ChannelSyncKey.reminderSyncKey("", startMs, "Evening World News"))
        assertEquals("", ChannelSyncKey.reminderSyncKey("   ", startMs, "Evening World News"))
    }
}
