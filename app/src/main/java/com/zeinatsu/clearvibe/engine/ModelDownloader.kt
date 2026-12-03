package com.zeinatsu.clearvibe.engine

import android.content.Context
import java.io.File

object ModelDownloader {

    fun isModelInstalled(context: Context, engine: AiEngineType): Boolean {
        return OnnxEnhancerEngine.isModelAvailable(context, engine)
    }

    fun getModelFile(context: Context, engine: AiEngineType): File? {
        if (engine.assetFileName.isBlank()) return null
        val localFile = File(context.filesDir, "onnx_models/${engine.assetFileName}")
        return if (localFile.exists()) localFile else null
    }

    fun deleteModel(context: Context, engine: AiEngineType) {
        if (engine.assetFileName.isBlank()) return
        val localFile = File(context.filesDir, "onnx_models/${engine.assetFileName}")
        runCatching { if (localFile.exists()) localFile.delete() }
        if (AiEnginePrefs.loadEngine(context) == engine) {
            AiEnginePrefs.saveEngine(context, AiEngineType.OPENGL_FAST)
        }
    }

    suspend fun downloadModel(
        context: Context,
        engine: AiEngineType,
        onProgress: (Int) -> Unit = {}
    ): Result<Boolean> {
        onProgress(50)
        val ok = OnnxEnhancerEngine.isModelAvailable(context, engine)
        onProgress(100)
        return if (ok) {
            Result.success(true)
        } else {
            Result.failure(IllegalStateException("Model ${engine.assetFileName} tidak tersedia di assets"))
        }
    }
}
