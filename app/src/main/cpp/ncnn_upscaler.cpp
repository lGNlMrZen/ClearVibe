#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <algorithm>
#include <cmath>

#if HAS_NCNN_LIB
#include "net.h"
#include "gpu.h"
#endif

#define LOG_TAG "ClearVibeNCNN"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

#if HAS_NCNN_LIB
static ncnn::Net g_net;
static bool g_modelLoaded = false;
static bool g_useVulkan = false;
static std::string g_loadedParamPath;
#endif

extern "C" JNIEXPORT jboolean JNICALL
Java_com_zeinatsu_clearvibe_engine_NcnnNativeBridge_nativeInitModel(
        JNIEnv* env,
        jobject /* thiz */,
        jstring jParamPath,
        jstring jBinPath,
        jboolean useVulkan) {
#if HAS_NCNN_LIB
    const char* paramCStr = env->GetStringUTFChars(jParamPath, nullptr);
    const char* binCStr = env->GetStringUTFChars(jBinPath, nullptr);
    std::string paramPath(paramCStr);
    std::string binPath(binCStr);
    env->ReleaseStringUTFChars(jParamPath, paramCStr);
    env->ReleaseStringUTFChars(jBinPath, binCStr);

    if (g_modelLoaded && g_loadedParamPath == paramPath && g_useVulkan == (bool)useVulkan) {
        return JNI_TRUE;
    }

    g_net.clear();
    g_modelLoaded = false;

    int gpuCount = ncnn::get_gpu_count();
    bool enableGpu = (useVulkan == JNI_TRUE) && (gpuCount > 0);
    g_useVulkan = enableGpu;

    g_net.opt.use_vulkan_compute = enableGpu;
    g_net.opt.use_fp16_packed = true;
    g_net.opt.use_fp16_storage = true;
    g_net.opt.use_fp16_arithmetic = false; // Aman untuk presisi warna kulit di GPU Mali/Exynos
    g_net.opt.use_packing_layout = true;
    g_net.opt.num_threads = 4;

    if (g_net.load_param(paramPath.c_str()) != 0) {
        LOGE("Gagal memuat param: %s", paramPath.c_str());
        return JNI_FALSE;
    }
    if (g_net.load_model(binPath.c_str()) != 0) {
        LOGE("Gagal memuat bin: %s", binPath.c_str());
        return JNI_FALSE;
    }

    g_loadedParamPath = paramPath;
    g_modelLoaded = true;
    LOGI("NCNN model berhasil dimuat (Vulkan=%d, GPUCount=%d)", enableGpu ? 1 : 0, gpuCount);
    return JNI_TRUE;
#else
    (void)env; (void)jParamPath; (void)jBinPath; (void)useVulkan;
    return JNI_FALSE;
#endif
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_zeinatsu_clearvibe_engine_NcnnNativeBridge_nativeProcessBitmap(
        JNIEnv* env,
        jobject /* thiz */,
        jobject inputBitmap,
        jobject outputBitmap,
        jint scaleFactor) {
#if HAS_NCNN_LIB
    if (!g_modelLoaded) return JNI_FALSE;

    AndroidBitmapInfo inInfo, outInfo;
    if (AndroidBitmap_getInfo(env, inputBitmap, &inInfo) < 0) return JNI_FALSE;
    if (AndroidBitmap_getInfo(env, outputBitmap, &outInfo) < 0) return JNI_FALSE;
    if (inInfo.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        outInfo.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
        return JNI_FALSE;
    }

    void* inPixels = nullptr;
    void* outPixels = nullptr;
    if (AndroidBitmap_lockPixels(env, inputBitmap, &inPixels) < 0) return JNI_FALSE;
    if (AndroidBitmap_lockPixels(env, outputBitmap, &outPixels) < 0) {
        AndroidBitmap_unlockPixels(env, inputBitmap);
        return JNI_FALSE;
    }

    const int inW = static_cast<int>(inInfo.width);
    const int inH = static_cast<int>(inInfo.height);
    const int outW = static_cast<int>(outInfo.width);
    const int outH = static_cast<int>(outInfo.height);
    const int scale = std::max(1, static_cast<int>(scaleFactor));

    // Tiling 192x192 dengan overlap 12px agar aman untuk memori GPU HP (Exynos/Mali/Adreno)
    const int tileSize = 192;
    const int pad = 12;

    const float normVals[3] = {1.0f / 255.0f, 1.0f / 255.0f, 1.0f / 255.0f};
    const float denormVals[3] = {255.0f, 255.0f, 255.0f};

    std::vector<uint8_t> tileInBuf(tileSize * tileSize * 4);
    std::vector<uint8_t> tileOutBuf((tileSize * scale) * (tileSize * scale) * 4);

    for (int y = 0; y < inH; y += (tileSize - pad * 2)) {
        for (int x = 0; x < inW; x += (tileSize - pad * 2)) {
            int x0 = std::max(0, x - pad);
            int y0 = std::max(0, y - pad);
            int x1 = std::min(inW, x0 + tileSize);
            int y1 = std::min(inH, y0 + tileSize);
            int tw = x1 - x0;
            int th = y1 - y0;

            for (int ty = 0; ty < th; ++ty) {
                const uint8_t* srcRow = static_cast<const uint8_t*>(inPixels) + (y0 + ty) * inInfo.stride + x0 * 4;
                uint8_t* dstRow = tileInBuf.data() + ty * tw * 4;
                std::copy(srcRow, srcRow + tw * 4, dstRow);
            }

            ncnn::Mat inMat = ncnn::Mat::from_pixels(tileInBuf.data(), ncnn::Mat::PIXEL_RGBA2RGB, tw, th);
            inMat.substract_mean_normalize(nullptr, normVals);

            ncnn::Extractor ex = g_net.create_extractor();
            ex.input("data", inMat);
            ncnn::Mat outMat;
            if (ex.extract("output", outMat) != 0) {
                // Fallback nama blob umum pada model RealESRGAN / SPAN
                ex.extract("out", outMat);
            }

            if (outMat.empty()) {
                AndroidBitmap_unlockPixels(env, outputBitmap);
                AndroidBitmap_unlockPixels(env, inputBitmap);
                return JNI_FALSE;
            }

            outMat.substract_mean_normalize(nullptr, denormVals);
            int otw = outMat.w;
            int oth = outMat.h;
            outMat.to_pixels(tileOutBuf.data(), ncnn::Mat::PIXEL_RGB2RGBA);

            int cropLeft = (x > 0) ? (pad * scale) : 0;
            int cropTop = (y > 0) ? (pad * scale) : 0;

            for (int oy = cropTop; oy < oth; ++oy) {
                int dstY = y0 * scale + oy;
                if (dstY >= outH) break;
                uint8_t* dstRow = static_cast<uint8_t*>(outPixels) + dstY * outInfo.stride;
                const uint8_t* srcRow = tileOutBuf.data() + oy * otw * 4;

                for (int ox = cropLeft; ox < otw; ++ox) {
                    int dstX = x0 * scale + ox;
                    if (dstX >= outW) break;
                    dstRow[dstX * 4 + 0] = srcRow[ox * 4 + 0];
                    dstRow[dstX * 4 + 1] = srcRow[ox * 4 + 1];
                    dstRow[dstX * 4 + 2] = srcRow[ox * 4 + 2];
                    dstRow[dstX * 4 + 3] = 255;
                }
            }
        }
    }

    AndroidBitmap_unlockPixels(env, outputBitmap);
    AndroidBitmap_unlockPixels(env, inputBitmap);
    return JNI_TRUE;
#else
    (void)env; (void)inputBitmap; (void)outputBitmap; (void)scaleFactor;
    return JNI_FALSE;
#endif
}

extern "C" JNIEXPORT void JNICALL
Java_com_zeinatsu_clearvibe_engine_NcnnNativeBridge_nativeRelease(
        JNIEnv* /* env */,
        jobject /* thiz */) {
#if HAS_NCNN_LIB
    g_net.clear();
    g_modelLoaded = false;
    g_loadedParamPath.clear();
#endif
}
