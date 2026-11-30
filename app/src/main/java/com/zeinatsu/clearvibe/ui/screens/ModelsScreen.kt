package com.zeinatsu.clearvibe.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsScreen() {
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
                Text(
                    "Pilih mesin pemrosesan video lokal. Semua berjalan 100% di GPU/NPU perangkat tanpa kuota.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item {
                ModelInfoCard(
                    title = "OpenGL ES CAS + Bilateral Shader",
                    subtitle = "Built-in • 0 MB • Optimal untuk video > 1 menit",
                    description = "Menggabungkan peredam bintik tepi (edge-preserving denoise) dan penajaman adaptif kontras tinggi secara real-time.",
                    status = "Aktif",
                    isInstalled = true
                )
            }
            item {
                ModelInfoCard(
                    title = "SPAN Super-Resolution (NCNN Vulkan)",
                    subtitle = "Fase 2 • ~7.4 MB • Restorasi Wajah & Detail",
                    description = "Jaringan neural ringan untuk memulihkan tekstur wajah buram dan kompresi berat pada klip pendek.",
                    status = "Segera di Fase 2",
                    isInstalled = false
                )
            }
            item {
                ModelInfoCard(
                    title = "RealESRGAN-General-x4v3 (Vulkan)",
                    subtitle = "Fase 2 • ~14.2 MB • Anime & Ilustrasi 2D",
                    description = "Upscaler neural tajam untuk garis animasi 2D dan rekonstruksi tepi resolusi rendah.",
                    status = "Segera di Fase 2",
                    isInstalled = false
                )
            }
        }
    }
}

@Composable
private fun ModelInfoCard(
    title: String,
    subtitle: String,
    description: String,
    status: String,
    isInstalled: Boolean
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                if (isInstalled) {
                    SuggestionChip(onClick = {}, label = { Text(status) })
                } else {
                    AssistChip(onClick = {}, label = { Text(status) })
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
