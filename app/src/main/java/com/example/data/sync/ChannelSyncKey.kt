package com.example.data.sync

import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest

object ChannelSyncKey {
    private val HEX_CHARS = "0123456789abcdef".toCharArray()
    private val WHITESPACE_REGEX = Regex("\\s+")

    fun isSyncablePlaylistUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
    }

    fun normalizeUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return ""
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return trimmed
            val host = uri.host?.lowercase() ?: return trimmed
            buildString(trimmed.length) {
                append(scheme).append("://")
                val userInfo = uri.rawUserInfo
                if (!userInfo.isNullOrEmpty()) {
                    append(userInfo).append('@')
                }
                append(host)
                if (uri.port != -1) {
                    append(':').append(uri.port)
                }
                val rawPath = uri.rawPath
                if (!rawPath.isNullOrEmpty()) {
                    append(rawPath)
                }
                val rawQuery = uri.rawQuery
                if (rawQuery != null) {
                    append('?').append(rawQuery)
                }
                val rawFragment = uri.rawFragment
                if (rawFragment != null) {
                    append('#').append(rawFragment)
                }
            }
        } catch (_: URISyntaxException) {
            trimmed
        }
    }

    fun playlistSyncKey(sourceUrl: String): String {
        if (!isSyncablePlaylistUrl(sourceUrl)) return ""
        return normalizeUrl(sourceUrl)
    }

    fun channelSyncKey(playlistSourceUrl: String, streamUrl: String): String {
        if (!isSyncablePlaylistUrl(playlistSourceUrl) || streamUrl.isBlank()) return ""
        val input = "${normalizeUrl(playlistSourceUrl)}|${normalizeUrl(streamUrl)}"
        return sha256Hex(input)
    }

    fun reminderSyncKey(channelSyncKey: String, startTimeMs: Long, programTitle: String): String {
        if (channelSyncKey.isBlank()) return ""
        val normalizedTitle = programTitle.trim().lowercase().replace(WHITESPACE_REGEX, " ")
        return sha256Hex("$channelSyncKey|$startTimeMs|$normalizedTitle")
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
        val out = CharArray(digest.size * 2)
        for (i in digest.indices) {
            val value = digest[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[value ushr 4]
            out[i * 2 + 1] = HEX_CHARS[value and 0x0F]
        }
        return String(out)
    }
}
