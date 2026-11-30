package com.zeinatsu.clearvibe.engine

data class EnhanceParams(
    val sharpness: Float = 0.75f,   // 0.0 .. 1.5
    val denoise: Float = 0.40f,     // 0.0 .. 1.0
    val clarity: Float = 0.65f,     // 0.0 .. 1.0
    val upscale1080p: Boolean = true
)

enum class EnhancePreset(val label: String, val params: EnhanceParams) {
    NATURAL(
        "Alami (Natural)",
        EnhanceParams(sharpness = 0.75f, denoise = 0.40f, clarity = 0.55f, upscale1080p = true)
    ),
    HIGH_CLARITY(
        "Detail (High Clarity)",
        EnhanceParams(sharpness = 1.20f, denoise = 0.30f, clarity = 0.85f, upscale1080p = true)
    ),
    LIGHT_DENOISE(
        "Denoise Ringan",
        EnhanceParams(sharpness = 0.55f, denoise = 0.85f, clarity = 0.30f, upscale1080p = true)
    ),
    ANIME_2D(
        "Anime 2D",
        EnhanceParams(sharpness = 1.05f, denoise = 0.70f, clarity = 0.75f, upscale1080p = true)
    ),
    MANUAL(
        "Manual",
        EnhanceParams(sharpness = 0.80f, denoise = 0.40f, clarity = 0.60f, upscale1080p = true)
    )
}

data class VideoMetadata(
    val displayName: String,
    val width: Int,
    val height: Int,
    val rotation: Int,
    val durationMs: Long,
    val bitrate: Int,
    val fps: Int
) {
    val displayWidth: Int get() = if (rotation == 90 || rotation == 270) height else width
    val displayHeight: Int get() = if (rotation == 90 || rotation == 270) width else height
    val estimatedTotalFrames: Int get() = ((durationMs / 1000.0) * fps).toInt().coerceAtLeast(1)
}
