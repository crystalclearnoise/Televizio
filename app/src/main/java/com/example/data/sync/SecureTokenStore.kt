package com.example.data.sync

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import org.json.JSONException
import org.json.JSONObject
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class DriveAuthTokens(
    val accessToken: String = "",
    val refreshToken: String = "",
    val accessTokenExpiresAtMs: Long = 0L,
    val driveFileId: String? = null,
    val connectedAtMs: Long = 0L
) {
    val isConnected: Boolean get() = refreshToken.isNotBlank()
}

interface DriveTokenStore {
    fun load(): DriveAuthTokens
    fun save(tokens: DriveAuthTokens)
    fun updateDriveFileId(fileId: String?)
    fun clear()
}

class SecureTokenStore(context: Context) : DriveTokenStore {

    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val lock = Any()

    override fun load(): DriveAuthTokens = synchronized(lock) {
        val encoded = prefs.getString(KEY_ENCRYPTED_TOKENS, null) ?: return DriveAuthTokens()
        return try {
            val raw = Base64.decode(encoded, Base64.NO_WRAP)
            if (raw.size < 2) {
                throw IllegalArgumentException("Encrypted token payload is truncated")
            }
            val ivLength = raw[0].toInt() and 0xFF
            if (ivLength <= 0 || raw.size <= 1 + ivLength) {
                throw IllegalArgumentException("Invalid IV length in encrypted token payload")
            }
            val iv = raw.copyOfRange(1, 1 + ivLength)
            val cipherBytes = raw.copyOfRange(1 + ivLength, raw.size)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            val plainJson = String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
            parseTokensJson(plainJson)
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Unable to decrypt Drive auth tokens; clearing stored credentials.", e)
            clear()
            DriveAuthTokens()
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Corrupted Drive auth token payload; clearing stored credentials.", e)
            clear()
            DriveAuthTokens()
        } catch (e: JSONException) {
            Log.w(TAG, "Malformed Drive auth token JSON; clearing stored credentials.", e)
            clear()
            DriveAuthTokens()
        }
    }

    override fun save(tokens: DriveAuthTokens) = synchronized(lock) {
        val plainBytes = serializeTokensJson(tokens).toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        require(iv.size in 1..255) { "Unexpected GCM IV length: ${iv.size}" }
        val cipherBytes = cipher.doFinal(plainBytes)

        val payload = ByteArray(1 + iv.size + cipherBytes.size)
        payload[0] = iv.size.toByte()
        System.arraycopy(iv, 0, payload, 1, iv.size)
        System.arraycopy(cipherBytes, 0, payload, 1 + iv.size, cipherBytes.size)

        val encoded = Base64.encodeToString(payload, Base64.NO_WRAP)
        prefs.edit().putString(KEY_ENCRYPTED_TOKENS, encoded).apply()
    }

    override fun updateDriveFileId(fileId: String?) = synchronized(lock) {
        val current = load()
        val normalized = fileId?.takeIf { it.isNotBlank() }
        if (current.driveFileId != normalized) {
            save(current.copy(driveFileId = normalized))
        }
    }

    override fun clear() = synchronized(lock) {
        prefs.edit().remove(KEY_ENCRYPTED_TOKENS).apply()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun serializeTokensJson(tokens: DriveAuthTokens): String {
        return JSONObject().apply {
            put(JSON_ACCESS_TOKEN, tokens.accessToken)
            put(JSON_REFRESH_TOKEN, tokens.refreshToken)
            put(JSON_ACCESS_TOKEN_EXPIRES_AT_MS, tokens.accessTokenExpiresAtMs)
            if (tokens.driveFileId != null) {
                put(JSON_DRIVE_FILE_ID, tokens.driveFileId)
            } else {
                put(JSON_DRIVE_FILE_ID, JSONObject.NULL)
            }
            put(JSON_CONNECTED_AT_MS, tokens.connectedAtMs)
        }.toString()
    }

    private fun parseTokensJson(rawJson: String): DriveAuthTokens {
        val json = JSONObject(rawJson)
        val driveFileId = if (json.isNull(JSON_DRIVE_FILE_ID)) {
            null
        } else {
            json.optString(JSON_DRIVE_FILE_ID).takeIf { it.isNotBlank() }
        }
        return DriveAuthTokens(
            accessToken = json.optString(JSON_ACCESS_TOKEN, ""),
            refreshToken = json.optString(JSON_REFRESH_TOKEN, ""),
            accessTokenExpiresAtMs = json.optLong(JSON_ACCESS_TOKEN_EXPIRES_AT_MS, 0L),
            driveFileId = driveFileId,
            connectedAtMs = json.optLong(JSON_CONNECTED_AT_MS, 0L)
        )
    }

    companion object {
        private const val TAG = "SecureTokenStore"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "televizio_drive_sync_aes_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val PREFS_NAME = "televizio_drive_auth"
        private const val KEY_ENCRYPTED_TOKENS = "encrypted_tokens"

        private const val JSON_ACCESS_TOKEN = "accessToken"
        private const val JSON_REFRESH_TOKEN = "refreshToken"
        private const val JSON_ACCESS_TOKEN_EXPIRES_AT_MS = "accessTokenExpiresAtMs"
        private const val JSON_DRIVE_FILE_ID = "driveFileId"
        private const val JSON_CONNECTED_AT_MS = "connectedAtMs"
    }
}
