package com.zeinatsu.clearvibe.engine

import android.content.Context

enum class AiEngineType(
    val id: String,
    val title: String,
    val subtitle: String,
    val description: String,
    val assetFileName: String,
    val signedNormalizedInput: Boolean,
    val sharpnessBoost: Float,
    val denoiseBoost: Float,
    val clarityBoost: Float
) {
    ONNX_GENERAL_SR(
        id = "onnx_realesrgan_general",
        title = "ONNX Real-ESRGAN General AI",
        subtitle = "Built-in ONNX • Restorasi Detail & Video Umum",
        description = "Model neural Real-ESRGAN General dengan penguatan detail dan kejernihan tinggi untuk membersihkan noise serta mempertegas tekstur video.",
        assetFileName = "detail_sr.onnx",
        signedNormalizedInput = false,
        sharpnessBoost = 1.35f,
        denoiseBoost = 1.15f,
        clarityBoost = 1.35f
    ),
    ONNX_FACE_AI(
        id = "onnx_gfpgan_face",
        title = "ONNX GFPGAN v1.4 Face AI",
        subtitle = "Built-in ONNX • Restorasi Wajah & Potret Tajam",
        description = "Model AI rekonstruksi wajah dipadukan detail boost dan denoise terkontrol agar wajah serta detail sekitar lebih jelas.",
        assetFileName = "face_restorer.onnx",
        signedNormalizedInput = true,
        sharpnessBoost = 1.30f,
        denoiseBoost = 1.20f,
        clarityBoost = 1.30f
    ),
    OPENGL_FAST(
        id = "opengl_fast_shader",
        title = "OpenGL ES Skin-Aware Shader (Cepat)",
        subtitle = "Built-in GPU • Optimal untuk Video Panjang > 1 Menit",
        description = "Pemrosesan GPU cepat dengan penajaman dan kejernihan diperkuat untuk video berdurasi panjang.",
        assetFileName = "",
        signedNormalizedInput = false,
        sharpnessBoost = 1.40f,
        denoiseBoost = 1.20f,
        clarityBoost = 1.40f
    );

    companion object {
        fun fromId(id: String?): AiEngineType =
            entries.firstOrNull { it.id == id } ?: ONNX_GENERAL_SR
    }
}

object AiEnginePrefs {
    private const val PREFS_NAME = "clearvibe_prefs"
    private const val KEY_SELECTED_ENGINE = "selected_ai_engine"

    fun loadEngine(context: Context): AiEngineType {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AiEngineType.fromId(prefs.getString(KEY_SELECTED_ENGINE, AiEngineType.ONNX_GENERAL_SR.id))
    }

    fun saveEngine(context: Context, engine: AiEngineType) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SELECTED_ENGINE, engine.id).commit()
    }
}
