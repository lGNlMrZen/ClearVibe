package com.zeinatsu.clearvibe.engine

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.GLES20
import android.provider.OpenableColumns
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class VideoEnhancerEngine(private val context: Context) {

    fun extractMetadata(uri: Uri): VideoMetadata {
        val displayName = queryDisplayName(uri) ?: "Video_ClearVibe.mp4"
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1280
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 720
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 4_000_000
            val captureFps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                ?.toFloatOrNull()?.roundToInt() ?: 30
            VideoMetadata(
                displayName = displayName,
                width = width,
                height = height,
                rotation = rotation,
                durationMs = durationMs,
                bitrate = bitrate,
                fps = captureFps.coerceIn(24, 60)
            )
        } finally {
            retriever.release()
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    fun extractSampleFrame(uri: Uri, maxDimension: Int = 960): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val targetTimeUs = if (durationMs > 2000L) (durationMs * 1000L) / 4L else 500_000L
            val frame = retriever.getFrameAtTime(targetTimeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.frameAtTime
                ?: return null

            val scale = min(1f, maxDimension.toFloat() / max(frame.width, frame.height))
            if (scale < 1f) {
                val scaled = Bitmap.createScaledBitmap(
                    frame,
                    (frame.width * scale).roundToInt(),
                    (frame.height * scale).roundToInt(),
                    true
                )
                if (scaled != frame) frame.recycle()
                scaled
            } else {
                frame
            }
        } finally {
            retriever.release()
        }
    }

    fun computeOutputResolution(meta: VideoMetadata, upscale1080p: Boolean): Pair<Int, Int> {
        var outW = meta.displayWidth
        var outH = meta.displayHeight

        if (upscale1080p) {
            val shortSide = min(outW, outH)
            if (shortSide < 1080) {
                val scale = 1080f / shortSide.toFloat()
                outW = (outW * scale).roundToInt()
                outH = (outH * scale).roundToInt()
            }
        }

        outW = (outW / 16) * 16
        outH = (outH / 16) * 16
        return max(16, outW) to max(16, outH)
    }

    fun enhanceVideo(
        inputUri: Uri,
        outputFile: File,
        params: EnhanceParams,
        isCancelled: () -> Boolean,
        onProgress: (progressPercent: Int, etaSeconds: Long, renderedFrames: Int, totalFrames: Int, fpsSpeed: Float) -> Unit
    ) {
        val meta = extractMetadata(inputUri)
        val (outW, outH) = computeOutputResolution(meta, params.upscale1080p)
        val totalDurationUs = max(1L, meta.durationMs * 1000L)
        val totalFrames = meta.estimatedTotalFrames

        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var eglHelper: EglRenderHelper? = null
        var frameSync: FrameSyncSurface? = null
        var shader: ShaderProgram? = null
        var muxerStarted = false

        try {
            videoExtractor.setDataSource(context, inputUri, null)
            audioExtractor.setDataSource(context, inputUri, null)

            val videoTrackIndex = selectTrack(videoExtractor, "video/")
                ?: throw IllegalArgumentException("Track video tidak ditemukan")
            val audioTrackIndex = selectTrack(audioExtractor, "audio/")

            videoExtractor.selectTrack(videoTrackIndex)
            val inputVideoFormat = videoExtractor.getTrackFormat(videoTrackIndex)
            val inputMime = inputVideoFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalArgumentException("MIME video tidak valid")

            val frameRate = if (inputVideoFormat.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                inputVideoFormat.getInteger(MediaFormat.KEY_FRAME_RATE).coerceIn(24, 60)
            } else {
                meta.fps
            }

            val pixelRatio = (outW * outH).toFloat() / (1920f * 1080f)
            val targetBitrate = max((12_000_000 * pixelRatio).roundToInt(), meta.bitrate).coerceIn(3_000_000, 22_000_000)

            val outputVideoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outW, outH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, targetBitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder.configure(outputVideoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val encoderInputSurface = encoder.createInputSurface()
            encoder.start()

            eglHelper = EglRenderHelper().apply {
                initWithWindowSurface(encoderInputSurface)
            }
            val externalTexId = eglHelper.createExternalTexture()
            frameSync = FrameSyncSurface(externalTexId)
            shader = ShaderProgram(isExternalOes = true)

            decoder = MediaCodec.createDecoderByType(inputMime)
            decoder.configure(inputVideoFormat, frameSync.surface, null, 0)
            decoder.start()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxerVideoTrack = -1
            var muxerAudioTrack = -1
            if (audioTrackIndex != null) {
                audioExtractor.selectTrack(audioTrackIndex)
                muxerAudioTrack = muxer.addTrack(audioExtractor.getTrackFormat(audioTrackIndex))
            }

            val bufferInfo = MediaCodec.BufferInfo()
            val texMatrix = FloatArray(16)
            var inputDone = false
            var decoderDone = false
            var encoderDone = false
            var renderedFrames = 0
            val startTimeMs = System.currentTimeMillis()
            var lastReportMs = 0L

            while (!encoderDone) {
                if (isCancelled()) {
                    throw InterruptedException("Proses dibatalkan pengguna")
                }

                if (!inputDone) {
                    val inBufIndex = decoder.dequeueInputBuffer(10_000)
                    if (inBufIndex >= 0) {
                        val inBuffer = decoder.getInputBuffer(inBufIndex)!!
                        val sampleSize = videoExtractor.readSampleData(inBuffer, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(
                                inBufIndex, 0, 0, 0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            val pts = videoExtractor.sampleTime
                            decoder.queueInputBuffer(inBufIndex, 0, sampleSize, pts, 0)
                            videoExtractor.advance()
                        }
                    }
                }

                if (!decoderDone) {
                    val outBufIndex = decoder.dequeueOutputBuffer(bufferInfo, 10_000)
                    if (outBufIndex >= 0) {
                        val doRender = bufferInfo.size > 0
                        decoder.releaseOutputBuffer(outBufIndex, doRender)

                        if (doRender) {
                            frameSync.awaitNewImage()
                            frameSync.surfaceTexture.getTransformMatrix(texMatrix)

                            GLES20.glViewport(0, 0, outW, outH)
                            shader.draw(externalTexId, texMatrix, outW, outH, params)

                            eglHelper.setPresentationTime(bufferInfo.presentationTimeUs * 1000L)
                            eglHelper.swapBuffers()
                            renderedFrames++
                        }

                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            decoderDone = true
                            encoder.signalEndOfInputStream()
                        }
                    }
                }

                while (true) {
                    val encStatus = encoder.dequeueOutputBuffer(bufferInfo, 5_000)
                    if (encStatus == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        break
                    } else if (encStatus == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        check(!muxerStarted) { "Output format changed twice" }
                        muxerVideoTrack = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    } else if (encStatus >= 0) {
                        val encodedData = encoder.getOutputBuffer(encStatus)
                            ?: throw RuntimeException("Encoder output buffer null")

                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            bufferInfo.size = 0
                        }

                        if (bufferInfo.size > 0 && muxerStarted) {
                            encodedData.position(bufferInfo.offset)
                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(muxerVideoTrack, encodedData, bufferInfo)

                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 250L) {
                                lastReportMs = now
                                val fraction = (bufferInfo.presentationTimeUs.toDouble() / totalDurationUs.toDouble())
                                    .coerceIn(0.01, 0.99)
                                val elapsedSec = max(0.1, (now - startTimeMs) / 1000.0)
                                val etaSec = ((elapsedSec / fraction) - elapsedSec).roundToInt().coerceAtLeast(1).toLong()
                                val fpsSpeed = (renderedFrames / elapsedSec).toFloat()
                                onProgress(
                                    (fraction * 98).roundToInt(),
                                    etaSec,
                                    renderedFrames,
                                    max(renderedFrames, totalFrames),
                                    fpsSpeed
                                )
                            }
                        }

                        encoder.releaseOutputBuffer(encStatus, false)

                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            encoderDone = true
                            break
                        }
                    }
                }
            }

            if (muxerStarted && muxerAudioTrack >= 0) {
                audioExtractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                val audioBuffer = ByteBuffer.allocateDirect(256 * 1024)
                val audioInfo = MediaCodec.BufferInfo()
                while (true) {
                    if (isCancelled()) throw InterruptedException("Proses dibatalkan pengguna")
                    val sampleSize = audioExtractor.readSampleData(audioBuffer, 0)
                    if (sampleSize < 0) break
                    audioInfo.offset = 0
                    audioInfo.size = sampleSize
                    audioInfo.presentationTimeUs = audioExtractor.sampleTime
                    audioInfo.flags = audioExtractor.sampleFlags
                    muxer.writeSampleData(muxerAudioTrack, audioBuffer, audioInfo)
                    audioExtractor.advance()
                }
            }

            onProgress(100, 0L, renderedFrames, renderedFrames, 0f)
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { shader?.release() }
            runCatching { frameSync?.release() }
            runCatching { eglHelper?.release() }
            runCatching {
                if (muxerStarted) muxer?.stop()
                muxer?.release()
            }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }

    private fun selectTrack(extractor: MediaExtractor, mimePrefix: String): Int? {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix)) return i
        }
        return null
    }
}
