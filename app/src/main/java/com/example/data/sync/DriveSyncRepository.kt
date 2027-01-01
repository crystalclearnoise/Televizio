package com.example.data.sync

import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.SyncApplySummary
import com.example.data.repository.TvRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class DriveSyncStatus(
    val isSyncing: Boolean = false,
    val lastSummary: String = ""
)

data class DriveSyncResult(
    val success: Boolean,
    val summary: String,
    val skipped: Boolean = false,
    val authRevoked: Boolean = false
)

class DriveSyncRepository(
    private val tvRepository: TvRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val authManager: DriveAuthManager,
    private val driveApiClient: GoogleDriveApiClient,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val syncMutex = Mutex()
    private val _syncStatus = MutableStateFlow(DriveSyncStatus())
    val syncStatus: StateFlow<DriveSyncStatus> = _syncStatus.asStateFlow()

    suspend fun syncNow(manual: Boolean = false): DriveSyncResult = withContext(Dispatchers.IO) {
        if (!authManager.isConnected.value) {
            return@withContext DriveSyncResult(
                success = !manual,
                summary = if (manual) "Google Drive is not connected" else "",
                skipped = !manual
            )
        }

        if (!manual) {
            if (!syncMutex.tryLock()) {
                return@withContext DriveSyncResult(
                    success = true,
                    summary = "",
                    skipped = true
                )
            }
            try {
                executeSyncInternal()
            } finally {
                syncMutex.unlock()
            }
        } else {
            syncMutex.withLock {
                executeSyncInternal()
            }
        }
    }

    suspend fun resetCloudSync(): Result<Unit> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            _syncStatus.value = _syncStatus.value.copy(isSyncing = true)
            var finalSummary = _syncStatus.value.lastSummary
            try {
                if (authManager.isConnected.value) {
                    val remoteMeta = driveApiClient.findSyncFile()
                    if (remoteMeta != null) {
                        driveApiClient.deleteSyncFile(remoteMeta.id)
                    }
                }
                preferencesRepository.clearSyncStatus()
                finalSummary = "Cloud sync backup reset"
                Result.success(Unit)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val msg = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Failed to reset cloud sync"
                preferencesRepository.recordSyncError(msg)
                finalSummary = msg
                Result.failure(e)
            } finally {
                _syncStatus.value = DriveSyncStatus(
                    isSyncing = false,
                    lastSummary = finalSummary
                )
            }
        }
    }

    private suspend fun executeSyncInternal(): DriveSyncResult {
        _syncStatus.value = _syncStatus.value.copy(isSyncing = true)
        var finalSummary = _syncStatus.value.lastSummary

        try {
            var lastConflictError: Exception? = null
            for (attempt in 1..MAX_CONFLICT_RETRIES) {
                try {
                    val now = clockMs()
                    val deviceId = preferencesRepository.getOrCreateSyncDeviceId()
                    val remoteMeta = driveApiClient.findSyncFile()
                    val localSnapshot = tvRepository.buildLocalSyncSnapshot(deviceId, now)

                    if (remoteMeta == null) {
                        driveApiClient.createSyncFile(localSnapshot.toJsonString())
                        preferencesRepository.recordSyncSuccess(now)
                        finalSummary = "Created cloud sync backup"
                        return DriveSyncResult(success = true, summary = finalSummary)
                    }

                    val remoteJson = driveApiClient.downloadSyncFile(remoteMeta.id)
                    // Never overwrite remote file if remote payload is malformed or newer schema version.
                    val remotePayload = SyncPayload.fromJsonString(remoteJson)
                    val mergeResult = SyncMerger.merge(
                        local = localSnapshot,
                        remote = remotePayload,
                        nowMs = now
                    )

                    var applySummary: SyncApplySummary? = null
                    if (mergeResult.hasLocalChangesToApply) {
                        applySummary = tvRepository.applyMergedSyncPayload(mergeResult.merged, now)
                    }

                    if (mergeResult.needsRemotePush) {
                        driveApiClient.updateSyncFile(
                            fileId = remoteMeta.id,
                            jsonContent = mergeResult.merged.toJsonString(),
                            expectedModifiedTime = remoteMeta.modifiedTime
                        )
                    }

                    preferencesRepository.recordSyncSuccess(now)
                    finalSummary = buildSummaryMessage(
                        hasLocalChanges = mergeResult.hasLocalChangesToApply,
                        pushedRemote = mergeResult.needsRemotePush,
                        applySummary = applySummary
                    )
                    return DriveSyncResult(success = true, summary = finalSummary)
                } catch (e: DriveConflictException) {
                    lastConflictError = e
                    if (attempt == MAX_CONFLICT_RETRIES) throw e
                } catch (e: DriveFileNotFoundException) {
                    lastConflictError = e
                    if (attempt == MAX_CONFLICT_RETRIES) throw e
                }
            }
            throw lastConflictError ?: IllegalStateException("Sync failed after conflict retries")
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: DriveAuthRevokedException) {
            val msg = "Session expired — reconnect Google Drive"
            preferencesRepository.recordSyncError(msg)
            finalSummary = msg
            return DriveSyncResult(
                success = false,
                summary = msg,
                authRevoked = true
            )
        } catch (e: Exception) {
            val msg = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Sync failed"
            preferencesRepository.recordSyncError(msg)
            finalSummary = msg
            return DriveSyncResult(
                success = false,
                summary = msg
            )
        } finally {
            _syncStatus.value = DriveSyncStatus(
                isSyncing = false,
                lastSummary = finalSummary
            )
        }
    }

    private fun buildSummaryMessage(
        hasLocalChanges: Boolean,
        pushedRemote: Boolean,
        applySummary: SyncApplySummary?
    ): String {
        val base = when {
            hasLocalChanges && pushedRemote -> "Merged with Google Drive"
            pushedRemote -> "Synced to Google Drive"
            hasLocalChanges -> "Synced from Google Drive"
            else -> "Up to date"
        }
        val failed = applySummary?.playlistsFailed ?: 0
        return if (failed > 0) {
            "$base ($failed playlist${if (failed == 1) "" else "s"} failed)"
        } else {
            base
        }
    }

    companion object {
        private const val MAX_CONFLICT_RETRIES = 3
    }
}
