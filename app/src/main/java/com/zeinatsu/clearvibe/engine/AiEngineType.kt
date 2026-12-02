package com.zeinatsu.clearvibe.engine

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

enum class AiEngineType(
    val id: String,
    val title: String,
    val subtitle: String,
    val description: String,
    val requiresModelDownload: Boolean,
    val scaleFactor: Int,
    val modelBaseName: String,
    val sizeLabel: String,
    val paramUrls: List<String>,
    val binUrls: List<String>,
    val sharpnessBoost: Float,
    val denoiseBoost: Float,
    val clarityBoost: Float
) {
    OPENGL_SHADER(
        id = "opengl_cas_bilateral",
        title = "OpenGL ES CAS + Skin-Aware Shader",
        subtitle = "Built-in • 0 MB • Optimal untuk video > 1 menit",
        description = "Menggabungkan peredam bintik tepi (edge-preserving denoise), perlindungan tekstur kulit wajah, dan penajaman adaptif real-time.",
        requiresModelDownload = false,
        scaleFactor = 1,
        modelBaseName = "",
        sizeLabel = "0 MB",
        paramUrls = emptyList(),
        binUrls = emptyList(),
        sharpnessBoost = 1.0f,
        denoiseBoost = 1.0f,
        clarityBoost = 1.0f
    ),
    SPAN_VULKAN(
        id = "span_ncnn_vulkan",
        title = "Neural SR-x2 Fast (NCNN Vulkan)",
        subtitle = "Fase 2 • ~2.5 MB • Restorasi Wajah & Video Umum",
        description = "Jaringan neural ringan super-resolution untuk memulihkan tekstur wajah dan video terkompresi di GPU Vulkan (kompatibel Exynos Mali/Xclipse).",
        requiresModelDownload = true,
        scaleFactor = 2,
        modelBaseName = "realesr-animevideov3",
        sizeLabel = "~2.5 MB",
        paramUrls = listOf(
            "https://raw.githubusercontent.com/nihui/realesrgan-ncnn-vulkan/master/models/realesr-animevideov3.param",
            "https://cdn.jsdelivr.net/gh/nihui/realesrgan-ncnn-vulkan@master/models/realesr-animevideov3.param",
            "https://raw.githubusercontent.com/xinntao/Real-ESRGAN-ncnn-vulkan/master/models/realesr-animevideov3.param"
        ),
        binUrls = listOf(
            "https://raw.githubusercontent.com/nihui/realesrgan-ncnn-vulkan/master/models/realesr-animevideov3.bin",
            "https://media.githubusercontent.com/media/nihui/realesrgan-ncnn-vulkan/master/models/realesr-animevideov3.bin",
            "https://cdn.jsdelivr.net/gh/nihui/realesrgan-ncnn-vulkan@master/models/realesr-animevideov3.bin",
            "https://raw.githubusercontent.com/xinntao/Real-ESRGAN-ncnn-vulkan/master/models/realesr-animevideov3.bin"
        ),
        sharpnessBoost = 1.05f,
        denoiseBoost = 1.10f,
        clarityBoost = 1.08f
    ),
    REALESRGAN_VULKAN(
        id = "realesrgan_x4_vulkan",
        title = "RealESRGAN-x4plus Anime (NCNN Vulkan)",
        subtitle = "Fase 2 • ~17.9 MB • Anime & Rekonstruksi Detail Tinggi",
        description = "Upscaler neural 4x tajam untuk garis animasi 2D, ilustrasi, dan rekonstruksi tepi resolusi rendah melalui GPU Vulkan.",
        requiresModelDownload = true,
        scaleFactor = 4,
        modelBaseName = "realesrgan-x4plus-anime",
        sizeLabel = "~17.9 MB",
        paramUrls = listOf(
            "https://raw.githubusercontent.com/nihui/realesrgan-ncnn-vulkan/master/models/realesrgan-x4plus-anime.param",
            "https://cdn.jsdelivr.net/gh/nihui/realesrgan-ncnn-vulkan@master/models/realesr-x4plus-anime.param",
            "https://raw.githubusercontent.com/xinntao/Real-ESRGAN-ncnn-vulkan/master/models/realesr-x4plus-anime.param"
        ),
        binUrls = listOf(
            "https://raw.githubusercontent.com/nihui/realesrgan-ncnn-vulkan/master/models/realesr-x4plus-anime.bin",
            "https://media.githubusercontent.com/media/nihui/realesrgan-ncnn-vulkan/master/models/realesr-x4plus-anime.bin",
            "https://cdn.jsdelivr.net/gh/nihui/realesrgan-ncnn-vulkan@master/models/realesr-x4plus-anime.bin",
            "https://raw.githubusercontent.com/xinntao/Real-ESRGAN-ncnn-vulkan/master/models/realesr-x4plus-anime.bin"
        ),
        sharpnessBoost = 1.12f,
        denoiseBoost = 1.08f,
        clarityBoost = 1.15f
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
