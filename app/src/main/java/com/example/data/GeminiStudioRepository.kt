package com.example.data

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AspectRatio
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.ImageConfig
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.ImageSize
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "GeminiStudioRepo"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val IMAGE_TIMEOUT_MS = 60_000L
private const val DEEP_THINK_TIMEOUT_MS = 55_000L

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
    "deadline exceeded"
)

class GeminiStudioRepository {

    private val analysisSchema = Schema.obj(
        properties = mapOf(
            "title" to Schema.string(description = "Short poetic title (2-5 words)"),
            "mood" to Schema.string(description = "Atmosphere mood label (1-3 words)"),
            "oledEfficiencyScore" to Schema.integer(description = "OLED battery score 1-100 based on darkness and low motion"),
            "summary" to Schema.string(description = "Concise visual and motion summary under 180 chars"),
            "recommendedLoopStartMs" to Schema.integer(description = "Recommended loop start offset in milliseconds"),
            "recommendedLoopEndMs" to Schema.integer(description = "Recommended loop end offset in milliseconds"),
            "paletteHex" to Schema.array(
                items = Schema.string(),
                description = "3 to 4 dominant hex colors like #38F2C6"
            ),
            "tips" to Schema.array(
                items = Schema.string(),
                description = "2 to 3 actionable battery/loop optimization tips"
            )
        )
    )

    private val motionRecipeSchema = Schema.obj(
        properties = mapOf(
            "title" to Schema.string(description = "Short title (2-4 words)"),
            "mood" to Schema.string(description = "Motion mood label"),
            "speedMultiplier" to Schema.double(description = "Loop speed between 0.3 and 1.6"),
            "zoomIntensity" to Schema.double(description = "Breathing zoom factor between 0.02 and 0.14"),
            "driftX" to Schema.double(description = "Horizontal drift ratio between -0.05 and 0.05"),
            "driftY" to Schema.double(description = "Vertical drift ratio between -0.05 and 0.05"),
            "paletteHex" to Schema.array(items = Schema.string(), description = "2 to 4 dominant hex colors"),
            "summary" to Schema.string(description = "Short description of the seamless ambient loop motion")
        )
    )

    // Structured media analysis models (primary + automatic fallback)
    private val primaryAnalysisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = analysisSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    private val fallbackAnalysisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = analysisSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    // Motion recipe models for AI Canvas
    private val primaryMotionModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = motionRecipeSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    private val fallbackMotionModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = motionRecipeSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    // Ultra-low-latency streaming assistant (gemini-3.5-flash-lite + MINIMAL)
    private val quickTipModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    // Deep Thinking optimization model (gemini-4-hydrogen + HIGH, no maxOutputTokens cap)
    private val deepThinkModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.HIGH
                }
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out; failing over to flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model transient error; failing over to flash-lite", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun generateWallpaperImage(
        prompt: String,
        aspectRatio: GenAspectRatio,
        imageSize: GenImageSize,
        referenceBitmap: Bitmap? = null
    ): Bitmap {
        val ratioEnum = when (aspectRatio) {
            GenAspectRatio.R_1_1 -> AspectRatio.SQUARE_1x1
            GenAspectRatio.R_2_3 -> AspectRatio.PORTRAIT_2x3
            GenAspectRatio.R_3_2 -> AspectRatio.LANDSCAPE_3x2
            GenAspectRatio.R_3_4 -> AspectRatio.PORTRAIT_3x4
            GenAspectRatio.R_4_3 -> AspectRatio.LANDSCAPE_4x3
            GenAspectRatio.R_9_16 -> AspectRatio.PORTRAIT_9x16
            GenAspectRatio.R_16_9 -> AspectRatio.LANDSCAPE_16x9
            GenAspectRatio.R_21_9 -> AspectRatio.LANDSCAPE_21x9
        }
        val sizeEnum = when (imageSize) {
            GenImageSize.S_1K -> ImageSize.SIZE_1K
            GenImageSize.S_2K -> ImageSize.SIZE_2K
            GenImageSize.S_4K -> ImageSize.SIZE_4K
        }
        val config = generationConfig {
            responseModalities = listOf(ResponseModality.IMAGE)
            imageConfig = ImageConfig.builder()
                .setAspectRatio(ratioEnum)
                .setImageSize(sizeEnum)
                .build()
        }
        val model = Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = config
        )

        return withTimeout(IMAGE_TIMEOUT_MS) {
            val response = if (referenceBitmap != null) {
                model.generateContent(
                    content {
                        image(referenceBitmap)
                        text(prompt)
                    }
                )
            } else {
                model.generateContent(prompt)
            }
            val imagePart = response.candidates.firstOrNull()
                ?.content?.parts?.filterIsInstance<ImagePart>()
                ?.firstOrNull()
            imagePart?.image ?: throw IllegalStateException("No image was returned by Gemini.")
        }
    }

    suspend fun generateMotionCanvasRecipe(
        prompt: String,
        frame: Bitmap? = null
    ): MotionCanvasRecipe {
        val payload: Content = content {
            if (frame != null) image(frame)
            text(
                "Design a battery-efficient seamless live wallpaper motion loop recipe for: $prompt. " +
                    "Favor calm, hypnotic breathing motion that saves OLED battery and avoids jitter."
            )
        }
        val jsonText = runWithFallback(primaryMotionModel, fallbackMotionModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(payload).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }
        if (jsonText.isBlank()) throw IllegalStateException("Empty motion recipe returned.")
        val json = JSONObject(jsonText)
        val paletteArr = json.optJSONArray("paletteHex")
        val palette = buildList {
            if (paletteArr != null) {
                for (i in 0 until paletteArr.length()) {
                    add(paletteArr.optString(i))
                }
            }
        }.filter { it.isNotBlank() }.ifEmpty { listOf("#38F2C6", "#4A5DF5") }

        return MotionCanvasRecipe(
            title = json.optString("title", "AI Ambient Loop"),
            mood = json.optString("mood", "Calm Motion"),
            speedMultiplier = json.optDouble("speedMultiplier", 0.75).toFloat().coerceIn(0.3f, 1.6f),
            zoomIntensity = json.optDouble("zoomIntensity", 0.06).toFloat().coerceIn(0.02f, 0.14f),
            driftX = json.optDouble("driftX", 0.02).toFloat().coerceIn(-0.05f, 0.05f),
            driftY = json.optDouble("driftY", 0.015).toFloat().coerceIn(-0.05f, 0.05f),
            paletteHex = palette,
            summary = json.optString("summary", "Smooth, battery-saving ambient drift.")
        )
    }

    suspend fun analyzeMediaFrames(
        frames: List<Bitmap>,
        userNote: String,
        durationMs: Long,
        isVideo: Boolean
    ): MediaAnalysisResult {
        require(frames.isNotEmpty()) { "No frames provided for analysis." }
        val payload = content {
            frames.take(3).forEach { image(it) }
            val kind = if (isVideo) "video loop (${durationMs}ms total)" else "wallpaper image"
            text(
                "Analyze this $kind for use as a low-RAM, low-battery Android live wallpaper. " +
                    "Suggest the best seamless trim window inside 0..$durationMs ms, OLED battery score (1-100), " +
                    "dominant hex colors, and 2-3 practical optimization tips. User note: $userNote"
            )
        }
        val jsonText = runWithFallback(primaryAnalysisModel, fallbackAnalysisModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(payload).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }
        if (jsonText.isBlank()) throw IllegalStateException("Empty analysis returned.")
        val json = JSONObject(jsonText)
        val paletteArr = json.optJSONArray("paletteHex")
        val palette = buildList {
            if (paletteArr != null) {
                for (i in 0 until paletteArr.length()) {
                    add(paletteArr.optString(i))
                }
            }
        }.filter { it.isNotBlank() }

        val tipsArr = json.optJSONArray("tips")
        val tips = buildList {
            if (tipsArr != null) {
                for (i in 0 until tipsArr.length()) {
                    add(tipsArr.optString(i))
                }
            }
        }.filter { it.isNotBlank() }

        val startMs = json.optLong("recommendedLoopStartMs", 0L).coerceIn(0L, durationMs)
        val endMs = json.optLong("recommendedLoopEndMs", minOf(durationMs, startMs + 5000L))
            .coerceIn(startMs, durationMs)

        return MediaAnalysisResult(
            title = json.optString("title", "Wallpaper Analysis"),
            mood = json.optString("mood", "Ambient"),
            oledEfficiencyScore = json.optInt("oledEfficiencyScore", 78).coerceIn(1, 100),
            summary = json.optString("summary", "Balanced visual profile for mobile wallpaper."),
            recommendedLoopStartMs = startMs,
            recommendedLoopEndMs = endMs,
            paletteHex = palette,
            tips = tips
        )
    }

    fun streamQuickTip(prompt: String): Flow<String> = flow {
        val fullPrompt = "You are LoopWall's ultra-fast live wallpaper optimization helper. " +
            "Give a crisp, practical answer in 2-4 concise sentences focused on smooth looping, trimming, low RAM, and minimal battery.\n\nUser: $prompt"
        val accumulated = StringBuilder()
        withTimeout(PRIMARY_TIMEOUT_MS) {
            quickTipModel.generateContentStream(fullPrompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    emit(accumulated.toString())
                }
            }
        }
    }

    fun streamDeepThink(prompt: String): Flow<String> = flow {
        val fullPrompt = "You are LoopWall's senior Android video & battery engineering advisor. " +
            "Provide a thorough, well-structured analysis covering video codecs (H.264/HEVC), GOP/keyframe trimming for zero-jank looping, " +
            "SurfaceHolder memory usage, OLED pixel dimming, FPS throttling, and Android Doze/PowerSaver behavior.\n\nQuestion: $prompt"
        val accumulated = StringBuilder()
        withTimeout(DEEP_THINK_TIMEOUT_MS) {
            deepThinkModel.generateContentStream(fullPrompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    emit(accumulated.toString())
                }
            }
        }
    }
}
