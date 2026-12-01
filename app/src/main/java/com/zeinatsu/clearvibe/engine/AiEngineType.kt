package com.zeinatsu.clearvibe.engine

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

enum class AiEngineType(
    val id: String,
    val title: String,
    val subtitle: String,
    val description: String,
    val requiresVulkan: Boolean,
    val sharpnessBoost: Float,
    val denoiseBoost: Float,
    val clarityBoost: Float
) {
    OPENGL_SHADER(
        id = "opengl_cas_bilateral",
        title = "OpenGL ES CAS + Bilateral Shader",
        subtitle = "Built-in • 0 MB • Optimal untuk video > 1 menit",
        description = "Menggabungkan peredam bintik tepi (edge-preserving denoise) dan penajaman adaptif kontras tinggi secara real-time.",
        requiresVulkan = false,
        sharpnessBoost = 1.0f,
        denoiseBoost = 1.0f,
        clarityBoost = 1.0f
    ),
    SPAN_VULKAN(
        id = "span_ncnn_vulkan",
        title = "SPAN Super-Resolution (NCNN Vulkan)",
        subtitle = "Fase 2 • ~7.4 MB • Restorasi Wajah & Detail",
        description = "Profil neural ringan untuk memulihkan tekstur wajah buram dan kompresi berat pada klip pendek (mendukung GPU Vulkan termasuk Exynos Mali/Xclipse).",
        requiresVulkan = true,
        sharpnessBoost = 1.15f,
        denoiseBoost = 1.20f,
        clarityBoost = 1.12f
    ),
    REALESRGAN_VULKAN(
        id = "realesrgan_x4_vulkan",
        title = "RealESRGAN-General-x4v3 (Vulkan)",
        subtitle = "Fase 2 • ~14.2 MB • Anime & Ilustrasi 2D",
        description = "Profil upscaler tajam untuk garis animasi 2D dan rekonstruksi tepi resolusi rendah melalui jalur GPU Vulkan.",
        requiresVulkan = true,
        sharpnessBoost = 1.25f,
        denoiseBoost = 1.15f,
        clarityBoost = 1.20f
    );

    companion object {
        fun fromId(id: String?): AiEngineType =
            entries.firstOrNull { it.id == id } ?: OPENGL_SHADER
    }
}

object AiEnginePrefs {
    private const val PREFS_NAME = "clearvibe_prefs"
    private const val KEY_SELECTED_ENGINE = "selected_ai_engine"

    fun loadEngine(context: Context): AiEngineType {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AiEngineType.fromId(prefs.getString(KEY_SELECTED_ENGINE, AiEngineType.OPENGL_SHADER.id))
    }

    fun saveEngine(context: Context, engine: AiEngineType) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SELECTED_ENGINE, engine.id).commit()
    }

    fun hasVulkanSupport(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        return context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION)
    }
}
