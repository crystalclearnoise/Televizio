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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GoogleDriveApiClientTest {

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

    private fun connectedStore(nowMs: Long, driveFileId: String? = null): FakeDriveTokenStore {
        return FakeDriveTokenStore(
            DriveAuthTokens(
                accessToken = "valid-access-token",
                refreshToken = "valid-refresh-token",
                accessTokenExpiresAtMs = nowMs + 3_600_000L,
                driveFileId = driveFileId,
                connectedAtMs = nowMs
            )
        )
    }

    @Test
    fun findSyncFile_picksOldestNonTrashedFileAndCachesDriveFileId() = runTest {
        val nowMs = 1_700_000_000_000L
        val tokenStore = connectedStore(nowMs)
        var capturedOrderBy: String? = null
        var capturedQuery: String? = null

        val okHttp = buildMockClient { req, _ ->
            capturedOrderBy = req.url.queryParameter("orderBy")
            capturedQuery = req.url.queryParameter("q")
            assertEquals("Bearer valid-access-token", req.header("Authorization"))
            jsonResponse(
                req,
                200,
                """
                {
                  "files": [
                    {
                      "id": "trashed-id",
                      "name": "televizio-sync.json",
                      "modifiedTime": "2026-01-01T00:00:00.000Z",
                      "md5Checksum": "aaa",
                      "trashed": true
                    },
                    {
                      "id": "oldest-live-id",
                      "name": "televizio-sync.json",
                      "modifiedTime": "2026-01-02T10:00:00.000Z",
                      "md5Checksum": "bbb",
                      "trashed": false
                    },
                    {
                      "id": "newer-duplicate-id",
                      "name": "televizio-sync.json",
                      "modifiedTime": "2026-01-03T10:00:00.000Z",
                      "md5Checksum": "ccc",
                      "trashed": false
                    }
                  ]
                }
                """.trimIndent()
            )
        }

        val authManager = DriveAuthManager(okHttp, tokenStore, "cid", "csec", clockMs = { nowMs }, delayMs = {})
        val apiClient = GoogleDriveApiClient(okHttp, authManager, tokenStore)

        val result = apiClient.findSyncFile()

        assertNotNull(result)
        assertEquals("createdTime asc", capturedOrderBy)
        assertTrue(capturedQuery.orEmpty().contains("appProperties"))
        assertEquals("oldest-live-id", result!!.id)
        assertEquals("2026-01-02T10:00:00.000Z", result.modifiedTime)
        assertEquals("bbb", result.md5Checksum)
        assertEquals("oldest-live-id", tokenStore.load().driveFileId)
    }

    @Test
    fun createSyncFile_sendsMultipartRelatedWithAppPropertiesAndCachesId() = runTest {
        val nowMs = 1_700_000_000_000L
        val tokenStore = connectedStore(nowMs)
        var capturedContentType = ""
        var capturedBody = ""
        var capturedUploadType: String? = null

        val okHttp = buildMockClient { req, body ->
            assertEquals("POST", req.method)
            capturedUploadType = req.url.queryParameter("uploadType")
            capturedContentType = req.body?.contentType()?.toString().orEmpty()
            capturedBody = body
            jsonResponse(
                req,
                200,
                """
                {
                  "id": "created-file-99",
                  "name": "televizio-sync.json",
                  "modifiedTime": "2026-05-01T12:00:00.000Z",
                  "md5Checksum": "md5-created"
                }
                """.trimIndent()
            )
        }

        val authManager = DriveAuthManager(okHttp, tokenStore, "cid", "csec", clockMs = { nowMs }, delayMs = {})
        val apiClient = GoogleDriveApiClient(okHttp, authManager, tokenStore)

        val payload = """{"version":1,"favorites":["k1"]}"""
        val meta = apiClient.createSyncFile(payload)

        assertEquals("multipart", capturedUploadType)
        assertTrue(
            "Expected multipart/related but got $capturedContentType",
            capturedContentType.startsWith("multipart/related")
        )
        assertTrue(!capturedContentType.contains("multipart/form-data"))
        assertTrue(capturedBody.contains(""""appProperties""""))
        assertTrue(capturedBody.contains(""""app":"televizio""""))
        assertTrue(capturedBody.contains(""""type":"sync_state""""))
        assertTrue(capturedBody.contains(payload))

        assertEquals("created-file-99", meta.id)
        assertEquals("created-file-99", tokenStore.load().driveFileId)
    }

    @Test
    fun updateSyncFile_throwsConflictWhenRemoteModifiedTimeDiffers() = runTest {
        val nowMs = 1_700_000_000_000L
        val tokenStore = connectedStore(nowMs, driveFileId = "file-1")
        var patchCalled = false

        val okHttp = buildMockClient { req, _ ->
            if (req.method == "GET") {
                jsonResponse(
                    req,
                    200,
                    """
                    {
                      "id": "file-1",
                      "name": "televizio-sync.json",
                      "modifiedTime": "2026-05-01T15:30:00.000Z",
                      "md5Checksum": "remote-md5",
                      "trashed": false
                    }
                    """.trimIndent()
                )
            } else {
                patchCalled = true
                jsonResponse(req, 200, "{}")
            }
        }

        val authManager = DriveAuthManager(okHttp, tokenStore, "cid", "csec", clockMs = { nowMs }, delayMs = {})
        val apiClient = GoogleDriveApiClient(okHttp, authManager, tokenStore)

        var conflictModifiedTime: String? = null
        try {
            apiClient.updateSyncFile(
                fileId = "file-1",
                jsonContent = """{"version":1}""",
                expectedModifiedTime = "2026-05-01T12:00:00.000Z"
            )
        } catch (e: DriveConflictException) {
            conflictModifiedTime = e.remoteModifiedTime
        }

        assertEquals("2026-05-01T15:30:00.000Z", conflictModifiedTime)
        assertTrue(!patchCalled)
    }

    @Test
    fun updateSyncFile_succeedsWithPatchWhenModifiedTimeMatches() = runTest {
        val nowMs = 1_700_000_000_000L
        val tokenStore = connectedStore(nowMs, driveFileId = "file-2")
        var patchMethod = ""
        var patchBody = ""

        val okHttp = buildMockClient { req, body ->
            if (req.method == "GET") {
                jsonResponse(
                    req,
                    200,
                    """
                    {
                      "id": "file-2",
                      "name": "televizio-sync.json",
                      "modifiedTime": "2026-05-01T12:00:00.000Z",
                      "md5Checksum": "old-md5",
                      "trashed": false
                    }
                    """.trimIndent()
                )
            } else {
                patchMethod = req.method
                patchBody = body
                assertEquals("media", req.url.queryParameter("uploadType"))
                jsonResponse(
                    req,
                    200,
                    """
                    {
                      "id": "file-2",
                      "name": "televizio-sync.json",
                      "modifiedTime": "2026-05-01T12:05:00.000Z",
                      "md5Checksum": "new-md5"
                    }
                    """.trimIndent()
                )
            }
        }

        val authManager = DriveAuthManager(okHttp, tokenStore, "cid", "csec", clockMs = { nowMs }, delayMs = {})
        val apiClient = GoogleDriveApiClient(okHttp, authManager, tokenStore)

        val updated = apiClient.updateSyncFile(
            fileId = "file-2",
            jsonContent = """{"version":2}""",
            expectedModifiedTime = "2026-05-01T12:00:00.000Z"
        )

        assertEquals("PATCH", patchMethod)
        assertEquals("""{"version":2}""", patchBody)
        assertEquals("2026-05-01T12:05:00.000Z", updated.modifiedTime)
        assertEquals("new-md5", updated.md5Checksum)
    }

    @Test
    fun unauthorized401_triggersForcedTokenRefreshAndRetriesOnce() = runTest {
        val nowMs = 1_700_000_000_000L
        val tokenStore = FakeDriveTokenStore(
            DriveAuthTokens(
                accessToken = "stale-token",
                refreshToken = "refresh-tok",
                accessTokenExpiresAtMs = nowMs + 3_600_000L
            )
        )

        var driveDownloadAttempts = 0
        var refreshCalls = 0
        val seenAuthHeaders = mutableListOf<String?>()

        val okHttp = buildMockClient { req, body ->
            val url = req.url.toString()
            if (url == DriveAuthManager.TOKEN_ENDPOINT) {
                refreshCalls++
                assertTrue(body.contains("grant_type=refresh_token"))
                jsonResponse(
                    req,
                    200,
                    """{"access_token":"fresh-token","expires_in":3600}"""
                )
            } else {
                driveDownloadAttempts++
                val auth = req.header("Authorization")
                seenAuthHeaders.add(auth)
                if (driveDownloadAttempts == 1) {
                    jsonResponse(req, 401, """{"error":{"message":"Invalid Credentials"}}""")
                } else {
                    jsonResponse(req, 200, """{"synced":true}""")
                }
            }
        }

        val authManager = DriveAuthManager(okHttp, tokenStore, "cid", "csec", clockMs = { nowMs }, delayMs = {})
        val apiClient = GoogleDriveApiClient(okHttp, authManager, tokenStore)

        val content = apiClient.downloadSyncFile("file-401")

        assertEquals("""{"synced":true}""", content)
        assertEquals(2, driveDownloadAttempts)
        assertEquals(1, refreshCalls)
        assertEquals(listOf("Bearer stale-token", "Bearer fresh-token"), seenAuthHeaders)
        assertEquals("fresh-token", tokenStore.load().accessToken)
    }
}
