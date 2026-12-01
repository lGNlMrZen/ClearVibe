package com.zeinatsu.clearvibe.engine

import android.graphics.Bitmap

object NcnnNativeBridge {
    private var libraryLoaded = false

    init {
        libraryLoaded = runCatching {
            System.loadLibrary("clearvibe_ncnn")
            true
        }.getOrDefault(false)
    }

    fun isLibraryAvailable(): Boolean = libraryLoaded

    fun initModel(paramPath: String, binPath: String, useVulkan: Boolean): Boolean {
        if (!libraryLoaded) return false
        return runCatching {
            nativeInitModel(paramPath, binPath, useVulkan)
        }.getOrDefault(false)
    }

    fun upscaleBitmap(input: Bitmap, scaleFactor: Int): Bitmap? {
        if (!libraryLoaded) return null
        val safeInput = if (input.config == Bitmap.Config.ARGB_8888) {
            input
        } else {
            input.copy(Bitmap.Config.ARGB_8888, false)
        }
        val outW = (safeInput.width * scaleFactor).coerceAtLeast(2)
        val outH = (safeInput.height * scaleFactor).coerceAtLeast(2)
        val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)

        val ok = runCatching {
            nativeProcessBitmap(safeInput, output, scaleFactor)
        }.getOrDefault(false)

        if (safeInput !== input) {
            safeInput.recycle()
        }

        return if (ok) {
            output
        } else {
            output.recycle()
            null
        }
    }

    fun release() {
        if (libraryLoaded) {
            runCatching { nativeRelease() }
        }
    }

    private external fun nativeInitModel(paramPath: String, binPath: String, useVulkan: Boolean): Boolean
    private external fun nativeProcessBitmap(inputBitmap: Bitmap, outputBitmap: Bitmap, scaleFactor: Int): Boolean
    private external fun nativeRelease()
}
