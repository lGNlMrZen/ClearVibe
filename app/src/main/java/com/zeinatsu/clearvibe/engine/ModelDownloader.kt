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
            context.assets.open(pAsset).use { it.available() > 0 || it.read() != -1 }
            context.assets.open(bAsset).use { it.available() > 0 || it.read() != -1 }
            true
        }.getOrDefault(false)
    }

    fun isModelInstalled(context: Context, engine: AiEngineType): Boolean {
        if (!engine.requiresModelDownload) return true
        val (paramFile, binFile) = getModelFiles(context, engine)
        return paramFile.exists() && paramFile.length() > 20L &&
            binFile.exists() && binFile.length() > 1_000L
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
            onProgress(10)

            // 1. Coba salin dari assets/models/ (hasil bundle GitHub Actions)
            if (hasBundledAsset(context, engine)) {
                copyAssetToFile(context, "models/${engine.modelBaseName}.param", paramTmp)
                onProgress(35)
                copyAssetToFile(context, "models/${engine.modelBaseName}.bin", binTmp)
                onProgress(85)
            } else {
                // 2. Fallback unduh langsung dari URL jika tidak ada di assets
                val pOk = downloadFromUrls(engine.paramUrls, paramTmp) { p ->
                    onProgress((p * 0.2f).toInt().coerceIn(10, 30))
                }
                if (!pOk) throw IllegalStateException("Gagal mengunduh file .param")

                val bOk = downloadFromUrls(engine.binUrls, binTmp) { p ->
                    onProgress((30 + p * 0.65f).toInt().coerceIn(30, 95))
                }
                if (!bOk) throw IllegalStateException("Gagal mengunduh file .bin")
            }

            if (!paramTmp.exists() || paramTmp.length() < 20L || !binTmp.exists() || binTmp.length() < 1_000L) {
                throw IllegalStateException("File model tidak lengkap di paket APK")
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
    ): Boolean {
        for (url in urls) {
            if (downloadSingleFile(url, destination, onProgress)) return true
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
                            onProgress(((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100))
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
