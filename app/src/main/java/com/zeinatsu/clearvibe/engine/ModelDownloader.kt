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
        return paramFile.exists() && paramFile.length() > 30L &&
            binFile.exists() && binFile.length() > 10_000L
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

        var lastError = "Koneksi terputus atau server tidak merespons"

        try {
            onProgress(3)
            val paramResult = downloadFromFirstAvailableUrl(
                urls = engine.paramUrls.filter { it.endsWith(".param") },
                destination = paramTmp,
                onProgress = { pct -> onProgress((pct * 0.15f).toInt().coerceIn(3, 18)) }
            )
            if (paramResult.isFailure) {
                lastError = "Param: ${paramResult.exceptionOrNull()?.message ?: "gagal"}"
                throw IllegalStateException(lastError)
            }
            if (!isValidNcnnParam(paramTmp)) {
                lastError = "Param: isi file bukan format NCNN valid"
                throw IllegalStateException(lastError)
            }

            val binResult = downloadFromFirstAvailableUrl(
                urls = engine.binUrls.filter { it.endsWith(".bin") },
                destination = binTmp,
                onProgress = { pct -> onProgress((18 + pct * 0.81f).toInt().coerceIn(18, 99)) }
            )
            if (binResult.isFailure) {
                lastError = "Bin: ${binResult.exceptionOrNull()?.message ?: "gagal"}"
                throw IllegalStateException(lastError)
            }
            if (!binTmp.exists() || binTmp.length() < 10_000L) {
                lastError = "Bin: ukuran file terlalu kecil (${binTmp.length()} B)"
                throw IllegalStateException(lastError)
            }

            if (paramFile.exists()) paramFile.delete()
            if (binFile.exists()) binFile.delete()

            if (!paramTmp.renameTo(paramFile) || !binTmp.renameTo(binFile)) {
                lastError = "Gagal memindahkan file ke folder internal"
                throw IllegalStateException(lastError)
            }

            onProgress(100)
            Result.success(paramFile to binFile)
        } catch (e: Exception) {
            runCatching { if (paramTmp.exists()) paramTmp.delete() }
            runCatching { if (binTmp.exists()) binTmp.delete() }
            Result.failure(IllegalStateException(e.message ?: lastError))
        }
    }

    private fun isValidNcnnParam(file: File): Boolean {
        if (!file.exists() || file.length() < 20L) return false
        return runCatching {
            val text = file.readText(Charsets.UTF_8).trimStart()
            if (text.startsWith("<!DOCTYPE", ignoreCase = true) ||
                text.startsWith("<html", ignoreCase = true) ||
                text.startsWith("404:", ignoreCase = true)
            ) {
                return@runCatching false
            }
            text.startsWith("7767517") || text.contains("Input") || text.contains("Convolution")
        }.getOrDefault(false)
    }

    private fun downloadFromFirstAvailableUrl(
        urls: List<String>,
        destination: File,
        onProgress: (Int) -> Unit
    ): Result<Unit> {
        var reason = "Tidak ada URL yang berhasil"
        for (url in urls) {
            val single = downloadSingleFile(url, destination, onProgress)
            if (single.isSuccess) {
                return Result.success(Unit)
            }
            reason = single.exceptionOrNull()?.message ?: reason
            runCatching { if (destination.exists()) destination.delete() }
        }
        return Result.failure(IllegalStateException(reason))
    }

    private fun downloadSingleFile(
        urlString: String,
        destination: File,
        onProgress: (Int) -> Unit
    ): Result<Unit> {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) ClearVibe")
                setRequestProperty("Accept", "*/*")
            }
            connection.connect()
            val code = connection.responseCode
            if (code !in 200..299) {
                return Result.failure(IllegalStateException("HTTP $code"))
            }

            val totalBytes = connection.contentLengthLong
            var downloaded = 0L

            connection.inputStream.buffered(16 * 1024).use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (totalBytes > 0L) {
                            val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            onProgress(pct)
                        } else {
                            onProgress(50)
                        }
                    }
                    output.flush()
                }
            }
            if (destination.exists() && destination.length() > 0L) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("File kosong"))
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.javaClass.simpleName + ": " + (e.message ?: "error")))
        } finally {
            runCatching { connection?.disconnect() }
        }
    }
}
