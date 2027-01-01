package com.example.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private const val TAG = "VideoMetadataHelper"

data class VideoFileInfo(
    val displayName: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fileSizeKb: Long,
    val resolutionLabel: String,
    val filmstripFrames: List<Bitmap>
)

object VideoMetadataHelper {

    suspend fun inspectVideo(context: Context, uri: Uri, frameCount: Int = 8): VideoFileInfo =
        withContext(Dispatchers.IO) {
            var displayName = "Selected Video"
            var sizeKb = 0L

            try {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                            displayName = cursor.getString(nameIdx).take(80)
                        }
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            sizeKb = (cursor.getLong(sizeIdx) / 1024L).coerceAtLeast(0L)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to query OpenableColumns for $uri", e)
            }

            var durationMs = 8000L
            var width = 1080
            var height = 1920
            val frames = mutableListOf<Bitmap>()
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                durationMs = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION
                )?.toLongOrNull()?.coerceIn(500L, 3_600_000L) ?: 8000L
                width = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
                )?.toIntOrNull()?.coerceAtLeast(1) ?: 1080
                height = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
                )?.toIntOrNull()?.coerceAtLeast(1) ?: 1920

                val count = frameCount.coerceIn(4, 12)
                for (i in 0 until count) {
                    val timeUs = (durationMs * 1000L * i) / count.coerceAtLeast(1)
                    val frame = retriever.getFrameAtTime(
                        timeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    )
                    if (frame != null) {
                        val scaled = downscaleBitmap(frame, maxDim = 160)
                        if (scaled !== frame) frame.recycle()
                        frames.add(scaled)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "MediaMetadataRetriever failed for $uri", e)
            } finally {
                try {
                    retriever.release()
                } catch (_: Exception) {
                }
            }

            val resLabel = "${width}×${height}"
            VideoFileInfo(
                displayName = displayName,
                durationMs = durationMs,
                width = width,
                height = height,
                fileSizeKb = sizeKb,
                resolutionLabel = resLabel,
                filmstripFrames = frames
            )
        }

    suspend fun extractAnalysisFrames(
        context: Context,
        uri: Uri,
        trimStartMs: Long,
        trimEndMs: Long,
        maxFrames: Int = 3
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        val results = mutableListOf<Bitmap>()
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val span = (trimEndMs - trimStartMs).coerceAtLeast(300L)
            for (i in 0 until maxFrames) {
                val fraction = if (maxFrames == 1) 0.5f else i.toFloat() / (maxFrames - 1)
                val timeUs = (trimStartMs + (span * fraction).toLong()) * 1000L
                val raw = retriever.getFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                ) ?: continue
                val scaled = downscaleBitmap(raw, maxDim = 640)
                if (scaled !== raw) raw.recycle()
                results.add(scaled)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed extracting analysis frames from $uri", e)
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
        results
    }

    suspend fun loadDownscaledImage(context: Context, uri: Uri, maxDim: Int = 896): Bitmap? =
        withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val decoded = BitmapFactory.decodeStream(input) ?: return@withContext null
                    val scaled = downscaleBitmap(decoded, maxDim)
                    if (scaled !== decoded) decoded.recycle()
                    scaled
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed loading image from $uri", e)
                null
            }
        }

    suspend fun copyVideoToLightCache(context: Context, uri: Uri, label: String): File? =
        withContext(Dispatchers.IO) {
            try {
                val cacheDir = File(context.filesDir, "loopwall_cache").apply { mkdirs() }
                // Clean old cached loops to enforce low storage consumption
                cacheDir.listFiles()?.forEach { it.delete() }
                val safeName = label.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(40)
                    .ifBlank { "loop_video.mp4" }
                val dest = File(cacheDir, if (safeName.endsWith(".mp4")) safeName else "$safeName.mp4")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                } ?: return@withContext null
                dest
            } catch (e: Exception) {
                Log.e(TAG, "Light cache copy failed", e)
                null
            }
        }

    suspend fun saveBitmapToCanvasCache(context: Context, bitmap: Bitmap, prefix: String = "canvas"): File? =
        withContext(Dispatchers.IO) {
            try {
                val dir = File(context.filesDir, "ai_canvases").apply { mkdirs() }
                // Keep max 3 saved canvases to maintain ultra-low device storage usage
                val existing = dir.listFiles()?.sortedBy { it.lastModified() } ?: emptyList()
                if (existing.size >= 3) {
                    existing.take(existing.size - 2).forEach { it.delete() }
                }
                val file = File(dir, "${prefix}_${System.currentTimeMillis()}.jpg")
                FileOutputStream(file).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
                }
                file
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save canvas bitmap", e)
                null
            }
        }

    fun getAppStorageCacheKb(context: Context): Long {
        val videoCache = File(context.filesDir, "loopwall_cache")
        val aiCache = File(context.filesDir, "ai_canvases")
        val totalBytes = (videoCache.walkTopDown().filter { it.isFile }.sumOf { it.length() }) +
            (aiCache.walkTopDown().filter { it.isFile }.sumOf { it.length() })
        return totalBytes / 1024L
    }

    fun clearAppMediaCache(context: Context) {
        File(context.filesDir, "loopwall_cache").deleteRecursively()
        File(context.filesDir, "ai_canvases").deleteRecursively()
    }

    private fun downscaleBitmap(source: Bitmap, maxDim: Int): Bitmap {
        val maxSide = maxOf(source.width, source.height)
        if (maxSide <= maxDim) return source
        val scale = maxDim.toFloat() / maxSide.toFloat()
        val w = (source.width * scale).toInt().coerceAtLeast(1)
        val h = (source.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, w, h, true)
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        val tenths = (ms % 1000L) / 100L
        return if (mins > 0) {
            "%d:%02d.%d".format(mins, secs, tenths)
        } else {
            "%d.%ds".format(secs, tenths)
        }
    }

    fun formatSize(kb: Long): String = when {
        kb <= 0L -> "0 KB"
        kb < 1024L -> "$kb KB"
        else -> "%.1f MB".format(kb / 1024f)
    }
}
