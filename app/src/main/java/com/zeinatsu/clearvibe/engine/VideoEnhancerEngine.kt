package com.zeinatsu.clearvibe.engine

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

class VideoEnhancerEngine(
    private val context: Context
) {
    fun enhanceVideo(
        inputUri: Uri,
        outputFile: File,
        params: EnhanceParams,
        isCancelled: () -> Boolean,
        onProgress: (percent: Int, etaSeconds: Long, renderedFrames: Int, totalFrames: Int, fpsSpeed: Float) -> Unit
    ) {
        val activeEngine = AiEnginePrefs.loadEngine(context)
        val effectiveParams = params.copy(
            sharpness = (params.sharpness * activeEngine.sharpnessBoost).coerceIn(0f, 1.5f),
            denoise = (params.denoise * activeEngine.denoiseBoost).coerceIn(0f, 1f),
            clarity = (params.clarity * activeEngine.clarityBoost).coerceIn(0f, 1f)
        )
        val useOnnx = activeEngine != AiEngineType.OPENGL_FAST &&
            OnnxEnhancerEngine.isModelAvailable(context, activeEngine)

        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var eglHelper: EglRenderHelper? = null
        var blitter: BitmapSurfaceBlitter? = null
        var muxerStarted = false
        var videoTrackIndex = -1
        var audioMuxTrackIndex = -1

        try {
            extractor.setDataSource(context, inputUri, null)
            var inputVideoFormat: MediaFormat? = null
            var audioExtractorTrack = -1
            var inputAudioFormat: MediaFormat? = null

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && inputVideoFormat == null) {
                    extractor.selectTrack(i)
                    inputVideoFormat = format
                } else if (mime.startsWith("audio/") && inputAudioFormat == null) {
                    audioExtractorTrack = i
                    inputAudioFormat = format
                }
            }

            val vFormat = inputVideoFormat ?: error("Track video tidak ditemukan")
            val mime = vFormat.getString(MediaFormat.KEY_MIME) ?: error("MIME video kosong")
            val srcWidth = vFormat.getInteger(MediaFormat.KEY_WIDTH).coerceAtLeast(64)
            val srcHeight = vFormat.getInteger(MediaFormat.KEY_HEIGHT).coerceAtLeast(64)
            val rotation = if (vFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                vFormat.getInteger(MediaFormat.KEY_ROTATION)
            } else {
                0
            }
            val isRotated90Or270 = rotation == 90 || rotation == 270
            val dispW = if (isRotated90Or270) srcHeight else srcWidth
            val dispH = if (isRotated90Or270) srcWidth else srcHeight

            val durationUs = if (vFormat.containsKey(MediaFormat.KEY_DURATION)) {
                vFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                1_000_000L
            }

            val (targetDispW, targetDispH) = computeSocialMediaResolution(
                dispW = dispW,
                dispH = dispH,
                upscale1080p = effectiveParams.upscale1080p
            )

            val outWidth = if (isRotated90Or270) targetDispH else targetDispW
            val outHeight = if (isRotated90Or270) targetDispW else targetDispH

            val frameRate = if (vFormat.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                vFormat.getInteger(MediaFormat.KEY_FRAME_RATE).coerceIn(24, 60)
            } else {
                30
            }
            val totalFramesEstimate = ((durationUs / 1_000_000.0) * frameRate).toInt().coerceAtLeast(1)
            val pixelCount = outWidth.toLong() * outHeight.toLong()
            val bitrate = if (effectiveParams.upscale1080p || pixelCount >= 1_000_000L) {
                (pixelCount * frameRate * 0.20f).toInt().coerceIn(8_000_000, 16_000_000)
            } else {
                (pixelCount * frameRate * 0.18f).toInt().coerceIn(4_500_000, 10_000_000)
            }

            val outFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outWidth, outHeight).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                if (vFormat.containsKey(MediaFormat.KEY_COLOR_STANDARD)) {
                    setInteger(MediaFormat.KEY_COLOR_STANDARD, vFormat.getInteger(MediaFormat.KEY_COLOR_STANDARD))
                }
                if (vFormat.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
                    setInteger(MediaFormat.KEY_COLOR_TRANSFER, vFormat.getInteger(MediaFormat.KEY_COLOR_TRANSFER))
                }
                if (vFormat.containsKey(MediaFormat.KEY_COLOR_RANGE)) {
                    setInteger(MediaFormat.KEY_COLOR_RANGE, vFormat.getInteger(MediaFormat.KEY_COLOR_RANGE))
                }
            }

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(outFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            val encoderSurface = encoder.createInputSurface()
            encoder.start()

            if (useOnnx) {
                eglHelper = EglRenderHelper(outWidth, outHeight, encoderInputSurface = null)
                blitter = BitmapSurfaceBlitter(outWidth, outHeight, encoderSurface)
            } else {
                eglHelper = EglRenderHelper(outWidth, outHeight, encoderInputSurface = encoderSurface)
            }

            if (Build.VERSION.SDK_INT >= 23) {
                vFormat.setInteger(MediaFormat.KEY_ROTATION, 0)
            }

            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(vFormat, eglHelper.decoderSurface, null, 0)
                start()
            }

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            if (rotation != 0) {
                muxer.setOrientationHint(rotation)
            }

            val startTimeMs = System.currentTimeMillis()
            var renderedFrames = 0
            var inputDone = false
            var decoderDone = false
            var encoderDone = false

            val inBufferInfo = MediaCodec.BufferInfo()
            val outBufferInfo = MediaCodec.BufferInfo()

            while (!encoderDone && !isCancelled()) {
                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                if (!decoderDone) {
                    val outIdx = decoder.dequeueOutputBuffer(inBufferInfo, 10_000)
                    if (outIdx >= 0) {
                        val isEos = (inBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val hasData = inBufferInfo.size > 0
                        decoder.releaseOutputBuffer(outIdx, hasData)

                        if (hasData) {
                            eglHelper.makeCurrent()
                            eglHelper.updateTexImage()
                            eglHelper.drawFrame(effectiveParams)

                            if (useOnnx && blitter != null) {
                                val rawBmp: Bitmap = eglHelper.readPixelsToBitmap(flipVertical = true)
                                val aiBmp: Bitmap = OnnxEnhancerEngine.enhanceBitmap(context, rawBmp, effectiveParams)
                                if (aiBmp !== rawBmp && !rawBmp.isRecycled) {
                                    rawBmp.recycle()
                                }
                                val finalBmp = if (aiBmp.width != outWidth || aiBmp.height != outHeight) {
                                    Bitmap.createScaledBitmap(aiBmp, outWidth, outHeight, true).also {
                                        if (it !== aiBmp && !aiBmp.isRecycled) aiBmp.recycle()
                                    }
                                } else {
                                    aiBmp
                                }
                                blitter.drawBitmapAndSwap(finalBmp, inBufferInfo.presentationTimeUs)
                                if (!finalBmp.isRecycled) finalBmp.recycle()
                            } else {
                                eglHelper.setPresentationTime(inBufferInfo.presentationTimeUs * 1_000L)
                                eglHelper.swapBuffers()
                            }

                            renderedFrames++
                            val ratio = if (durationUs > 0L) {
                                (inBufferInfo.presentationTimeUs.toDouble() / durationUs.toDouble()).coerceIn(0.0, 0.99)
                            } else {
                                0.5
                            }
                            val percent = (ratio * 100.0).toInt().coerceIn(0, 99)
                            val elapsedSec = ((System.currentTimeMillis() - startTimeMs) / 1000.0).coerceAtLeast(0.1)
                            val fpsSpeed = (renderedFrames / elapsedSec).toFloat()
                            val eta = if (ratio > 0.03) {
                                ((elapsedSec / ratio) - elapsedSec).toLong().coerceAtLeast(1L)
                            } else {
                                0L
                            }
                            onProgress(percent, eta, renderedFrames, totalFramesEstimate, fpsSpeed)
                        }

                        if (isEos) {
                            encoder.signalEndOfInputStream()
                            decoderDone = true
                        }
                    }
                }

                var draining = true
                while (draining && !isCancelled()) {
                    val encIdx = encoder.dequeueOutputBuffer(outBufferInfo, 10_000)
                    when {
                        encIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> draining = false
                        encIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                videoTrackIndex = muxer.addTrack(encoder.outputFormat)
                                if (inputAudioFormat != null && isMp4CompatibleAudio(inputAudioFormat)) {
                                    audioMuxTrackIndex = runCatching { muxer.addTrack(inputAudioFormat) }.getOrDefault(-1)
                                }
                                muxer.start()
                                muxerStarted = true
                            }
                        }
                        encIdx >= 0 -> {
                            val encBuf: ByteBuffer? = encoder.getOutputBuffer(encIdx)
                            if ((outBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                outBufferInfo.size > 0 &&
                                muxerStarted &&
                                videoTrackIndex >= 0 &&
                                encBuf != null
                            ) {
                                encBuf.position(outBufferInfo.offset)
                                encBuf.limit(outBufferInfo.offset + outBufferInfo.size)
                                muxer.writeSampleData(videoTrackIndex, encBuf, outBufferInfo)
                            }
                            encoder.releaseOutputBuffer(encIdx, false)
                            if ((outBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                encoderDone = true
                                draining = false
                            }
                        }
                    }
                }
            }

            if (!isCancelled() && muxerStarted && audioExtractorTrack >= 0 && audioMuxTrackIndex >= 0) {
                copyAudioTrack(context, inputUri, audioExtractorTrack, muxer, audioMuxTrackIndex)
            }

            if (!isCancelled()) {
                val elapsedSec = ((System.currentTimeMillis() - startTimeMs) / 1000.0).coerceAtLeast(0.1)
                val fpsSpeed = (renderedFrames / elapsedSec).toFloat()
                onProgress(100, 0L, renderedFrames, max(totalFramesEstimate, renderedFrames), fpsSpeed)
            }
        } finally {
            runCatching { OnnxEnhancerEngine.release() }
            runCatching { blitter?.release() }
            runCatching { decoder?.stop(); decoder?.release() }
            runCatching { eglHelper?.release() }
            runCatching { encoder?.stop(); encoder?.release() }
            runCatching { if (muxerStarted) muxer?.stop(); muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun computeSocialMediaResolution(
        dispW: Int,
        dispH: Int,
        upscale1080p: Boolean
    ): Pair<Int, Int> {
        if (!upscale1080p) {
            return ((dispW / 2) * 2).coerceAtLeast(64) to ((dispH / 2) * 2).coerceAtLeast(64)
        }

        val isPortrait = dispH >= dispW
        val targetShort = 1080f

        return if (isPortrait) {
            val aspect = dispW.toFloat() / dispH.toFloat().coerceAtLeast(1f)
            if (aspect in 0.50f..0.62f) {
                1080 to 1920
            } else {
                val currentShort = min(dispW, dispH).toFloat().coerceAtLeast(1f)
                val scale = max(1f, targetShort / currentShort)
                val w = min(1080, (((dispW * scale).toInt()) / 2) * 2).coerceAtLeast(64)
                val h = min(1920, (((dispH * scale).toInt()) / 2) * 2).coerceAtLeast(64)
                w to h
            }
        } else {
            val aspect = dispH.toFloat() / dispW.toFloat().coerceAtLeast(1f)
            if (aspect in 0.50f..0.62f) {
                1920 to 1080
            } else {
                val currentShort = min(dispW, dispH).toFloat().coerceAtLeast(1f)
                val scale = max(1f, targetShort / currentShort)
                val w = min(1920, (((dispW * scale).toInt()) / 2) * 2).coerceAtLeast(64)
                val h = min(1080, (((dispH * scale).toInt()) / 2) * 2).coerceAtLeast(64)
                w to h
            }
        }
    }

    private fun isMp4CompatibleAudio(format: MediaFormat): Boolean {
        val mime = format.getString(MediaFormat.KEY_MIME) ?: return false
        return mime == MediaFormat.MIMETYPE_AUDIO_AAC ||
            mime.startsWith("audio/mp4a") ||
            mime == MediaFormat.MIMETYPE_AUDIO_MPEG
    }

    private fun copyAudioTrack(
        context: Context,
        inputUri: Uri,
        audioTrackIndex: Int,
        muxer: MediaMuxer,
        muxAudioIdx: Int
    ) {
        val audioExtractor = MediaExtractor()
        try {
            audioExtractor.setDataSource(context, inputUri, null)
            audioExtractor.selectTrack(audioTrackIndex)

            val format = audioExtractor.getTrackFormat(audioTrackIndex)
            val maxBufSize = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(65536)
            } else {
                256 * 1024
            }
            val buffer = ByteBuffer.allocate(maxBufSize)
            val info = MediaCodec.BufferInfo()
            var firstSampleTimeUs: Long? = null

            while (true) {
                val size = audioExtractor.readSampleData(buffer, 0)
                if (size < 0) break
                val rawTime = audioExtractor.sampleTime
                if (rawTime >= 0L) {
                    val base = firstSampleTimeUs ?: rawTime.also { firstSampleTimeUs = it }
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = (rawTime - base).coerceAtLeast(0L)
                    info.flags = if ((audioExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    muxer.writeSampleData(muxAudioIdx, buffer, info)
                }
                audioExtractor.advance()
            }
        } catch (_: Exception) {
            // Hindari crash bila sample audio tidak kompatibel
        } finally {
            runCatching { audioExtractor.release() }
        }
    }
}
