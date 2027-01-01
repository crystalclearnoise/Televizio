package com.example.data.parser

import android.util.Xml
import com.example.data.local.ChannelEntity
import com.example.data.local.EpgProgramEntity
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.InputStream
import java.text.Normalizer
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream

data class XmltvParseStats(
    val matchedChannelIds: Set<String>,
    val programsEmitted: Int
)

object XmltvParser {
    private const val GZIP_MAGIC_BYTE_1 = 0x1F
    private const val GZIP_MAGIC_BYTE_2 = 0x8B
    private const val GZIP_BUFFER_SIZE = 16 * 1024
    private const val STREAM_BUFFER_SIZE = 32 * 1024
    private const val CANCELLATION_CHECK_INTERVAL = 100
    private const val DEFAULT_BATCH_SIZE = 1000
    private const val MAX_DESC_LENGTH = 280
    private const val LOOKBACK_WINDOW_MS = 6L * 60L * 60L * 1000L
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    internal const val INTERNAL_SAFETY_WINDOW_DAYS = 7

    private val combiningMarksRegex = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val nonWordSplitRegex = Regex("[^a-z0-9\\u0400-\\u04ff]+")
    private val keepAlnumCyrillicRegex = Regex("[^a-z0-9\\u0400-\\u04ff]")

    private val noiseTokens = setOf(
        "fhd", "uhd", "4k", "hd", "sd", "hevc", "h265", "cz", "sk", "ru", "tv"
    )

    /**
     * Streams a plain XML or GZIP-compressed XMLTV feed using [XmlPullParser], filters strictly
     * against [targetChannels] (Tier 1 exact/base ID + Tier 2 unambiguous normalized display name),
     * applies [timeOffsetMinutes] and the internal safety window `[nowMs - 6h, nowMs + 7d]`, and
     * emits matched [EpgProgramEntity] records in bounded batches of [batchSize] via [onBatch].
     */
    suspend fun parseStreaming(
        inputStream: InputStream,
        targetChannels: List<ChannelEntity>,
        timeOffsetMinutes: Int = 0,
        nowMs: Long = System.currentTimeMillis(),
        batchSize: Int = DEFAULT_BATCH_SIZE,
        parserFactory: () -> XmlPullParser = { Xml.newPullParser() },
        onBatch: suspend (List<EpgProgramEntity>) -> Unit
    ): XmltvParseStats {
        if (targetChannels.isEmpty()) {
            return XmltvParseStats(matchedChannelIds = emptySet(), programsEmitted = 0)
        }

        val matcher = ActiveChannelLookup.from(targetChannels)
        val xmltvChannelResolutionCache = HashMap<String, List<String>>(512)

        val windowStartMs = nowMs - LOOKBACK_WINDOW_MS
        val windowEndMs = nowMs + INTERNAL_SAFETY_WINDOW_DAYS * DAY_MS
        val offsetMs = timeOffsetMinutes * 60_000L
        val utcCalendar = GregorianCalendar(TimeZone.getTimeZone("UTC"))

        val matchedChannelIds = LinkedHashSet<String>()
        val batchBuffer = ArrayList<EpgProgramEntity>(batchSize)
        var programsEmitted = 0
        var elementsSeen = 0

        openAutoDecompressingStream(inputStream).use { decompressedStream ->
            val parser = parserFactory()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(decompressedStream, null)

            var eventType = parser.eventType

            // <channel> parsing state
            var insideChannel = false
            var currentXmltvChannelId = ""
            val currentChannelDisplayNames = ArrayList<String>(4)

            // <programme> parsing state
            var insideProgramme = false
            var insideRating = false
            var currentTargetTvgIds: List<String> = emptyList()
            var currentStartMs = 0L
            var currentStopMs = 0L
            var currentTitle = ""
            var currentDesc = ""
            var currentCategory = "Broadcast"
            var currentRating = "TV-PG"

            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        elementsSeen++
                        if (elementsSeen % CANCELLATION_CHECK_INTERVAL == 0) {
                            currentCoroutineContext().ensureActive()
                        }

                        when (parser.name.lowercase(Locale.ROOT)) {
                            "channel" -> {
                                currentXmltvChannelId = parser.getAttributeValue(null, "id").orEmpty().trim()
                                currentChannelDisplayNames.clear()
                                insideChannel = currentXmltvChannelId.isNotEmpty()
                            }

                            "display-name" -> {
                                if (insideChannel) {
                                    val displayName = safeNextText(parser)
                                    if (displayName.isNotEmpty()) {
                                        currentChannelDisplayNames.add(displayName)
                                    }
                                }
                            }

                            "programme" -> {
                                val rawChannelAttr = parser.getAttributeValue(null, "channel").orEmpty().trim()
                                val resolvedIds = if (rawChannelAttr.isNotEmpty()) {
                                    resolveProgrammeTargets(
                                        rawChannelAttr = rawChannelAttr,
                                        matcher = matcher,
                                        channelCache = xmltvChannelResolutionCache
                                    )
                                } else {
                                    emptyList()
                                }

                                if (resolvedIds.isEmpty()) {
                                    insideProgramme = false
                                    insideRating = false
                                } else {
                                    val rawStart = parseXmltvTimestamp(
                                        parser.getAttributeValue(null, "start"),
                                        utcCalendar
                                    )
                                    val rawStop = parseXmltvTimestamp(
                                        parser.getAttributeValue(null, "stop"),
                                        utcCalendar
                                    )
                                    val adjustedStart = if (rawStart > 0L) rawStart + offsetMs else 0L
                                    val adjustedStop = if (rawStop > 0L) rawStop + offsetMs else 0L

                                    if (adjustedStart > 0L &&
                                        adjustedStop > adjustedStart &&
                                        adjustedStop >= windowStartMs &&
                                        adjustedStart <= windowEndMs
                                    ) {
                                        insideProgramme = true
                                        insideRating = false
                                        currentTargetTvgIds = resolvedIds
                                        currentStartMs = adjustedStart
                                        currentStopMs = adjustedStop
                                        currentTitle = ""
                                        currentDesc = ""
                                        currentCategory = "Broadcast"
                                        currentRating = "TV-PG"
                                    } else {
                                        insideProgramme = false
                                        insideRating = false
                                    }
                                }
                            }

                            "title" -> {
                                if (insideProgramme && currentTitle.isEmpty()) {
                                    currentTitle = safeNextText(parser)
                                }
                            }

                            "desc" -> {
                                if (insideProgramme && currentDesc.isEmpty()) {
                                    val rawDesc = safeNextText(parser)
                                    currentDesc = if (rawDesc.length > MAX_DESC_LENGTH) {
                                        rawDesc.take(MAX_DESC_LENGTH - 1).trimEnd() + "…"
                                    } else {
                                        rawDesc
                                    }
                                }
                            }

                            "category" -> {
                                if (insideProgramme && currentCategory == "Broadcast") {
                                    val cat = safeNextText(parser)
                                    if (cat.isNotEmpty()) {
                                        currentCategory = cat
                                    }
                                }
                            }

                            "rating" -> {
                                if (insideProgramme) {
                                    insideRating = true
                                }
                            }

                            "value" -> {
                                if (insideProgramme && insideRating) {
                                    val ratingVal = safeNextText(parser)
                                    if (ratingVal.isNotEmpty() && ratingVal.length <= 12) {
                                        currentRating = ratingVal
                                    }
                                }
                            }
                        }
                    }

                    XmlPullParser.END_TAG -> {
                        when (parser.name.lowercase(Locale.ROOT)) {
                            "channel" -> {
                                if (insideChannel) {
                                    val cacheKey = currentXmltvChannelId.lowercase(Locale.ROOT)
                                    val resolved = matcher.resolveChannel(
                                        xmltvId = currentXmltvChannelId,
                                        displayNames = currentChannelDisplayNames
                                    )
                                    xmltvChannelResolutionCache[cacheKey] = resolved
                                    insideChannel = false
                                    currentChannelDisplayNames.clear()
                                }
                            }

                            "rating" -> {
                                insideRating = false
                            }

                            "programme" -> {
                                if (insideProgramme) {
                                    if (currentTitle.isNotEmpty()) {
                                        for (localTvgId in currentTargetTvgIds) {
                                            matchedChannelIds.add(localTvgId)
                                            batchBuffer.add(
                                                EpgProgramEntity(
                                                    channelTvgId = localTvgId,
                                                    title = currentTitle,
                                                    description = currentDesc.ifBlank {
                                                        "Scheduled live broadcast on $localTvgId."
                                                    },
                                                    category = currentCategory,
                                                    startTimeMs = currentStartMs,
                                                    endTimeMs = currentStopMs,
                                                    rating = currentRating
                                                )
                                            )
                                            if (batchBuffer.size >= batchSize) {
                                                currentCoroutineContext().ensureActive()
                                                onBatch(batchBuffer.toList())
                                                programsEmitted += batchBuffer.size
                                                batchBuffer.clear()
                                            }
                                        }
                                    }
                                    insideProgramme = false
                                    insideRating = false
                                }
                            }
                        }
                    }
                }
                eventType = parser.next()
            }
        }

        if (batchBuffer.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            onBatch(batchBuffer.toList())
            programsEmitted += batchBuffer.size
            batchBuffer.clear()
        }

        return XmltvParseStats(
            matchedChannelIds = matchedChannelIds,
            programsEmitted = programsEmitted
        )
    }

    /**
     * Wraps [inputStream] in a [BufferedInputStream], peeks the first 2 bytes for GZIP magic
     * (`0x1F 0x8B`), resets, and transparently returns a [GZIPInputStream] or the raw buffered
     * stream without relying on file extensions or HTTP headers.
     */
    internal fun openAutoDecompressingStream(inputStream: InputStream): InputStream {
        val buffered = BufferedInputStream(inputStream, STREAM_BUFFER_SIZE)
        buffered.mark(2)
        val first = buffered.read()
        val second = buffered.read()
        buffered.reset()
        return if (first == GZIP_MAGIC_BYTE_1 && second == GZIP_MAGIC_BYTE_2) {
            GZIPInputStream(buffered, GZIP_BUFFER_SIZE)
        } else {
            buffered
        }
    }

    internal fun stripFeedSuffix(tvgId: String): String {
        val trimmed = tvgId.trim()
        val atIndex = trimmed.indexOf('@')
        val base = if (atIndex >= 0) trimmed.substring(0, atIndex) else trimmed
        return base.trim().lowercase(Locale.ROOT)
    }

    internal fun normalizeChannelName(raw: String): String {
        if (raw.isBlank()) return ""
        val decomposed = Normalizer.normalize(raw, Normalizer.Form.NFD)
        val asciiAndCyrillic = combiningMarksRegex.replace(decomposed, "").lowercase(Locale.ROOT)
        val filteredTokens = nonWordSplitRegex.split(asciiAndCyrillic)
            .filter { token -> token.isNotEmpty() && token !in noiseTokens }
        val joined = filteredTokens.joinToString(separator = "")
        return if (joined.isNotEmpty()) {
            joined
        } else {
            keepAlnumCyrillicRegex.replace(asciiAndCyrillic, "")
        }
    }

    /**
     * Thread-safe XMLTV timestamp parser supporting:
     * - `yyyyMMddHHmmss Z` (e.g. `20261231080000 +0000`, `20261231100000 +0200`)
     * - `yyyyMMddHHmmssZ` (e.g. `20261231080000+0000`, `20261231080000-0500`)
     * - bare `yyyyMMddHHmmss` (defaults to UTC)
     */
    internal fun parseXmltvTimestamp(
        raw: String?,
        calendar: GregorianCalendar = GregorianCalendar(TimeZone.getTimeZone("UTC"))
    ): Long {
        if (raw.isNullOrBlank()) return 0L
        val trimmed = raw.trim()
        if (trimmed.length < 8) return 0L

        var digitEnd = 0
        while (digitEnd < trimmed.length && digitEnd < 14 && trimmed[digitEnd].isDigit()) {
            digitEnd++
        }
        if (digitEnd < 8) return 0L

        val year = parseDigits(trimmed, 0, 4)
        val month = parseDigits(trimmed, 4, 6)
        val day = parseDigits(trimmed, 6, 8)
        val hour = if (digitEnd >= 10) parseDigits(trimmed, 8, 10) else 0
        val minute = if (digitEnd >= 12) parseDigits(trimmed, 10, 12) else 0
        val second = if (digitEnd >= 14) parseDigits(trimmed, 12, 14) else 0

        if (year < 1970 || month !in 1..12 || day !in 1..31 ||
            hour !in 0..23 || minute !in 0..59 || second !in 0..59
        ) {
            return 0L
        }

        // Parse optional timezone offset (+HHMM / -HHMM / +HH:MM / -HH:MM / Z)
        var tzOffsetMinutes = 0
        var idx = digitEnd
        while (idx < trimmed.length && trimmed[idx].isWhitespace()) {
            idx++
        }
        if (idx < trimmed.length) {
            val signChar = trimmed[idx]
            if (signChar == '+' || signChar == '-') {
                val sign = if (signChar == '-') -1 else 1
                val tzDigits = buildString(4) {
                    var j = idx + 1
                    while (j < trimmed.length && length < 4) {
                        val c = trimmed[j]
                        if (c.isDigit()) {
                            append(c)
                        } else if (c != ':') {
                            break
                        }
                        j++
                    }
                }
                if (tzDigits.length >= 2) {
                    val tzHours = parseDigits(tzDigits, 0, 2)
                    val tzMins = if (tzDigits.length >= 4) parseDigits(tzDigits, 2, 4) else 0
                    if (tzHours in 0..23 && tzMins in 0..59) {
                        tzOffsetMinutes = sign * (tzHours * 60 + tzMins)
                    }
                }
            }
        }

        calendar.clear()
        calendar.set(year, month - 1, day, hour, minute, second)
        calendar.set(Calendar.MILLISECOND, 0)
        return calendar.timeInMillis - tzOffsetMinutes * 60_000L
    }

    private fun parseDigits(str: String, start: Int, end: Int): Int {
        var value = 0
        for (i in start until end) {
            value = value * 10 + (str[i] - '0')
        }
        return value
    }

    private fun safeNextText(parser: XmlPullParser): String = try {
        parser.nextText().trim()
    } catch (_: Exception) {
        ""
    }

    private fun resolveProgrammeTargets(
        rawChannelAttr: String,
        matcher: ActiveChannelLookup,
        channelCache: HashMap<String, List<String>>
    ): List<String> {
        val key = rawChannelAttr.lowercase(Locale.ROOT)
        channelCache[key]?.let { return it }
        val resolved = matcher.resolveChannel(xmltvId = rawChannelAttr, displayNames = emptyList())
        channelCache[key] = resolved
        return resolved
    }

    private class ActiveChannelLookup(
        private val exactIdMap: Map<String, List<String>>,
        private val baseIdMap: Map<String, List<String>>,
        private val unambiguousNameMap: Map<String, String>
    ) {
        fun resolveChannel(xmltvId: String, displayNames: List<String>): List<String> {
            val trimmedId = xmltvId.trim()
            if (trimmedId.isNotEmpty()) {
                val lowerId = trimmedId.lowercase(Locale.ROOT)
                exactIdMap[lowerId]?.let { return it }

                val baseId = stripFeedSuffix(trimmedId)
                if (baseId.isNotEmpty()) {
                    baseIdMap[baseId]?.let { return it }
                }
            }

            // Tier 2: Unambiguous normalized display-name fallback
            for (name in displayNames) {
                val normalized = normalizeChannelName(name)
                if (normalized.isNotEmpty()) {
                    unambiguousNameMap[normalized]?.let { return listOf(it) }
                }
            }

            // Also check normalized xmltvId as last-resort unambiguous fallback if no <display-name> matched
            if (trimmedId.isNotEmpty()) {
                val normalizedId = normalizeChannelName(trimmedId)
                if (normalizedId.isNotEmpty()) {
                    unambiguousNameMap[normalizedId]?.let { return listOf(it) }
                }
            }

            return emptyList()
        }

        companion object {
            fun from(channels: List<ChannelEntity>): ActiveChannelLookup {
                val exact = HashMap<String, LinkedHashSet<String>>(channels.size)
                val base = HashMap<String, LinkedHashSet<String>>(channels.size)
                val nameToIds = HashMap<String, LinkedHashSet<String>>(channels.size)

                for (ch in channels) {
                    val storedTvgId = ch.tvgId.trim()
                    if (storedTvgId.isEmpty()) continue

                    val exactKey = storedTvgId.lowercase(Locale.ROOT)
                    exact.getOrPut(exactKey) { LinkedHashSet() }.add(storedTvgId)

                    val baseKey = stripFeedSuffix(storedTvgId)
                    if (baseKey.isNotEmpty()) {
                        base.getOrPut(baseKey) { LinkedHashSet() }.add(storedTvgId)
                    }

                    val normalizedName = normalizeChannelName(ch.name)
                    if (normalizedName.isNotEmpty()) {
                        nameToIds.getOrPut(normalizedName) { LinkedHashSet() }.add(storedTvgId)
                    }
                }

                val unambiguousNames = HashMap<String, String>(nameToIds.size)
                for ((normName, ids) in nameToIds) {
                    if (ids.size == 1) {
                        unambiguousNames[normName] = ids.first()
                    }
                }

                return ActiveChannelLookup(
                    exactIdMap = exact.mapValues { it.value.toList() },
                    baseIdMap = base.mapValues { it.value.toList() },
                    unambiguousNameMap = unambiguousNames
                )
            }
        }
    }
}
