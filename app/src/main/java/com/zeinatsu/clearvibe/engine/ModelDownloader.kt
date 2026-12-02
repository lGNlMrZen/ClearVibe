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
        return paramFile.exists() && paramFile.length() > 50L &&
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

        try {
            onProgress(3)
            val validParamUrls = engine.paramUrls.filter { it.endsWith(".param") }
            val paramDownloaded = downloadFromFirstAvailableUrl(
                urls = validParamUrls,
                destination = paramTmp,
                onProgress = { pct -> onProgress((pct * 0.12f).toInt().coerceIn(3, 15)) }
            )
            if (!paramDownloaded || !isValidNcnnParam(paramTmp)) {
                throw IllegalStateException("Gagal mengunduh file .param model")
            }

            val binDownloaded = downloadFromFirstAvailableUrl(
                urls = engine.binUrls,
                destination = binTmp,
                onProgress = { pct -> onProgress((15 + pct * 0.84f).toInt().coerceIn(15, 99)) }
            )
            if (!binDownloaded || !binTmp.exists() || binTmp.length() < 10_000L) {
                throw IllegalStateException("Gagal mengunduh file .bin bobot model")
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
        if (!file.exists() || file.length() < 30L) return false
        return runCatching {
            file.bufferedReader().use { reader ->
                val firstLine = reader.readLine()?.trim() ?: ""
                firstLine.startsWith("7767517")
            }
        }.getOrDefault(false)
    }

    private fun downloadFromFirstAvailableUrl(
        urls: List<String>,
        destination: File,
        onProgress: (Int) -> Unit
    ): Boolean {
        for (url in urls) {
            if (downloadSingleFile(url, destination, onProgress)) {
                return true
            }
            runCatching { if (destination.exists()) destination.delete() }
        }
        return false
    }

    private fun downloadSingleFile(
        urlString: String,
        destination: File,
        onProgress: (Int) -> Unit
    ): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Mozilla/5.0 ClearVibe-Android")
            }
            connection.connect()
            if (connection.responseCode !in 200..299) return false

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
            destination.exists() && destination.length() > 0L
        } catch (_: Exception) {
            false
        } finally {
            runCatching { connection?.disconnect() }
        }
    }
}
