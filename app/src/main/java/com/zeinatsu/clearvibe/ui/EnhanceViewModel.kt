package com.zeinatsu.clearvibe.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zeinatsu.clearvibe.engine.EglRenderHelper
import com.zeinatsu.clearvibe.engine.EnhanceParams
import com.zeinatsu.clearvibe.engine.EnhancePreset
import com.zeinatsu.clearvibe.engine.VideoMetadata
import com.zeinatsu.clearvibe.service.EnhanceForegroundService
import com.zeinatsu.clearvibe.service.RenderStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

data class EditorUiState(
    val selectedUri: Uri? = null,
    val metadata: VideoMetadata? = null,
    val activePreset: EnhancePreset = EnhancePreset.NATURAL,
    val params: EnhanceParams = EnhancePreset.NATURAL.params,
    val beforePreview: Bitmap? = null,
    val afterPreview: Bitmap? = null,
    val isGeneratingPreview: Boolean = false,
    val renderStatus: RenderStatus = RenderStatus.Idle
)

class EnhanceViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private var previewJob: Job? = null

    init {
        viewModelScope.launch {
            EnhanceForegroundService.renderStatus.collect { status ->
                _uiState.update { it.copy(renderStatus = status) }
            }
        }
    }

    fun onVideoSelected(uri: Uri, onReady: () -> Unit) {
        viewModelScope.launch {
            val meta = extractMetadata(uri)
            val baseFrame = extractBaseFrame(uri, meta)
            val defaultPreset = EnhancePreset.NATURAL
            _uiState.update {
                it.copy(
                    selectedUri = uri,
                    metadata = meta,
                    beforePreview = baseFrame,
                    afterPreview = baseFrame,
                    activePreset = defaultPreset,
                    params = defaultPreset.params
                )
            }
            onReady()
            refreshGpuPreview()
        }
    }

    fun applyPreset(preset: EnhancePreset) {
        _uiState.update {
            it.copy(activePreset = preset, params = preset.params)
        }
        refreshGpuPreview()
    }

    fun updateParams(newParams: EnhanceParams) {
        _uiState.update {
            it.copy(params = newParams)
        }
        refreshGpuPreview()
    }

    private fun refreshGpuPreview() {
        val uri = _uiState.value.selectedUri ?: return
        val meta = _uiState.value.metadata ?: return
        val currentParams = _uiState.value.params
        val referenceBitmap = _uiState.value.beforePreview

        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            delay(90)
            _uiState.update { it.copy(isGeneratingPreview = true) }
            val rendered = withContext(Dispatchers.Default) {
                renderSingleFrameWithGpu(uri, meta, currentParams, referenceBitmap)
            }
            if (rendered != null) {
                _uiState.update {
                    it.copy(afterPreview = rendered, isGeneratingPreview = false)
                }
            } else {
                _uiState.update { it.copy(isGeneratingPreview = false) }
            }
        }
    }

    fun startExport() {
        val state = _uiState.value
        val uri = state.selectedUri ?: return
        val meta = state.metadata ?: return
        val resLabel = if (state.params.upscale1080p) {
            "1080p HD"
        } else {
            "${minOf(meta.displayWidth, meta.displayHeight)}p Asli"
        }

        EnhanceForegroundService.start(
            context = getApplication(),
            inputUri = uri,
            resolutionLabel = resLabel,
            params = state.params
        )
    }

    fun cancelExport() {
        EnhanceForegroundService.cancel(getApplication())
    }

    fun dismissRenderStatus() {
        EnhanceForegroundService.resetStatus()
    }

    private suspend fun extractMetadata(uri: Uri): VideoMetadata = withContext(Dispatchers.IO) {
        val context = getApplication<Application>()
        var displayName = "video_input.mp4"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIdx >= 0 && cursor.moveToFirst()) {
                displayName = cursor.getString(nameIdx) ?: displayName
            }
        }

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1280
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 720
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 4_000_000
            val fps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toIntOrNull()
                ?.coerceIn(15, 60) ?: 30
            VideoMetadata(
                displayName = displayName,
                width = width,
                height = height,
                rotation = rotation,
                durationMs = durationMs,
                bitrate = bitrate,
                fps = fps
            )
        } finally {
            retriever.release()
        }
    }

    private suspend fun extractBaseFrame(uri: Uri, meta: VideoMetadata): Bitmap? = withContext(Dispatchers.IO) {
        val context = getApplication<Application>()
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val targetUs = if (meta.durationMs > 2000L) 1_000_000L else (meta.durationMs * 500L)
            val raw = retriever.getFrameAtTime(targetUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.frameAtTime
                ?: return@withContext null

            val maxDim = 720f
            val scale = minOf(1f, maxDim / maxOf(raw.width, raw.height))
            if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    raw,
                    (raw.width * scale).toInt().coerceAtLeast(2),
                    (raw.height * scale).toInt().coerceAtLeast(2),
                    true
                )
            } else {
                raw
            }
        } catch (_: Exception) {
            null
        } finally {
            retriever.release()
        }
    }

    private fun rotateBitmap(bitmap: Bitmap, degrees: Float): Bitmap {
        val matrix = Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated != bitmap) bitmap.recycle()
        return rotated
    }

    private fun computeDiffScore(a: Bitmap, b: Bitmap): Float {
        val sampleW = 48
        val sampleH = 48
        val sa = Bitmap.createScaledBitmap(a, sampleW, sampleH, false)
        val sb = Bitmap.createScaledBitmap(b, sampleW, sampleH, false)
        var diffSum = 0f
        var count = 0
        for (y in 0 until sampleH step 2) {
            for (x in 0 until sampleW step 2) {
                val ca = sa.getPixel(x, y)
                val cb = sb.getPixel(x, y)
                val la = 0.299f * Color.red(ca) + 0.587f * Color.green(ca) + 0.114f * Color.blue(ca)
                val lb = 0.299f * Color.red(cb) + 0.587f * Color.green(cb) + 0.114f * Color.blue(cb)
                diffSum += abs(la - lb)
                count++
            }
        }
        if (sa != a) sa.recycle()
        if (sb != b) sb.recycle()
        return if (count > 0) diffSum / count else 0f
    }

    private fun alignToReference(
        rendered: Bitmap,
        reference: Bitmap?
    ): Bitmap {
        var current = rendered
        val ref = reference ?: return current

        val refPortrait = ref.height > ref.width
        val refLandscape = ref.width > ref.height

        var guard = 0
        while (guard < 3) {
            val curPortrait = current.height > current.width
            val curLandscape = current.width > current.height
            if ((refPortrait && curPortrait) || (refLandscape && curLandscape) || (!refPortrait && !refLandscape)) {
                break
            }
            current = rotateBitmap(current, 90f)
            guard++
        }

        var normalized = if (current.width != ref.width || current.height != ref.height) {
            val scaled = Bitmap.createScaledBitmap(
                current,
                ref.width.coerceAtLeast(2),
                ref.height.coerceAtLeast(2),
                true
            )
            if (scaled != current) current.recycle()
            scaled
        } else {
            current
        }

        val normalScore = computeDiffScore(normalized, ref)
        val rotated180 = rotateBitmap(normalized.copy(normalized.config ?: Bitmap.Config.ARGB_8888, false), 180f)
        val flippedScore = computeDiffScore(rotated180, ref)

        if (flippedScore < normalScore * 0.85f) {
            normalized.recycle()
            normalized = rotated180
        } else {
            rotated180.recycle()
        }

        return normalized
    }

    private fun renderSingleFrameWithGpu(
        uri: Uri,
        meta: VideoMetadata,
        params: EnhanceParams,
        referenceBitmap: Bitmap?
    ): Bitmap? {
        val context = getApplication<Application>()
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var eglHelper: EglRenderHelper? = null

        return try {
            extractor.setDataSource(context, uri, null)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            if (trackIndex < 0 || format == null) return null

            extractor.selectTrack(trackIndex)
            val targetUs = if (meta.durationMs > 2000L) 1_000_000L else (meta.durationMs * 500L)
            extractor.seekTo(targetUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            val rawW = format.getInteger(MediaFormat.KEY_WIDTH)
            val rawH = format.getInteger(MediaFormat.KEY_HEIGHT)
            val scale = minOf(1f, 720f / maxOf(rawW, rawH))
            val pW = ((rawW * scale).toInt() / 2 * 2).coerceAtLeast(64)
            val pH = ((rawH * scale).toInt() / 2 * 2).coerceAtLeast(64)

            eglHelper = EglRenderHelper(pW, pH, encoderInputSurface = null)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(format, eglHelper.decoderSurface, null, 0)
                start()
            }

            val bufferInfo = MediaCodec.BufferInfo()
            var renderedBitmap: Bitmap? = null
            var inputDone = false
            var attempts = 0

            while (renderedBitmap == null && attempts < 80) {
                attempts++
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

                val outIdx = decoder.dequeueOutputBuffer(bufferInfo, 10_000)
                if (outIdx >= 0) {
                    val doRender = bufferInfo.size > 0
                    decoder.releaseOutputBuffer(outIdx, doRender)
                    if (doRender) {
                        eglHelper.makeCurrent()
                        eglHelper.updateTexImage()
                        eglHelper.drawFrame(params)
                        val bmp = eglHelper.readPixelsToBitmap(flipVertical = true)
                        renderedBitmap = alignToReference(bmp, referenceBitmap)
                    }
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
            renderedBitmap
        } catch (_: Exception) {
            null
        } finally {
            runCatching { decoder?.stop(); decoder?.release() }
            runCatching { eglHelper?.release() }
            runCatching { extractor.release() }
        }
    }
}
