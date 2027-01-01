package com.example.data.ai

import android.util.Log
import com.example.data.local.ChannelEntity
import com.example.data.local.EpgProgramEntity
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "FirebaseAiCurator"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

class FirebaseAiRecommendationRepository : AiRecommendationRepository {
    override val isLiveGeminiEnabled: Boolean = true

    private val recommendationResponseSchema: Schema = Schema.obj(
        properties = mapOf(
            "summaryReply" to Schema.string(
                description = "A warm, concise 1-2 sentence English recommendation tailored to the viewer's question and mood."
            ),
            "recommendations" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "channelNumber" to Schema.integer(
                            description = "Exact channel number from the provided live channel lineup."
                        ),
                        "matchScore" to Schema.integer(
                            description = "Confidence match score between 70 and 99."
                        ),
                        "reason" to Schema.string(
                            description = "Specific 1-2 sentence explanation referencing the channel and what is airing right now."
                        ),
                        "moodTag" to Schema.string(
                            description = "Short 1-3 word mood badge such as 'Calm & Scenic' or 'Live News'."
                        )
                    )
                ),
                description = "Top 3 best matching channels from the provided lineup, ranked best first."
            ),
            "followUpSuggestions" to Schema.array(
                items = Schema.string(),
                description = "3 short natural follow-up prompts the viewer might tap next."
            )
        )
    )

    private val curatorSystemInstruction = content {
        text(
            """
            You are Televízio's expert live TV curator. Given a viewer's mood, question, and their exact active list of live IPTV channels with current EPG programmes, pick the top 3 channels from the provided lineup that best fit what they want to watch right now.
            Rules:
            - Only recommend channelNumber values that exist in the provided lineup.
            - Always reply in clear, natural English.
            - Reference the currently airing EPG programme when available so the viewer knows why it fits right now.
            - Keep summaryReply concise and friendly (1-2 sentences).
            """.trimIndent()
        )
    }

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = recommendationResponseSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW),
            systemInstruction = curatorSystemInstruction
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL),
            systemInstruction = curatorSystemInstruction
        )
    }

    override suspend fun recommendChannels(
        userQuestion: String,
        selectedMood: MoodPreset?,
        availableChannels: List<ChannelEntity>,
        currentProgramsByTvgId: Map<String, EpgProgramEntity>
    ): AiCuratorTurn {
        val effectiveQuery = userQuestion.trim().ifBlank {
            selectedMood?.samplePrompt ?: "Recommend something great to watch right now"
        }

        if (availableChannels.isEmpty()) {
            return AiCuratorTurn(
                userQuery = effectiveQuery,
                selectedMoodLabel = selectedMood?.label,
                summaryReply = "Your active channel list is empty. Add or enable an M3U playlist in the Playlists tab so I can recommend live channels.",
                recommendations = emptyList(),
                followUpSuggestions = listOf("Import an M3U playlist", "Enable starter channels"),
                isPlaceholderSample = false
            )
        }

        val prompt = buildCatalogPrompt(
            userQuestion = effectiveQuery,
            selectedMood = selectedMood,
            availableChannels = availableChannels,
            currentProgramsByTvgId = currentProgramsByTvgId
        )

        val jsonString = runWithFallback { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            throw IllegalStateException("Gemini returned an empty response. Please try again.")
        }

        return parseStructuredResponse(
            jsonString = jsonString,
            effectiveQuery = effectiveQuery,
            selectedMood = selectedMood,
            availableChannels = availableChannels,
            currentProgramsByTvgId = currentProgramsByTvgId
        )
    }

    private fun buildCatalogPrompt(
        userQuestion: String,
        selectedMood: MoodPreset?,
        availableChannels: List<ChannelEntity>,
        currentProgramsByTvgId: Map<String, EpgProgramEntity>
    ): String {
        val curatedSubset = selectRelevantSubset(
            userQuestion = userQuestion,
            selectedMood = selectedMood,
            availableChannels = availableChannels,
            currentProgramsByTvgId = currentProgramsByTvgId,
            limit = 60
        )
        return buildString {
            appendLine("Viewer request: $userQuestion")
            if (selectedMood != null) {
                appendLine("Selected mood preset: ${selectedMood.label} (${selectedMood.subtitle})")
            }
            appendLine()
            appendLine("Available Live TV Lineup:")
            for (ch in curatedSubset) {
                val show = currentProgramsByTvgId[ch.tvgId]
                val nowPlaying = if (show != null) {
                    "Now Airing: \"${show.title}\" (${show.category}) — ${show.description}"
                } else {
                    "Description: ${ch.description.ifBlank { ch.groupTitle }}"
                }
                val favTag = if (ch.isFavorite) " [Favorite]" else ""
                appendLine("- CH ${ch.number} | ${ch.name}$favTag | Group: ${ch.groupTitle} | Tags: ${ch.moodTags} | $nowPlaying")
            }
        }
    }

    private fun selectRelevantSubset(
        userQuestion: String,
        selectedMood: MoodPreset?,
        availableChannels: List<ChannelEntity>,
        currentProgramsByTvgId: Map<String, EpgProgramEntity>,
        limit: Int
    ): List<ChannelEntity> {
        if (availableChannels.size <= limit) return availableChannels

        val queryTokens = buildSet {
            val raw = "$userQuestion ${selectedMood?.label.orEmpty()} ${selectedMood?.subtitle.orEmpty()}"
            raw.lowercase()
                .split(Regex("[^a-z0-9]+"))
                .filter { it.length >= 3 }
                .forEach { add(it) }
        }

        val scored = availableChannels.mapNotNull { ch ->
            var score = 0
            if (ch.isFavorite) score += 4
            if (ch.lastWatchedMs > 0L) score += 2
            val nameLow = ch.name.lowercase()
            val groupLow = ch.groupTitle.lowercase()
            val tagsLow = ch.moodTags.lowercase()
            val showTitleLow = currentProgramsByTvgId[ch.tvgId]?.title?.lowercase().orEmpty()
            for (token in queryTokens) {
                if (nameLow.contains(token)) score += 6
                if (groupLow.contains(token)) score += 5
                if (tagsLow.contains(token)) score += 3
                if (showTitleLow.contains(token)) score += 4
            }
            if (score > 0) ch to score else null
        }.sortedByDescending { it.second }
            .map { it.first }
            .take(limit)

        if (scored.size >= limit) return scored

        val selectedIds = scored.map { it.id }.toMutableSet()
        val result = scored.toMutableList()
        val byGroup = availableChannels.groupBy { it.groupTitle }
        val groupIterators = byGroup.values.map { it.iterator() }
        while (result.size < limit) {
            var addedAny = false
            for (iter in groupIterators) {
                if (result.size >= limit) break
                while (iter.hasNext()) {
                    val candidate = iter.next()
                    if (selectedIds.add(candidate.id)) {
                        result.add(candidate)
                        addedAny = true
                        break
                    }
                }
            }
            if (!addedAny) break
        }
        return result
    }

    private fun parseStructuredResponse(
        jsonString: String,
        effectiveQuery: String,
        selectedMood: MoodPreset?,
        availableChannels: List<ChannelEntity>,
        currentProgramsByTvgId: Map<String, EpgProgramEntity>
    ): AiCuratorTurn {
        val json = JSONObject(jsonString)
        val summaryReply = json.optString("summaryReply").ifBlank {
            "Here are the top live channel picks matching your mood right now."
        }

        val channelsByNumber = availableChannels.associateBy { it.number }
        val recsArray = json.optJSONArray("recommendations")
        val recommendations = mutableListOf<AiChannelRecommendation>()
        val seenChannelIds = mutableSetOf<Long>()

        if (recsArray != null) {
            for (i in 0 until recsArray.length()) {
                val item = recsArray.optJSONObject(i) ?: continue
                val number = item.optInt("channelNumber", -1)
                val channel = channelsByNumber[number] ?: continue
                if (!seenChannelIds.add(channel.id)) continue

                val score = item.optInt("matchScore", 88).coerceIn(65, 99)
                val reason = item.optString("reason").ifBlank {
                    "Great live match for your current request."
                }
                val moodTag = item.optString("moodTag").ifBlank {
                    selectedMood?.label ?: channel.groupTitle
                }

                recommendations.add(
                    AiChannelRecommendation(
                        channel = channel,
                        currentProgram = currentProgramsByTvgId[channel.tvgId],
                        matchScore = score,
                        reason = reason,
                        moodTag = moodTag
                    )
                )
            }
        }

        val followUpsArray = json.optJSONArray("followUpSuggestions")
        val followUps = buildList {
            if (followUpsArray != null) {
                for (i in 0 until followUpsArray.length()) {
                    val suggestion = followUpsArray.optString(i).trim()
                    if (suggestion.isNotEmpty()) add(suggestion)
                }
            }
        }.ifEmpty {
            listOf(
                "Something calmer to unwind",
                "Show me breaking world news",
                "Pick an exciting live sports or sci-fi stream"
            )
        }

        return AiCuratorTurn(
            userQuery = effectiveQuery,
            selectedMoodLabel = selectedMood?.label,
            summaryReply = summaryReply,
            recommendations = recommendations,
            followUpSuggestions = followUps.take(3),
            isPlaceholderSample = false
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }
}
