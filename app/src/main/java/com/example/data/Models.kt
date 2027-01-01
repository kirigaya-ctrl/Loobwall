package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Idle : UiState<Nothing>
    data object Loading : UiState<Nothing>
    data class Streaming(val text: String) : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class PowerMode(val label: String, val fpsCap: Int, val description: String) {
    ULTRA_ECO("Ultra Eco", 15, "Lowest battery & RAM"),
    BALANCED("Balanced", 24, "Cinematic smooth & lean"),
    SMOOTH("Smooth", 30, "Crisp 30 FPS playback");

    companion object {
        fun fromRaw(raw: String?): PowerMode =
            entries.firstOrNull { it.name == raw } ?: BALANCED
    }
}

enum class WallpaperSourceType(val label: String) {
    VIDEO_URI("Video File"),
    AMBIENT_DEFAULT("Ambient Loop"),
    AI_CANVAS("AI Canvas");

    companion object {
        fun fromRaw(raw: String?): WallpaperSourceType =
            entries.firstOrNull { it.name == raw } ?: AMBIENT_DEFAULT
    }
}

enum class ScaleMode(val label: String) {
    CROP_FILL("Fill"),
    FIT_CENTER("Fit"),
    STRETCH("Stretch");

    companion object {
        fun fromRaw(raw: String?): ScaleMode =
            entries.firstOrNull { it.name == raw } ?: CROP_FILL
    }
}

enum class StorageMode(val label: String, val subtitle: String) {
    ZERO_COPY("Zero-Copy", "Reads URI directly · 0 KB added"),
    LIGHT_CACHE("Light Cache", "Copies locally for offline reliability");

    companion object {
        fun fromRaw(raw: String?): StorageMode =
            entries.firstOrNull { it.name == raw } ?: ZERO_COPY
    }
}

enum class AiMode(val label: String) {
    IMAGE_GEN("Image Gen"),
    MOTION_CANVAS("AI Canvas"),
    VIDEO_ANALYSIS("Video Analysis"),
    IMAGE_ANALYSIS("Image Analysis"),
    QUICK_TIP("Quick Tip"),
    DEEP_THINK("Deep Think");

    companion object {
        fun fromRaw(raw: String?): AiMode =
            entries.firstOrNull { it.name == raw } ?: QUICK_TIP
    }
}

enum class GenAspectRatio(val label: String, val ratioValue: Float) {
    R_1_1("1:1", 1f),
    R_2_3("2:3", 2f / 3f),
    R_3_2("3:2", 3f / 2f),
    R_3_4("3:4", 3f / 4f),
    R_4_3("4:3", 4f / 3f),
    R_9_16("9:16", 9f / 16f),
    R_16_9("16:9", 16f / 9f),
    R_21_9("21:9", 21f / 9f)
}

enum class GenImageSize(val label: String, val description: String) {
    S_1K("1K", "1024px · Lean"),
    S_2K("2K", "2048px · Sharp"),
    S_4K("4K", "4096px · Ultra")
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val preferredPowerMode: String = PowerMode.BALANCED.name,
    val autoPauseOnBatterySaver: Boolean = true,
    val defaultMuted: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class WallpaperPreset(
    @DocumentId val id: String = "",
    val name: String = "",
    val sourceLabel: String = "",
    val videoUri: String? = null,
    val sourceType: String = WallpaperSourceType.AMBIENT_DEFAULT.name,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 6000L,
    val durationMs: Long = 6000L,
    val loopEnabled: Boolean = true,
    val playbackSpeed: Double = 1.0,
    val muted: Boolean = true,
    val scaleMode: String = ScaleMode.CROP_FILL.name,
    val pauseOnBatterySaver: Boolean = true,
    val fpsCap: Long = 24L,
    val storageMode: String = StorageMode.ZERO_COPY.name,
    val estimatedSizeKb: Long = 0L,
    val aiMood: String? = null,
    val aiPaletteHex: String? = null,
    val activeFlag: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AiCreationLog(
    @DocumentId val id: String = "",
    val title: String = "",
    val mode: String = AiMode.QUICK_TIP.name,
    val prompt: String = "",
    val aspectRatio: String? = null,
    val imageSize: String? = null,
    val summary: String = "",
    val recommendedLoopStartMs: Long? = null,
    val recommendedLoopEndMs: Long? = null,
    val paletteHex: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class MediaAnalysisResult(
    val title: String,
    val mood: String,
    val oledEfficiencyScore: Int,
    val summary: String,
    val recommendedLoopStartMs: Long,
    val recommendedLoopEndMs: Long,
    val paletteHex: List<String>,
    val tips: List<String>
)

data class MotionCanvasRecipe(
    val title: String,
    val mood: String,
    val speedMultiplier: Float,
    val zoomIntensity: Float,
    val driftX: Float,
    val driftY: Float,
    val paletteHex: List<String>,
    val summary: String
)

data class ActiveWallpaperConfig(
    val sourceType: WallpaperSourceType = WallpaperSourceType.AMBIENT_DEFAULT,
    val sourceLabel: String = "Bioluminescent Silk",
    val videoUri: String? = null,
    val localImagePath: String? = null,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 8000L,
    val durationMs: Long = 8000L,
    val loopEnabled: Boolean = true,
    val playbackSpeed: Float = 1.0f,
    val muted: Boolean = true,
    val scaleMode: ScaleMode = ScaleMode.CROP_FILL,
    val pauseOnBatterySaver: Boolean = true,
    val fpsCap: Int = 24,
    val storageMode: StorageMode = StorageMode.ZERO_COPY,
    val estimatedSizeKb: Long = 0L,
    val resolutionLabel: String = "OLED Ambient",
    val aiMotionZoom: Float = 0.06f,
    val aiMotionDriftX: Float = 0.025f,
    val aiMotionDriftY: Float = 0.015f,
    val aiMood: String? = "Calm Bioluminescent",
    val aiPaletteHex: String? = "#38F2C6,#4A5DF5"
)
