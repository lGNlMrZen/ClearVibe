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
        description = "Model neural Real-ESRGAN General untuk membersihkan noise kompresi dan menajamkan detail objek/video secara nyata.",
        assetFileName = "detail_sr.onnx",
        signedNormalizedInput = false, // Input & output [0, 1]
        sharpnessBoost = 1.0f,
        denoiseBoost = 1.0f,
        clarityBoost = 1.05f
    ),
    ONNX_FACE_AI(
        id = "onnx_gfpgan_face",
        title = "ONNX GFPGAN v1.4 Face AI",
        subtitle = "Built-in ONNX • Restorasi Wajah & Potret Ala Wink",
        description = "Model AI khusus rekonstruksi wajah (mata, bibir, tekstur kulit) untuk video potret atau selfie buram.",
        assetFileName = "face_restorer.onnx",
        signedNormalizedInput = true, // Input & output [-1, 1]
        sharpnessBoost = 0.95f,
        denoiseBoost = 1.05f,
        clarityBoost = 1.05f
    ),
    OPENGL_FAST(
        id = "opengl_fast_shader",
        title = "OpenGL ES Skin-Aware Shader (Cepat)",
        subtitle = "Built-in GPU • Optimal untuk Video Panjang > 1 Menit",
        description = "Pemrosesan GPU real-time untuk video berdurasi panjang tanpa beban inferensi per frame.",
        assetFileName = "",
        signedNormalizedInput = false,
        sharpnessBoost = 1.15f,
        denoiseBoost = 1.10f,
        clarityBoost = 1.15f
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
