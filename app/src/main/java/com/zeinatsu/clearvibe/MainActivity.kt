package com.zeinatsu.clearvibe

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.zeinatsu.clearvibe.service.RenderStatus
import com.zeinatsu.clearvibe.ui.EnhanceViewModel
import com.zeinatsu.clearvibe.ui.screens.EditorScreen
import com.zeinatsu.clearvibe.ui.screens.HomeScreen
import com.zeinatsu.clearvibe.ui.screens.ModelsScreen
import com.zeinatsu.clearvibe.ui.screens.QueueScreen
import com.zeinatsu.clearvibe.ui.screens.RenderingProgressBottomSheet
import com.zeinatsu.clearvibe.ui.screens.SettingsScreen
import com.zeinatsu.clearvibe.ui.screens.SplashScreen
import com.zeinatsu.clearvibe.ui.theme.ClearVibeTheme
import com.zeinatsu.clearvibe.ui.theme.LocalThemeController
import com.zeinatsu.clearvibe.ui.theme.PastelPalette
import com.zeinatsu.clearvibe.ui.theme.ThemeController
import com.zeinatsu.clearvibe.ui.theme.ThemeMode

sealed class Screen(val route: String, val title: String, val icon: ImageVector) {
    data object Home : Screen("home", "Tingkatkan", Icons.Outlined.AutoAwesome)
    data object Models : Screen("models", "Model AI", Icons.Outlined.Psychology)
    data object Queue : Screen("queue", "Antrean", Icons.Outlined.HourglassEmpty)
    data object Settings : Screen("settings", "Pengaturan", Icons.Outlined.Settings)
    data object Editor : Screen("editor", "Editor", Icons.Outlined.Edit)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val prefs = getSharedPreferences("clearvibe_prefs", Context.MODE_PRIVATE)
        val initialMode = runCatching {
            ThemeMode.valueOf(prefs.getString("theme_mode", ThemeMode.Light.name) ?: ThemeMode.Light.name)
        }.getOrDefault(ThemeMode.Light)
        val initialPalette = runCatching {
            PastelPalette.valueOf(prefs.getString("pastel_palette", PastelPalette.SkyBlue.name) ?: PastelPalette.SkyBlue.name)
        }.getOrDefault(PastelPalette.SkyBlue)
        val initialAnim = prefs.getBoolean("smooth_anim", true)

        setContent {
            val vm: EnhanceViewModel = viewModel()
            val uiState by vm.uiState.collectAsState()

            var showSplash by remember { mutableStateOf(true) }
            var themeMode by remember { mutableStateOf(initialMode) }
            var currentPalette by remember { mutableStateOf(initialPalette) }
            var smoothAnimations by remember { mutableStateOf(initialAnim) }
            var isRenderingSheetVisible by remember { mutableStateOf(false) }
            var keepScreenAwake by remember { mutableStateOf(true) }

            val notifPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { }

            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            // Kelola WakeLock layar saat rendering berjalan
            val isRendering = uiState.renderStatus is RenderStatus.Running
            DisposableEffect(isRendering, keepScreenAwake) {
                if (isRendering && keepScreenAwake) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                onDispose {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            val themeController = remember(themeMode, currentPalette, smoothAnimations) {
                ThemeController(
                    currentThemeMode = themeMode,
                    currentPalette = currentPalette,
                    smoothAnimations = smoothAnimations,
                    onThemeModeChange = {
                        themeMode = it
                        prefs.edit().putString("theme_mode", it.name).apply()
                    },
                    onPaletteChange = {
                        currentPalette = it
                        prefs.edit().putString("pastel_palette", it.name).apply()
                    },
                    onSmoothAnimationsChange = {
                        smoothAnimations = it
                        prefs.edit().putBoolean("smooth_anim", it).apply()
                    }
                )
            }

            CompositionLocalProvider(LocalThemeController provides themeController) {
                ClearVibeTheme(
                    themeMode = themeMode,
                    palette = currentPalette,
                    smoothAnimations = smoothAnimations
                ) {
                    if (showSplash) {
                        SplashScreen(
                            onFinished = { showSplash = false }
                        )
                    } else {
                        val navController = rememberNavController()
                        val navBackStackEntry by navController.currentBackStackEntryAsState()
                        val currentDestination = navBackStackEntry?.destination?.route

                        val videoPickerLauncher = rememberLauncherForActivityResult(
                            ActivityResultContracts.PickVisualMedia()
                        ) { uri ->
                            if (uri != null) {
                                vm.onVideoSelected(uri) {
                                    navController.navigate(Screen.Editor.route) {
                                        launchSingleTop = true
                                    }
                                }
                            }
                        }

                        Scaffold(
                            bottomBar = {
                                if (currentDestination != Screen.Editor.route) {
                                    NavigationBar {
                                        val items = listOf(
                                            Screen.Home,
                                            Screen.Models,
                                            Screen.Queue,
                                            Screen.Settings
                                        )
                                        items.forEach { screen ->
                                            val selected = currentDestination == screen.route
                                            NavigationBarItem(
                                                icon = { Icon(screen.icon, contentDescription = screen.title) },
                                                label = { Text(screen.title) },
                                                selected = selected,
                                                onClick = {
                                                    if (!selected) {
                                                        navController.navigate(screen.route) {
                                                            popUpTo(navController.graph.startDestinationId) {
                                                                saveState = true
                                                            }
                                                            launchSingleTop = true
                                                            restoreState = true
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        ) { innerPadding ->
                            NavHost(
                                navController = navController,
                                startDestination = Screen.Home.route,
                                modifier = Modifier.padding(innerPadding)
                            ) {
                                composable(Screen.Home.route) {
                                    HomeScreen(
                                        hasActiveVideo = uiState.selectedUri != null,
                                        onPickVideo = {
                                            videoPickerLauncher.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                            )
                                        },
                                        onResumeEditor = {
                                            navController.navigate(Screen.Editor.route)
                                        },
                                        onNavigateToSettings = {
                                            navController.navigate(Screen.Settings.route)
                                        }
                                    )
                                }
                                composable(Screen.Models.route) {
                                    ModelsScreen()
                                }
                                composable(Screen.Queue.route) {
                                    QueueScreen(
                                        state = uiState,
                                        onOpenProgressSheet = { isRenderingSheetVisible = true }
                                    )
                                }
                                composable(Screen.Settings.route) {
                                    SettingsScreen(
                                        onBack = {
                                            if (!navController.popBackStack()) {
                                                navController.navigate(Screen.Home.route)
                                            }
                                        }
                                    )
                                }
                                composable(Screen.Editor.route) {
                                    EditorScreen(
                                        state = uiState,
                                        onBack = { navController.popBackStack() },
                                        onSelectPreset = vm::applyPreset,
                                        onUpdateParams = vm::updateParams,
                                        onStartRender = {
                                            vm.startExport()
                                            isRenderingSheetVisible = true
                                        }
                                    )
                                }
                            }

                            if (isRenderingSheetVisible) {
                                RenderingProgressBottomSheet(
                                    state = uiState,
                                    keepScreenAwake = keepScreenAwake,
                                    onKeepScreenAwakeChange = { keepScreenAwake = it },
                                    onCancelRender = {
                                        vm.cancelExport()
                                        isRenderingSheetVisible = false
                                    },
                                    onDismiss = {
                                        if (uiState.renderStatus !is RenderStatus.Running) {
                                            vm.dismissRenderStatus()
                                        }
                                        isRenderingSheetVisible = false
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
