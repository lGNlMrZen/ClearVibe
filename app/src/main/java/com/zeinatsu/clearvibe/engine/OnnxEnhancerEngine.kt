package com.zeinatsu.clearvibe.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import kotlin.math.exp

object OnnxEnhancerEngine {

    private var ortEnv: OrtEnvironment? = null
    private var activeSession: OrtSession? = null
    private var loadedAssetName: String? = null

    fun isModelAvailable(context: Context, engine: AiEngineType): Boolean {
        if (engine.assetFileName.isBlank()) return true
        val localFile = File(context.filesDir, "onnx_models/${engine.assetFileName}")
        if (localFile.exists() && localFile.length() > 50_000L) return true
        return runCatching {
            context.assets.open("models/${engine.assetFileName}").use { it.read() != -1 }
        }.getOrDefault(false)
    }

    private fun ensureModelFile(context: Context, assetName: String): File? {
        if (assetName.isBlank()) return null
        val dir = File(context.filesDir, "onnx_models").apply {
            if (!exists()) mkdirs()
        }
        val outFile = File(dir, assetName)
        if (outFile.exists() && outFile.length() > 50_000L) return outFile

        return runCatching {
            val tmp = File(dir, "$assetName.tmp")
            context.assets.open("models/$assetName").use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val r = input.read(buf)
                        if (r == -1) break
                        output.write(buf, 0, r)
                    }
                    output.flush()
                }
            }
            if (tmp.length() > 50_000L) {
                if (outFile.exists()) outFile.delete()
                tmp.renameTo(outFile)
                outFile
            } else {
                tmp.delete()
                null
            }
        }.getOrNull()
    }

    @Synchronized
    private fun getOrCreateSession(context: Context, assetName: String): OrtSession? {
        if (activeSession != null && loadedAssetName == assetName) {
            return activeSession
        }
        val modelFile = ensureModelFile(context, assetName) ?: return null

        return runCatching {
            activeSession?.close()
            activeSession = null
            loadedAssetName = null

            val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(4)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                runCatching { addNnapi() }
            }
            val session = env.createSession(modelFile.absolutePath, opts)
            activeSession = session
            loadedAssetName = assetName
            session
        }.getOrNull()
    }

    fun enhanceBitmap(
        context: Context,
        source: Bitmap,
        params: EnhanceParams
    ): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return source

        val preferred = AiEnginePrefs.loadEngine(context)
        if (preferred == AiEngineType.OPENGL_FAST) {
            return applyDetailPolish(source, params, aiApplied = false)
        }

        val candidates = listOf(
            preferred,
            AiEngineType.ONNX_GENERAL_SR,
            AiEngineType.ONNX_FACE_AI
        ).distinct().filter { it.assetFileName.isNotBlank() }

        val targetEngine = candidates.firstOrNull { isModelAvailable(context, it) }
            ?: return applyDetailPolish(source, params, aiApplied = false)

        val session = getOrCreateSession(context, targetEngine.assetFileName)
            ?: return applyDetailPolish(source, params, aiApplied = false)

        val inputName = session.inputNames.firstOrNull()
            ?: return applyDetailPolish(source, params, aiApplied = false)

        val tensorInfo = session.inputInfo[inputName]?.info as? TensorInfo
        val shape = tensorInfo?.shape

        val fixedH = shape?.getOrNull(2)?.toInt()?.takeIf { it in 64..1024 }
        val fixedW = shape?.getOrNull(3)?.toInt()?.takeIf { it in 64..1024 }

        val (modelW, modelH) = if (fixedW != null && fixedH != null) {
            fixedW to fixedH
        } else {
            val maxSide = 256f
            val scale = minOf(1f, maxSide / maxOf(source.width, source.height))
            val w = ((source.width * scale).toInt() / 8 * 8).coerceAtLeast(64)
            val h = ((source.height * scale).toInt() / 8 * 8).coerceAtLeast(64)
            w to h
        }

        val env = ortEnv ?: return applyDetailPolish(source, params, aiApplied = false)

        val resizedIn = if (source.width == modelW && source.height == modelH) {
            source
        } else {
            Bitmap.createScaledBitmap(source, modelW, modelH, true)
        }

        val channelStride = modelW * modelH
        val pixels = IntArray(channelStride)
        resizedIn.getPixels(pixels, 0, modelW, 0, 0, modelW, modelH)
        if (resizedIn !== source && !resizedIn.isRecycled) {
            resizedIn.recycle()
        }

        val floatData = FloatArray(3 * channelStride)
        val signed = targetEngine.signedNormalizedInput

        for (i in 0 until channelStride) {
            val px = pixels[i]
            val r = ((px ushr 16) and 0xFF) / 255f
            val g = ((px ushr 8) and 0xFF) / 255f
            val b = (px and 0xFF) / 255f

            if (signed) {
                floatData[i] = r * 2f - 1f
                floatData[channelStride + i] = g * 2f - 1f
                floatData[2 * channelStride + i] = b * 2f - 1f
            } else {
                floatData[i] = r
                floatData[channelStride + i] = g
                floatData[2 * channelStride + i] = b
            }
        }

        val tensorShape = longArrayOf(1L, 3L, modelH.toLong(), modelW.toLong())
        val aiBitmap = runCatching {
            OnnxTensor.createTensor(env, FloatBuffer.wrap(floatData), tensorShape).use { inTensor ->
                session.run(mapOf(inputName to inTensor)).use { results ->
                    val outTensor = results.firstOrNull()?.value as? OnnxTensor ?: return@use null
                    val outShape = outTensor.info.shape
                    val outH = outShape.getOrNull(2)?.toInt()?.takeIf { it > 0 } ?: modelH
                    val outW = outShape.getOrNull(3)?.toInt()?.takeIf { it > 0 } ?: modelW
                    val outBuf = outTensor.floatBuffer
                    val outFloats = FloatArray(outBuf.remaining())
                    outBuf.get(outFloats)

                    val stride = outW * outH
                    val outPixels = IntArray(stride)
                    for (idx in 0 until stride) {
                        val rawR = if (idx < outFloats.size) outFloats[idx] else 0f
                        val rawG = if (stride + idx < outFloats.size) outFloats[stride + idx] else rawR
                        val rawB = if (2 * stride + idx < outFloats.size) outFloats[2 * stride + idx] else rawR

                        val rNorm = if (signed) (rawR * 0.5f + 0.5f).coerceIn(0f, 1f) else rawR.coerceIn(0f, 1f)
                        val gNorm = if (signed) (rawG * 0.5f + 0.5f).coerceIn(0f, 1f) else rawG.coerceIn(0f, 1f)
                        val bNorm = if (signed) (rawB * 0.5f + 0.5f).coerceIn(0f, 1f) else rawB.coerceIn(0f, 1f)

                        outPixels[idx] = Color.argb(
                            255,
                            (rNorm * 255f).toInt().coerceIn(0, 255),
                            (gNorm * 255f).toInt().coerceIn(0, 255),
                            (bNorm * 255f).toInt().coerceIn(0, 255)
                        )
                    }

                    val rawOut = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                    rawOut.setPixels(outPixels, 0, outW, 0, 0, outW, outH)
                    if (outW == source.width && outH == source.height) {
                        rawOut
                    } else {
                        Bitmap.createScaledBitmap(rawOut, source.width, source.height, true).also {
                            if (it !== rawOut && !rawOut.isRecycled) rawOut.recycle()
                        }
                    }
                }
            }
        }.getOrNull()

        return if (aiBitmap != null && !aiBitmap.isRecycled) {
            val polished = applyDetailPolish(aiBitmap, params, aiApplied = true)
            if (polished !== aiBitmap && !aiBitmap.isRecycled) aiBitmap.recycle()
            polished
        } else {
            applyDetailPolish(source, params, aiApplied = false)
        }
    }

    private fun applyDetailPolish(
        base: Bitmap,
        params: EnhanceParams,
        aiApplied: Boolean
    ): Bitmap {
        val w = base.width
        val h = base.height
        val src = IntArray(w * h)
        val dst = IntArray(w * h)
        base.getPixels(src, 0, w, 0, 0, w, h)

        val sharpGain = (params.sharpness / 1.5f).coerceIn(0f, 1.5f) * (if (aiApplied) 1.15f else 1.45f)
        val denoiseGain = params.denoise.coerceIn(0f, 1f) * (if (aiApplied) 0.65f else 1.0f)
        val clarityGain = params.clarity.coerceIn(0f, 1.2f)
        val sigmaSq = (0.04f + denoiseGain * 0.22f).let { it * it }

        for (y in 0 until h) {
            val upOff = (y - 1).coerceAtLeast(0) * w
            val rowOff = y * w
            val dnOff = (y + 1).coerceAtMost(h - 1) * w

            for (x in 0 until w) {
                val xLt = (x - 1).coerceAtLeast(0)
                val xRt = (x + 1).coerceAtMost(w - 1)

                val cPx = src[rowOff + x]
                val nPx = src[upOff + x]
                val sPx = src[dnOff + x]
                val wPx = src[rowOff + xLt]
                val ePx = src[rowOff + xRt]
                val nwPx = src[upOff + xLt]
                val nePx = src[upOff + xRt]
                val swPx = src[dnOff + xLt]
                val sePx = src[dnOff + xRt]

                val cR = ((cPx ushr 16) and 0xFF) / 255f
                val cG = ((cPx ushr 8) and 0xFF) / 255f
                val cB = (cPx and 0xFF) / 255f
                val cLum = 0.299f * cR + 0.587f * cG + 0.114f * cB

                val nR = ((nPx ushr 16) and 0xFF) / 255f
                val nG = ((nPx ushr 8) and 0xFF) / 255f
                val nB = (nPx and 0xFF) / 255f
                val nLum = 0.299f * nR + 0.587f * nG + 0.114f * nB

                val sR = ((sPx ushr 16) and 0xFF) / 255f
                val sG = ((sPx ushr 8) and 0xFF) / 255f
                val sB = (sPx and 0xFF) / 255f
                val sLum = 0.299f * sR + 0.587f * sG + 0.114f * sB

                val wR = ((wPx ushr 16) and 0xFF) / 255f
                val wG = ((wPx ushr 8) and 0xFF) / 255f
                val wB = (wPx and 0xFF) / 255f
                val wLum = 0.299f * wR + 0.587f * wG + 0.114f * wB

                val eR = ((ePx ushr 16) and 0xFF) / 255f
                val eG = ((ePx ushr 8) and 0xFF) / 255f
                val eB = (ePx and 0xFF) / 255f
                val eLum = 0.299f * eR + 0.587f * eG + 0.114f * eB

                val wN = exp(-((nLum - cLum) * (nLum - cLum)) / (2f * sigmaSq))
                val wS = exp(-((sLum - cLum) * (sLum - cLum)) / (2f * sigmaSq))
                val wW = exp(-((wLum - cLum) * (wLum - cLum)) / (2f * sigmaSq))
                val wE = exp(-((eLum - cLum) * (eLum - cLum)) / (2f * sigmaSq))
                val wSum = (1f + wN + wS + wW + wE).coerceAtLeast(0.001f)

                val dnR = cR + (((cR + nR * wN + sR * wS + wR * wW + eR * wE) / wSum) - cR) * denoiseGain
                val dnG = cG + (((cG + nG * wN + sG * wS + wG * wW + eG * wE) / wSum) - cG) * denoiseGain
                val dnB = cB + (((cB + nB * wN + sB * wS + wB * wW + eB * wE) / wSum) - cB) * denoiseGain

                val avg4R = (nR + sR + wR + eR) * 0.25f
                val avg4G = (nG + sG + wG + eG) * 0.25f
                val avg4B = (nB + sB + wB + eB) * 0.25f

                val nwR = ((nwPx ushr 16) and 0xFF) / 255f
                val nwG = ((nwPx ushr 8) and 0xFF) / 255f
                val nwB = (nwPx and 0xFF) / 255f

                val neR = ((nePx ushr 16) and 0xFF) / 255f
                val neG = ((nePx ushr 8) and 0xFF) / 255f
                val neB = (nePx and 0xFF) / 255f

                val swR = ((swPx ushr 16) and 0xFF) / 255f
                val swG = ((swPx ushr 8) and 0xFF) / 255f
                val swB = (swPx and 0xFF) / 255f

                val seR = ((sePx ushr 16) and 0xFF) / 255f
                val seG = ((sePx ushr 8) and 0xFF) / 255f
                val seB = (sePx and 0xFF) / 255f

                val avg8R = (nR + sR + wR + eR + nwR + neR + swR + seR) / 8f
                val avg8G = (nG + sG + wG + eG + nwG + neG + swG + seG) / 8f
                val avg8B = (nB + sB + wB + eB + nwB + neB + swB + seB) / 8f

                // Detail tepi lokal + detail mikro + clarity kontras
                val edgeDetailR = dnR - avg4R
                val edgeDetailG = dnG - avg4G
                val edgeDetailB = dnB - avg4B

                val microDetailR = dnR - avg8R
                val microDetailG = dnG - avg8G
                val microDetailB = dnB - avg8B

                val dnLum = 0.299f * dnR + 0.587f * dnG + 0.114f * dnB
                val clarityDelta = (dnLum - 0.5f) * clarityGain * 0.28f

                val sharpWeight = sharpGain * 1.95f
                val microWeight = sharpGain * 0.85f + clarityGain * 0.65f

                val outR = ((dnR + edgeDetailR * sharpWeight + microDetailR * microWeight + clarityDelta)
                    .coerceIn(0f, 1f) * 255f).toInt()
                val outG = ((dnG + edgeDetailG * sharpWeight + microDetailG * microWeight + clarityDelta)
                    .coerceIn(0f, 1f) * 255f).toInt()
                val outB = ((dnB + edgeDetailB * sharpWeight + microDetailB * microWeight + clarityDelta)
                    .coerceIn(0f, 1f) * 255f).toInt()

                dst[rowOff + x] = Color.argb(255, outR, outG, outB)
            }
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(dst, 0, w, 0, 0, w, h)
        }
    }

    @Synchronized
    fun release() {
        runCatching { activeSession?.close() }
        activeSession = null
        loadedAssetName = null
    }
}
