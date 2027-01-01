package com.example.data.sync

import com.example.data.seed.StarterCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMergerTest {

    private val dayMs = 24L * 60L * 60L * 1000L
    private val nowMs = 1_750_000_000_000L

    @Test
    fun playlists_lwwDeletionTombstoneAndNewerReAdd() {
        val local = SyncPayload(
            deviceId = "local",
            playlists = listOf(
                SyncPlaylistItem(
                    syncKey = "https://a.example/list.m3u",
                    sourceUrl = "https://a.example/list.m3u",
                    name = "Local Older Active",
                    updatedAtMs = nowMs - 2 * dayMs,
                    deleted = false
                ),
                SyncPlaylistItem(
                    syncKey = "https://b.example/list.m3u",
                    sourceUrl = "https://b.example/list.m3u",
                    name = "Local ReAdded",
                    updatedAtMs = nowMs - dayMs,
                    deleted = false
                ),
                SyncPlaylistItem(
                    syncKey = "https://tie.example/list.m3u",
                    sourceUrl = "https://tie.example/list.m3u",
                    name = "Tie Active Local",
                    updatedAtMs = nowMs - dayMs,
                    deleted = false
                )
            )
        )
        val remote = SyncPayload(
            deviceId = "remote",
            playlists = listOf(
                SyncPlaylistItem(
                    syncKey = "https://a.example/list.m3u",
                    sourceUrl = "https://a.example/list.m3u",
                    name = "Remote Newer Delete",
                    updatedAtMs = nowMs - dayMs,
                    deleted = true
                ),
                SyncPlaylistItem(
                    syncKey = "https://b.example/list.m3u",
                    sourceUrl = "https://b.example/list.m3u",
                    name = "Remote Older Delete",
                    updatedAtMs = nowMs - 3 * dayMs,
                    deleted = true
                ),
                SyncPlaylistItem(
                    syncKey = "https://tie.example/list.m3u",
                    sourceUrl = "https://tie.example/list.m3u",
                    name = "Tie Deleted Remote",
                    updatedAtMs = nowMs - dayMs,
                    deleted = true
                )
            )
        )

        val result = SyncMerger.merge(local, remote, nowMs)
        val byKey = result.merged.playlists.associateBy { it.syncKey }

        assertEquals(3, byKey.size)
        assertTrue(byKey.getValue("https://a.example/list.m3u").deleted)
        assertFalse(byKey.getValue("https://b.example/list.m3u").deleted)
        assertEquals("Local ReAdded", byKey.getValue("https://b.example/list.m3u").name)
        assertFalse(byKey.getValue("https://tie.example/list.m3u").deleted)
        assertEquals("Tie Active Local", byKey.getValue("https://tie.example/list.m3u").name)
    }

    @Test
    fun playlists_bundledPlaylistIsNeverDeleted() {
        val defaultUrl = StarterCatalog.DEFAULT_PLAYLIST_URL
        val local = SyncPayload(
            deviceId = "local",
            playlists = listOf(
                SyncPlaylistItem(
                    syncKey = defaultUrl,
                    sourceUrl = defaultUrl,
                    name = StarterCatalog.DEFAULT_PLAYLIST_NAME,
                    isEnabled = true,
                    isBundled = true,
                    updatedAtMs = nowMs - 5 * dayMs,
                    deleted = false
                )
            )
        )
        val remote = SyncPayload(
            deviceId = "remote",
            playlists = listOf(
                SyncPlaylistItem(
                    syncKey = defaultUrl,
                    sourceUrl = defaultUrl.uppercase(),
                    name = "",
                    isEnabled = false,
                    isBundled = false,
                    updatedAtMs = nowMs - dayMs,
                    deleted = true
                )
            )
        )

        val result = SyncMerger.merge(local, remote, nowMs)
        assertEquals(1, result.merged.playlists.size)
        val bundled = result.merged.playlists.single()
        assertTrue(bundled.isBundled)
        assertFalse(bundled.deleted)
        assertFalse(bundled.isEnabled)
        assertEquals(StarterCatalog.DEFAULT_PLAYLIST_NAME, bundled.name)
    }

    @Test
    fun favorites_lwwRemovalTieBreakerAndMetadataPreservation() {
        val local = SyncPayload(
            deviceId = "local",
            favorites = listOf(
                SyncFavoriteItem(
                    syncKey = "ch-1",
                    isFavorite = true,
                    updatedAtMs = nowMs - 2 * dayMs,
                    playlistSourceUrl = "https://a.example/p.m3u",
                    tvgId = "ch1.tv",
                    channelName = "Channel One"
                ),
                SyncFavoriteItem(
                    syncKey = "ch-tie",
                    isFavorite = false,
                    updatedAtMs = nowMs - dayMs,
                    playlistSourceUrl = "https://a.example/p.m3u",
                    tvgId = "tie.tv",
                    channelName = "Tie Channel"
                )
            )
        )
        val remote = SyncPayload(
            deviceId = "remote",
            favorites = listOf(
                SyncFavoriteItem(
                    syncKey = "ch-1",
                    isFavorite = false,
                    updatedAtMs = nowMs - dayMs,
                    playlistSourceUrl = "",
                    tvgId = "",
                    channelName = ""
                ),
                SyncFavoriteItem(
                    syncKey = "ch-tie",
                    isFavorite = true,
                    updatedAtMs = nowMs - dayMs,
                    playlistSourceUrl = "",
                    tvgId = "",
                    channelName = ""
                )
            )
        )

        val result = SyncMerger.merge(local, remote, nowMs)
        val byKey = result.merged.favorites.associateBy { it.syncKey }

        val ch1 = byKey.getValue("ch-1")
        assertFalse(ch1.isFavorite)
        assertEquals("https://a.example/p.m3u", ch1.playlistSourceUrl)
        assertEquals("ch1.tv", ch1.tvgId)
        assertEquals("Channel One", ch1.channelName)

        val chTie = byKey.getValue("ch-tie")
        assertTrue(chTie.isFavorite)
        assertEquals("https://a.example/p.m3u", chTie.playlistSourceUrl)
        assertEquals("tie.tv", chTie.tvgId)
        assertEquals("Tie Channel", chTie.channelName)
    }

    @Test
    fun watchHistory_unionClearTimestampAndCapAt50() {
        val clearedAt = nowMs - 10_000L
        val localItems = (1..35).map { i ->
            SyncHistoryItem(
                syncKey = "local-$i",
                lastWatchedMs = clearedAt + i * 100L,
                channelName = "Local $i"
            )
        } + listOf(
            SyncHistoryItem("old-before-clear", clearedAt - 1L, channelName = "Old"),
            SyncHistoryItem("at-clear-boundary", clearedAt, channelName = "Boundary"),
            SyncHistoryItem("shared", clearedAt + 20_000L, playlistSourceUrl = "https://p.example/m.m3u", tvgId = "s.tv", channelName = "Shared")
        )
        val remoteItems = (1..30).map { i ->
            SyncHistoryItem(
                syncKey = "remote-$i",
                lastWatchedMs = clearedAt + 5_000L + i * 100L,
                channelName = "Remote $i"
            )
        } + listOf(
            SyncHistoryItem("shared", clearedAt + 30_000L, playlistSourceUrl = "", tvgId = "", channelName = ""),
            SyncHistoryItem("zero-ts", 0L)
        )

        val result = SyncMerger.merge(
            local = SyncPayload(deviceId = "local", historyClearedAtMs = clearedAt - 5_000L, watchHistory = localItems),
            remote = SyncPayload(deviceId = "remote", historyClearedAtMs = clearedAt, watchHistory = remoteItems),
            nowMs = nowMs
        )

        assertEquals(clearedAt, result.merged.historyClearedAtMs)
        assertEquals(MAX_SYNCED_HISTORY_ITEMS, result.merged.watchHistory.size)
        assertTrue(result.merged.watchHistory.none { it.syncKey == "old-before-clear" || it.syncKey == "at-clear-boundary" || it.syncKey == "zero-ts" })

        val top = result.merged.watchHistory.first()
        assertEquals("shared", top.syncKey)
        assertEquals(clearedAt + 30_000L, top.lastWatchedMs)
        assertEquals("https://p.example/m.m3u", top.playlistSourceUrl)
        assertEquals("s.tv", top.tvgId)
        assertEquals("Shared", top.channelName)

        // Verify descending lastWatchedMs ordering
        val timestamps = result.merged.watchHistory.map { it.lastWatchedMs }
        assertEquals(timestamps.sortedDescending(), timestamps)
    }

    @Test
    fun reminders_lwwExpiredActiveAndOldDeletedPruning() {
        val local = SyncPayload(
            deviceId = "local",
            reminders = listOf(
                // Active, upcoming -> kept
                SyncReminderItem("rem-upcoming", "c1", "C1", "Upcoming", nowMs + dayMs, nowMs - 1000L, deleted = false),
                // Active, started 12h ago (within 24h grace) -> kept
                SyncReminderItem("rem-recent-past", "c1", "C1", "Recent", nowMs - 12L * 60L * 60L * 1000L, nowMs - 1000L, deleted = false),
                // Active, started 25h ago (beyond 24h grace) -> pruned
                SyncReminderItem("rem-expired-active", "c1", "C1", "Expired", nowMs - 25L * 60L * 60L * 1000L, nowMs - 1000L, deleted = false),
                // Deleted, startTimeMs > 30d ago -> pruned even though updatedAtMs is recent
                SyncReminderItem("rem-old-start-deleted", "c1", "C1", "OldStart", nowMs - 31 * dayMs, nowMs - 1000L, deleted = true),
                // Deleted, recent start & updated -> kept
                SyncReminderItem("rem-recent-deleted", "c1", "C1", "RecentDel", nowMs + dayMs, nowMs - 2 * dayMs, deleted = true),
                // Conflict: older local active vs newer remote deleted
                SyncReminderItem("rem-conflict", "c2", "News", "Show", nowMs + 2 * dayMs, nowMs - 5 * dayMs, deleted = false, playlistSourceUrl = "https://p.example/m.m3u", tvgId = "news.tv")
            )
        )
        val remote = SyncPayload(
            deviceId = "remote",
            reminders = listOf(
                SyncReminderItem("rem-conflict", "c2", "", "Show", nowMs + 2 * dayMs, nowMs - dayMs, deleted = true)
            )
        )

        val result = SyncMerger.merge(local, remote, nowMs)
        val byKey = result.merged.reminders.associateBy { it.reminderSyncKey }

        assertEquals(setOf("rem-upcoming", "rem-recent-past", "rem-recent-deleted", "rem-conflict"), byKey.keys)
        val conflict = byKey.getValue("rem-conflict")
        assertTrue(conflict.deleted)
        assertEquals("https://p.example/m.m3u", conflict.playlistSourceUrl)
        assertEquals("news.tv", conflict.tvgId)
        assertEquals("News", conflict.channelName)
    }

    @Test
    fun preferencesAndEpgSettings_perFieldAndBlockLwwWithBothZeroKeepingLocal() {
        val local = SyncPayload(
            deviceId = "local",
            preferences = SyncPreferencesItem(
                use24HourClock = false,
                use24HourClockUpdatedAtMs = 0L,
                autoPlayLastChannel = false,
                autoPlayLastChannelUpdatedAtMs = 500L,
                lastChannelSyncKey = "local-ch",
                lastChannelUpdatedAtMs = 100L,
                lastChannelPlaylistUrl = "https://local.example/p.m3u",
                lastChannelTvgId = "local.id",
                lastChannelName = "Local Ch"
            ),
            epgSettings = SyncEpgSettingsItem(
                epgSourceUrl = "https://local.example/epg.xml.gz",
                epgUseM3uHeaderUrls = true,
                epgChannelScope = "ALL_PLAYLISTS",
                epgTimeOffsetMinutes = 60,
                updatedAtMs = 0L
            )
        )
        val remote = SyncPayload(
            deviceId = "remote",
            preferences = SyncPreferencesItem(
                use24HourClock = true,
                use24HourClockUpdatedAtMs = 0L,
                autoPlayLastChannel = true,
                autoPlayLastChannelUpdatedAtMs = 200L,
                lastChannelSyncKey = "remote-ch",
                lastChannelUpdatedAtMs = 900L,
                lastChannelPlaylistUrl = "https://remote.example/p.m3u",
                lastChannelTvgId = "",
                lastChannelName = "Remote Ch"
            ),
            epgSettings = SyncEpgSettingsItem(
                epgSourceUrl = "https://remote.example/epg.xml.gz",
                epgUseM3uHeaderUrls = false,
                epgChannelScope = "ENABLED_PLAYLISTS",
                epgTimeOffsetMinutes = 0,
                updatedAtMs = 0L
            )
        )

        val result = SyncMerger.merge(local, remote, nowMs)
        // Both 0L -> keep local
        assertFalse(result.merged.preferences.use24HourClock)
        assertEquals(0L, result.merged.preferences.use24HourClockUpdatedAtMs)
        assertEquals(local.epgSettings, result.merged.epgSettings)

        // Local newer on autoPlayLastChannel
        assertFalse(result.merged.preferences.autoPlayLastChannel)
        assertEquals(500L, result.merged.preferences.autoPlayLastChannelUpdatedAtMs)

        // Remote newer on lastChannelSyncKey; does NOT leak local's tvgId for a different channel
        assertEquals("remote-ch", result.merged.preferences.lastChannelSyncKey)
        assertEquals(900L, result.merged.preferences.lastChannelUpdatedAtMs)
        assertEquals("https://remote.example/p.m3u", result.merged.preferences.lastChannelPlaylistUrl)
        assertEquals("", result.merged.preferences.lastChannelTvgId)
        assertEquals("Remote Ch", result.merged.preferences.lastChannelName)

        // Remote newer on EPG settings block wins as a whole
        val remoteNewerEpg = remote.copy(
            epgSettings = remote.epgSettings.copy(updatedAtMs = 1_000L, epgTimeOffsetMinutes = -30)
        )
        val result2 = SyncMerger.merge(local, remoteNewerEpg, nowMs)
        assertEquals(remoteNewerEpg.epgSettings, result2.merged.epgSettings)
    }

    @Test
    fun cleanPull_setsHasLocalChangesTrueAndNeedsRemotePushFalse() {
        val local = SyncPayload(
            deviceId = "fresh-device",
            updatedAtMs = nowMs - 10_000L
        )
        val remote = SyncPayload(
            deviceId = "other-device",
            updatedAtMs = nowMs - 5_000L,
            historyClearedAtMs = nowMs - 20_000L,
            playlists = listOf(
                SyncPlaylistItem("https://a.example/p.m3u", "https://a.example/p.m3u", "Sports", updatedAtMs = nowMs - 5_000L)
            ),
            favorites = listOf(
                SyncFavoriteItem("fav-1", true, nowMs - 5_000L, "https://a.example/p.m3u", "s1", "Sports 1")
            ),
            watchHistory = listOf(
                SyncHistoryItem("fav-1", nowMs - 4_000L, "https://a.example/p.m3u", "s1", "Sports 1")
            ),
            reminders = listOf(
                SyncReminderItem("rem-1", "fav-1", "Sports 1", "Match", nowMs + dayMs, nowMs - 5_000L)
            ),
            preferences = SyncPreferencesItem(
                use24HourClock = false,
                use24HourClockUpdatedAtMs = nowMs - 5_000L,
                autoPlayLastChannel = false,
                autoPlayLastChannelUpdatedAtMs = nowMs - 5_000L,
                lastChannelSyncKey = "fav-1",
                lastChannelUpdatedAtMs = nowMs - 4_000L,
                lastChannelPlaylistUrl = "https://a.example/p.m3u",
                lastChannelTvgId = "s1",
                lastChannelName = "Sports 1"
            ),
            epgSettings = SyncEpgSettingsItem(
                epgSourceUrl = "https://epg.example/guide.xml.gz",
                epgUseM3uHeaderUrls = true,
                epgChannelScope = "ALL_PLAYLISTS",
                epgTimeOffsetMinutes = 30,
                updatedAtMs = nowMs - 5_000L
            )
        )

        val pullResult = SyncMerger.merge(local, remote, nowMs)
        assertTrue(pullResult.hasLocalChangesToApply)
        assertFalse(pullResult.needsRemotePush)
        assertEquals("fresh-device", pullResult.merged.deviceId)
        assertEquals(nowMs, pullResult.merged.updatedAtMs)

        // Merging again once local matches remote produces a complete no-op
        val noopResult = SyncMerger.merge(pullResult.merged, remote, nowMs + 1_000L)
        assertFalse(noopResult.hasLocalChangesToApply)
        assertFalse(noopResult.needsRemotePush)
    }

    @Test
    fun tombstonePruning_dropsExpiredTombstonesPast90DaysAndKeepsRecentOnes() {
        val expiredTs = nowMs - SyncMerger.TOMBSTONE_RETENTION_MS - 1L
        val keptTs = nowMs - SyncMerger.TOMBSTONE_RETENTION_MS + dayMs

        val local = SyncPayload(
            deviceId = "local",
            playlists = listOf(
                SyncPlaylistItem("https://expired.example/p.m3u", "https://expired.example/p.m3u", "Expired", updatedAtMs = expiredTs, deleted = true),
                SyncPlaylistItem("https://kept.example/p.m3u", "https://kept.example/p.m3u", "Kept", updatedAtMs = keptTs, deleted = true)
            ),
            favorites = listOf(
                SyncFavoriteItem("fav-expired", isFavorite = false, updatedAtMs = expiredTs),
                SyncFavoriteItem("fav-kept", isFavorite = false, updatedAtMs = keptTs)
            ),
            reminders = listOf(
                SyncReminderItem("rem-expired", "c1", "C1", "Future", nowMs + dayMs, updatedAtMs = expiredTs, deleted = true),
                SyncReminderItem("rem-kept", "c1", "C1", "Future", nowMs + dayMs, updatedAtMs = keptTs, deleted = true)
            )
        )
        val remote = SyncPayload(deviceId = "remote")

        val result = SyncMerger.merge(local, remote, nowMs)
        assertEquals(listOf("https://kept.example/p.m3u"), result.merged.playlists.map { it.syncKey })
        assertEquals(listOf("fav-kept"), result.merged.favorites.map { it.syncKey })
        assertEquals(listOf("rem-kept"), result.merged.reminders.map { it.reminderSyncKey })
        assertTrue(result.hasLocalChangesToApply)
        assertTrue(result.needsRemotePush)
    }
}
