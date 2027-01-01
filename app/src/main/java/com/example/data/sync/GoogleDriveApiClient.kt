package com.example.data.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

data class DriveFileMetadata(
    val id: String,
    val name: String,
    val modifiedTime: String,
    val md5Checksum: String?
)

class DriveConflictException(val remoteModifiedTime: String) :
    IOException("Remote sync file was modified ($remoteModifiedTime).")

class DriveFileNotFoundException(fileId: String) :
    IOException("Drive file not found: $fileId")

class DriveApiException(val httpCode: Int, message: String) : IOException(message)

class GoogleDriveApiClient(
    private val okHttpClient: OkHttpClient,
    private val authManager: DriveAuthManager,
    private val tokenStore: DriveTokenStore
) {

    suspend fun findSyncFile(): DriveFileMetadata? {
        val cachedId = tokenStore.load().driveFileId
        if (!cachedId.isNullOrBlank()) {
            val cachedMeta = fetchFileMetadataOrNull(cachedId)
            if (cachedMeta != null) {
                return cachedMeta
            }
            tokenStore.updateDriveFileId(null)
        }

        val primaryQuery =
            "name = '$SYNC_FILE_NAME' and trashed = false and appProperties has { key='$APP_PROPERTY_KEY' and value='$APP_PROPERTY_VALUE' }"
        val primaryMatch = queryFirstNonTrashedFile(primaryQuery)
        if (primaryMatch != null) {
            tokenStore.updateDriveFileId(primaryMatch.id)
            return primaryMatch
        }

        val fallbackQuery = "name = '$SYNC_FILE_NAME' and trashed = false"
        val fallbackMatch = queryFirstNonTrashedFile(fallbackQuery)
        if (fallbackMatch != null) {
            tokenStore.updateDriveFileId(fallbackMatch.id)
        }
        return fallbackMatch
    }

    suspend fun downloadSyncFile(fileId: String): String {
        val url = buildFilesUrl(fileId)
            .addQueryParameter("alt", "media")
            .build()

        return executeAuthorized(
            buildRequest = { token ->
                Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
            },
            handleResponse = { response ->
                val bodyString = response.body?.string().orEmpty()
                when {
                    response.code == 404 -> throw DriveFileNotFoundException(fileId)
                    !response.isSuccessful -> throw buildApiException(response.code, bodyString, "Download failed")
                    else -> bodyString
                }
            }
        )
    }

    suspend fun createSyncFile(jsonContent: String): DriveFileMetadata {
        val url = buildUploadUrl()
            .addQueryParameter("uploadType", "multipart")
            .addQueryParameter("fields", WRITE_METADATA_FIELDS)
            .build()

        val metadataJson = JSONObject().apply {
            put("name", SYNC_FILE_NAME)
            put("mimeType", "application/json")
            put(
                "appProperties",
                JSONObject().apply {
                    put(APP_PROPERTY_KEY, APP_PROPERTY_VALUE)
                    put("type", "sync_state")
                }
            )
        }.toString()

        val metadata = executeAuthorized(
            buildRequest = { token ->
                val body = MultipartBody.Builder()
                    .setType(MULTIPART_RELATED_MEDIA_TYPE)
                    .addPart(
                        MultipartBody.Part.create(
                            null,
                            metadataJson.toRequestBody(JSON_UTF8_MEDIA_TYPE)
                        )
                    )
                    .addPart(
                        MultipartBody.Part.create(
                            null,
                            jsonContent.toRequestBody(JSON_UTF8_MEDIA_TYPE)
                        )
                    )
                    .build()

                Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .post(body)
                    .build()
            },
            handleResponse = { response ->
                val bodyString = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw buildApiException(response.code, bodyString, "Create sync file failed")
                }
                parseMetadataJson(bodyString)
            }
        )

        tokenStore.updateDriveFileId(metadata.id)
        return metadata
    }

    suspend fun updateSyncFile(
        fileId: String,
        jsonContent: String,
        expectedModifiedTime: String? = null
    ): DriveFileMetadata {
        if (expectedModifiedTime != null) {
            val remote = fetchFileMetadataOrNull(fileId)
            if (remote == null) {
                tokenStore.updateDriveFileId(null)
                throw DriveFileNotFoundException(fileId)
            }
            if (remote.modifiedTime != expectedModifiedTime) {
                throw DriveConflictException(remote.modifiedTime)
            }
        }

        val url = buildUploadUrl(fileId)
            .addQueryParameter("uploadType", "media")
            .addQueryParameter("fields", WRITE_METADATA_FIELDS)
            .build()

        return executeAuthorized(
            buildRequest = { token ->
                Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .patch(jsonContent.toRequestBody(JSON_UTF8_MEDIA_TYPE))
                    .build()
            },
            handleResponse = { response ->
                val bodyString = response.body?.string().orEmpty()
                when {
                    response.code == 404 -> {
                        tokenStore.updateDriveFileId(null)
                        throw DriveFileNotFoundException(fileId)
                    }
                    !response.isSuccessful -> {
                        throw buildApiException(response.code, bodyString, "Update sync file failed")
                    }
                    else -> parseMetadataJson(bodyString)
                }
            }
        )
    }

    suspend fun deleteSyncFile(fileId: String) {
        val url = buildFilesUrl(fileId).build()
        try {
            executeAuthorized(
                buildRequest = { token ->
                    Request.Builder()
                        .url(url)
                        .header("Authorization", "Bearer $token")
                        .delete()
                        .build()
                },
                handleResponse = { response ->
                    val bodyString = response.body?.string().orEmpty()
                    if (response.code != 204 && response.code != 200 && response.code != 404) {
                        throw buildApiException(response.code, bodyString, "Delete sync file failed")
                    }
                }
            )
        } finally {
            tokenStore.updateDriveFileId(null)
        }
    }

    private suspend fun fetchFileMetadataOrNull(fileId: String): DriveFileMetadata? {
        val url = buildFilesUrl(fileId)
            .addQueryParameter("fields", READ_METADATA_FIELDS)
            .build()

        return executeAuthorized(
            buildRequest = { token ->
                Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
            },
            handleResponse = { response ->
                val bodyString = response.body?.string().orEmpty()
                when {
                    response.code == 404 -> null
                    !response.isSuccessful -> {
                        throw buildApiException(response.code, bodyString, "Metadata lookup failed")
                    }
                    else -> parseMetadataIfNotTrashed(bodyString)
                }
            }
        )
    }

    private suspend fun queryFirstNonTrashedFile(query: String): DriveFileMetadata? {
        val url = buildFilesUrl()
            .addQueryParameter("q", query)
            .addQueryParameter("spaces", "drive")
            .addQueryParameter("orderBy", "createdTime asc")
            .addQueryParameter("pageSize", "5")
            .addQueryParameter("fields", "files($READ_METADATA_FIELDS)")
            .build()

        return executeAuthorized(
            buildRequest = { token ->
                Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
            },
            handleResponse = handle@{ response ->
                val bodyString = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw buildApiException(response.code, bodyString, "List sync files failed")
                }
                try {
                    val root = JSONObject(bodyString)
                    val files = root.optJSONArray("files") ?: return@handle null
                    for (i in 0 until files.length()) {
                        val item = files.optJSONObject(i) ?: continue
                        if (!item.optBoolean("trashed", false)) {
                            val parsed = parseMetadataObject(item)
                            if (parsed.id.isNotBlank()) return@handle parsed
                        }
                    }
                    null
                } catch (e: JSONException) {
                    throw DriveApiException(response.code, "Invalid JSON in Drive list response.")
                }
            }
        )
    }

    private suspend fun <T> executeAuthorized(
        buildRequest: (accessToken: String) -> Request,
        handleResponse: (Response) -> T
    ): T = withContext(Dispatchers.IO) {
        val initialToken = authManager.getValidAccessToken(forceRefresh = false)
        val firstResponse = okHttpClient.newCall(buildRequest(initialToken)).execute()
        if (firstResponse.code == 401) {
            firstResponse.close()
            val refreshedToken = authManager.getValidAccessToken(forceRefresh = true)
            okHttpClient.newCall(buildRequest(refreshedToken)).execute().use { retryResponse ->
                handleResponse(retryResponse)
            }
        } else {
            firstResponse.use { res ->
                handleResponse(res)
            }
        }
    }

    private fun buildFilesUrl(fileId: String? = null): HttpUrl.Builder {
        val builder = DRIVE_FILES_BASE_URL.toHttpUrl().newBuilder()
        if (!fileId.isNullOrBlank()) {
            builder.addPathSegment(fileId)
        }
        return builder
    }

    private fun buildUploadUrl(fileId: String? = null): HttpUrl.Builder {
        val builder = DRIVE_UPLOAD_BASE_URL.toHttpUrl().newBuilder()
        if (!fileId.isNullOrBlank()) {
            builder.addPathSegment(fileId)
        }
        return builder
    }

    private fun parseMetadataIfNotTrashed(bodyString: String): DriveFileMetadata? {
        val json = try {
            JSONObject(bodyString)
        } catch (_: JSONException) {
            throw DriveApiException(200, "Invalid JSON in Drive metadata response.")
        }
        if (json.optBoolean("trashed", false)) {
            return null
        }
        return parseMetadataObject(json)
    }

    private fun parseMetadataJson(bodyString: String): DriveFileMetadata {
        return try {
            parseMetadataObject(JSONObject(bodyString))
        } catch (_: JSONException) {
            throw DriveApiException(200, "Invalid JSON in Drive file response.")
        }
    }

    private fun parseMetadataObject(json: JSONObject): DriveFileMetadata {
        val md5 = if (json.isNull("md5Checksum")) {
            null
        } else {
            json.optString("md5Checksum").takeIf { it.isNotBlank() }
        }
        return DriveFileMetadata(
            id = json.optString("id", ""),
            name = json.optString("name", SYNC_FILE_NAME),
            modifiedTime = json.optString("modifiedTime", ""),
            md5Checksum = md5
        )
    }

    private fun buildApiException(httpCode: Int, bodyString: String, fallbackPrefix: String): DriveApiException {
        val detail = try {
            val root = JSONObject(bodyString)
            val errObj = root.optJSONObject("error")
            errObj?.optString("message", "")?.takeIf { it.isNotBlank() }
                ?: root.optString("error_description", "").takeIf { it.isNotBlank() }
                ?: ""
        } catch (_: JSONException) {
            ""
        }
        val msg = if (detail.isNotBlank()) "$fallbackPrefix (HTTP $httpCode): $detail" else "$fallbackPrefix (HTTP $httpCode)"
        return DriveApiException(httpCode, msg)
    }

    companion object {
        const val SYNC_FILE_NAME = "televizio-sync.json"
        const val APP_PROPERTY_KEY = "app"
        const val APP_PROPERTY_VALUE = "televizio"
        const val DRIVE_FILES_BASE_URL = "https://www.googleapis.com/drive/v3/files"
        const val DRIVE_UPLOAD_BASE_URL = "https://www.googleapis.com/upload/drive/v3/files"

        private const val READ_METADATA_FIELDS = "id,name,modifiedTime,md5Checksum,trashed"
        private const val WRITE_METADATA_FIELDS = "id,name,modifiedTime,md5Checksum"
        private val JSON_UTF8_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()
        private val MULTIPART_RELATED_MEDIA_TYPE = "multipart/related".toMediaType()
    }
}
