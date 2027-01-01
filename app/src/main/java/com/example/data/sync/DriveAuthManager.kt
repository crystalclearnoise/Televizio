package com.example.data.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

data class DeviceAuthSession(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val expiresAtMs: Long,
    val intervalSec: Int
)

sealed class DevicePollResult {
    data object Success : DevicePollResult()
    data object Denied : DevicePollResult()
    data object Expired : DevicePollResult()
    data class Error(val message: String) : DevicePollResult()
}

class DriveNotConfiguredException(message: String) : IllegalStateException(message)

class DriveAuthRevokedException(message: String) : IllegalStateException(message)

class DriveAuthException(message: String, cause: Throwable? = null) : IOException(message, cause)

class DriveAuthManager(
    private val okHttpClient: OkHttpClient,
    private val tokenStore: DriveTokenStore,
    private val clientId: String,
    private val clientSecret: String,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val delayMs: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) }
) {
    private val tokenMutex = Mutex()
    private val _isConnected = MutableStateFlow(tokenStore.load().isConnected)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    fun isConfigured(): Boolean = clientId.isNotBlank() && clientSecret.isNotBlank()

    suspend fun startDeviceAuthorization(): DeviceAuthSession = withContext(Dispatchers.IO) {
        if (!isConfigured()) {
            throw DriveNotConfiguredException(
                "Google Drive sync is not configured (missing DRIVE_CLIENT_ID / DRIVE_CLIENT_SECRET in .env)."
            )
        }

        val formBody = FormBody.Builder()
            .add("client_id", clientId)
            .add("scope", DRIVE_FILE_SCOPE)
            .build()

        val request = Request.Builder()
            .url(DEVICE_CODE_ENDPOINT)
            .post(formBody)
            .build()

        val response = try {
            okHttpClient.newCall(request).execute()
        } catch (e: IOException) {
            throw DriveAuthException("Network error starting device authorization.", e)
        }

        response.use { res ->
            val bodyString = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                val (errCode, errDesc) = parseOAuthError(bodyString)
                val detail = errDesc.ifBlank { errCode.ifBlank { "HTTP ${res.code}" } }
                throw DriveAuthException("Failed to start device authorization: $detail")
            }

            try {
                val json = JSONObject(bodyString)
                val deviceCode = json.optString("device_code").trim()
                val userCode = json.optString("user_code").trim()
                val verificationUrl = json.optString("verification_url").trim()
                val expiresInSec = json.optLong("expires_in", DEFAULT_DEVICE_EXPIRES_IN_SEC)
                    .coerceAtLeast(1L)
                val intervalSec = json.optInt("interval", DEFAULT_POLL_INTERVAL_SEC)
                    .coerceAtLeast(DEFAULT_POLL_INTERVAL_SEC)

                if (deviceCode.isBlank() || userCode.isBlank() || verificationUrl.isBlank()) {
                    throw DriveAuthException("Device authorization response is missing required fields.")
                }

                DeviceAuthSession(
                    deviceCode = deviceCode,
                    userCode = userCode,
                    verificationUrl = verificationUrl,
                    expiresAtMs = clockMs() + expiresInSec * 1000L,
                    intervalSec = intervalSec
                )
            } catch (e: JSONException) {
                throw DriveAuthException("Invalid JSON in device authorization response.", e)
            }
        }
    }

    suspend fun pollForAuthorization(session: DeviceAuthSession): DevicePollResult = withContext(Dispatchers.IO) {
        if (!isConfigured()) {
            return@withContext DevicePollResult.Error(
                "Google Drive sync is not configured (missing DRIVE_CLIENT_ID / DRIVE_CLIENT_SECRET in .env)."
            )
        }

        var intervalSec = session.intervalSec.coerceAtLeast(DEFAULT_POLL_INTERVAL_SEC)

        while (currentCoroutineContext().isActive) {
            if (clockMs() >= session.expiresAtMs) {
                return@withContext DevicePollResult.Expired
            }

            delayMs(intervalSec * 1000L)
            currentCoroutineContext().ensureActive()

            val formBody = FormBody.Builder()
                .add("client_id", clientId)
                .add("client_secret", clientSecret)
                .add("device_code", session.deviceCode)
                .add("grant_type", DEVICE_CODE_GRANT_TYPE)
                .build()

            val request = Request.Builder()
                .url(TOKEN_ENDPOINT)
                .post(formBody)
                .build()

            val response = try {
                okHttpClient.newCall(request).execute()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: IOException) {
                return@withContext DevicePollResult.Error(
                    e.message?.takeIf { it.isNotBlank() } ?: "Network error while polling authorization."
                )
            }

            val pollStep = response.use { res ->
                val bodyString = res.body?.string().orEmpty()
                if (res.code == 200) {
                    try {
                        val json = JSONObject(bodyString)
                        val accessToken = json.optString("access_token").trim()
                        val refreshToken = json.optString("refresh_token").trim()
                        val expiresInSec = json.optLong("expires_in", DEFAULT_ACCESS_TOKEN_EXPIRES_IN_SEC)
                            .coerceAtLeast(1L)
                        if (accessToken.isBlank() || refreshToken.isBlank()) {
                            return@use DevicePollResult.Error("Token response is missing access or refresh token.")
                        }

                        val now = clockMs()
                        tokenMutex.withLock {
                            val existingDriveFileId = tokenStore.load().driveFileId
                            tokenStore.save(
                                DriveAuthTokens(
                                    accessToken = accessToken,
                                    refreshToken = refreshToken,
                                    accessTokenExpiresAtMs = now + expiresInSec * 1000L,
                                    driveFileId = existingDriveFileId,
                                    connectedAtMs = now
                                )
                            )
                            _isConnected.value = true
                        }
                        DevicePollResult.Success
                    } catch (e: JSONException) {
                        DevicePollResult.Error("Invalid JSON in token response.")
                    }
                } else {
                    val (errorCode, errorDescription) = parseOAuthError(bodyString)
                    when (errorCode) {
                        "authorization_pending" -> null
                        "slow_down" -> {
                            intervalSec += SLOW_DOWN_INCREMENT_SEC
                            null
                        }
                        "access_denied" -> DevicePollResult.Denied
                        "expired_token" -> DevicePollResult.Expired
                        else -> DevicePollResult.Error(
                            errorDescription.ifBlank { errorCode.ifBlank { "HTTP ${res.code}" } }
                        )
                    }
                }
            }

            if (pollStep != null) {
                return@withContext pollStep
            }
        }

        currentCoroutineContext().ensureActive()
        DevicePollResult.Expired
    }

    suspend fun getValidAccessToken(forceRefresh: Boolean = false): String = withContext(Dispatchers.IO) {
        tokenMutex.withLock {
            val tokens = tokenStore.load()
            if (!tokens.isConnected) {
                _isConnected.value = false
                throw DriveAuthRevokedException("Google Drive is not connected.")
            }

            if (!forceRefresh &&
                tokens.accessToken.isNotBlank() &&
                clockMs() < tokens.accessTokenExpiresAtMs - ACCESS_TOKEN_REFRESH_BUFFER_MS
            ) {
                return@withLock tokens.accessToken
            }

            if (!isConfigured()) {
                throw DriveNotConfiguredException("Google Drive credentials missing.")
            }

            val formBody = FormBody.Builder()
                .add("client_id", clientId)
                .add("client_secret", clientSecret)
                .add("refresh_token", tokens.refreshToken)
                .add("grant_type", "refresh_token")
                .build()

            val request = Request.Builder()
                .url(TOKEN_ENDPOINT)
                .post(formBody)
                .build()

            val response = try {
                okHttpClient.newCall(request).execute()
            } catch (e: IOException) {
                throw DriveAuthException("Network error refreshing Google Drive access token.", e)
            }

            response.use { res ->
                val bodyString = res.body?.string().orEmpty()
                if (res.code == 200) {
                    try {
                        val json = JSONObject(bodyString)
                        val newAccessToken = json.optString("access_token").trim()
                        val expiresInSec = json.optLong("expires_in", DEFAULT_ACCESS_TOKEN_EXPIRES_IN_SEC)
                            .coerceAtLeast(1L)
                        val newRefreshToken = json.optString("refresh_token").trim()
                            .ifBlank { tokens.refreshToken }

                        if (newAccessToken.isBlank()) {
                            throw DriveAuthException("Refresh response is missing access_token.")
                        }

                        val updated = tokens.copy(
                            accessToken = newAccessToken,
                            refreshToken = newRefreshToken,
                            accessTokenExpiresAtMs = clockMs() + expiresInSec * 1000L
                        )
                        tokenStore.save(updated)
                        _isConnected.value = true
                        newAccessToken
                    } catch (e: JSONException) {
                        throw DriveAuthException("Invalid JSON in token refresh response.", e)
                    }
                } else {
                    val (errorCode, errorDescription) = parseOAuthError(bodyString)
                    if ((res.code == 400 || res.code == 401) && errorCode == "invalid_grant") {
                        tokenStore.clear()
                        _isConnected.value = false
                        throw DriveAuthRevokedException(
                            "Google Drive session expired or was revoked. Please reconnect."
                        )
                    }
                    val detail = errorDescription.ifBlank { errorCode.ifBlank { "HTTP ${res.code}" } }
                    throw DriveAuthException("Failed to refresh Google Drive token: $detail")
                }
            }
        }
    }

    suspend fun disconnect(revokeRemote: Boolean = true) = withContext(Dispatchers.IO) {
        tokenMutex.withLock {
            val tokens = tokenStore.load()
            if (revokeRemote) {
                val tokenToRevoke = tokens.refreshToken.ifBlank { tokens.accessToken }
                if (tokenToRevoke.isNotBlank()) {
                    runCatching {
                        val formBody = FormBody.Builder()
                            .add("token", tokenToRevoke)
                            .build()
                        val request = Request.Builder()
                            .url(REVOKE_ENDPOINT)
                            .post(formBody)
                            .build()
                        okHttpClient.newCall(request).execute().use { }
                    }
                }
            }
            tokenStore.clear()
            _isConnected.value = false
        }
    }

    private fun parseOAuthError(bodyString: String): Pair<String, String> {
        if (bodyString.isBlank()) return "" to ""
        return try {
            val json = JSONObject(bodyString)
            json.optString("error", "").trim() to json.optString("error_description", "").trim()
        } catch (_: JSONException) {
            "" to ""
        }
    }

    companion object {
        const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
        const val DEVICE_CODE_ENDPOINT = "https://oauth2.googleapis.com/device/code"
        const val TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
        const val REVOKE_ENDPOINT = "https://oauth2.googleapis.com/revoke"

        private const val DEVICE_CODE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"
        private const val DEFAULT_DEVICE_EXPIRES_IN_SEC = 1800L
        private const val DEFAULT_ACCESS_TOKEN_EXPIRES_IN_SEC = 3600L
        private const val DEFAULT_POLL_INTERVAL_SEC = 5
        private const val SLOW_DOWN_INCREMENT_SEC = 5
        private const val ACCESS_TOKEN_REFRESH_BUFFER_MS = 60_000L
    }
}
