package com.zeinatsu.clearvibe.engine

import android.graphics.Bitmap

object VulkanComputeBridge {
    private val libraryLoaded: Boolean = runCatching {
        System.loadLibrary("clearvibe_vulkan")
        true
    }.getOrDefault(false)

    fun isLibraryLoaded(): Boolean = libraryLoaded

    fun isComputeSupported(): Boolean {
        if (!libraryLoaded) return false
        return runCatching { nativeIsComputeSupported() }.getOrDefault(false)
    }

    fun enhanceBitmap(input: Bitmap, params: EnhanceParams): Bitmap? {
        if (!libraryLoaded || input.isRecycled || input.width <= 0 || input.height <= 0) {
            return null
        }

        val safeInput = if (input.config == Bitmap.Config.ARGB_8888) {
            input
        } else {
            input.copy(Bitmap.Config.ARGB_8888, false)
        }
        val output = Bitmap.createBitmap(safeInput.width, safeInput.height, Bitmap.Config.ARGB_8888)

        val ok = runCatching {
            nativeProcessBitmap(
                inputBitmap = safeInput,
                outputBitmap = output,
                sharpness = params.sharpness,
                denoise = params.denoise,
                clarity = params.clarity
            )
        }.getOrDefault(false)

        if (safeInput !== input && !safeInput.isRecycled) {
            safeInput.recycle()
        }

        return if (ok) {
            output
        } else {
            if (!output.isRecycled) output.recycle()
            null
        }
    }

    fun release() {
        if (libraryLoaded) {
            runCatching { nativeRelease() }
        }
    }

    private external fun nativeIsComputeSupported(): Boolean
    private external fun nativeProcessBitmap(
        inputBitmap: Bitmap,
        outputBitmap: Bitmap,
        sharpness: Float,
        denoise: Float,
        clarity: Float
    ): Boolean
    private external fun nativeRelease()
}
