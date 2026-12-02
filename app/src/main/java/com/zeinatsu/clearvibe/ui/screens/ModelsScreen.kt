package com.zeinatsu.clearvibe.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.zeinatsu.clearvibe.engine.AiEnginePrefs
import com.zeinatsu.clearvibe.engine.AiEngineType
import com.zeinatsu.clearvibe.engine.ModelDownloader
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedEngine by remember { mutableStateOf(AiEnginePrefs.loadEngine(context)) }
    val vulkanSupported = remember { AiEnginePrefs.hasVulkanSupport(context) }

    val installedMap = remember {
        mutableStateMapOf<AiEngineType, Boolean>().apply {
            AiEngineType.entries.forEach { put(it, ModelDownloader.isModelInstalled(context, it)) }
        }
    }
    var downloadingEngine by remember { mutableStateOf<AiEngineType?>(null) }
    var downloadProgress by remember { mutableIntStateOf(0) }
    var failedEngine by remember { mutableStateOf<AiEngineType?>(null) }
    var downloadError by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Engine & Model AI") }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Pilih mesin pemrosesan video lokal. Semua berjalan 100% di GPU/NPU perangkat tanpa kuota.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (vulkanSupported) {
                            "Status Vulkan GPU: Tersedia (kompatibel untuk GPU Mali / Xclipse / Adreno)"
                        } else {
                            "Status Vulkan GPU: Tidak terdeteksi (otomatis fallback ke CPU NEON / OpenGL)"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (downloadError != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = downloadError!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }

            items(AiEngineType.entries) { engine ->
                val isInstalled = installedMap[engine] ?: !engine.requiresModelDownload
                val isSelected = selectedEngine == engine && isInstalled
                val isDownloading = downloadingEngine == engine
                val cardError = if (failedEngine == engine) downloadError else null

                val statusText = when {
                    isSelected -> "Aktif"
                    isDownloading -> "$downloadProgress%"
                    isInstalled -> "Siap Dipakai"
                    else -> "Belum Diunduh"
                }

                ModelInfoCard(
                    engine = engine,
                    status = statusText,
                    isInstalled = isInstalled,
                    isSelected = isSelected,
                    isDownloading = isDownloading,
                    downloadProgress = downloadProgress,
                    errorMessage = cardError,
                    onSelect = {
                        if (isInstalled) {
                            selectedEngine = engine
                            AiEnginePrefs.saveEngine(context, engine)
                            failedEngine = null
                            downloadError = null
                        }
                    },
                    onDownload = {
                        if (downloadingEngine != null) return@ModelInfoCard
                        downloadingEngine = engine
                        downloadProgress = 0
                        failedEngine = null
                        downloadError = null
                        scope.launch {
                            val result = ModelDownloader.downloadModel(context, engine) { pct ->
                                downloadProgress = pct
                            }
                            downloadingEngine = null
                            result.onSuccess {
                                installedMap[engine] = true
                                selectedEngine = engine
                                AiEnginePrefs.saveEngine(context, engine)
                            }.onFailure { err ->
                                failedEngine = engine
                                downloadError = "Gagal (${engine.modelBaseName}): ${err.message ?: "Koneksi gagal"}"
                            }
                        }
                    },
                    onDelete = {
                        ModelDownloader.deleteModel(context, engine)
                        installedMap[engine] = false
                        selectedEngine = AiEnginePrefs.loadEngine(context)
                    }
                )
            }
        }
    }
}

@Composable
private fun ModelInfoCard(
    engine: AiEngineType,
    status: String,
    isInstalled: Boolean,
    isSelected: Boolean,
    isDownloading: Boolean,
    downloadProgress: Int,
    errorMessage: String?,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.30f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
        ),
        border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = isInstalled) { onSelect() }
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    engine.title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = isSelected,
                    onClick = { if (isInstalled) onSelect() else onDownload() },
                    leadingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    } else {
                        null
                    },
                    label = { Text(status) }
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                engine.subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                engine.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (errorMessage != null && !isDownloading) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (isDownloading) {
                Spacer(modifier = Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { (downloadProgress / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
            } else if (!isInstalled && engine.requiresModelDownload) {
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = onDownload,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Unduh Bobot Model (${engine.sizeLabel})")
                }
            } else if (isSelected) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = "Aktif dipakai untuk preview & render",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                    if (engine.requiresModelDownload) {
                        OutlinedButton(
                            onClick = onDelete,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Hapus Model",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Hapus", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}
