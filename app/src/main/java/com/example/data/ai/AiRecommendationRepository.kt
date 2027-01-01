package com.example.data.ai

import com.example.data.local.ChannelEntity
import com.example.data.local.EpgProgramEntity
import kotlinx.coroutines.delay

/**
 * Single AI recommendation boundary for LumaTV.
 * Currently backed by [PlaceholderAiRecommendationRepository] because Firebase AI Logic
 * was not enabled during setup. Can be swapped for a Firebase.ai Gemini implementation
 * without changing ViewModel or UI code.
 */
interface AiRecommendationRepository {
    val isLiveGeminiEnabled: Boolean

    suspend fun recommendChannels(
        userQuestion: String,
        selectedMood: MoodPreset?,
        availableChannels: List<ChannelEntity>,
        currentProgramsByTvgId: Map<String, EpgProgramEntity>
    ): AiCuratorTurn
}

class PlaceholderAiRecommendationRepository : AiRecommendationRepository {
    override val isLiveGeminiEnabled: Boolean = false

    override suspend fun recommendChannels(
        userQuestion: String,
        selectedMood: MoodPreset?,
        availableChannels: List<ChannelEntity>,
        currentProgramsByTvgId: Map<String, EpgProgramEntity>
    ): AiCuratorTurn {
        // Brief realistic delay so the user sees the analyzing state smoothly.
        delay(450L)

        if (availableChannels.isEmpty()) {
            return AiCuratorTurn(
                userQuery = userQuestion.ifBlank { selectedMood?.samplePrompt ?: "Recommend a live channel" },
                selectedMoodLabel = selectedMood?.label,
                summaryReply = "[Sample Response] Your channel lineup is currently empty. Add or enable an M3U playlist in the Playlists tab so I can match live channels to your mood.",
                recommendations = emptyList(),
                followUpSuggestions = listOf("Import an M3U playlist", "Enable bundled channels"),
                isPlaceholderSample = true
            )
        }

        val effectiveQuery = userQuestion.trim().ifBlank {
            selectedMood?.samplePrompt ?: "Recommend something great to watch right now"
        }
        val queryTokens = tokenize(effectiveQuery) + (selectedMood?.keywords ?: emptyList())

        val scored = availableChannels.map { channel ->
            val currentShow = currentProgramsByTvgId[channel.tvgId]
            val haystack = buildString {
                append(channel.name).append(' ')
                append(channel.groupTitle).append(' ')
                append(channel.description).append(' ')
                append(channel.moodTags).append(' ')
                append(channel.country).append(' ')
                if (currentShow != null) {
                    append(currentShow.title).append(' ')
                    append(currentShow.description).append(' ')
                    append(currentShow.category)
                }
            }.lowercase()

            var score = 58
            var matchedTerms = mutableListOf<String>()

            for (token in queryTokens.distinct()) {
                if (token.length >= 3 && haystack.contains(token)) {
                    score += 11
                    matchedTerms.add(token)
                }
            }

            if (selectedMood != null) {
                val moodHits = selectedMood.keywords.count { haystack.contains(it) }
                score += moodHits * 6
            }

            if (channel.isFavorite) {
                score += 4
            }

            val clampedScore = score.coerceIn(68, 98)
            val reason = buildSampleReason(
                channel = channel,
                currentShow = currentShow,
                selectedMood = selectedMood,
                matchedTerms = matchedTerms.take(3)
            )
            val tag = selectedMood?.label ?: channel.groupTitle

            AiChannelRecommendation(
                channel = channel,
                currentProgram = currentShow,
                matchScore = clampedScore,
                reason = reason,
                moodTag = tag
            )
        }.sortedWith(
            compareByDescending<AiChannelRecommendation> { it.matchScore }
                .thenByDescending { it.channel.isFavorite }
        )

        val topPicks = scored.take(3)
        val topLead = topPicks.firstOrNull()
        val summaryReply = buildString {
            append("[Sample AI Guide] ")
            if (selectedMood != null) {
                append("For your \"${selectedMood.label}\" mood, ")
            } else {
                append("Based on what you asked, ")
            }
            if (topLead != null) {
                val showPart = topLead.currentProgram?.let { " airing \"${it.title}\" right now" }.orEmpty()
                append("${topLead.channel.name}$showPart is the closest live match in your playlist, alongside ${topPicks.size - 1} more curated channels below.")
            } else {
                append("here are sample live picks from your active playlists.")
            }
        }

        val followUps = listOf(
            "Something calmer with no talking",
            "Show me live news or debates",
            "Pick an exciting movie or sports stream"
        )

        return AiCuratorTurn(
            userQuery = effectiveQuery,
            selectedMoodLabel = selectedMood?.label,
            summaryReply = summaryReply,
            recommendations = topPicks,
            followUpSuggestions = followUps,
            isPlaceholderSample = true
        )
    }

    private fun buildSampleReason(
        channel: ChannelEntity,
        currentShow: EpgProgramEntity?,
        selectedMood: MoodPreset?,
        matchedTerms: List<String>
    ): String {
        val showSnippet = currentShow?.let { "Currently airing \"${it.title}\" (${it.category}). " }.orEmpty()
        val matchSnippet = when {
            matchedTerms.isNotEmpty() -> "Sample match on ${matchedTerms.joinToString(", ")}."
            selectedMood != null -> "Sample match for your ${selectedMood.label.lowercase()} vibe in ${channel.groupTitle}."
            else -> "Featured live stream from your ${channel.groupTitle} lineup."
        }
        return "$showSnippet$matchSnippet"
    }

    private fun tokenize(text: String): List<String> {
        val stopWords = setOf(
            "the", "and", "for", "with", "want", "watch", "something", "right", "now",
            "please", "give", "show", "that", "this", "what", "mood", "channel", "channels", "live"
        )
        return text.lowercase()
            .split(Regex("[^a-z0-9-]+"))
            .filter { it.length >= 3 && it !in stopWords }
    }
}
