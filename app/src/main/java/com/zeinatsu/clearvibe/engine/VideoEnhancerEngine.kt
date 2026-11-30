package com.zeinatsu.clearvibe.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer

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
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var eglHelper: EglRenderHelper? = null
        var muxerStarted = false
        var videoTrackIndex = -1

        try {
            extractor.setDataSource(context, inputUri, null)
            var inputVideoFormat: MediaFormat? = null
            var audioTrackIndex = -1

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && inputVideoFormat == null) {
                    extractor.selectTrack(i)
                    inputVideoFormat = format
                } else if (mime.startsWith("audio/") && audioTrackIndex < 0) {
                    audioTrackIndex = i
                }
            }

            val vFormat = inputVideoFormat ?: error("Track video tidak ditemukan")
            val mime = vFormat.getString(MediaFormat.KEY_MIME) ?: error("MIME video kosong")
            val srcWidth = vFormat.getInteger(MediaFormat.KEY_WIDTH)
            val srcHeight = vFormat.getInteger(MediaFormat.KEY_HEIGHT)
            val durationUs = if (vFormat.containsKey(MediaFormat.KEY_DURATION)) {
                vFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                1_000_000L
            }

            val outWidth = ((srcWidth.coerceAtLeast(64)) / 2) * 2
            val outHeight = ((srcHeight.coerceAtLeast(64)) / 2) * 2
            val frameRate = if (vFormat.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                vFormat.getInteger(MediaFormat.KEY_FRAME_RATE).coerceIn(15, 60)
            } else {
                30
            }
            val totalFramesEstimate = ((durationUs / 1_000_000.0) * frameRate).toInt().coerceAtLeast(1)
            val bitrate = (outWidth * outHeight * frameRate * 0.14f).toInt().coerceIn(2_000_000, 18_000_000)

            val outFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outWidth, outHeight).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(outFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            val encoderSurface = encoder.createInputSurface()
            encoder.start()

            eglHelper = EglRenderHelper(outWidth, outHeight, encoderSurface)

            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(vFormat, eglHelper.decoderSurface, null, 0)
                start()
            }

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            if (vFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                muxer.setOrientationHint(vFormat.getInteger(MediaFormat.KEY_ROTATION))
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
                            eglHelper.drawFrame(params)
                            eglHelper.setPresentationTime(inBufferInfo.presentationTimeUs * 1_000L)
                            eglHelper.swapBuffers()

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
                            if (muxerStarted) error("Format muxer berubah setelah dimulai")
                            videoTrackIndex = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        encIdx >= 0 -> {
                            val encBuf: ByteBuffer? = encoder.getOutputBuffer(encIdx)
                            if ((outBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                outBufferInfo.size > 0 &&
                                muxerStarted &&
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

            if (!isCancelled() && muxerStarted && audioTrackIndex >= 0) {
                copyAudioTrack(context, inputUri, audioTrackIndex, muxer)
            }

            if (!isCancelled()) {
                val elapsedSec = ((System.currentTimeMillis() - startTimeMs) / 1000.0).coerceAtLeast(0.1)
                val fpsSpeed = (renderedFrames / elapsedSec).toFloat()
                onProgress(100, 0L, renderedFrames, maxOf(totalFramesEstimate, renderedFrames), fpsSpeed)
            }
        } finally {
            runCatching { decoder?.stop(); decoder?.release() }
            runCatching { eglHelper?.release() }
            runCatching { encoder?.stop(); encoder?.release() }
            runCatching { if (muxerStarted) muxer?.stop(); muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun copyAudioTrack(
        context: Context,
        inputUri: Uri,
        audioTrackIndex: Int,
        muxer: MediaMuxer
    ) {
        val audioExtractor = MediaExtractor()
        try {
            audioExtractor.setDataSource(context, inputUri, null)
            val format = audioExtractor.getTrackFormat(audioTrackIndex)
            val muxAudioIdx = muxer.addTrack(format)
            audioExtractor.selectTrack(audioTrackIndex)

            val buffer = ByteBuffer.allocate(256 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val size = audioExtractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = audioExtractor.sampleTime
                info.flags = if ((audioExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                muxer.writeSampleData(muxAudioIdx, buffer, info)
                audioExtractor.advance()
            }
        } catch (_: Exception) {
            // Lewati audio bila tidak kompatibel dengan MP4 muxer
        } finally {
            runCatching { audioExtractor.release() }
        }
    }
}
