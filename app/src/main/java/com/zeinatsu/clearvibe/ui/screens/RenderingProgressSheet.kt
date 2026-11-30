package com.zeinatsu.clearvibe.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.zeinatsu.clearvibe.service.RenderStatus
import com.zeinatsu.clearvibe.ui.EnhanceUiState
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RenderingProgressBottomSheet(
    state: EnhanceUiState,
    keepScreenAwake: Boolean,
    onKeepScreenAwakeChange: (Boolean) -> Unit,
    onCancelRender: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val modalBottomSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val status = state.renderStatus
    val outRes = state.outputResolution

    val progressInt = when (status) {
        is RenderStatus.Running -> status.progress
        is RenderStatus.Completed -> 100
        else -> 0
    }
    val progressFloat = (progressInt / 100f).coerceIn(0f, 1f)

    val etaFormatted = if (status is RenderStatus.Running && status.etaSeconds > 0L) {
        val m = status.etaSeconds / 60
        val s = status.etaSeconds % 60
        String.format(Locale.US, "%02d:%02d", m, s)
    } else if (status is RenderStatus.Completed) {
        "00:00"
    } else {
        "Menghitung..."
    }

    val fpsLabel = if (status is RenderStatus.Running && status.fpsSpeed > 0f) {
        "kecepatan ~${status.fpsSpeed.roundToInt()} fps"
    } else {
        "GPU OpenGL ES"
    }

    val frameCounterText = when (status) {
        is RenderStatus.Running -> {
            if (status.totalFrames > 0) {
                "Memproses frame ${status.renderedFrames} / ${status.totalFrames}"
            } else {
                "Menyiapkan pipeline decoder & shader..."
            }
        }
        is RenderStatus.Completed -> "Tersimpan di Movies/ClearVibe/${status.fileName}"
        is RenderStatus.Failed -> status.message
        else -> "Siap memproses"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = modalBottomSheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = when (status) {
                            is RenderStatus.Completed -> "Video Selesai!"
                            is RenderStatus.Failed -> "Gagal Memproses"
                            else -> "Memproses Video"
                        },
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        "Rendering GPU Shader Engine",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                SuggestionChip(
                    onClick = {},
                    label = {
                        Text(
                            if (status is RenderStatus.Completed) "• Selesai" else "• GPU Berjalan"
                        )
                    }
                )
            }

            // Circular Progress Indicator Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            progress = { progressFloat },
                            modifier = Modifier.size(130.dp),
                            strokeWidth = 10.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (status is RenderStatus.Completed) {
                                Icon(
                                    Icons.Outlined.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(36.dp)
                                )
                            } else {
                                Text("$progressInt%", style = MaterialTheme.typography.headlineMedium)
                            }
                            Text(
                                if (status is RenderStatus.Completed) "Tersimpan" else "Sedang Berjalan",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        frameCounterText,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            // Real-time Hardware Telemetry 2x2 Grid
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricCard(
                    modifier = Modifier.weight(1f),
                    label = "Sisa Waktu",
                    value = etaFormatted,
                    sub = fpsLabel
                )
                MetricCard(
                    modifier = Modifier.weight(1f),
                    label = "Resolusi Output",
                    value = if (outRes != null) "${minOf(outRes.first, outRes.second)}p" else "1080p",
                    sub = if (outRes != null) "${outRes.first} × ${outRes.second}" else "Full HD"
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val temp = state.telemetry.temperatureCelsius
                val tempStatus = if (temp < 41f) "Kondisi Optimal" else "Suhu Hangat"
                MetricCard(
                    modifier = Modifier.weight(1f),
                    label = "Suhu Perangkat",
                    value = "${temp}°C",
                    sub = tempStatus
                )
                MetricCard(
                    modifier = Modifier.weight(1f),
                    label = "Penggunaan Memori",
                    value = "${state.telemetry.usedRamGb} GB",
                    sub = "dari ${state.telemetry.totalRamGb} GB RAM"
                )
            }

            if (status is RenderStatus.Completed) {
                Button(
                    onClick = {
                        val playIntent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(status.outputUri, "video/mp4")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        runCatching { context.startActivity(playIntent) }
                        onDismiss()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Putar Video Hasil")
                }

                FilledTonalButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Selesai")
                }
            } else {
                // Keep Screen Awake Switch
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.PhoneAndroid, contentDescription = null)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                "Tetap aktifkan layar saat merender",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Switch(
                            checked = keepScreenAwake,
                            onCheckedChange = onKeepScreenAwakeChange
                        )
                    }
                }

                FilledTonalButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Lanjutkan di Latar Belakang")
                }

                TextButton(onClick = onCancelRender) {
                    Text("Batalkan", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
fun MetricCard(modifier: Modifier = Modifier, label: String, value: String, sub: String) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(value, style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(2.dp))
            Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}
