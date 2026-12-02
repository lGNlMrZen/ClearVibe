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

    fun hasBundledAsset(context: Context, engine: AiEngineType): Boolean {
        if (!engine.requiresModelDownload || engine.modelBaseName.isBlank()) return false
        val pAsset = "models/${engine.modelBaseName}.param"
        val bAsset = "models/${engine.modelBaseName}.bin"
        return runCatching {
            val pOk = context.assets.open(pAsset).use { it.read() != -1 }
            val bOk = context.assets.open(bAsset).use { it.read() != -1 }
            pOk && bOk
        }.getOrDefault(false)
    }

    fun isModelInstalled(context: Context, engine: AiEngineType): Boolean {
        if (!engine.requiresModelDownload) return true
        val (paramFile, binFile) = getModelFiles(context, engine)
        return paramFile.exists() && paramFile.length() > 20L &&
            binFile.exists() && binFile.length() >= 100L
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
            onProgress(15)

            if (hasBundledAsset(context, engine)) {
                copyAssetToFile(context, "models/${engine.modelBaseName}.param", paramTmp)
                onProgress(50)
                copyAssetToFile(context, "models/${engine.modelBaseName}.bin", binTmp)
                onProgress(90)
            } else {
                val pErr = downloadFromUrls(engine.paramUrls, paramTmp) { p ->
                    onProgress((15 + p * 0.25f).toInt().coerceIn(15, 40))
                }
                if (pErr != null) {
                    throw IllegalStateException("Gagal mengunduh file .param ($pErr)")
                }

                val bErr = downloadFromUrls(engine.binUrls, binTmp) { p ->
                    onProgress((40 + p * 0.55f).toInt().coerceIn(40, 95))
                }
                if (bErr != null) {
                    throw IllegalStateException("Gagal mengunduh file .bin ($bErr)")
                }
            }

            if (!paramTmp.exists() || paramTmp.length() < 20L || !binTmp.exists() || binTmp.length() < 100L) {
                throw IllegalStateException("File model tidak lengkap")
            }

            if (paramFile.exists()) paramFile.delete()
            if (binFile.exists()) binFile.delete()

            if (!paramTmp.renameTo(paramFile) || !binTmp.renameTo(binFile)) {
                throw IllegalStateException("Gagal menyimpan file model ke folder internal")
            }

            onProgress(100)
            Result.success(paramFile to binFile)
        } catch (e: Exception) {
            runCatching { if (paramTmp.exists()) paramTmp.delete() }
            runCatching { if (binTmp.exists()) binTmp.delete() }
            Result.failure(e)
        }
    }

    private fun copyAssetToFile(context: Context, assetPath: String, dest: File) {
        context.assets.open(assetPath).use { input ->
            FileOutputStream(dest).use { output ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val r = input.read(buf)
                    if (r == -1) break
                    output.write(buf, 0, r)
                }
                output.flush()
            }
        }
    }

    private fun downloadFromUrls(
        urls: List<String>,
        destination: File,
        onProgress: (Int) -> Unit
    ): String? {
        if (urls.isEmpty()) return "URL kosong"
        var lastReason = "Koneksi gagal"
        for (url in urls) {
            val res = downloadSingleFile(url, destination, onProgress)
            if (res == null) return null
            lastReason = res
            runCatching { if (destination.exists()) destination.delete() }
        }
        return lastReason
    }

    private fun downloadSingleFile(
        urlString: String,
        destination: File,
        onProgress: (Int) -> Unit
    ): String? {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Mozilla/5.0 ClearVibe")
            }
            connection.connect()
            val code = connection.responseCode
            if (code !in 200..299) return "HTTP $code"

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
                            onProgress(((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100))
                        } else {
                            onProgress(50)
                        }
                    }
                    output.flush()
                }
            }
            if (destination.exists() && destination.length() > 0L) null else "File kosong"
        } catch (e: Exception) {
            "${e.javaClass.simpleName}: ${e.message ?: "error"}"
        } finally {
            runCatching { connection?.disconnect() }
        }
    }
}
