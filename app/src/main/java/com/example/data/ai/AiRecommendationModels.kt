package com.example.data.ai

import com.example.data.local.ChannelEntity
import com.example.data.local.EpgProgramEntity

data class MoodPreset(
    val id: String,
    val label: String,
    val subtitle: String,
    val samplePrompt: String,
    val keywords: List<String>
)

data class AiChannelRecommendation(
    val channel: ChannelEntity,
    val currentProgram: EpgProgramEntity?,
    val matchScore: Int,
    val reason: String,
    val moodTag: String
)

data class AiCuratorTurn(
    val id: Long = System.nanoTime(),
    val userQuery: String,
    val selectedMoodLabel: String?,
    val summaryReply: String,
    val recommendations: List<AiChannelRecommendation>,
    val followUpSuggestions: List<String>,
    val isPlaceholderSample: Boolean = true
)

sealed interface AiCuratorUiState {
    data object Idle : AiCuratorUiState
    data object Loading : AiCuratorUiState
    data class Error(val message: String) : AiCuratorUiState
}

object MoodCatalog {
    val presets: List<MoodPreset> = listOf(
        MoodPreset(
            id = "unwind",
            label = "Relax & Unwind",
            subtitle = "Slow visuals, space & chill vibes",
            samplePrompt = "I had a long day and want something calm, scenic, or ambient to unwind.",
            keywords = listOf("relax", "calm", "unwind", "chill", "ambient", "nature", "space", "peaceful", "slow", "sleep")
        ),
        MoodPreset(
            id = "news",
            label = "Stay Informed",
            subtitle = "Live world headlines & analysis",
            samplePrompt = "What live international news or business coverage is on right now?",
            keywords = listOf("news", "world", "breaking", "headline", "politics", "business", "finance", "debate", "global")
        ),
        MoodPreset(
            id = "adrenaline",
            label = "High Energy",
            subtitle = "Extreme sports, racing & action",
            samplePrompt = "Give me something exciting with sports, action, or adrenaline to watch with friends.",
            keywords = listOf("sport", "action", "adrenaline", "exciting", "energetic", "extreme", "race", "friends", "live")
        ),
        MoodPreset(
            id = "cinema",
            label = "Movie Night",
            subtitle = "Sci-fi, fantasy & indie films",
            samplePrompt = "I'm in the mood for a movie—sci-fi, fantasy, or a compelling story.",
            keywords = listOf("movie", "film", "cinema", "sci-fi", "fantasy", "indie", "thriller", "story", "night")
        ),
        MoodPreset(
            id = "curious",
            label = "Learn Something",
            subtitle = "Science, space & documentaries",
            samplePrompt = "Show me something fascinating about space, science, tech, or global culture.",
            keywords = listOf("science", "space", "nasa", "documentary", "learn", "curious", "tech", "culture", "japan", "design")
        ),
        MoodPreset(
            id = "feelgood",
            label = "Feel-Good & Fun",
            subtitle = "Comedy, animation & cozy picks",
            samplePrompt = "I want something lighthearted, funny, or cozy for the whole family.",
            keywords = listOf("fun", "comedy", "funny", "family", "kids", "feel-good", "cozy", "happy", "lighthearted", "animation")
        )
    )
}
