package com.zeinatsu.clearvibe.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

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

        var connection: HttpURLConnection? = null
        try {
            onProgress(2)
            val url = URL(engine.releaseZipUrl)
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 45_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "ClearVibe-Android")
            }
            connection.connect()
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("Server merespons HTTP ${connection.responseCode}")
            }

            val totalBytes = connection.contentLengthLong
            var readBytesTotal = 0L
            var foundParam = false
            var foundBin = false

            val targetParamName = "${engine.modelBaseName}.param"
            val targetBinName = "${engine.modelBaseName}.bin"

            ZipInputStream(connection.inputStream.buffered(32 * 1024)).use { zipIn ->
                while (true) {
                    val entry = zipIn.nextEntry ?: break
                    val entryName = entry.name.substringAfterLast('/')
                    if (!entry.isDirectory && (entryName == targetParamName || entryName == targetBinName)) {
                        val outTarget = if (entryName == targetParamName) paramTmp else binTmp
                        FileOutputStream(outTarget).use { out ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val r = zipIn.read(buf)
                                if (r == -1) break
                                out.write(buf, 0, r)
                                readBytesTotal += r
                                if (totalBytes > 0L) {
                                    val pct = ((readBytesTotal * 95L) / totalBytes).toInt().coerceIn(5, 95)
                                    onProgress(pct)
                                } else {
                                    onProgress(45)
                                }
                            }
                            out.flush()
                        }
                        if (entryName == targetParamName) foundParam = true
                        if (entryName == targetBinName) foundBin = true
                    }
                    zipIn.closeEntry()
                    if (foundParam && foundBin) break
                }
            }

            if (!foundParam || !paramTmp.exists() || paramTmp.length() < 50L) {
                throw IllegalStateException("File $targetParamName tidak ditemukan di paket model")
            }
            if (!foundBin || !binTmp.exists() || binTmp.length() < 10_000L) {
                throw IllegalStateException("File $targetBinName tidak ditemukan di paket model")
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
        } finally {
            runCatching { connection?.disconnect() }
        }
    }
}
