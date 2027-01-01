package com.example.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.SurfaceHolder
import com.example.R
import com.example.data.ActiveWallpaperConfig
import com.example.data.ScaleMode
import com.example.data.WallpaperConfigStore
import com.example.data.WallpaperSourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

private const val TAG = "LoopWallService"

/**
 * Battery-smart, zero-permission live wallpaper service.
 * - Uses hardware-decoded MediaPlayer directly on SurfaceHolder (minimal RAM).
 * - Immediately pauses playback & stops loop timers when hidden or in Battery Saver.
 * - Supports precision trim-window looping and lightweight FPS-capped Ambient/AI Canvas mode.
 */
class VideoLiveWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = LoopWallEngine()

    inner class LoopWallEngine : Engine() {
        private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val mainHandler = Handler(Looper.getMainLooper())
        private val configStore by lazy { WallpaperConfigStore(applicationContext) }
        private val powerManager by lazy {
            applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        }

        private var currentConfig = ActiveWallpaperConfig()
        private var mediaPlayer: MediaPlayer? = null
        private var isSurfaceReady = false
        private var isVisibleToUser = false
        private var activeSourceKey: String = ""

        // Canvas mode state (used for AMBIENT_DEFAULT / AI_CANVAS or fallback)
        private var canvasBitmap: Bitmap? = null
        private var canvasBitmapKey: String = ""
        private val canvasPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        private val drawMatrix = Matrix()
        private var animationStartMs = System.currentTimeMillis()

        private val trimLoopRunnable = object : Runnable {
            override fun run() {
                val player = mediaPlayer ?: return
                if (!isVisibleToUser || shouldPauseForBattery()) return
                try {
                    if (player.isPlaying) {
                        val pos = player.currentPosition.toLong()
                        val start = currentConfig.trimStartMs.coerceAtLeast(0L)
                        val end = currentConfig.trimEndMs.let {
                            if (it > start + 200L) it else currentConfig.durationMs
                        }
                        if (end > start + 200L && pos >= end) {
                            if (currentConfig.loopEnabled) {
                                player.seekTo(start.toInt())
                            } else {
                                player.pause()
                                return
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Trim check skipped", e)
                }
                mainHandler.postDelayed(this, 80L)
            }
        }

        private val canvasFrameRunnable = object : Runnable {
            override fun run() {
                if (!isVisibleToUser || !isSurfaceReady) return
                if (currentConfig.sourceType == WallpaperSourceType.VIDEO_URI && mediaPlayer != null) return
                drawAmbientCanvasFrame()
                if (!shouldPauseForBattery()) {
                    val fps = currentConfig.fpsCap.coerceIn(15, 30)
                    mainHandler.postDelayed(this, (1000L / fps).coerceAtLeast(33L))
                }
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            setTouchEventsEnabled(false)
            engineScope.launch {
                configStore.configFlow.collectLatest { newConfig ->
                    val sourceChanged = buildSourceKey(newConfig) != activeSourceKey
                    val prevMuted = currentConfig.muted
                    val prevSpeed = currentConfig.playbackSpeed
                    val prevScale = currentConfig.scaleMode
                    currentConfig = newConfig

                    if (!isSurfaceReady) return@collectLatest

                    when (newConfig.sourceType) {
                        WallpaperSourceType.VIDEO_URI -> {
                            if (sourceChanged || mediaPlayer == null) {
                                releasePlayer()
                                activeSourceKey = buildSourceKey(newConfig)
                                prepareAndStartVideo(surfaceHolder)
                            } else {
                                applyPlayerVolumeAndSpeed(prevMuted != newConfig.muted, prevSpeed != newConfig.playbackSpeed)
                                if (prevScale != newConfig.scaleMode) {
                                    applyScalingMode()
                                }
                                syncPlaybackWithVisibility()
                            }
                        }

                        WallpaperSourceType.AMBIENT_DEFAULT,
                        WallpaperSourceType.AI_CANVAS -> {
                            releasePlayer()
                            activeSourceKey = buildSourceKey(newConfig)
                            loadCanvasBitmapIfNeeded()
                            restartCanvasLoop()
                        }
                    }
                }
            }
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            isSurfaceReady = true
            activeSourceKey = buildSourceKey(currentConfig)
            if (currentConfig.sourceType == WallpaperSourceType.VIDEO_URI && !currentConfig.videoUri.isNullOrBlank()) {
                prepareAndStartVideo(holder)
            } else {
                loadCanvasBitmapIfNeeded()
                restartCanvasLoop()
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            if (currentConfig.sourceType != WallpaperSourceType.VIDEO_URI || mediaPlayer == null) {
                drawAmbientCanvasFrame()
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            isVisibleToUser = visible
            if (visible) {
                syncPlaybackWithVisibility()
            } else {
                mainHandler.removeCallbacks(trimLoopRunnable)
                mainHandler.removeCallbacks(canvasFrameRunnable)
                try {
                    if (mediaPlayer?.isPlaying == true) {
                        mediaPlayer?.pause()
                    }
                } catch (_: Exception) {
                }
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            isSurfaceReady = false
            isVisibleToUser = false
            mainHandler.removeCallbacks(trimLoopRunnable)
            mainHandler.removeCallbacks(canvasFrameRunnable)
            releasePlayer()
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            mainHandler.removeCallbacksAndMessages(null)
            releasePlayer()
            recycleCanvasBitmap()
            engineScope.cancel()
            super.onDestroy()
        }

        private fun shouldPauseForBattery(): Boolean =
            currentConfig.pauseOnBatterySaver && powerManager.isPowerSaveMode

        private fun buildSourceKey(cfg: ActiveWallpaperConfig): String =
            "${cfg.sourceType.name}|${cfg.videoUri.orEmpty()}|${cfg.localImagePath.orEmpty()}"

        private fun prepareAndStartVideo(holder: SurfaceHolder?) {
            val surfaceHolder = holder ?: return
            val uriString = currentConfig.videoUri ?: run {
                loadCanvasBitmapIfNeeded()
                restartCanvasLoop()
                return
            }

            try {
                val player = MediaPlayer()
                mediaPlayer = player
                player.setSurface(surfaceHolder.surface)
                val uri = Uri.parse(uriString)
                player.setDataSource(applicationContext, uri)
                player.isLooping = false // Controlled by precision trim window handler
                applyScalingMode(player)
                player.setOnPreparedListener { mp ->
                    val vol = if (currentConfig.muted) 0f else 1f
                    mp.setVolume(vol, vol)
                    applySpeed(mp, currentConfig.playbackSpeed)
                    val start = currentConfig.trimStartMs.coerceAtLeast(0L).toInt()
                    if (start > 0) mp.seekTo(start)
                    if (isVisibleToUser && !shouldPauseForBattery()) {
                        mp.start()
                        mainHandler.removeCallbacks(trimLoopRunnable)
                        mainHandler.postDelayed(trimLoopRunnable, 80L)
                    }
                }
                player.setOnCompletionListener { mp ->
                    if (currentConfig.loopEnabled && isVisibleToUser && !shouldPauseForBattery()) {
                        mp.seekTo(currentConfig.trimStartMs.coerceAtLeast(0L).toInt())
                        mp.start()
                    }
                }
                player.setOnErrorListener { _, what, extra ->
                    Log.w(TAG, "MediaPlayer error ($what, $extra); falling back to ambient canvas.")
                    releasePlayer()
                    loadCanvasBitmapIfNeeded()
                    restartCanvasLoop()
                    true
                }
                player.prepareAsync()
            } catch (e: Exception) {
                Log.w(TAG, "Could not prepare video URI $uriString; falling back to ambient canvas", e)
                releasePlayer()
                loadCanvasBitmapIfNeeded()
                restartCanvasLoop()
            }
        }

        private fun applyPlayerVolumeAndSpeed(updateVol: Boolean, updateSpeed: Boolean) {
            val mp = mediaPlayer ?: return
            try {
                if (updateVol) {
                    val vol = if (currentConfig.muted) 0f else 1f
                    mp.setVolume(vol, vol)
                }
                if (updateSpeed) {
                    applySpeed(mp, currentConfig.playbackSpeed)
                }
            } catch (_: Exception) {
            }
        }

        private fun applySpeed(mp: MediaPlayer, speed: Float) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try {
                    val params = mp.playbackParams ?: PlaybackParams()
                    params.speed = speed.coerceIn(0.25f, 2.0f)
                    mp.playbackParams = params
                } catch (e: Exception) {
                    Log.w(TAG, "Playback speed unsupported on device", e)
                }
            }
        }

        private fun applyScalingMode(target: MediaPlayer? = mediaPlayer) {
            val mp = target ?: return
            val mode = when (currentConfig.scaleMode) {
                ScaleMode.CROP_FILL -> MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                ScaleMode.FIT_CENTER,
                ScaleMode.STRETCH -> MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT
            }
            try {
                mp.setVideoScalingMode(mode)
            } catch (_: Exception) {
            }
        }

        private fun syncPlaybackWithVisibility() {
            if (!isVisibleToUser || !isSurfaceReady) return
            if (currentConfig.sourceType == WallpaperSourceType.VIDEO_URI && mediaPlayer != null) {
                mainHandler.removeCallbacks(canvasFrameRunnable)
                val mp = mediaPlayer ?: return
                try {
                    if (shouldPauseForBattery()) {
                        if (mp.isPlaying) mp.pause()
                        mainHandler.removeCallbacks(trimLoopRunnable)
                    } else {
                        if (!mp.isPlaying) mp.start()
                        mainHandler.removeCallbacks(trimLoopRunnable)
                        mainHandler.postDelayed(trimLoopRunnable, 80L)
                    }
                } catch (_: Exception) {
                }
            } else {
                loadCanvasBitmapIfNeeded()
                restartCanvasLoop()
            }
        }

        private fun loadCanvasBitmapIfNeeded() {
            val targetKey = currentConfig.localImagePath ?: "bundled_default"
            if (canvasBitmap != null && !canvasBitmap!!.isRecycled && canvasBitmapKey == targetKey) return
            recycleCanvasBitmap()
            canvasBitmap = try {
                val path = currentConfig.localImagePath
                if (!path.isNullOrBlank()) {
                    BitmapFactory.decodeFile(path)
                } else {
                    BitmapFactory.decodeResource(resources, R.drawable.img_default_wallpaper)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to decode canvas bitmap", e)
                BitmapFactory.decodeResource(resources, R.drawable.img_default_wallpaper)
            }
            canvasBitmapKey = targetKey
        }

        private fun restartCanvasLoop() {
            mainHandler.removeCallbacks(trimLoopRunnable)
            mainHandler.removeCallbacks(canvasFrameRunnable)
            if (isVisibleToUser && isSurfaceReady) {
                drawAmbientCanvasFrame()
                if (!shouldPauseForBattery()) {
                    mainHandler.postDelayed(canvasFrameRunnable, 42L)
                }
            }
        }

        private fun drawAmbientCanvasFrame() {
            val bmp = canvasBitmap ?: return
            if (bmp.isRecycled) return
            var canvas: Canvas? = null
            try {
                canvas = surfaceHolder.lockCanvas()
                if (canvas == null) return
                val vw = canvas.width.toFloat()
                val vh = canvas.height.toFloat()
                canvas.drawColor(Color.parseColor("#0A0D14"))

                val elapsedSec = (System.currentTimeMillis() - animationStartMs) / 1000.0
                val freq = 0.25 * currentConfig.playbackSpeed.coerceIn(0.25f, 2.0f)
                val wave = if (shouldPauseForBattery() || !currentConfig.loopEnabled) {
                    0f
                } else {
                    sin(elapsedSec * freq * 2.0 * PI).toFloat()
                }
                val zoomBoost = 1f + currentConfig.aiMotionZoom.coerceIn(0f, 0.2f) * (0.5f + 0.5f * wave)

                val baseScale = when (currentConfig.scaleMode) {
                    ScaleMode.CROP_FILL -> maxOf(vw / bmp.width, vh / bmp.height) * zoomBoost
                    ScaleMode.FIT_CENTER -> minOf(vw / bmp.width, vh / bmp.height) * (1f + currentConfig.aiMotionZoom * 0.25f * wave)
                    ScaleMode.STRETCH -> maxOf(vw / bmp.width, vh / bmp.height)
                }
                val dx = (vw - bmp.width * baseScale) * 0.5f + (vw * currentConfig.aiMotionDriftX * wave)
                val dy = (vh - bmp.height * baseScale) * 0.5f + (vh * currentConfig.aiMotionDriftY * wave)

                if (currentConfig.scaleMode == ScaleMode.STRETCH) {
                    canvas.drawBitmap(bmp, null, Rect(0, 0, canvas.width, canvas.height), canvasPaint)
                } else {
                    drawMatrix.reset()
                    drawMatrix.setScale(baseScale, baseScale)
                    drawMatrix.postTranslate(dx, dy)
                    canvas.drawBitmap(bmp, drawMatrix, canvasPaint)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Canvas frame draw skipped", e)
            } finally {
                if (canvas != null) {
                    try {
                        surfaceHolder.unlockCanvasAndPost(canvas)
                    } catch (_: Exception) {
                    }
                }
            }
        }

        private fun releasePlayer() {
            mainHandler.removeCallbacks(trimLoopRunnable)
            try {
                mediaPlayer?.stop()
            } catch (_: Exception) {
            }
            try {
                mediaPlayer?.reset()
                mediaPlayer?.release()
            } catch (_: Exception) {
            }
            mediaPlayer = null
        }

        private fun recycleCanvasBitmap() {
            try {
                canvasBitmap?.recycle()
            } catch (_: Exception) {
            }
            canvasBitmap = null
            canvasBitmapKey = ""
        }
    }
}
