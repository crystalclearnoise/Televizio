package com.example.data.ai

import com.example.data.local.ChannelEntity
import com.example.data.local.EpgProgramEntity

/**
 * Single AI recommendation boundary for Televizio.
 * Backed by [FirebaseAiRecommendationRepository] using Firebase AI Logic (Gemini)
 * with Firebase App Check attestation.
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
