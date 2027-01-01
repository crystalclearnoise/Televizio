package com.example.di

import android.content.Context
import coil.Coil
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.data.ai.AiRecommendationRepository
import com.example.data.ai.FirebaseAiRecommendationRepository
import com.example.data.local.LumaDatabase
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.TvRepository
import com.example.player.LiveTvPlayerController
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class AppContainer private constructor(context: Context) {
    private val appContext = context.applicationContext

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val database: LumaDatabase = LumaDatabase.getInstance(appContext)

    val preferencesRepository: UserPreferencesRepository = UserPreferencesRepository(appContext)

    val tvRepository: TvRepository = TvRepository(
        playlistDao = database.playlistDao(),
        channelDao = database.channelDao(),
        epgProgramDao = database.epgProgramDao(),
        reminderDao = database.reminderDao(),
        syncRecordDao = database.syncRecordDao(),
        preferencesRepository = preferencesRepository,
        okHttpClient = okHttpClient
    )

    val aiRecommendationRepository: AiRecommendationRepository = FirebaseAiRecommendationRepository()

    init {
        // Configure a lean, Google TV-friendly Coil ImageLoader (10% heap cap, hardware + optional RGB_565)
        val imageLoader = ImageLoader.Builder(appContext)
            .okHttpClient(okHttpClient)
            .memoryCache {
                MemoryCache.Builder(appContext)
                    .maxSizePercent(0.10)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(appContext.cacheDir, "channel_logos"))
                    .maxSizeBytes(16L * 1024L * 1024L)
                    .build()
            }
            .allowRgb565(true)
            .allowHardware(true)
            .crossfade(false)
            .respectCacheHeaders(false)
            .build()
        Coil.setImageLoader(imageLoader)
    }

    fun createPlayerController(): LiveTvPlayerController = LiveTvPlayerController(
        context = appContext,
        okHttpClient = okHttpClient
    )

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        fun getInstance(context: Context): AppContainer {
            return instance ?: synchronized(this) {
                instance ?: AppContainer(context.applicationContext).also { instance = it }
            }
        }
    }
}
