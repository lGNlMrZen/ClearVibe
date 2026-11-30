package com.zeinatsu.clearvibe.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.zeinatsu.clearvibe.engine.EnhanceParams
import com.zeinatsu.clearvibe.engine.EnhancePreset
import com.zeinatsu.clearvibe.ui.EnhanceUiState
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    state: EnhanceUiState,
    onBack: () -> Unit,
    onSelectPreset: (EnhancePreset) -> Unit,
    onUpdateParams: (EnhanceParams) -> Unit,
    onStartRender: () -> Unit
) {
    var splitFraction by remember { mutableFloatStateOf(0.5f) }
    val meta = state.metadata
    val outRes = state.outputResolution

    val subtitleText = if (meta != null && outRes != null) {
        val mins = (meta.durationMs / 1000) / 60
        val secs = (meta.durationMs / 1000) % 60
        String.format(
            Locale.US,
            "%dp → %dp • %02d:%02d",
            minOf(meta.displayWidth, meta.displayHeight),
            minOf(outRes.first, outRes.second),
            mins,
            secs
        )
    } else {
        "Memuat metadata..."
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = meta?.displayName ?: "Video Editor",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = subtitleText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali")
                    }
                },
                actions = {
                    Button(
                        onClick = onStartRender,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        Icon(Icons.Outlined.Upload, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Ekspor")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Interactive Before/After Split Preview (Real GPU Frame)
            var containerWidthPx by remember { mutableIntStateOf(1) }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.Black)
                    .onSizeChanged { containerWidthPx = it.width.coerceAtLeast(1) }
            ) {
                RealSplitFrameCanvas(
                    before = state.originalPreview,
                    after = state.enhancedPreview,
                    splitFraction = splitFraction,
                    modifier = Modifier.fillMaxSize()
                )

                // Top Badges
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    SuggestionChip(
                        onClick = {},
                        label = { Text("SEBELUM") }
                    )
                    SuggestionChip(
                        onClick = {},
                        label = { Text("• SESUDAH (GPU)") }
                    )
                }

                // Interactive Divider Handle
                val handleOffset = (containerWidthPx * splitFraction) - 20f
                Box(
                    modifier = Modifier
                        .offset { IntOffset(handleOffset.roundToInt(), 0) }
                        .fillMaxHeight()
                        .width(40.dp)
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures { _, dragAmount ->
                                val newFraction = splitFraction + (dragAmount / containerWidthPx)
                                splitFraction = newFraction.coerceIn(0.05f, 0.95f)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .fillMaxHeight()
                            .background(Color.White)
                    )
                    Surface(
                        modifier = Modifier.size(36.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 6.dp,
                        shadowElevation = 6.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.DragHandle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            // Preset Chips
            Text("PRESET PENJERNIH", style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(EnhancePreset.entries) { preset ->
                    val isSelected = state.activePreset == preset
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectPreset(preset) },
                        label = { Text(preset.label) },
                        leadingIcon = if (isSelected) {
                            {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else null
                    )
                }
            }

            // Sliders Container
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    SliderControl(
                        title = "Ketajaman (Sharpness)",
                        valuePercent = (state.params.sharpness / 1.5f) * 100f,
                        onPercentChange = { pct ->
                            onUpdateParams(state.params.copy(sharpness = (pct / 100f) * 1.5f))
                        }
                    )
                    SliderControl(
                        title = "Reduksi Noise (Denoise)",
                        valuePercent = state.params.denoise * 100f,
                        onPercentChange = { pct ->
                            onUpdateParams(state.params.copy(denoise = pct / 100f))
                        }
                    )
                    SliderControl(
                        title = "Kejernihan (Clarity)",
                        valuePercent = state.params.clarity * 100f,
                        onPercentChange = { pct ->
                            onUpdateParams(state.params.copy(clarity = pct / 100f))
                        }
                    )
                }
            }

            // 1080p HD Upscale Toggle Switch
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Tingkatkan ke 1080p HD", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Upscale resolusi rendah ke Full HD via hardware encoder",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.params.upscale1080p,
                        onCheckedChange = { onUpdateParams(state.params.copy(upscale1080p = it)) }
                    )
                }
            }

            // Action Apply Button
            Button(
                onClick = onStartRender,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Default.Bolt, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Terapkan & Simpan Video")
            }
        }
    }
}

@Composable
private fun RealSplitFrameCanvas(
    before: Bitmap?,
    after: Bitmap?,
    splitFraction: Float,
    modifier: Modifier = Modifier
) {
    if (before == null || after == null) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val beforeImg = remember(before) { before.asImageBitmap() }
    val afterImg = remember(after) { after.asImageBitmap() }

    Canvas(modifier = modifier) {
        val imgAspect = beforeImg.width.toFloat() / beforeImg.height.toFloat()
        val boxAspect = size.width / size.height

        val drawW: Float
        val drawH: Float
        if (imgAspect > boxAspect) {
            drawW = size.width
            drawH = size.width / imgAspect
        } else {
            drawH = size.height
            drawW = size.height * imgAspect
        }
        val offsetX = (size.width - drawW) / 2f
        val offsetY = (size.height - drawH) / 2f
        val splitX = size.width * splitFraction

        // Sisi kanan: SESUDAH (GPU Shader)
        drawImage(
            image = afterImg,
            dstOffset = IntOffset(offsetX.roundToInt(), offsetY.roundToInt()),
            dstSize = IntSize(drawW.roundToInt(), drawH.roundToInt())
        )

        // Sisi kiri: SEBELUM (Asli)
        clipRect(left = 0f, top = 0f, right = splitX, bottom = size.height) {
            drawImage(
                image = beforeImg,
                dstOffset = IntOffset(offsetX.roundToInt(), offsetY.roundToInt()),
                dstSize = IntSize(drawW.roundToInt(), drawH.roundToInt())
            )
        }
    }
}

@Composable
fun SliderControl(
    title: String,
    valuePercent: Float,
    onPercentChange: (Float) -> Unit
) {
    val clamped = valuePercent.coerceIn(0f, 100f)
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                "${clamped.roundToInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = clamped,
            onValueChange = onPercentChange,
            valueRange = 0f..100f
        )
    }
}
