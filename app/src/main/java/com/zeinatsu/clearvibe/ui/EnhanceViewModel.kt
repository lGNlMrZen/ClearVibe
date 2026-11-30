package com.zeinatsu.clearvibe.ui

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.Uri
import android.os.BatteryManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zeinatsu.clearvibe.engine.EglRenderHelper
import com.zeinatsu.clearvibe.engine.EnhanceParams
import com.zeinatsu.clearvibe.engine.EnhancePreset
import com.zeinatsu.clearvibe.engine.VideoEnhancerEngine
import com.zeinatsu.clearvibe.engine.VideoMetadata
import com.zeinatsu.clearvibe.service.EnhanceForegroundService
import com.zeinatsu.clearvibe.service.ExportHistoryItem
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
import java.util.Locale

data class HardwareTelemetry(
    val temperatureCelsius: Float = 36.5f,
    val usedRamGb: Float = 3.2f,
    val totalRamGb: Float = 6.0f
)

data class EnhanceUiState(
    val selectedUri: Uri? = null,
    val metadata: VideoMetadata? = null,
    val outputResolution: Pair<Int, Int>? = null,
    val originalPreview: Bitmap? = null,
    val enhancedPreview: Bitmap? = null,
    val isGeneratingPreview: Boolean = false,
    val activePreset: EnhancePreset? = EnhancePreset.NATURAL,
    val params: EnhanceParams = EnhancePreset.NATURAL.params,
    val renderStatus: RenderStatus = RenderStatus.Idle,
    val exportHistory: List<ExportHistoryItem> = emptyList(),
    val telemetry: HardwareTelemetry = HardwareTelemetry()
)

class EnhanceViewModel(application: Application) : AndroidViewModel(application) {

    private val engine = VideoEnhancerEngine(application.applicationContext)
    private val _uiState = MutableStateFlow(EnhanceUiState())
    val uiState: StateFlow<EnhanceUiState> = _uiState.asStateFlow()

    private var previewJob: Job? = null

    init {
        viewModelScope.launch {
            EnhanceForegroundService.renderStatus.collect { status ->
                _uiState.update {
                    it.copy(
                        renderStatus = status,
                        telemetry = readHardwareTelemetry()
                    )
                }
            }
        }
        viewModelScope.launch {
            EnhanceForegroundService.exportHistory.collect { history ->
                _uiState.update { it.copy(exportHistory = history) }
            }
        }
    }

    fun onVideoSelected(uri: Uri, onReady: () -> Unit) {
        EnhanceForegroundService.resetStatus()
        viewModelScope.launch {
            val meta = withContext(Dispatchers.IO) { engine.extractMetadata(uri) }
            val sampleFrame = withContext(Dispatchers.IO) { engine.extractSampleFrame(uri) }
            val currentParams = _uiState.value.params
            val outRes = engine.computeOutputResolution(meta, currentParams.upscale1080p)

            _uiState.update {
                it.copy(
                    selectedUri = uri,
                    metadata = meta,
                    outputResolution = outRes,
                    originalPreview = sampleFrame,
                    enhancedPreview = sampleFrame,
                    renderStatus = RenderStatus.Idle,
                    telemetry = readHardwareTelemetry()
                )
            }
            refreshPreview()
            onReady()
        }
    }

    fun applyPreset(preset: EnhancePreset) {
        val meta = _uiState.value.metadata
        val outRes = meta?.let { engine.computeOutputResolution(it, preset.params.upscale1080p) }
        _uiState.update {
            it.copy(
                activePreset = preset,
                params = preset.params,
                outputResolution = outRes ?: it.outputResolution
            )
        }
        refreshPreview()
    }

    fun updateParams(newParams: EnhanceParams) {
        val meta = _uiState.value.metadata
        val outRes = meta?.let { engine.computeOutputResolution(it, newParams.upscale1080p) }
        _uiState.update {
            it.copy(
                activePreset = null,
                params = newParams,
                outputResolution = outRes ?: it.outputResolution
            )
        }
        refreshPreview()
    }

    private fun refreshPreview() {
        val source = _uiState.value.originalPreview ?: return
        val params = _uiState.value.params
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            delay(35L)
            _uiState.update { it.copy(isGeneratingPreview = true) }
            val rendered = withContext(Dispatchers.Default) {
                EglRenderHelper.renderBitmapPreview(source, params)
            }
            _uiState.update {
                it.copy(
                    enhancedPreview = rendered,
                    isGeneratingPreview = false
                )
            }
        }
    }

    fun startExport() {
        val uri = _uiState.value.selectedUri ?: return
        val params = _uiState.value.params
        val outRes = _uiState.value.outputResolution
        val resLabel = if (outRes != null) "${outRes.first} × ${outRes.second}" else "1080p HD"
        EnhanceForegroundService.start(getApplication(), uri, resLabel, params)
    }

    fun cancelExport() {
        EnhanceForegroundService.cancel(getApplication())
    }

    fun dismissRenderStatus() {
        EnhanceForegroundService.resetStatus()
    }

    private fun readHardwareTelemetry(): HardwareTelemetry {
        val ctx = getApplication<Application>()
        val batteryIntent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val rawTemp = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 365) ?: 365
        val tempC = (rawTemp / 10f).coerceIn(20f, 65f)

        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val totalGb = memInfo.totalMem / (1024f * 1024f * 1024f)
        val usedGb = (memInfo.totalMem - memInfo.availMem) / (1024f * 1024f * 1024f)

        return HardwareTelemetry(
            temperatureCelsius = String.format(Locale.US, "%.1f", tempC).toFloat(),
            usedRamGb = String.format(Locale.US, "%.1f", usedGb).toFloat(),
            totalRamGb = String.format(Locale.US, "%.1f", totalGb).toFloat()
        )
    }
}
