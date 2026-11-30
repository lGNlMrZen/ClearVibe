package com.zeinatsu.clearvibe.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import com.zeinatsu.clearvibe.MainActivity
import com.zeinatsu.clearvibe.engine.EnhanceParams
import com.zeinatsu.clearvibe.engine.VideoEnhancerEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.atomic.AtomicBoolean

sealed interface RenderStatus {
    data object Idle : RenderStatus
    data class Running(
        val progress: Int,
        val etaSeconds: Long,
        val renderedFrames: Int,
        val totalFrames: Int,
        val fpsSpeed: Float
    ) : RenderStatus
    data class Completed(val outputUri: Uri, val fileName: String) : RenderStatus
    data class Failed(val message: String) : RenderStatus
    data object Cancelled : RenderStatus
}

data class ExportHistoryItem(
    val fileName: String,
    val outputUri: Uri,
    val resolutionLabel: String,
    val timestampMs: Long = System.currentTimeMillis()
)

class EnhanceForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var currentJob: Job? = null
    private val cancelledFlag = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                cancelledFlag.set(true)
                currentJob?.cancel()
                _renderStatus.value = RenderStatus.Cancelled
                dismissProgressNotification()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val uriString = intent.getStringExtra(EXTRA_INPUT_URI) ?: return START_NOT_STICKY
                val inputUri = Uri.parse(uriString)
                val resolutionLabel = intent.getStringExtra(EXTRA_RES_LABEL) ?: "1080p HD"
                val params = EnhanceParams(
                    sharpness = intent.getFloatExtra(EXTRA_SHARPNESS, 0.75f),
                    denoise = intent.getFloatExtra(EXTRA_DENOISE, 0.40f),
                    clarity = intent.getFloatExtra(EXTRA_CLARITY, 0.55f),
                    upscale1080p = intent.getBooleanExtra(EXTRA_UPSCALE, true)
                )
                startRender(inputUri, resolutionLabel, params)
            }
        }
        return START_NOT_STICKY
    }

    private fun startRender(inputUri: Uri, resolutionLabel: String, params: EnhanceParams) {
        currentJob?.cancel()
        cancelledFlag.set(false)
        dismissProgressNotification()

        _renderStatus.value = RenderStatus.Running(
            progress = 0,
            etaSeconds = 0L,
            renderedFrames = 0,
            totalFrames = 0,
            fpsSpeed = 0f
        )

        startForeground(NOTIFICATION_ID, buildProgressNotification(0, 0L))

        currentJob = serviceScope.launch {
            val tempFile = File(cacheDir, "clearvibe_temp_${System.currentTimeMillis()}.mp4")
            try {
                val engine = VideoEnhancerEngine(applicationContext)
                var lastNotifTime = 0L

                engine.enhanceVideo(
                    inputUri = inputUri,
                    outputFile = tempFile,
                    params = params,
                    isCancelled = { cancelledFlag.get() },
                    onProgress = { percent, eta, rendered, total, fps ->
                        if (!cancelledFlag.get()) {
                            _renderStatus.value = RenderStatus.Running(percent, eta, rendered, total, fps)
                            val now = System.currentTimeMillis()
                            if (now - lastNotifTime >= 450L || percent >= 100) {
                                lastNotifTime = now
                                val nm = getSystemService(NotificationManager::class.java)
                                nm.notify(NOTIFICATION_ID, buildProgressNotification(percent, eta))
                            }
                        }
                    }
                )

                if (cancelledFlag.get()) {
                    _renderStatus.value = RenderStatus.Cancelled
                    return@launch
                }

                val (savedUri, fileName) = saveToGallery(tempFile)
                _exportHistory.value = listOf(
                    ExportHistoryItem(fileName = fileName, outputUri = savedUri, resolutionLabel = resolutionLabel)
                ) + _exportHistory.value
                dismissProgressNotification()
                _renderStatus.value = RenderStatus.Completed(savedUri, fileName)
                showCompletedNotification(fileName)
            } catch (_: InterruptedException) {
                dismissProgressNotification()
                _renderStatus.value = RenderStatus.Cancelled
            } catch (e: Exception) {
                dismissProgressNotification()
                if (!cancelledFlag.get()) {
                    _renderStatus.value = RenderStatus.Failed(e.message ?: "Gagal memproses video")
                } else {
                    _renderStatus.value = RenderStatus.Cancelled
                }
            } finally {
                if (tempFile.exists()) tempFile.delete()
                dismissProgressNotification()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun dismissProgressNotification() {
        runCatching {
            getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        }
    }

    private fun saveToGallery(tempFile: File): Pair<Uri, String> {
        val fileName = "ClearVibe_${System.currentTimeMillis()}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/ClearVibe")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }

        val resolver = contentResolver
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val itemUri = resolver.insert(collection, values)
            ?: throw RuntimeException("Gagal membuat entri MediaStore")

        resolver.openOutputStream(itemUri)?.use { out ->
            FileInputStream(tempFile).use { input ->
                input.copyTo(out, bufferSize = 64 * 1024)
            }
        } ?: throw RuntimeException("Gagal menulis video ke galeri")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(itemUri, values, null, null)
        }
        return itemUri to fileName
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Penjernihan Video",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menampilkan progres render video di latar belakang"
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildProgressNotification(progress: Int, etaSeconds: Long) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Menjernihkan Video ($progress%)")
            .setContentText(if (etaSeconds > 0) "Estimasi sisa waktu: ${etaSeconds}d" else "Menyiapkan GPU shader...")
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, progress, progress == 0)
            .setContentIntent(openAppPendingIntent())
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Batal",
                cancelPendingIntent()
            )
            .build()

    private fun showCompletedNotification(fileName: String) {
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Video Selesai Dijernihkan")
            .setContentText("$fileName tersimpan di Movies/ClearVibe")
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent())
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID + 1, notif)
    }

    private fun openAppPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
        return PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelPendingIntent(): PendingIntent {
        val intent = Intent(this, EnhanceForegroundService::class.java).apply {
            action = ACTION_CANCEL
        }
        return PendingIntent.getService(
            this, 1, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    override fun onDestroy() {
        dismissProgressNotification()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "clearvibe_render_channel"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.zeinatsu.clearvibe.ACTION_START"
        const val ACTION_CANCEL = "com.zeinatsu.clearvibe.ACTION_CANCEL"

        const val EXTRA_INPUT_URI = "extra_input_uri"
        const val EXTRA_RES_LABEL = "extra_res_label"
        const val EXTRA_SHARPNESS = "extra_sharpness"
        const val EXTRA_DENOISE = "extra_denoise"
        const val EXTRA_CLARITY = "extra_clarity"
        const val EXTRA_UPSCALE = "extra_upscale"

        private val _renderStatus = MutableStateFlow<RenderStatus>(RenderStatus.Idle)
        val renderStatus: StateFlow<RenderStatus> = _renderStatus.asStateFlow()

        private val _exportHistory = MutableStateFlow<List<ExportHistoryItem>>(emptyList())
        val exportHistory: StateFlow<List<ExportHistoryItem>> = _exportHistory.asStateFlow()

        fun resetStatus() {
            _renderStatus.value = RenderStatus.Idle
        }

        fun start(context: Context, inputUri: Uri, resolutionLabel: String, params: EnhanceParams) {
            val intent = Intent(context, EnhanceForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_INPUT_URI, inputUri.toString())
                putExtra(EXTRA_RES_LABEL, resolutionLabel)
                putExtra(EXTRA_SHARPNESS, params.sharpness)
                putExtra(EXTRA_DENOISE, params.denoise)
                putExtra(EXTRA_CLARITY, params.clarity)
                putExtra(EXTRA_UPSCALE, params.upscale1080p)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun cancel(context: Context) {
            val intent = Intent(context, EnhanceForegroundService::class.java).apply {
                action = ACTION_CANCEL
            }
            context.startService(intent)
        }
    }
}
