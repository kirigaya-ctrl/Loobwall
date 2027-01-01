package com.example.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MovieFilter
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Scanner
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.GenAspectRatio
import com.example.data.GenImageSize
import com.example.data.UiState
import com.example.wallpaper.VideoMetadataHelper
import kotlinx.coroutines.launch

@Composable
fun AiStudioScreen(
    viewModel: LoopWallViewModel,
    onAppliedToStudio: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Image", "Canvas", "Analyze", "Coach")

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column {
            Text(
                text = "Gemini AI Lab",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Powered by Firebase AI Logic · Zero API key setup",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Segmented Tool Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surface)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            tabs.forEachIndexed { index, label ->
                val selected = selectedTab == index
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clickable { selectedTab = index }
                        .testTag("ai_tab_${label.lowercase()}"),
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) MaterialTheme.colorScheme.secondary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        when (selectedTab) {
            0 -> ImageGenTab(viewModel = viewModel, onApplied = onAppliedToStudio)
            1 -> MotionCanvasTab(viewModel = viewModel, onApplied = onAppliedToStudio)
            2 -> AnalyzeTab(viewModel = viewModel, onTrimApplied = onAppliedToStudio)
            3 -> CoachTab(viewModel = viewModel)
        }

        // Recent Cloud AI History
        AiHistorySection(viewModel = viewModel)
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun ImageGenTab(
    viewModel: LoopWallViewModel,
    onApplied: () -> Unit
) {
    val context = LocalContext.current
    val state by viewModel.imageGenState.collectAsStateWithLifecycle()
    var prompt by remember { mutableStateOf("") }
    var aspectRatio by remember { mutableStateOf(GenAspectRatio.R_9_16) }
    var imageSize by remember { mutableStateOf(GenImageSize.S_1K) }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.Image, null, tint = MaterialTheme.colorScheme.secondary)
                Text("Generate Wallpaper Art", style = MaterialTheme.typography.titleMedium)
            }

            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it.take(500) },
                label = { Text("Describe your dark OLED wallpaper") },
                placeholder = { Text("Deep obsidian ocean with faint mint bioluminescence…") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_image_prompt_input")
            )

            Text("Resolution Size", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                GenImageSize.entries.forEach { sizeOption ->
                    FilterChip(
                        selected = imageSize == sizeOption,
                        onClick = { imageSize = sizeOption },
                        label = { Text(sizeOption.label) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("image_size_${sizeOption.label.lowercase()}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.secondary
                        )
                    )
                }
            }

            Text("Aspect Ratio", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(GenAspectRatio.entries) { ratio ->
                    FilterChip(
                        selected = aspectRatio == ratio,
                        onClick = { aspectRatio = ratio },
                        label = { Text(ratio.label) },
                        modifier = Modifier.testTag("aspect_ratio_${ratio.label.replace(':', '_')}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }

            Button(
                onClick = { viewModel.generateWallpaperImage(prompt, aspectRatio, imageSize) },
                enabled = state !is UiState.Loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("generate_image_button"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary
                )
            ) {
                Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Generate ${imageSize.label} (${aspectRatio.label})")
            }

            when (val current = state) {
                is UiState.Loading -> LoadingBanner("Generating artwork with Gemini (may take 30–60s)…")
                is UiState.Error -> ErrorBanner(current.message)
                is UiState.Success -> {
                    Image(
                        bitmap = current.data.asImageBitmap(),
                        contentDescription = "Generated wallpaper preview",
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(aspectRatio.ratioValue.coerceIn(0.55f, 2.3f))
                            .clip(RoundedCornerShape(16.dp)),
                        contentScale = ContentScale.Crop
                    )
                    Button(
                        onClick = {
                            viewModel.applyGeneratedBitmapAsCanvas(
                                context = context,
                                bitmap = current.data,
                                title = prompt.take(40).ifBlank { "AI Wallpaper" }
                            )
                            onApplied()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("apply_generated_image_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.Wallpaper, null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Use as Animated Live Canvas")
                    }
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun MotionCanvasTab(
    viewModel: LoopWallViewModel,
    onApplied: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.motionCanvasState.collectAsStateWithLifecycle()

    var prompt by remember { mutableStateOf("") }
    var aspectRatio by remember { mutableStateOf(GenAspectRatio.R_9_16) }
    var pickedPhoto by remember { mutableStateOf<Bitmap?>(null) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                pickedPhoto = VideoMetadataHelper.loadDownscaledImage(context, uri, maxDim = 896)
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.MovieFilter, null, tint = MaterialTheme.colorScheme.primary)
                Text("AI Animated Canvas", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                text = "Generate a keyframe (or animate a photo) paired with Gemini-authored seamless motion parameters — runs as a hardware-light live canvas with minimal battery.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedButton(
                onClick = {
                    imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("pick_reference_photo_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Rounded.Image, null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (pickedPhoto != null) "Photo Attached · Tap to Change" else "Optional: Attach Photo to Animate")
            }

            if (pickedPhoto != null) {
                Image(
                    bitmap = pickedPhoto!!.asImageBitmap(),
                    contentDescription = "Selected photo to animate",
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .clip(RoundedCornerShape(14.dp)),
                    contentScale = ContentScale.Crop
                )
            }

            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it.take(400) },
                label = { Text("Motion mood & scene") },
                placeholder = { Text("Slowly drifting aurora mist over black basalt cliffs…") },
                minLines = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("motion_canvas_prompt_input")
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(GenAspectRatio.R_9_16, GenAspectRatio.R_16_9).forEach { ratio ->
                    FilterChip(
                        selected = aspectRatio == ratio,
                        onClick = { aspectRatio = ratio },
                        label = { Text(if (ratio == GenAspectRatio.R_9_16) "9:16 Portrait" else "16:9 Landscape") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("canvas_ratio_${ratio.label.replace(':', '_')}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }

            Button(
                onClick = { viewModel.generateMotionCanvas(prompt, aspectRatio, pickedPhoto) },
                enabled = state !is UiState.Loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("generate_motion_canvas_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Create AI Motion Canvas")
            }

            when (val current = state) {
                is UiState.Loading -> LoadingBanner("Creating keyframe & motion recipe…")
                is UiState.Error -> ErrorBanner(current.message)
                is UiState.Success -> {
                    val (bmp, recipe) = current.data
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = recipe.title,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(aspectRatio.ratioValue)
                            .clip(RoundedCornerShape(16.dp)),
                        contentScale = ContentScale.Crop
                    )
                    Text(recipe.title, style = MaterialTheme.typography.titleMedium)
                    Text(recipe.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = "Speed ${"%.2f".format(recipe.speedMultiplier)}× · Zoom ${"%.2f".format(recipe.zoomIntensity)} · ${recipe.mood}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Button(
                        onClick = {
                            viewModel.applyGeneratedBitmapAsCanvas(context, bmp, recipe.title, recipe)
                            onApplied()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("apply_motion_canvas_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Apply Live Canvas to Studio")
                    }
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun AnalyzeTab(
    viewModel: LoopWallViewModel,
    onTrimApplied: () -> Unit
) {
    val context = LocalContext.current
    val state by viewModel.analysisState.collectAsStateWithLifecycle()
    val config by viewModel.activeConfig.collectAsStateWithLifecycle()
    var note by remember { mutableStateOf("") }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.analyzePickedImage(context, uri, note)
        }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.Scanner, null, tint = MaterialTheme.colorScheme.tertiary)
                Text("Analyze Video or Image", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                text = "Get OLED battery scores, dominant palette swatches, and recommended seamless loop trim points.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(300) },
                label = { Text("Focus (optional)") },
                placeholder = { Text("Best calm 4s loop for night battery saving…") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { viewModel.analyzeActiveVideo(context, note) },
                    enabled = state !is UiState.Loading,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("analyze_video_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Analyze Video")
                }

                OutlinedButton(
                    onClick = {
                        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    enabled = state !is UiState.Loading,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("analyze_image_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Pick Image")
                }
            }

            when (val current = state) {
                is UiState.Loading -> LoadingBanner("Analyzing frames for loop smoothness & OLED battery…")
                is UiState.Error -> ErrorBanner(current.message)
                is UiState.Success -> {
                    val res = current.data
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(res.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Text(
                                        text = "OLED ${res.oledEfficiencyScore}/100",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            Text(res.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

                            if (res.paletteHex.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    res.paletteHex.forEach { hex ->
                                        val color = runCatching {
                                            Color(android.graphics.Color.parseColor(hex))
                                        }.getOrDefault(MaterialTheme.colorScheme.primary)
                                        Box(
                                            modifier = Modifier
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(color)
                                        )
                                    }
                                    Text(res.mood, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }

                            res.tips.forEach { tip ->
                                Text("• $tip", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                            }

                            if (config.sourceType == com.example.data.WallpaperSourceType.VIDEO_URI) {
                                Button(
                                    onClick = {
                                        viewModel.updateTrimRange(res.recommendedLoopStartMs, res.recommendedLoopEndMs)
                                        onTrimApplied()
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("apply_recommended_trim_button"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Rounded.ContentCut, null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        "Apply Trim (${VideoMetadataHelper.formatDuration(res.recommendedLoopStartMs)}–${VideoMetadataHelper.formatDuration(res.recommendedLoopEndMs)})"
                                    )
                                }
                            }
                        }
                    }
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun CoachTab(viewModel: LoopWallViewModel) {
    val state by viewModel.coachState.collectAsStateWithLifecycle()
    var prompt by remember { mutableStateOf("") }
    var useDeepThink by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        if (useDeepThink) Icons.Rounded.Psychology else Icons.Rounded.Bolt,
                        null,
                        tint = if (useDeepThink) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                    )
                    Text(
                        if (useDeepThink) "Deep Think Advisor" else "Fast Loop Tips",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Deep", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Switch(
                        checked = useDeepThink,
                        onCheckedChange = { useDeepThink = it },
                        modifier = Modifier.testTag("toggle_deep_think_switch")
                    )
                }
            }

            Text(
                text = if (useDeepThink) {
                    "Uses Gemini high thinking mode for deep codec, GOP keyframe, RAM, and OLED battery engineering advice."
                } else {
                    "Uses Gemini Flash-Lite for instant low-latency answers on trimming, looping, and battery tweaks."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it.take(800) },
                label = { Text("Ask LoopWall AI") },
                placeholder = { Text("How do I stop a 4K clip from stuttering at the loop seam?") },
                minLines = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("coach_prompt_input")
            )

            Button(
                onClick = { viewModel.askCoach(prompt, useDeepThink) },
                enabled = state !is UiState.Loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("ask_coach_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(if (useDeepThink) "Analyze with Deep Think" else "Get Fast Tip")
            }

            when (val current = state) {
                is UiState.Loading -> LoadingBanner(
                    if (useDeepThink) "Thinking deeply…" else "Getting quick tip…"
                )
                is UiState.Streaming -> ResultTextBox(current.text, isStreaming = true)
                is UiState.Success -> ResultTextBox(current.data, isStreaming = false)
                is UiState.Error -> ErrorBanner(current.message)
                else -> Unit
            }
        }
    }
}

@Composable
private fun AiHistorySection(viewModel: LoopWallViewModel) {
    val historyState by viewModel.aiCreationsState.collectAsStateWithLifecycle()
    val items = (historyState as? UiState.Success)?.data.orEmpty()
    if (items.isEmpty()) return

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Recent AI Activity",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        items.take(5).forEach { log ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = log.title,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = log.summary.ifBlank { log.mode },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { viewModel.deleteAiCreation(log.id) }) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete log",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingBanner(message: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary
            )
            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ErrorBanner(message: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(12.dp)
        )
    }
}

@Composable
private fun ResultTextBox(text: String, isStreaming: Boolean) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (isStreaming) {
                Text("Streaming…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
