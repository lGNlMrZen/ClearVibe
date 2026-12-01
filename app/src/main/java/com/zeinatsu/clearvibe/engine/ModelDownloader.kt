package com.zeinatsu.clearvibe.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object ModelDownloader {

    private fun getModelsDir(context: Context): File {
        return File(context.filesDir, "ncnn_models").apply {
            if (!exists()) mkdirs()
        }
    }

    fun getModelFiles(context: Context, engine: AiEngineType): Pair<File, File> {
        val dir = getModelsDir(context)
        val paramFile = File(dir, "${engine.modelBaseName}.param")
        val binFile = File(dir, "${engine.modelBaseName}.bin")
        return paramFile to binFile
    }

    fun isModelInstalled(context: Context, engine: AiEngineType): Boolean {
        if (!engine.requiresModelDownload) return true
        val (paramFile, binFile) = getModelFiles(context, engine)
        return paramFile.exists() && paramFile.length() > 100L &&
            binFile.exists() && binFile.length() > 100_000L
    }

    fun deleteModel(context: Context, engine: AiEngineType) {
        if (!engine.requiresModelDownload) return
        val (paramFile, binFile) = getModelFiles(context, engine)
        runCatching { if (paramFile.exists()) paramFile.delete() }
        runCatching { if (binFile.exists()) binFile.delete() }
        if (AiEnginePrefs.loadEngine(context) == engine) {
            AiEnginePrefs.saveEngine(context, AiEngineType.OPENGL_SHADER)
        }
    }

    suspend fun downloadModel(
        context: Context,
        engine: AiEngineType,
        onProgress: (Int) -> Unit
    ): Result<Pair<File, File>> = withContext(Dispatchers.IO) {
        if (!engine.requiresModelDownload) {
            return@withContext Result.success(getModelFiles(context, engine))
        }

        val (paramFile, binFile) = getModelFiles(context, engine)
        val paramTmp = File(paramFile.parentFile, "${paramFile.name}.tmp")
        val binTmp = File(binFile.parentFile, "${binFile.name}.tmp")

        try {
            onProgress(1)
            val paramOk = downloadFileWithFallback(
                primaryUrl = engine.paramUrl,
                mirrorUrl = engine.mirrorParamUrl,
                destination = paramTmp,
                onChunkProgress = { p -> onProgress((p * 0.08f).toInt().coerceIn(1, 8)) }
            )
            if (!paramOk || !isValidNcnnParam(paramTmp)) {
                throw IllegalStateException("File .param model tidak valid atau gagal diunduh")
            }

            val binOk = downloadFileWithFallback(
                primaryUrl = engine.binUrl,
                mirrorUrl = engine.mirrorBinUrl,
                destination = binTmp,
                onChunkProgress = { p -> onProgress((8 + p * 0.92f).toInt().coerceIn(8, 99)) }
            )
            if (!binOk || binTmp.length() < 100_000L) {
                throw IllegalStateException("File .bin bobot model gagal diunduh")
            }

            if (paramFile.exists()) paramFile.delete()
            if (binFile.exists()) binFile.delete()

            if (!paramTmp.renameTo(paramFile) || !binTmp.renameTo(binFile)) {
                throw IllegalStateException("Gagal menyimpan file model ke penyimpanan internal")
            }

            onProgress(100)
            Result.success(paramFile to binFile)
        } catch (e: Exception) {
            runCatching { if (paramTmp.exists()) paramTmp.delete() }
            runCatching { if (binTmp.exists()) binTmp.delete() }
            Result.failure(e)
        }
    }

    private fun isValidNcnnParam(file: File): Boolean {
        if (!file.exists() || file.length() < 50L) return false
        return runCatching {
            file.bufferedReader().use { reader ->
                val firstLine = reader.readLine()?.trim() ?: ""
                firstLine.startsWith("7767517")
            }
        }.getOrDefault(false)
    }

    private fun downloadFileWithFallback(
        primaryUrl: String,
        mirrorUrl: String,
        destination: File,
        onChunkProgress: (Int) -> Unit
    ): Boolean {
        if (downloadSingleUrl(primaryUrl, destination, onChunkProgress)) return true
        if (mirrorUrl.isNotBlank() && downloadSingleUrl(mirrorUrl, destination, onChunkProgress)) return true
        return false
    }

    private fun downloadSingleUrl(
        urlString: String,
        destination: File,
        onChunkProgress: (Int) -> Unit
    ): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                requestMethod = "GET"
            }
            connection.connect()
            if (connection.responseCode !in 200..299) return false

            val totalBytes = connection.contentLengthLong
            var downloadedBytes = 0L

            connection.inputStream.use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloadedBytes += read
                        if (totalBytes > 0L) {
                            val pct = ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            onChunkProgress(pct)
                        }
                    }
                    output.flush()
                }
            }
            true
        } catch (_: Exception) {
            false
        } finally {
            runCatching { connection?.disconnect() }
        }
    }
}
