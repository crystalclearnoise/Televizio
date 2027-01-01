package com.example.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncPayloadTest {

    @Test
    fun roundTrip_preservesAllFieldsAndSortsDeterministically() {
        val original = SyncPayload(
            schemaVersion = SYNC_SCHEMA_VERSION,
            deviceId = "tv-living-room",
            updatedAtMs = 1_700_000_500_000L,
            historyClearedAtMs = 1_700_000_100_000L,
            playlists = listOf(
                SyncPlaylistItem(
                    syncKey = "https://z.example.com/list.m3u",
                    sourceUrl = "https://z.example.com/list.m3u",
                    name = "Z List",
                    epgUrl = "https://z.example.com/epg.xml.gz",
                    isEnabled = false,
                    isBundled = false,
                    updatedAtMs = 200L,
                    deleted = true
                ),
                SyncPlaylistItem(
                    syncKey = "https://a.example.com/list.m3u",
                    sourceUrl = "https://a.example.com/list.m3u",
                    name = "A List",
                    epgUrl = "",
                    isEnabled = true,
                    isBundled = true,
                    updatedAtMs = 100L,
                    deleted = false
                )
            ),
            favorites = listOf(
                SyncFavoriteItem(
                    syncKey = "fav-b",
                    isFavorite = false,
                    updatedAtMs = 300L,
                    playlistSourceUrl = "https://a.example.com/list.m3u",
                    tvgId = "ch.b",
                    channelName = "Channel B"
                ),
                SyncFavoriteItem(
                    syncKey = "fav-a",
                    isFavorite = true,
                    updatedAtMs = 400L,
                    playlistSourceUrl = "https://a.example.com/list.m3u",
                    tvgId = "ch.a",
                    channelName = "Channel A"
                )
            ),
            watchHistory = listOf(
                SyncHistoryItem(
                    syncKey = "hist-old",
                    lastWatchedMs = 1_000L,
                    playlistSourceUrl = "https://a.example.com/list.m3u",
                    tvgId = "ch.1",
                    channelName = "Old"
                ),
                SyncHistoryItem(
                    syncKey = "hist-tie-b",
                    lastWatchedMs = 5_000L,
                    playlistSourceUrl = "https://a.example.com/list.m3u",
                    tvgId = "ch.2",
                    channelName = "Tie B"
                ),
                SyncHistoryItem(
                    syncKey = "hist-tie-a",
                    lastWatchedMs = 5_000L,
                    playlistSourceUrl = "https://a.example.com/list.m3u",
                    tvgId = "ch.3",
                    channelName = "Tie A"
                )
            ),
            reminders = listOf(
                SyncReminderItem(
                    reminderSyncKey = "rem-2",
                    channelSyncKey = "ch-2",
                    channelName = "News HD",
                    programTitle = "Evening News",
                    startTimeMs = 1_700_005_000_000L,
                    updatedAtMs = 1_700_000_200_000L,
                    deleted = true,
                    playlistSourceUrl = "https://a.example.com/list.m3u",
                    tvgId = "news.hd"
                ),
                SyncReminderItem(
                    reminderSyncKey = "rem-1",
                    channelSyncKey = "ch-1",
                    channelName = "Sports HD",
                    programTitle = "Final Match",
                    startTimeMs = 1_700_006_000_000L,
                    updatedAtMs = 1_700_000_300_000L,
                    deleted = false,
                    playlistSourceUrl = "https://a.example.com/list.m3u",
                    tvgId = "sports.hd"
                )
            ),
            preferences = SyncPreferencesItem(
                use24HourClock = false,
                use24HourClockUpdatedAtMs = 111L,
                autoPlayLastChannel = false,
                autoPlayLastChannelUpdatedAtMs = 222L,
                lastChannelSyncKey = "ch-last",
                lastChannelUpdatedAtMs = 333L,
                lastChannelPlaylistUrl = "https://a.example.com/list.m3u",
                lastChannelTvgId = "last.tv",
                lastChannelName = "Last Channel"
            ),
            epgSettings = SyncEpgSettingsItem(
                epgSourceUrl = "https://epg.example.com/guide.xml.gz",
                epgUseM3uHeaderUrls = true,
                epgChannelScope = "ALL_PLAYLISTS",
                epgTimeOffsetMinutes = -60,
                updatedAtMs = 444L
            )
        )

        val json = original.toJsonString()
        val parsed = SyncPayload.fromJsonString(json)

        assertEquals(original.schemaVersion, parsed.schemaVersion)
        assertEquals(original.deviceId, parsed.deviceId)
        assertEquals(original.updatedAtMs, parsed.updatedAtMs)
        assertEquals(original.historyClearedAtMs, parsed.historyClearedAtMs)
        assertEquals(listOf("https://a.example.com/list.m3u", "https://z.example.com/list.m3u"), parsed.playlists.map { it.syncKey })
        assertEquals(listOf("fav-a", "fav-b"), parsed.favorites.map { it.syncKey })
        assertEquals(listOf("hist-tie-a", "hist-tie-b", "hist-old"), parsed.watchHistory.map { it.syncKey })
        assertEquals(listOf("rem-1", "rem-2"), parsed.reminders.map { it.reminderSyncKey })
        assertEquals(original.preferences, parsed.preferences)
        assertEquals(original.epgSettings, parsed.epgSettings)
        assertTrue(original.contentEquals(parsed))
        assertEquals(json, parsed.toJsonString())
    }

    @Test
    fun fromJsonString_toleratesMissingOptionalFieldsAndNullValues() {
        val minimal = SyncPayload.fromJsonString("{}")
        assertEquals(SYNC_SCHEMA_VERSION, minimal.schemaVersion)
        assertEquals("", minimal.deviceId)
        assertEquals(0L, minimal.updatedAtMs)
        assertEquals(0L, minimal.historyClearedAtMs)
        assertTrue(minimal.playlists.isEmpty())
        assertTrue(minimal.favorites.isEmpty())
        assertTrue(minimal.watchHistory.isEmpty())
        assertTrue(minimal.reminders.isEmpty())
        assertEquals(SyncPreferencesItem(), minimal.preferences)
        assertEquals(SyncEpgSettingsItem(), minimal.epgSettings)

        val partial = SyncPayload.fromJsonString(
            """
            {
              "schemaVersion": 1,
              "deviceId": null,
              "playlists": [{"syncKey": "k1", "sourceUrl": "https://a.example/p.m3u", "name": "P1", "epgUrl": null}],
              "epgSettings": {"epgSourceUrl": null, "epgChannelScope": ""}
            }
            """.trimIndent()
        )
        assertEquals("", partial.deviceId)
        assertEquals(1, partial.playlists.size)
        assertEquals("", partial.playlists[0].epgUrl)
        assertTrue(partial.playlists[0].isEnabled)
        assertFalse(partial.playlists[0].deleted)
        assertEquals("", partial.epgSettings.epgSourceUrl)
        assertEquals(SyncEpgSettingsItem.DEFAULT_EPG_CHANNEL_SCOPE, partial.epgSettings.epgChannelScope)
    }

    @Test
    fun fromJsonString_rejectsMalformedJsonAndBlankInput() {
        listOf("", "   ", "{not valid", "[]", "123").forEach { invalid ->
            try {
                SyncPayload.fromJsonString(invalid)
                fail("Expected IllegalArgumentException for input: $invalid")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test
    fun fromJsonString_rejectsUnsupportedSchemaVersions() {
        listOf(
            """{"schemaVersion": 2}""",
            """{"schemaVersion": 99}""",
            """{"schemaVersion": 0}""",
            """{"schemaVersion": -1}""",
            """{"schemaVersion": "v1"}"""
        ).forEach { raw ->
            try {
                SyncPayload.fromJsonString(raw)
                fail("Expected IllegalArgumentException for payload: $raw")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test
    fun contentEquals_ignoresDeviceIdTopLevelUpdatedAtAndListOrder() {
        val a = SyncPayload(
            deviceId = "device-a",
            updatedAtMs = 1_000L,
            historyClearedAtMs = 50L,
            playlists = listOf(
                SyncPlaylistItem("p2", "https://b.example/p.m3u", "B"),
                SyncPlaylistItem("p1", "https://a.example/p.m3u", "A")
            ),
            favorites = listOf(
                SyncFavoriteItem("f2", true, 20L),
                SyncFavoriteItem("f1", false, 10L)
            ),
            watchHistory = listOf(
                SyncHistoryItem("h1", 100L),
                SyncHistoryItem("h2", 200L)
            ),
            reminders = listOf(
                SyncReminderItem("r2", "c2", "C2", "P2", 500L, 10L),
                SyncReminderItem("r1", "c1", "C1", "P1", 400L, 10L)
            )
        )
        val b = a.copy(
            deviceId = "device-b",
            updatedAtMs = 9_999_999L,
            playlists = a.playlists.reversed(),
            favorites = a.favorites.reversed(),
            watchHistory = a.watchHistory.reversed(),
            reminders = a.reminders.reversed()
        )

        assertTrue(a.contentEquals(b))
        assertTrue(b.contentEquals(a))
    }

    @Test
    fun contentEquals_detectsDifferencesInEveryDataSection() {
        val base = SyncPayload(
            deviceId = "d1",
            updatedAtMs = 100L,
            historyClearedAtMs = 50L,
            playlists = listOf(SyncPlaylistItem("p1", "https://a.example/p.m3u", "A")),
            favorites = listOf(SyncFavoriteItem("f1", true, 10L)),
            watchHistory = listOf(SyncHistoryItem("h1", 200L)),
            reminders = listOf(SyncReminderItem("r1", "c1", "C1", "P1", 500L, 10L)),
            preferences = SyncPreferencesItem(use24HourClock = true, use24HourClockUpdatedAtMs = 10L),
            epgSettings = SyncEpgSettingsItem(epgSourceUrl = "https://epg.example/g.xml.gz", updatedAtMs = 10L)
        )

        assertFalse(base.contentEquals(base.copy(historyClearedAtMs = 51L)))
        assertFalse(base.contentEquals(base.copy(playlists = emptyList())))
        assertFalse(base.contentEquals(base.copy(favorites = listOf(SyncFavoriteItem("f1", false, 10L)))))
        assertFalse(base.contentEquals(base.copy(watchHistory = listOf(SyncHistoryItem("h1", 201L)))))
        assertFalse(base.contentEquals(base.copy(reminders = emptyList())))
        assertFalse(
            base.contentEquals(
                base.copy(preferences = base.preferences.copy(use24HourClock = false))
            )
        )
        assertFalse(
            base.contentEquals(
                base.copy(epgSettings = base.epgSettings.copy(epgTimeOffsetMinutes = 30))
            )
        )
    }
}
