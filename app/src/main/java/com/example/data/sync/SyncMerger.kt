package com.example.data.sync

import com.example.data.seed.StarterCatalog

data class SyncMergeResult(
    val merged: SyncPayload,
    val hasLocalChangesToApply: Boolean,
    val needsRemotePush: Boolean
)

/**
 * Pure, deterministic Last-Write-Wins (LWW) + tombstone merge engine for Televízio sync payloads.
 * Has zero Android, Room, or JSON dependencies so it can be unit-tested directly on the JVM.
 */
object SyncMerger {
    const val TOMBSTONE_RETENTION_MS: Long = 90L * 24L * 60L * 60L * 1000L
    const val EXPIRED_REMINDER_GRACE_MS: Long = 24L * 60L * 60L * 1000L
    const val DELETED_REMINDER_START_RETENTION_MS: Long = 30L * 24L * 60L * 60L * 1000L

    fun merge(local: SyncPayload, remote: SyncPayload, nowMs: Long): SyncMergeResult {
        val mergedPlaylists = mergePlaylists(local.playlists, remote.playlists, nowMs)
        val mergedFavorites = mergeFavorites(local.favorites, remote.favorites, nowMs)
        val mergedHistoryClearedAt = maxOf(local.historyClearedAtMs, remote.historyClearedAtMs)
        val mergedHistory = mergeWatchHistory(
            local = local.watchHistory,
            remote = remote.watchHistory,
            clearedAtMs = mergedHistoryClearedAt
        )
        val mergedReminders = mergeReminders(local.reminders, remote.reminders, nowMs)
        val mergedPreferences = mergePreferences(local.preferences, remote.preferences)
        val mergedEpgSettings = mergeEpgSettings(local.epgSettings, remote.epgSettings)

        val merged = SyncPayload(
            schemaVersion = SYNC_SCHEMA_VERSION,
            deviceId = local.deviceId,
            updatedAtMs = nowMs,
            historyClearedAtMs = mergedHistoryClearedAt,
            playlists = mergedPlaylists,
            favorites = mergedFavorites,
            watchHistory = mergedHistory,
            reminders = mergedReminders,
            preferences = mergedPreferences,
            epgSettings = mergedEpgSettings
        )

        return SyncMergeResult(
            merged = merged,
            hasLocalChangesToApply = !merged.contentEquals(local),
            needsRemotePush = !merged.contentEquals(remote)
        )
    }

    private fun mergePlaylists(
        local: List<SyncPlaylistItem>,
        remote: List<SyncPlaylistItem>,
        nowMs: Long
    ): List<SyncPlaylistItem> {
        val localByKey = indexByKey(local, keySelector = { it.syncKey }, resolver = ::pickPlaylistWinner)
        val remoteByKey = indexByKey(remote, keySelector = { it.syncKey }, resolver = ::pickPlaylistWinner)
        val allKeys = (localByKey.keys + remoteByKey.keys).sorted()
        val tombstoneCutoffMs = nowMs - TOMBSTONE_RETENTION_MS

        val result = ArrayList<SyncPlaylistItem>(allKeys.size)
        for (key in allKeys) {
            val l = localByKey[key]
            val r = remoteByKey[key]
            val winner = when {
                l == null -> r!!
                r == null -> l
                else -> pickPlaylistWinner(l, r)
            }
            val other = if (winner === l) r else l

            val isBundled = isBundledPlaylist(winner) ||
                (l != null && isBundledPlaylist(l)) ||
                (r != null && isBundledPlaylist(r))

            val normalized = if (isBundled) {
                winner.copy(
                    isBundled = true,
                    deleted = false,
                    name = winner.name.ifBlank { other?.name?.ifBlank { StarterCatalog.DEFAULT_PLAYLIST_NAME } ?: StarterCatalog.DEFAULT_PLAYLIST_NAME }
                )
            } else {
                winner
            }

            if (normalized.deleted && normalized.updatedAtMs < tombstoneCutoffMs) {
                continue
            }
            result.add(normalized)
        }
        return result
    }

    private fun pickPlaylistWinner(local: SyncPlaylistItem, remote: SyncPlaylistItem): SyncPlaylistItem {
        return when {
            local.updatedAtMs > remote.updatedAtMs -> local
            remote.updatedAtMs > local.updatedAtMs -> remote
            !local.deleted && remote.deleted -> local
            local.deleted && !remote.deleted -> remote
            else -> remote
        }
    }

    private fun isBundledPlaylist(item: SyncPlaylistItem): Boolean {
        return item.isBundled ||
            item.sourceUrl.equals(StarterCatalog.DEFAULT_PLAYLIST_URL, ignoreCase = true) ||
            item.syncKey.equals(StarterCatalog.DEFAULT_PLAYLIST_URL, ignoreCase = true) ||
            ChannelSyncKey.normalizeUrl(item.sourceUrl).equals(StarterCatalog.DEFAULT_PLAYLIST_URL, ignoreCase = true)
    }

    private fun mergeFavorites(
        local: List<SyncFavoriteItem>,
        remote: List<SyncFavoriteItem>,
        nowMs: Long
    ): List<SyncFavoriteItem> {
        val localByKey = indexByKey(local, keySelector = { it.syncKey }, resolver = ::mergeFavoritePair)
        val remoteByKey = indexByKey(remote, keySelector = { it.syncKey }, resolver = ::mergeFavoritePair)
        val allKeys = (localByKey.keys + remoteByKey.keys).sorted()
        val tombstoneCutoffMs = nowMs - TOMBSTONE_RETENTION_MS

        val result = ArrayList<SyncFavoriteItem>(allKeys.size)
        for (key in allKeys) {
            val l = localByKey[key]
            val r = remoteByKey[key]
            val merged = when {
                l == null -> r!!
                r == null -> l
                else -> mergeFavoritePair(l, r)
            }
            if (!merged.isFavorite && merged.updatedAtMs < tombstoneCutoffMs) {
                continue
            }
            result.add(merged)
        }
        return result
    }

    private fun mergeFavoritePair(local: SyncFavoriteItem, remote: SyncFavoriteItem): SyncFavoriteItem {
        val winner: SyncFavoriteItem
        val other: SyncFavoriteItem
        when {
            local.updatedAtMs > remote.updatedAtMs -> {
                winner = local
                other = remote
            }
            remote.updatedAtMs > local.updatedAtMs -> {
                winner = remote
                other = local
            }
            local.isFavorite && !remote.isFavorite -> {
                winner = local
                other = remote
            }
            !local.isFavorite && remote.isFavorite -> {
                winner = remote
                other = local
            }
            else -> {
                winner = remote
                other = local
            }
        }
        return winner.copy(
            playlistSourceUrl = winner.playlistSourceUrl.ifBlank { other.playlistSourceUrl },
            tvgId = winner.tvgId.ifBlank { other.tvgId },
            channelName = winner.channelName.ifBlank { other.channelName }
        )
    }

    private fun mergeWatchHistory(
        local: List<SyncHistoryItem>,
        remote: List<SyncHistoryItem>,
        clearedAtMs: Long
    ): List<SyncHistoryItem> {
        val mergedByKey = LinkedHashMap<String, SyncHistoryItem>()
        for (item in local) {
            if (item.syncKey.isBlank()) continue
            val existing = mergedByKey[item.syncKey]
            mergedByKey[item.syncKey] = if (existing == null) item else mergeHistoryPair(existing, item)
        }
        for (item in remote) {
            if (item.syncKey.isBlank()) continue
            val existing = mergedByKey[item.syncKey]
            mergedByKey[item.syncKey] = if (existing == null) item else mergeHistoryPair(existing, item)
        }

        return mergedByKey.values
            .asSequence()
            .filter { it.lastWatchedMs > clearedAtMs && it.lastWatchedMs > 0L }
            .sortedWith(SyncPayload.HISTORY_COMPARATOR)
            .take(MAX_SYNCED_HISTORY_ITEMS)
            .toList()
    }

    private fun mergeHistoryPair(local: SyncHistoryItem, remote: SyncHistoryItem): SyncHistoryItem {
        val (winner, other) = if (local.lastWatchedMs > remote.lastWatchedMs) {
            local to remote
        } else {
            remote to local
        }
        return winner.copy(
            playlistSourceUrl = winner.playlistSourceUrl.ifBlank { other.playlistSourceUrl },
            tvgId = winner.tvgId.ifBlank { other.tvgId },
            channelName = winner.channelName.ifBlank { other.channelName }
        )
    }

    private fun mergeReminders(
        local: List<SyncReminderItem>,
        remote: List<SyncReminderItem>,
        nowMs: Long
    ): List<SyncReminderItem> {
        val localByKey = indexByKey(local, keySelector = { it.reminderSyncKey }, resolver = ::mergeReminderPair)
        val remoteByKey = indexByKey(remote, keySelector = { it.reminderSyncKey }, resolver = ::mergeReminderPair)
        val allKeys = (localByKey.keys + remoteByKey.keys).sorted()

        val activeExpiredCutoffMs = nowMs - EXPIRED_REMINDER_GRACE_MS
        val tombstoneUpdatedCutoffMs = nowMs - TOMBSTONE_RETENTION_MS
        val deletedStartCutoffMs = nowMs - DELETED_REMINDER_START_RETENTION_MS

        val result = ArrayList<SyncReminderItem>(allKeys.size)
        for (key in allKeys) {
            val l = localByKey[key]
            val r = remoteByKey[key]
            val merged = when {
                l == null -> r!!
                r == null -> l
                else -> mergeReminderPair(l, r)
            }
            if (!merged.deleted && merged.startTimeMs < activeExpiredCutoffMs) {
                continue
            }
            if (merged.deleted && (merged.updatedAtMs < tombstoneUpdatedCutoffMs || merged.startTimeMs < deletedStartCutoffMs)) {
                continue
            }
            result.add(merged)
        }
        return result
    }

    private fun mergeReminderPair(local: SyncReminderItem, remote: SyncReminderItem): SyncReminderItem {
        val (winner, other) = if (local.updatedAtMs > remote.updatedAtMs) {
            local to remote
        } else {
            remote to local
        }
        return winner.copy(
            playlistSourceUrl = winner.playlistSourceUrl.ifBlank { other.playlistSourceUrl },
            tvgId = winner.tvgId.ifBlank { other.tvgId },
            channelName = winner.channelName.ifBlank { other.channelName }
        )
    }

    private fun mergePreferences(
        local: SyncPreferencesItem,
        remote: SyncPreferencesItem
    ): SyncPreferencesItem {
        val use24FromRemote = pickRemoteForTimestamp(
            localTs = local.use24HourClockUpdatedAtMs,
            remoteTs = remote.use24HourClockUpdatedAtMs
        )
        val autoPlayFromRemote = pickRemoteForTimestamp(
            localTs = local.autoPlayLastChannelUpdatedAtMs,
            remoteTs = remote.autoPlayLastChannelUpdatedAtMs
        )
        val lastChannelFromRemote = pickRemoteForTimestamp(
            localTs = local.lastChannelUpdatedAtMs,
            remoteTs = remote.lastChannelUpdatedAtMs
        )

        val lastWinner = if (lastChannelFromRemote) remote else local
        val lastOther = if (lastChannelFromRemote) local else remote
        val shareLastChannelKey = lastWinner.lastChannelSyncKey.isNotBlank() &&
            lastWinner.lastChannelSyncKey == lastOther.lastChannelSyncKey

        return SyncPreferencesItem(
            use24HourClock = if (use24FromRemote) remote.use24HourClock else local.use24HourClock,
            use24HourClockUpdatedAtMs = if (use24FromRemote) remote.use24HourClockUpdatedAtMs else local.use24HourClockUpdatedAtMs,
            autoPlayLastChannel = if (autoPlayFromRemote) remote.autoPlayLastChannel else local.autoPlayLastChannel,
            autoPlayLastChannelUpdatedAtMs = if (autoPlayFromRemote) remote.autoPlayLastChannelUpdatedAtMs else local.autoPlayLastChannelUpdatedAtMs,
            lastChannelSyncKey = lastWinner.lastChannelSyncKey,
            lastChannelUpdatedAtMs = lastWinner.lastChannelUpdatedAtMs,
            lastChannelPlaylistUrl = if (shareLastChannelKey) {
                lastWinner.lastChannelPlaylistUrl.ifBlank { lastOther.lastChannelPlaylistUrl }
            } else {
                lastWinner.lastChannelPlaylistUrl
            },
            lastChannelTvgId = if (shareLastChannelKey) {
                lastWinner.lastChannelTvgId.ifBlank { lastOther.lastChannelTvgId }
            } else {
                lastWinner.lastChannelTvgId
            },
            lastChannelName = if (shareLastChannelKey) {
                lastWinner.lastChannelName.ifBlank { lastOther.lastChannelName }
            } else {
                lastWinner.lastChannelName
            }
        )
    }

    private fun mergeEpgSettings(
        local: SyncEpgSettingsItem,
        remote: SyncEpgSettingsItem
    ): SyncEpgSettingsItem {
        val useRemote = pickRemoteForTimestamp(
            localTs = local.updatedAtMs,
            remoteTs = remote.updatedAtMs
        )
        return if (useRemote) remote else local
    }

    private fun pickRemoteForTimestamp(localTs: Long, remoteTs: Long): Boolean {
        if (localTs == 0L && remoteTs == 0L) return false
        return remoteTs >= localTs
    }

    private fun <T> indexByKey(
        items: List<T>,
        keySelector: (T) -> String,
        resolver: (T, T) -> T
    ): Map<String, T> {
        val map = LinkedHashMap<String, T>(items.size)
        for (item in items) {
            val key = keySelector(item)
            if (key.isBlank()) continue
            val existing = map[key]
            map[key] = if (existing == null) item else resolver(existing, item)
        }
        return map
    }
}
