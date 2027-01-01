package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.loopWallDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "loopwall_wallpaper_config"
)

class WallpaperConfigStore(private val context: Context) {

    private object Keys {
        val SOURCE_TYPE = stringPreferencesKey("source_type")
        val SOURCE_LABEL = stringPreferencesKey("source_label")
        val VIDEO_URI = stringPreferencesKey("video_uri")
        val LOCAL_IMAGE_PATH = stringPreferencesKey("local_image_path")
        val TRIM_START_MS = longPreferencesKey("trim_start_ms")
        val TRIM_END_MS = longPreferencesKey("trim_end_ms")
        val DURATION_MS = longPreferencesKey("duration_ms")
        val LOOP_ENABLED = booleanPreferencesKey("loop_enabled")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val MUTED = booleanPreferencesKey("muted")
        val SCALE_MODE = stringPreferencesKey("scale_mode")
        val PAUSE_ON_BATTERY_SAVER = booleanPreferencesKey("pause_on_battery_saver")
        val FPS_CAP = intPreferencesKey("fps_cap")
        val STORAGE_MODE = stringPreferencesKey("storage_mode")
        val ESTIMATED_SIZE_KB = longPreferencesKey("estimated_size_kb")
        val RESOLUTION_LABEL = stringPreferencesKey("resolution_label")
        val AI_MOTION_ZOOM = floatPreferencesKey("ai_motion_zoom")
        val AI_MOTION_DRIFT_X = floatPreferencesKey("ai_motion_drift_x")
        val AI_MOTION_DRIFT_Y = floatPreferencesKey("ai_motion_drift_y")
        val AI_MOOD = stringPreferencesKey("ai_mood")
        val AI_PALETTE_HEX = stringPreferencesKey("ai_palette_hex")
    }

    val configFlow: Flow<ActiveWallpaperConfig> = context.loopWallDataStore.data.map { prefs ->
        ActiveWallpaperConfig(
            sourceType = WallpaperSourceType.fromRaw(prefs[Keys.SOURCE_TYPE]),
            sourceLabel = prefs[Keys.SOURCE_LABEL] ?: "Bioluminescent Silk",
            videoUri = prefs[Keys.VIDEO_URI]?.takeIf { it.isNotBlank() },
            localImagePath = prefs[Keys.LOCAL_IMAGE_PATH]?.takeIf { it.isNotBlank() },
            trimStartMs = (prefs[Keys.TRIM_START_MS] ?: 0L).coerceAtLeast(0L),
            trimEndMs = (prefs[Keys.TRIM_END_MS] ?: 8000L).coerceAtLeast(0L),
            durationMs = (prefs[Keys.DURATION_MS] ?: 8000L).coerceAtLeast(0L),
            loopEnabled = prefs[Keys.LOOP_ENABLED] ?: true,
            playbackSpeed = (prefs[Keys.PLAYBACK_SPEED] ?: 1.0f).coerceIn(0.25f, 2.0f),
            muted = prefs[Keys.MUTED] ?: true,
            scaleMode = ScaleMode.fromRaw(prefs[Keys.SCALE_MODE]),
            pauseOnBatterySaver = prefs[Keys.PAUSE_ON_BATTERY_SAVER] ?: true,
            fpsCap = (prefs[Keys.FPS_CAP] ?: 24).let { if (it in listOf(15, 24, 30, 60)) it else 24 },
            storageMode = StorageMode.fromRaw(prefs[Keys.STORAGE_MODE]),
            estimatedSizeKb = (prefs[Keys.ESTIMATED_SIZE_KB] ?: 0L).coerceAtLeast(0L),
            resolutionLabel = prefs[Keys.RESOLUTION_LABEL] ?: "OLED Ambient",
            aiMotionZoom = (prefs[Keys.AI_MOTION_ZOOM] ?: 0.06f).coerceIn(0f, 0.25f),
            aiMotionDriftX = (prefs[Keys.AI_MOTION_DRIFT_X] ?: 0.025f).coerceIn(-0.12f, 0.12f),
            aiMotionDriftY = (prefs[Keys.AI_MOTION_DRIFT_Y] ?: 0.015f).coerceIn(-0.12f, 0.12f),
            aiMood = prefs[Keys.AI_MOOD]?.takeIf { it.isNotBlank() },
            aiPaletteHex = prefs[Keys.AI_PALETTE_HEX]?.takeIf { it.isNotBlank() }
        )
    }

    suspend fun saveConfig(config: ActiveWallpaperConfig) {
        context.loopWallDataStore.edit { prefs ->
            prefs[Keys.SOURCE_TYPE] = config.sourceType.name
            prefs[Keys.SOURCE_LABEL] = config.sourceLabel.take(120)
            if (!config.videoUri.isNullOrBlank()) {
                prefs[Keys.VIDEO_URI] = config.videoUri.take(1024)
            } else {
                prefs.remove(Keys.VIDEO_URI)
            }
            if (!config.localImagePath.isNullOrBlank()) {
                prefs[Keys.LOCAL_IMAGE_PATH] = config.localImagePath
            } else {
                prefs.remove(Keys.LOCAL_IMAGE_PATH)
            }
            prefs[Keys.TRIM_START_MS] = config.trimStartMs.coerceAtLeast(0L)
            prefs[Keys.TRIM_END_MS] = config.trimEndMs.coerceAtLeast(config.trimStartMs)
            prefs[Keys.DURATION_MS] = config.durationMs.coerceAtLeast(0L)
            prefs[Keys.LOOP_ENABLED] = config.loopEnabled
            prefs[Keys.PLAYBACK_SPEED] = config.playbackSpeed.coerceIn(0.25f, 2.0f)
            prefs[Keys.MUTED] = config.muted
            prefs[Keys.SCALE_MODE] = config.scaleMode.name
            prefs[Keys.PAUSE_ON_BATTERY_SAVER] = config.pauseOnBatterySaver
            prefs[Keys.FPS_CAP] = config.fpsCap.let { if (it in listOf(15, 24, 30, 60)) it else 24 }
            prefs[Keys.STORAGE_MODE] = config.storageMode.name
            prefs[Keys.ESTIMATED_SIZE_KB] = config.estimatedSizeKb.coerceAtLeast(0L)
            prefs[Keys.RESOLUTION_LABEL] = config.resolutionLabel
            prefs[Keys.AI_MOTION_ZOOM] = config.aiMotionZoom.coerceIn(0f, 0.25f)
            prefs[Keys.AI_MOTION_DRIFT_X] = config.aiMotionDriftX.coerceIn(-0.12f, 0.12f)
            prefs[Keys.AI_MOTION_DRIFT_Y] = config.aiMotionDriftY.coerceIn(-0.12f, 0.12f)
            if (!config.aiMood.isNullOrBlank()) prefs[Keys.AI_MOOD] = config.aiMood.take(60)
            else prefs.remove(Keys.AI_MOOD)
            if (!config.aiPaletteHex.isNullOrBlank()) prefs[Keys.AI_PALETTE_HEX] = config.aiPaletteHex.take(64)
            else prefs.remove(Keys.AI_PALETTE_HEX)
        }
    }

    suspend fun getCurrentConfig(): ActiveWallpaperConfig = configFlow.first()
}
