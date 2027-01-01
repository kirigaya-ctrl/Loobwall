package com.example.ui

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.data.ActiveWallpaperConfig
import com.example.data.AiCreationLog
import com.example.data.AiMode
import com.example.data.GeminiStudioRepository
import com.example.data.GenAspectRatio
import com.example.data.GenImageSize
import com.example.data.LoopWallRepository
import com.example.data.MediaAnalysisResult
import com.example.data.MotionCanvasRecipe
import com.example.data.PowerMode
import com.example.data.ScaleMode
import com.example.data.StorageMode
import com.example.data.UiState
import com.example.data.UserProfile
import com.example.data.WallpaperConfigStore
import com.example.data.WallpaperPreset
import com.example.data.WallpaperSourceType
import com.example.wallpaper.VideoLiveWallpaperService
import com.example.wallpaper.VideoMetadataHelper
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val TAG = "LoopWallVM"
private const val STOP_TIMEOUT_MS = 5_000L

class LoopWallViewModel(
    private val repository: LoopWallRepository,
    private val geminiRepo: GeminiStudioRepository,
    private val configStore: WallpaperConfigStore,
    private val currentUserId: String,
    private val currentDisplayName: String
) : ViewModel() {

    private val _activeConfig = MutableStateFlow(ActiveWallpaperConfig())
    val activeConfig: StateFlow<ActiveWallpaperConfig> = _activeConfig.asStateFlow()

    private val _filmstripFrames = MutableStateFlow<List<Bitmap>>(emptyList())
    val filmstripFrames: StateFlow<List<Bitmap>> = _filmstripFrames.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _cacheSizeKb = MutableStateFlow(0L)
    val cacheSizeKb: StateFlow<Long> = _cacheSizeKb.asStateFlow()

    // AI Studio States
    private val _imageGenState = MutableStateFlow<UiState<Bitmap>>(UiState.Idle)
    val imageGenState: StateFlow<UiState<Bitmap>> = _imageGenState.asStateFlow()

    private val _motionCanvasState = MutableStateFlow<UiState<Pair<Bitmap, MotionCanvasRecipe>>>(UiState.Idle)
    val motionCanvasState: StateFlow<UiState<Pair<Bitmap, MotionCanvasRecipe>>> = _motionCanvasState.asStateFlow()

    private val _analysisState = MutableStateFlow<UiState<MediaAnalysisResult>>(UiState.Idle)
    val analysisState: StateFlow<UiState<MediaAnalysisResult>> = _analysisState.asStateFlow()

    private val _coachState = MutableStateFlow<UiState<String>>(UiState.Idle)
    val coachState: StateFlow<UiState<String>> = _coachState.asStateFlow()

    val userProfileState: StateFlow<UiState<UserProfile?>> = repository.observeUserProfile(currentUserId)
        .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = findFirestoreError(error)
            if (fsErr == null && error is CancellationException) throw error
            emit(UiState.Error((fsErr ?: error).message ?: "Failed to load profile"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val presetsState: StateFlow<UiState<List<WallpaperPreset>>> = repository.observePresets(currentUserId)
        .map<List<WallpaperPreset>, UiState<List<WallpaperPreset>>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = findFirestoreError(error)
            if (fsErr == null && error is CancellationException) throw error
            emit(UiState.Error((fsErr ?: error).message ?: "Failed to load presets"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val aiCreationsState: StateFlow<UiState<List<AiCreationLog>>> = repository.observeAiCreations(currentUserId)
        .map<List<AiCreationLog>, UiState<List<AiCreationLog>>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = findFirestoreError(error)
            if (fsErr == null && error is CancellationException) throw error
            emit(UiState.Error((fsErr ?: error).message ?: "Failed to load AI history"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    init {
        viewModelScope.launch {
            repository.ensureUserProfile(currentUserId, currentDisplayName)
        }
        viewModelScope.launch {
            _activeConfig.value = configStore.getCurrentConfig()
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun refreshCacheSize(context: Context) {
        viewModelScope.launch {
            _cacheSizeKb.value = VideoMetadataHelper.getAppStorageCacheKb(context)
        }
    }

    fun clearCache(context: Context) {
        viewModelScope.launch {
            VideoMetadataHelper.clearAppMediaCache(context)
            _cacheSizeKb.value = 0L
            val current = _activeConfig.value
            if (current.storageMode == StorageMode.LIGHT_CACHE || current.sourceType == WallpaperSourceType.AI_CANVAS) {
                val reset = current.copy(
                    sourceType = WallpaperSourceType.AMBIENT_DEFAULT,
                    sourceLabel = "Bioluminescent Silk",
                    videoUri = null,
                    localImagePath = null,
                    storageMode = StorageMode.ZERO_COPY,
                    estimatedSizeKb = 0L,
                    resolutionLabel = "OLED Ambient"
                )
                persistActiveConfig(reset)
            }
            _statusMessage.value = "Media cache cleared — 0 KB used."
        }
    }

    fun onVideoSelected(context: Context, uri: Uri) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                // Attempt persistable read grant when picked via SAF OpenDocument
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                    // Photo Picker URIs may be temporary; still works seamlessly in preview and cache mode
                }

                val info = VideoMetadataHelper.inspectVideo(context, uri, frameCount = 8)
                val current = _activeConfig.value
                val finalUri = if (current.storageMode == StorageMode.LIGHT_CACHE) {
                    val cached = VideoMetadataHelper.copyVideoToLightCache(context, uri, info.displayName)
                    if (cached != null) Uri.fromFile(cached).toString() else uri.toString()
                } else {
                    uri.toString()
                }

                _filmstripFrames.value = info.filmstripFrames
                val defaultEnd = minOf(info.durationMs, 10_000L).coerceAtLeast(500L)
                val updated = current.copy(
                    sourceType = WallpaperSourceType.VIDEO_URI,
                    sourceLabel = info.displayName,
                    videoUri = finalUri,
                    localImagePath = null,
                    trimStartMs = 0L,
                    trimEndMs = defaultEnd,
                    durationMs = info.durationMs,
                    estimatedSizeKb = if (current.storageMode == StorageMode.ZERO_COPY) 0L else info.fileSizeKb,
                    resolutionLabel = info.resolutionLabel
                )
                persistActiveConfig(updated)
                _cacheSizeKb.value = VideoMetadataHelper.getAppStorageCacheKb(context)
                _statusMessage.value = "Loaded ${info.displayName} (${info.resolutionLabel})"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed loading selected video", e)
                _statusMessage.value = "Could not inspect video: ${e.localizedMessage}"
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun switchToAmbientDefault() {
        viewModelScope.launch {
            _filmstripFrames.value = emptyList()
            persistActiveConfig(
                ActiveWallpaperConfig(
                    sourceType = WallpaperSourceType.AMBIENT_DEFAULT,
                    sourceLabel = "Bioluminescent Silk",
                    fpsCap = _activeConfig.value.fpsCap,
                    pauseOnBatterySaver = _activeConfig.value.pauseOnBatterySaver,
                    muted = _activeConfig.value.muted,
                    scaleMode = _activeConfig.value.scaleMode,
                    loopEnabled = true
                )
            )
            _statusMessage.value = "Switched to zero-storage ambient loop."
        }
    }

    fun updateTrimRange(startMs: Long, endMs: Long) {
        val current = _activeConfig.value
        val maxDur = current.durationMs.coerceAtLeast(500L)
        val safeStart = startMs.coerceIn(0L, (maxDur - 300L).coerceAtLeast(0L))
        val safeEnd = endMs.coerceIn(safeStart + 300L, maxDur)
        persistActiveConfigAsync(current.copy(trimStartMs = safeStart, trimEndMs = safeEnd))
    }

    fun toggleLoop() {
        val current = _activeConfig.value
        persistActiveConfigAsync(current.copy(loopEnabled = !current.loopEnabled))
    }

    fun toggleMute() {
        val current = _activeConfig.value
        persistActiveConfigAsync(current.copy(muted = !current.muted))
    }

    fun updatePlaybackSpeed(speed: Float) {
        val current = _activeConfig.value
        persistActiveConfigAsync(current.copy(playbackSpeed = speed.coerceIn(0.25f, 2.0f)))
    }

    fun updateScaleMode(mode: ScaleMode) {
        val current = _activeConfig.value
        persistActiveConfigAsync(current.copy(scaleMode = mode))
    }

    fun updateFpsCap(fps: Int) {
        val current = _activeConfig.value
        val safeFps = if (fps in listOf(15, 24, 30, 60)) fps else 24
        persistActiveConfigAsync(current.copy(fpsCap = safeFps))
    }

    fun updateStorageMode(mode: StorageMode) {
        val current = _activeConfig.value
        val estSize = if (mode == StorageMode.ZERO_COPY) 0L else current.estimatedSizeKb
        persistActiveConfigAsync(current.copy(storageMode = mode, estimatedSizeKb = estSize))
    }

    fun updatePauseOnBatterySaver(enabled: Boolean) {
        val current = _activeConfig.value
        persistActiveConfigAsync(current.copy(pauseOnBatterySaver = enabled))
    }

    fun applyPowerMode(mode: PowerMode, autoPause: Boolean, defaultMuted: Boolean) {
        val current = _activeConfig.value
        persistActiveConfigAsync(
            current.copy(
                fpsCap = mode.fpsCap,
                pauseOnBatterySaver = autoPause,
                muted = defaultMuted
            )
        )
        viewModelScope.launch {
            val result = repository.updatePowerPreferences(currentUserId, mode, autoPause, defaultMuted)
            if (result.isSuccess) {
                _statusMessage.value = "${mode.label} profile synced."
            } else {
                _statusMessage.value = "Saved locally. Cloud sync failed."
            }
        }
    }

    fun launchSystemWallpaperPicker(context: Context) {
        viewModelScope.launch {
            configStore.saveConfig(_activeConfig.value)
            try {
                val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                    putExtra(
                        WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                        ComponentName(context, VideoLiveWallpaperService::class.java)
                    )
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (e: Exception) {
                Log.w(TAG, "Direct live wallpaper chooser unavailable; falling back", e)
                try {
                    val fallback = Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(fallback)
                } catch (_: Exception) {
                    _statusMessage.value = "Open device Wallpaper settings and select LoopWall."
                }
            }
        }
    }

    fun saveCurrentPreset(name: String) {
        viewModelScope.launch {
            val cfg = _activeConfig.value
            val preset = WallpaperPreset(
                name = name.trim().ifBlank { cfg.sourceLabel.take(32) },
                sourceLabel = cfg.sourceLabel,
                videoUri = cfg.videoUri,
                sourceType = cfg.sourceType.name,
                trimStartMs = cfg.trimStartMs,
                trimEndMs = cfg.trimEndMs,
                durationMs = cfg.durationMs,
                loopEnabled = cfg.loopEnabled,
                playbackSpeed = cfg.playbackSpeed.toDouble(),
                muted = cfg.muted,
                scaleMode = cfg.scaleMode.name,
                pauseOnBatterySaver = cfg.pauseOnBatterySaver,
                fpsCap = cfg.fpsCap.toLong(),
                storageMode = cfg.storageMode.name,
                estimatedSizeKb = cfg.estimatedSizeKb,
                aiMood = cfg.aiMood,
                aiPaletteHex = cfg.aiPaletteHex,
                activeFlag = true
            )
            val result = repository.savePreset(currentUserId, preset)
            _statusMessage.value = if (result.isSuccess) {
                "Preset \"${preset.name}\" saved to cloud."
            } else {
                result.exceptionOrNull()?.localizedMessage ?: "Failed to save preset."
            }
        }
    }

    fun activatePreset(preset: WallpaperPreset, allPresets: List<WallpaperPreset>) {
        viewModelScope.launch {
            val cfg = ActiveWallpaperConfig(
                sourceType = WallpaperSourceType.fromRaw(preset.sourceType),
                sourceLabel = preset.sourceLabel,
                videoUri = preset.videoUri,
                trimStartMs = preset.trimStartMs,
                trimEndMs = preset.trimEndMs,
                durationMs = preset.durationMs,
                loopEnabled = preset.loopEnabled,
                playbackSpeed = preset.playbackSpeed.toFloat(),
                muted = preset.muted,
                scaleMode = ScaleMode.fromRaw(preset.scaleMode),
                pauseOnBatterySaver = preset.pauseOnBatterySaver,
                fpsCap = preset.fpsCap.toInt(),
                storageMode = StorageMode.fromRaw(preset.storageMode),
                estimatedSizeKb = preset.estimatedSizeKb,
                resolutionLabel = if (preset.sourceType == WallpaperSourceType.VIDEO_URI.name) "Synced Video" else "OLED Ambient",
                aiMood = preset.aiMood,
                aiPaletteHex = preset.aiPaletteHex
            )
            persistActiveConfig(cfg)
            val ids = allPresets.map { it.id }.filter { it.isNotBlank() }
            if (preset.id.isNotBlank() && ids.isNotEmpty()) {
                repository.markPresetActive(currentUserId, preset.id, ids)
            }
            _statusMessage.value = "Loaded \"${preset.name}\" into Studio."
        }
    }

    fun deletePreset(presetId: String) {
        viewModelScope.launch {
            val result = repository.deletePreset(currentUserId, presetId)
            if (result.isFailure) {
                _statusMessage.value = result.exceptionOrNull()?.localizedMessage ?: "Failed to delete preset."
            } else {
                _statusMessage.value = "Preset removed."
            }
        }
    }

    // --- Firebase AI Logic (Gemini) Operations ---

    fun generateWallpaperImage(
        prompt: String,
        aspectRatio: GenAspectRatio,
        imageSize: GenImageSize
    ) {
        if (prompt.isBlank()) {
            _imageGenState.value = UiState.Error("Enter a wallpaper prompt first.")
            return
        }
        viewModelScope.launch {
            _imageGenState.value = UiState.Loading
            try {
                val bitmap = geminiRepo.generateWallpaperImage(prompt.trim(), aspectRatio, imageSize)
                _imageGenState.value = UiState.Success(bitmap)
                repository.logAiCreation(
                    currentUserId,
                    AiCreationLog(
                        title = prompt.trim().take(48),
                        mode = AiMode.IMAGE_GEN.name,
                        prompt = prompt.trim(),
                        aspectRatio = aspectRatio.label,
                        imageSize = imageSize.label,
                        summary = "Generated ${imageSize.label} (${aspectRatio.label}) wallpaper image."
                    )
                )
            } catch (e: TimeoutCancellationException) {
                _imageGenState.value = UiState.Error("Image generation timed out after 60s. Please retry.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image generation failed", e)
                _imageGenState.value = UiState.Error(e.localizedMessage ?: "Image generation failed.")
            }
        }
    }

    fun generateMotionCanvas(
        prompt: String,
        aspectRatio: GenAspectRatio,
        referenceBitmap: Bitmap?
    ) {
        if (prompt.isBlank()) {
            _motionCanvasState.value = UiState.Error("Describe the ambient motion you want.")
            return
        }
        viewModelScope.launch {
            _motionCanvasState.value = UiState.Loading
            try {
                val visualPrompt = "Clean dark OLED cinematic wallpaper scene, seamless composition, $prompt"
                val keyframe = geminiRepo.generateWallpaperImage(
                    prompt = visualPrompt,
                    aspectRatio = aspectRatio,
                    imageSize = GenImageSize.S_1K,
                    referenceBitmap = referenceBitmap
                )
                val recipe = geminiRepo.generateMotionCanvasRecipe(prompt.trim(), keyframe)
                _motionCanvasState.value = UiState.Success(keyframe to recipe)
                repository.logAiCreation(
                    currentUserId,
                    AiCreationLog(
                        title = recipe.title,
                        mode = AiMode.MOTION_CANVAS.name,
                        prompt = prompt.trim(),
                        aspectRatio = aspectRatio.label,
                        imageSize = "1K",
                        summary = recipe.summary,
                        paletteHex = recipe.paletteHex.joinToString(",")
                    )
                )
            } catch (e: TimeoutCancellationException) {
                _motionCanvasState.value = UiState.Error("AI Canvas generation timed out. Please retry.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Motion canvas failed", e)
                _motionCanvasState.value = UiState.Error(e.localizedMessage ?: "AI Canvas generation failed.")
            }
        }
    }

    fun applyGeneratedBitmapAsCanvas(
        context: Context,
        bitmap: Bitmap,
        title: String,
        recipe: MotionCanvasRecipe? = null
    ) {
        viewModelScope.launch {
            val saved = VideoMetadataHelper.saveBitmapToCanvasCache(context, bitmap, "ai_wall")
            if (saved == null) {
                _statusMessage.value = "Failed saving generated wallpaper locally."
                return@launch
            }
            val sizeKb = (saved.length() / 1024L).coerceAtLeast(1L)
            val updated = _activeConfig.value.copy(
                sourceType = WallpaperSourceType.AI_CANVAS,
                sourceLabel = title.take(60),
                videoUri = null,
                localImagePath = saved.absolutePath,
                playbackSpeed = recipe?.speedMultiplier ?: 0.7f,
                aiMotionZoom = recipe?.zoomIntensity ?: 0.06f,
                aiMotionDriftX = recipe?.driftX ?: 0.02f,
                aiMotionDriftY = recipe?.driftY ?: 0.015f,
                aiMood = recipe?.mood ?: "AI Generated",
                aiPaletteHex = recipe?.paletteHex?.joinToString(","),
                estimatedSizeKb = sizeKb,
                resolutionLabel = "${bitmap.width}×${bitmap.height} AI"
            )
            persistActiveConfig(updated)
            _cacheSizeKb.value = VideoMetadataHelper.getAppStorageCacheKb(context)
            _statusMessage.value = "Applied \"$title\" (${VideoMetadataHelper.formatSize(sizeKb)}) as live canvas."
        }
    }

    fun analyzeActiveVideo(context: Context, note: String) {
        val cfg = _activeConfig.value
        val uriString = cfg.videoUri
        if (cfg.sourceType != WallpaperSourceType.VIDEO_URI || uriString.isNullOrBlank()) {
            _analysisState.value = UiState.Error("Select a video in Studio first, or pick an image below.")
            return
        }
        viewModelScope.launch {
            _analysisState.value = UiState.Loading
            try {
                val frames = VideoMetadataHelper.extractAnalysisFrames(
                    context = context,
                    uri = Uri.parse(uriString),
                    trimStartMs = cfg.trimStartMs,
                    trimEndMs = cfg.trimEndMs,
                    maxFrames = 3
                )
                if (frames.isEmpty()) {
                    _analysisState.value = UiState.Error("Could not extract frames from the selected video.")
                    return@launch
                }
                val result = geminiRepo.analyzeMediaFrames(
                    frames = frames,
                    userNote = note.ifBlank { "Find the best smooth, low-battery loop window." },
                    durationMs = cfg.durationMs,
                    isVideo = true
                )
                frames.forEach { if (!it.isRecycled) it.recycle() }
                _analysisState.value = UiState.Success(result)
                repository.logAiCreation(
                    currentUserId,
                    AiCreationLog(
                        title = result.title,
                        mode = AiMode.VIDEO_ANALYSIS.name,
                        prompt = note.ifBlank { "Video loop & OLED battery analysis" },
                        summary = result.summary,
                        recommendedLoopStartMs = result.recommendedLoopStartMs,
                        recommendedLoopEndMs = result.recommendedLoopEndMs,
                        paletteHex = result.paletteHex.joinToString(",")
                    )
                )
            } catch (e: TimeoutCancellationException) {
                _analysisState.value = UiState.Error("Analysis timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Video analysis failed", e)
                _analysisState.value = UiState.Error(e.localizedMessage ?: "Video analysis failed.")
            }
        }
    }

    fun analyzePickedImage(context: Context, uri: Uri, note: String) {
        viewModelScope.launch {
            _analysisState.value = UiState.Loading
            try {
                val bitmap = VideoMetadataHelper.loadDownscaledImage(context, uri, maxDim = 896)
                    ?: run {
                        _analysisState.value = UiState.Error("Could not decode the selected image.")
                        return@launch
                    }
                val result = geminiRepo.analyzeMediaFrames(
                    frames = listOf(bitmap),
                    userNote = note.ifBlank { "Analyze OLED battery efficiency and color mood." },
                    durationMs = 8000L,
                    isVideo = false
                )
                if (!bitmap.isRecycled) bitmap.recycle()
                _analysisState.value = UiState.Success(result)
                repository.logAiCreation(
                    currentUserId,
                    AiCreationLog(
                        title = result.title,
                        mode = AiMode.IMAGE_ANALYSIS.name,
                        prompt = note.ifBlank { "Image OLED battery & mood analysis" },
                        summary = result.summary,
                        paletteHex = result.paletteHex.joinToString(",")
                    )
                )
            } catch (e: TimeoutCancellationException) {
                _analysisState.value = UiState.Error("Image analysis timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image analysis failed", e)
                _analysisState.value = UiState.Error(e.localizedMessage ?: "Image analysis failed.")
            }
        }
    }

    fun askCoach(prompt: String, useDeepThink: Boolean) {
        if (prompt.isBlank()) {
            _coachState.value = UiState.Error("Ask a question about looping, trimming, or battery life.")
            return
        }
        viewModelScope.launch {
            _coachState.value = UiState.Loading
            try {
                var finalAnswer = ""
                val flow = if (useDeepThink) {
                    geminiRepo.streamDeepThink(prompt.trim())
                } else {
                    geminiRepo.streamQuickTip(prompt.trim())
                }
                flow.collect { text ->
                    finalAnswer = text
                    _coachState.value = UiState.Streaming(text)
                }
                if (finalAnswer.isNotBlank()) {
                    _coachState.value = UiState.Success(finalAnswer)
                    repository.logAiCreation(
                        currentUserId,
                        AiCreationLog(
                            title = prompt.trim().take(48),
                            mode = if (useDeepThink) AiMode.DEEP_THINK.name else AiMode.QUICK_TIP.name,
                            prompt = prompt.trim(),
                            summary = finalAnswer.take(300)
                        )
                    )
                } else {
                    _coachState.value = UiState.Error("Empty response received from Gemini.")
                }
            } catch (e: TimeoutCancellationException) {
                _coachState.value = UiState.Error("Request timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Coach call failed", e)
                _coachState.value = UiState.Error(e.localizedMessage ?: "AI Coach failed.")
            }
        }
    }

    fun deleteAiCreation(creationId: String) {
        viewModelScope.launch {
            repository.deleteAiCreation(currentUserId, creationId)
        }
    }

    private fun persistActiveConfigAsync(config: ActiveWallpaperConfig) {
        _activeConfig.value = config
        viewModelScope.launch {
            configStore.saveConfig(config)
        }
    }

    private suspend fun persistActiveConfig(config: ActiveWallpaperConfig) {
        _activeConfig.value = config
        configStore.saveConfig(config)
    }

    private fun findFirestoreError(error: Throwable): FirebaseFirestoreException? =
        generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()

    companion object {
        fun provideFactory(
            context: Context,
            userId: String,
            displayName: String
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContext = context.applicationContext
                val databaseId = appContext.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                LoopWallViewModel(
                    repository = LoopWallRepository(db),
                    geminiRepo = GeminiStudioRepository(),
                    configStore = WallpaperConfigStore(appContext),
                    currentUserId = userId,
                    currentDisplayName = displayName
                )
            }
        }
    }
}
