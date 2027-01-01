package com.example.data.parser

import com.example.data.local.ChannelEntity
import com.example.data.sync.ChannelSyncKey
import java.io.BufferedReader

data class ParsedM3uPlaylist(
    val detectedEpgUrl: String,
    val channels: List<ChannelEntity>
)

object M3uParser {
    private val attributeRegex = Regex("""([a-zA-Z0-9_-]+)\s*=\s*"([^"]*)"""")

    fun parse(
        content: String,
        playlistId: Long,
        startingChannelNumber: Int = 1,
        playlistSourceUrl: String = ""
    ): ParsedM3uPlaylist = content.reader().buffered().use { reader ->
        parse(reader, playlistId, startingChannelNumber, playlistSourceUrl)
    }

    fun parse(
        reader: BufferedReader,
        playlistId: Long,
        startingChannelNumber: Int = 1,
        playlistSourceUrl: String = ""
    ): ParsedM3uPlaylist {
        var detectedEpgUrl = ""
        val channels = ArrayList<ChannelEntity>(1024)

        var pendingName: String? = null
        var pendingTvgId = ""
        var pendingLogo = ""
        var pendingGroup = "General"
        var pendingNumber: Int? = null
        var pendingLanguage = "English"
        var pendingCountry = "International"
        var pendingCatchup = false
        var autoNumber = startingChannelNumber

        while (true) {
            val rawLine = reader.readLine() ?: break
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            when {
                line.startsWith("#EXTM3U", ignoreCase = true) -> {
                    val attrs = parseAttributes(line)
                    detectedEpgUrl = attrs["url-tvg"]
                        ?: attrs["x-tvg-url"]
                        ?: attrs["epg-url"]
                        ?: detectedEpgUrl
                }

                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val attrs = parseAttributes(line)
                    val commaIndex = line.lastIndexOf(',')
                    val rawTitle = if (commaIndex >= 0 && commaIndex + 1 < line.length) {
                        line.substring(commaIndex + 1).trim()
                    } else {
                        ""
                    }
                    val resolvedName = rawTitle.ifBlank {
                        attrs["tvg-name"].orEmpty().ifBlank { "Channel $autoNumber" }
                    }
                    pendingName = resolvedName
                    pendingTvgId = attrs["tvg-id"].orEmpty().ifBlank {
                        resolvedName.lowercase().replace(Regex("[^a-z0-9]+"), ".")
                    }
                    pendingLogo = attrs["tvg-logo"].orEmpty()
                    val rawGroup = attrs["group-title"].orEmpty()
                    pendingGroup = normalizeGroupTitle(rawGroup)
                    pendingNumber = attrs["tvg-chno"]?.toIntOrNull()
                    pendingLanguage = attrs["tvg-language"].orEmpty().ifBlank { "English" }
                    pendingCountry = attrs["tvg-country"].orEmpty().ifBlank { "International" }
                    pendingCatchup = !attrs["catchup"].isNullOrBlank() || !attrs["catchup-days"].isNullOrBlank()
                }

                line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                    val grp = normalizeGroupTitle(line.substringAfter(":"))
                    if (grp.isNotBlank()) {
                        pendingGroup = grp
                    }
                }

                line.startsWith("#") -> {
                    // Ignore directive comments like #EXTVLCOPT or #KODIPROP
                }

                else -> {
                    if (line.startsWith("http://", ignoreCase = true) ||
                        line.startsWith("https://", ignoreCase = true) ||
                        line.startsWith("rtmp://", ignoreCase = true) ||
                        line.startsWith("rtsp://", ignoreCase = true)
                    ) {
                        val number = pendingNumber ?: autoNumber
                        val name = pendingName ?: "Stream $number"
                        val tvgId = pendingTvgId.ifBlank {
                            name.lowercase().replace(Regex("[^a-z0-9]+"), ".")
                        }
                        val group = pendingGroup.ifBlank { "General" }
                        channels.add(
                            ChannelEntity(
                                playlistId = playlistId,
                                tvgId = tvgId,
                                name = name,
                                number = number,
                                groupTitle = group,
                                logoUrl = pendingLogo,
                                streamUrl = line,
                                language = pendingLanguage,
                                country = pendingCountry,
                                description = "Live IPTV broadcast from $group.",
                                moodTags = inferMoodTags(name, group),
                                isCatchupSupported = pendingCatchup,
                                syncKey = ChannelSyncKey.channelSyncKey(playlistSourceUrl, line)
                            )
                        )
                        autoNumber = maxOf(autoNumber + 1, number + 1)
                        pendingName = null
                        pendingTvgId = ""
                        pendingLogo = ""
                        pendingGroup = "General"
                        pendingNumber = null
                        pendingLanguage = "English"
                        pendingCountry = "International"
                        pendingCatchup = false
                    }
                }
            }
        }

        return ParsedM3uPlaylist(
            detectedEpgUrl = detectedEpgUrl,
            channels = channels
        )
    }

    private fun normalizeGroupTitle(raw: String): String {
        val primary = raw.substringBefore(';').trim()
        return primary.ifBlank { "General" }
    }

    private fun parseAttributes(line: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        for (match in attributeRegex.findAll(line)) {
            val key = match.groupValues[1].lowercase()
            val value = match.groupValues[2].trim()
            if (value.isNotBlank()) {
                map[key] = value
            }
        }
        return map
    }

    private fun inferMoodTags(name: String, group: String): String {
        val combined = "$name $group".lowercase()
        val tags = mutableListOf<String>()
        if (combined.contains("news") || combined.contains("world") || combined.contains("business") || combined.contains("finance")) {
            tags += listOf("news", "informed", "current events")
        }
        if (combined.contains("sport") || combined.contains("action") || combined.contains("racing")) {
            tags += listOf("energetic", "sports", "exciting")
        }
        if (combined.contains("movie") || combined.contains("cinema") || combined.contains("film") || combined.contains("series") || combined.contains("drama")) {
            tags += listOf("movies", "cinematic", "story", "evening")
        }
        if (combined.contains("science") || combined.contains("space") || combined.contains("doc") || combined.contains("education")) {
            tags += listOf("curious", "science", "documentary", "calm")
        }
        if (combined.contains("music") || combined.contains("chill") || combined.contains("ambient") || combined.contains("lounge")) {
            tags += listOf("relaxing", "chill", "music")
        }
        if (combined.contains("kids") || combined.contains("family") || combined.contains("comedy") || combined.contains("anim")) {
            tags += listOf("fun", "lighthearted", "family", "comedy")
        }
        if (combined.contains("travel") || combined.contains("culture") || combined.contains("lifestyle") || combined.contains("nature")) {
            tags += listOf("culture", "travel", "relaxing")
        }
        if (tags.isEmpty()) {
            tags += listOf("live", "general")
        }
        return tags.distinct().joinToString(", ")
    }
}
