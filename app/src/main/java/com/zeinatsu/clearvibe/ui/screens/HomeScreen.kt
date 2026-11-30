package com.zeinatsu.clearvibe.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.zeinatsu.clearvibe.ui.theme.LocalThemeController
import com.zeinatsu.clearvibe.ui.theme.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    hasActiveVideo: Boolean,
    onPickVideo: () -> Unit,
    onResumeEditor: () -> Unit,
    onNavigateToSettings: () -> Unit
) {
    val themeController = LocalThemeController.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "ClearVibe",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        SuggestionChip(
                            onClick = {},
                            label = { Text("GPU STUDIO", style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(Icons.Outlined.Palette, contentDescription = "Tema & Palet")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            item {
                Column {
                    Text(
                        "Video Enhancer",
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Tingkatkan ketajaman dan kejernihan rekaman langsung di GPU perangkat tanpa batas durasi.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Quick Theme Palette Switcher Card
            item {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    "Tampilan & Palet Pastel",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    themeController.currentPalette.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Row {
                                FilledTonalIconToggleButton(
                                    checked = themeController.currentThemeMode == ThemeMode.Light,
                                    onCheckedChange = { themeController.onThemeModeChange(ThemeMode.Light) }
                                ) {
                                    Icon(Icons.Outlined.LightMode, contentDescription = "Mode Terang")
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                FilledTonalIconToggleButton(
                                    checked = themeController.currentThemeMode == ThemeMode.Dark,
                                    onCheckedChange = { themeController.onThemeModeChange(ThemeMode.Dark) }
                                ) {
                                    Icon(Icons.Outlined.DarkMode, contentDescription = "Mode Gelap")
                                }
                            }
                        }
                    }
                }
            }

            // Hero Video Picker Dropzone
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(28.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Surface(
                            modifier = Modifier.size(68.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Outlined.VideoLibrary,
                                    contentDescription = null,
                                    modifier = Modifier.size(32.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            "Pilih Video dari Galeri",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "Hapus bintik noise, pertajam detail, dan tingkatkan resolusi ke 1080p HD",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        AssistChip(
                            onClick = {},
                            label = { Text("MP4, MOV, MKV • Durasi > 1 Menit") }
                        )
                        Spacer(modifier = Modifier.height(20.dp))
                        Button(
                            onClick = onPickVideo,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Pilih Video")
                        }

                        if (hasActiveVideo) {
                            Spacer(modifier = Modifier.height(10.dp))
                            FilledTonalButton(
                                onClick = onResumeEditor,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Icon(Icons.Outlined.Edit, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Lanjutkan Edit Video Sebelumnya")
                            }
                        }
                    }
                }
            }

            // Features List
            item {
                Text("KEMAMPUAN ENGINE", style = MaterialTheme.typography.labelLarge)
            }
            item {
                FeatureRow(
                    icon = Icons.Outlined.Speed,
                    title = "GPU Shader Akselerasi",
                    desc = "Bilateral denoise & adaptive sharpening instan",
                    badge = "Real-time"
                )
            }
            item {
                FeatureRow(
                    icon = Icons.Outlined.AllInclusive,
                    title = "Unrestricted Length",
                    desc = "Streaming per-frame anti-OOM untuk video > 1 menit",
                    badge = "Tanpa Batas"
                )
            }
            item {
                FeatureRow(
                    icon = Icons.Outlined.Security,
                    title = "100% On-Device Processing",
                    desc = "Pemrosesan lokal di chip HP tanpa unggah ke server",
                    badge = "Privat"
                )
            }
        }
    }
}

@Composable
fun FeatureRow(icon: ImageVector, title: String, desc: String, badge: String) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.size(44.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            SuggestionChip(
                onClick = {},
                label = { Text(badge, style = MaterialTheme.typography.labelSmall) }
            )
        }
    }
}
