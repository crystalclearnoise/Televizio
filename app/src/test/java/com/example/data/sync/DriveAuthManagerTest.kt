package com.example.data.sync

import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DriveAuthManagerTest {

    private class FakeDriveTokenStore(initial: DriveAuthTokens = DriveAuthTokens()) : DriveTokenStore {
        private var current: DriveAuthTokens = initial

        override fun load(): DriveAuthTokens = current

        override fun save(tokens: DriveAuthTokens) {
            current = tokens
        }

        override fun updateDriveFileId(fileId: String?) {
            current = current.copy(driveFileId = fileId?.takeIf { it.isNotBlank() })
        }

        override fun clear() {
            current = DriveAuthTokens()
        }
    }

    private fun buildMockClient(handler: (Request, String) -> Response): OkHttpClient {
        val interceptor = Interceptor { chain ->
            val request = chain.request()
            val bodyText = request.body?.let { body ->
                val buffer = Buffer()
                body.writeTo(buffer)
                buffer.readUtf8()
            }.orEmpty()
            handler(request, bodyText)
        }
        return OkHttpClient.Builder()
            .addInterceptor(interceptor)
            .build()
    }

    private fun jsonResponse(request: Request, code: Int, json: String): Response {
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(json.toResponseBody("application/json; charset=UTF-8".toMediaType()))
            .build()
    }

    @Test
    fun startDeviceAuthorization_parsesSessionFields() = runTest {
        val nowMs = 1_700_000_000_000L
        var capturedUrl = ""
        var capturedBody = ""
        val client = buildMockClient { req, body ->
            capturedUrl = req.url.toString()
            capturedBody = body
            jsonResponse(
                req,
                200,
                """
                {
                  "device_code": "dev-code-123",
                  "user_code": "ABCD-EFGH",
                  "verification_url": "https://www.google.com/device",
                  "expires_in": 1800,
                  "interval": 7
                }
                """.trimIndent()
            )
        }

        val manager = DriveAuthManager(
            okHttpClient = client,
            tokenStore = FakeDriveTokenStore(),
            clientId = "test-client-id",
            clientSecret = "test-client-secret",
            clockMs = { nowMs },
            delayMs = {}
        )

        val session = manager.startDeviceAuthorization()

        assertEquals(DriveAuthManager.DEVICE_CODE_ENDPOINT, capturedUrl)
        assertTrue(capturedBody.contains("client_id=test-client-id"))
        assertTrue(capturedBody.contains("drive.file"))
        assertEquals("dev-code-123", session.deviceCode)
        assertEquals("ABCD-EFGH", session.userCode)
        assertEquals("https://www.google.com/device", session.verificationUrl)
        assertEquals(7, session.intervalSec)
        assertEquals(nowMs + 1_800_000L, session.expiresAtMs)
    }

    @Test(expected = DriveNotConfiguredException::class)
    fun startDeviceAuthorization_throwsWhenCredentialsBlank() = runTest {
        val manager = DriveAuthManager(
            okHttpClient = buildMockClient { req, _ -> jsonResponse(req, 200, "{}") },
            tokenStore = FakeDriveTokenStore(),
            clientId = "",
            clientSecret = "",
            clockMs = { 1_000L },
            delayMs = {}
        )

        assertFalse(manager.isConfigured())
        manager.startDeviceAuthorization()
    }

    @Test
    fun pollForAuthorization_handlesPendingSlowDownAndSuccess() = runTest {
        val nowMs = 1_700_000_000_000L
        val recordedDelays = mutableListOf<Long>()
        var attempt = 0
        val tokenStore = FakeDriveTokenStore(DriveAuthTokens(driveFileId = "existing-file-id"))

        val client = buildMockClient { req, body ->
            assertEquals(DriveAuthManager.TOKEN_ENDPOINT, req.url.toString())
            assertTrue(body.contains("device_code=dev-1"))
            attempt++
            when (attempt) {
                1 -> jsonResponse(req, 428, """{"error":"authorization_pending"}""")
                2 -> jsonResponse(req, 400, """{"error":"slow_down"}""")
                else -> jsonResponse(
                    req,
                    200,
                    """
                    {
                      "access_token": "acc-new",
                      "refresh_token": "ref-new",
                      "expires_in": 3600
                    }
                    """.trimIndent()
                )
            }
        }

        val manager = DriveAuthManager(
            okHttpClient = client,
            tokenStore = tokenStore,
            clientId = "cid",
            clientSecret = "csec",
            clockMs = { nowMs },
            delayMs = { recordedDelays.add(it) }
        )

        assertFalse(manager.isConnected.value)

        val session = DeviceAuthSession(
            deviceCode = "dev-1",
            userCode = "WXYZ-1234",
            verificationUrl = "https://www.google.com/device",
            expiresAtMs = nowMs + 600_000L,
            intervalSec = 5
        )
        val result = manager.pollForAuthorization(session)

        assertEquals(DevicePollResult.Success, result)
        assertEquals(listOf(5_000L, 5_000L, 10_000L), recordedDelays)
        assertTrue(manager.isConnected.value)

        val saved = tokenStore.load()
        assertEquals("acc-new", saved.accessToken)
        assertEquals("ref-new", saved.refreshToken)
        assertEquals(nowMs + 3_600_000L, saved.accessTokenExpiresAtMs)
        assertEquals("existing-file-id", saved.driveFileId)
        assertEquals(nowMs, saved.connectedAtMs)
    }

    @Test
    fun pollForAuthorization_returnsDeniedOnAccessDenied() = runTest {
        val nowMs = 1_700_000_000_000L
        val client = buildMockClient { req, _ ->
            jsonResponse(req, 403, """{"error":"access_denied"}""")
        }
        val manager = DriveAuthManager(
            okHttpClient = client,
            tokenStore = FakeDriveTokenStore(),
            clientId = "cid",
            clientSecret = "csec",
            clockMs = { nowMs },
            delayMs = {}
        )

        val session = DeviceAuthSession("dev-2", "CODE", "https://example.com", nowMs + 60_000L, 5)
        val result = manager.pollForAuthorization(session)

        assertEquals(DevicePollResult.Denied, result)
        assertFalse(manager.isConnected.value)
    }

    @Test
    fun pollForAuthorization_returnsExpiredOnExpiredToken() = runTest {
        val nowMs = 1_700_000_000_000L
        val client = buildMockClient { req, _ ->
            jsonResponse(req, 400, """{"error":"expired_token"}""")
        }
        val manager = DriveAuthManager(
            okHttpClient = client,
            tokenStore = FakeDriveTokenStore(),
            clientId = "cid",
            clientSecret = "csec",
            clockMs = { nowMs },
            delayMs = {}
        )

        val session = DeviceAuthSession("dev-3", "CODE", "https://example.com", nowMs + 60_000L, 5)
        val result = manager.pollForAuthorization(session)

        assertEquals(DevicePollResult.Expired, result)
    }

    @Test
    fun getValidAccessToken_returnsCachedWhenValidAndRefreshesNearExpiry() = runTest {
        var nowMs = 1_000_000L
        var networkCalls = 0
        val tokenStore = FakeDriveTokenStore(
            DriveAuthTokens(
                accessToken = "cached-token",
                refreshToken = "stored-refresh",
                accessTokenExpiresAtMs = nowMs + 120_000L
            )
        )
        val client = buildMockClient { req, body ->
            networkCalls++
            assertTrue(body.contains("grant_type=refresh_token"))
            assertTrue(body.contains("refresh_token=stored-refresh"))
            jsonResponse(
                req,
                200,
                """{"access_token":"refreshed-token","expires_in":3600}"""
            )
        }

        val manager = DriveAuthManager(
            okHttpClient = client,
            tokenStore = tokenStore,
            clientId = "cid",
            clientSecret = "csec",
            clockMs = { nowMs },
            delayMs = {}
        )

        // Valid cached token (120s remaining > 60s buffer) -> no network call
        val firstToken = manager.getValidAccessToken()
        assertEquals("cached-token", firstToken)
        assertEquals(0, networkCalls)

        // Advance within 60s buffer (only 30s left) -> triggers refresh
        nowMs += 90_000L
        val secondToken = manager.getValidAccessToken()
        assertEquals("refreshed-token", secondToken)
        assertEquals(1, networkCalls)
        assertEquals("stored-refresh", tokenStore.load().refreshToken)
        assertEquals("refreshed-token", tokenStore.load().accessToken)
    }

    @Test
    fun getValidAccessToken_preservesTokensOnTransient500Error() = runTest {
        val nowMs = 1_000_000L
        val tokenStore = FakeDriveTokenStore(
            DriveAuthTokens(
                accessToken = "expired-token",
                refreshToken = "keep-refresh",
                accessTokenExpiresAtMs = nowMs - 10_000L
            )
        )
        val client = buildMockClient { req, _ ->
            jsonResponse(req, 500, """{"error":"server_error","error_description":"Temporary outage"}""")
        }

        val manager = DriveAuthManager(
            okHttpClient = client,
            tokenStore = tokenStore,
            clientId = "cid",
            clientSecret = "csec",
            clockMs = { nowMs },
            delayMs = {}
        )

        var threwAuthException = false
        try {
            manager.getValidAccessToken()
        } catch (_: DriveAuthException) {
            threwAuthException = true
        }

        assertTrue(threwAuthException)
        assertTrue(manager.isConnected.value)
        assertEquals("keep-refresh", tokenStore.load().refreshToken)
    }

    @Test
    fun getValidAccessToken_clearsTokensAndThrowsRevokedOnInvalidGrant() = runTest {
        val nowMs = 1_000_000L
        val tokenStore = FakeDriveTokenStore(
            DriveAuthTokens(
                accessToken = "expired-token",
                refreshToken = "revoked-refresh",
                accessTokenExpiresAtMs = nowMs - 10_000L
            )
        )
        val client = buildMockClient { req, _ ->
            jsonResponse(req, 400, """{"error":"invalid_grant","error_description":"Token has been revoked."}""")
        }

        val manager = DriveAuthManager(
            okHttpClient = client,
            tokenStore = tokenStore,
            clientId = "cid",
            clientSecret = "csec",
            clockMs = { nowMs },
            delayMs = {}
        )

        var threwRevoked = false
        try {
            manager.getValidAccessToken()
        } catch (_: DriveAuthRevokedException) {
            threwRevoked = true
        }

        assertTrue(threwRevoked)
        assertFalse(manager.isConnected.value)
        assertFalse(tokenStore.load().isConnected)
        assertEquals("", tokenStore.load().refreshToken)
    }
}
