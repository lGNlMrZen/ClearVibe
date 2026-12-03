#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <vulkan/vulkan.h>
#include <vector>
#include <cstring>
#include <algorithm>
#include <cmath>
#include "enhance_spv.h"

#define LOG_TAG "ClearVibeVulkan"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace {

struct PushConstData {
    int32_t width;
    int32_t height;
    float sharpness;
    float denoise;
    float clarity;
};

struct VulkanState {
    bool initialized = false;
    bool computeReady = false;
    VkInstance instance = VK_NULL_HANDLE;
    VkPhysicalDevice physicalDevice = VK_NULL_HANDLE;
    VkDevice device = VK_NULL_HANDLE;
    VkQueue computeQueue = VK_NULL_HANDLE;
    uint32_t queueFamilyIndex = 0;
    VkCommandPool commandPool = VK_NULL_HANDLE;
    VkDescriptorSetLayout descSetLayout = VK_NULL_HANDLE;
    VkPipelineLayout pipelineLayout = VK_NULL_HANDLE;
    VkPipeline pipeline = VK_NULL_HANDLE;
    VkDescriptorPool descPool = VK_NULL_HANDLE;
    VkShaderModule shaderModule = VK_NULL_HANDLE;
};

static VulkanState g_vk;

uint32_t findMemoryType(VkPhysicalDevice phys, uint32_t typeFilter, VkMemoryPropertyFlags props) {
    VkPhysicalDeviceMemoryProperties memProps;
    vkGetPhysicalDeviceMemoryProperties(phys, &memProps);
    for (uint32_t i = 0; i < memProps.memoryTypeCount; ++i) {
        if ((typeFilter & (1u << i)) && ((memProps.memoryTypes[i].propertyFlags & props) == props)) {
            return i;
        }
    }
    return UINT32_MAX;
}

void destroyVulkan() {
    if (g_vk.device != VK_NULL_HANDLE) {
        vkDeviceWaitIdle(g_vk.device);
        if (g_vk.pipeline != VK_NULL_HANDLE) vkDestroyPipeline(g_vk.device, g_vk.pipeline, nullptr);
        if (g_vk.pipelineLayout != VK_NULL_HANDLE) vkDestroyPipelineLayout(g_vk.device, g_vk.pipelineLayout, nullptr);
        if (g_vk.descSetLayout != VK_NULL_HANDLE) vkDestroyDescriptorSetLayout(g_vk.device, g_vk.descSetLayout, nullptr);
        if (g_vk.descPool != VK_NULL_HANDLE) vkDestroyDescriptorPool(g_vk.device, g_vk.descPool, nullptr);
        if (g_vk.shaderModule != VK_NULL_HANDLE) vkDestroyShaderModule(g_vk.device, g_vk.shaderModule, nullptr);
        if (g_vk.commandPool != VK_NULL_HANDLE) vkDestroyCommandPool(g_vk.device, g_vk.commandPool, nullptr);
        vkDestroyDevice(g_vk.device, nullptr);
    }
    if (g_vk.instance != VK_NULL_HANDLE) {
        vkDestroyInstance(g_vk.instance, nullptr);
    }
    g_vk = VulkanState{};
}

bool ensureVulkanReady() {
#if !HAS_VULKAN_SPV
    return false;
#else
    if (g_vk.initialized) return g_vk.computeReady;
    g_vk.initialized = true;

    VkApplicationInfo appInfo{};
    appInfo.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    appInfo.pApplicationName = "ClearVibeVulkan";
    appInfo.applicationVersion = VK_MAKE_VERSION(1, 0, 0);
    appInfo.apiVersion = VK_API_VERSION_1_1;

    VkInstanceCreateInfo instInfo{};
    instInfo.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    instInfo.pApplicationInfo = &appInfo;

    if (vkCreateInstance(&instInfo, nullptr, &g_vk.instance) != VK_SUCCESS) {
        LOGW("vkCreateInstance gagal");
        return false;
    }

    uint32_t gpuCount = 0;
    vkEnumeratePhysicalDevices(g_vk.instance, &gpuCount, nullptr);
    if (gpuCount == 0) {
        LOGW("Tidak ada physical device Vulkan");
        destroyVulkan();
        return false;
    }

    std::vector<VkPhysicalDevice> gpus(gpuCount);
    vkEnumeratePhysicalDevices(g_vk.instance, &gpuCount, gpus.data());

    bool foundQueue = false;
    for (auto gpu : gpus) {
        uint32_t qCount = 0;
        vkGetPhysicalDeviceQueueFamilyProperties(gpu, &qCount, nullptr);
        std::vector<VkQueueFamilyProperties> qProps(qCount);
        vkGetPhysicalDeviceQueueFamilyProperties(gpu, &qCount, qProps.data());
        for (uint32_t i = 0; i < qCount; ++i) {
            if (qProps[i].queueFlags & VK_QUEUE_COMPUTE_BIT) {
                g_vk.physicalDevice = gpu;
                g_vk.queueFamilyIndex = i;
                foundQueue = true;
                break;
            }
        }
        if (foundQueue) break;
    }

    if (!foundQueue) {
        LOGW("Compute queue Vulkan tidak ditemukan");
        destroyVulkan();
        return false;
    }

    float priority = 1.0f;
    VkDeviceQueueCreateInfo qCreate{};
    qCreate.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO;
    qCreate.queueFamilyIndex = g_vk.queueFamilyIndex;
    qCreate.queueCount = 1;
    qCreate.pQueuePriorities = &priority;

    VkDeviceCreateInfo devInfo{};
    devInfo.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO;
    devInfo.queueCreateInfoCount = 1;
    devInfo.pQueueCreateInfos = &qCreate;

    if (vkCreateDevice(g_vk.physicalDevice, &devInfo, nullptr, &g_vk.device) != VK_SUCCESS) {
        LOGW("vkCreateDevice gagal");
        destroyVulkan();
        return false;
    }

    vkGetDeviceQueue(g_vk.device, g_vk.queueFamilyIndex, 0, &g_vk.computeQueue);

    VkCommandPoolCreateInfo poolInfo{};
    poolInfo.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
    poolInfo.queueFamilyIndex = g_vk.queueFamilyIndex;
    poolInfo.flags = VK_COMMAND_POOL_CREATE_FLAG_RESET_COMMAND_BUFFER;
    if (vkCreateCommandPool(g_vk.device, &poolInfo, nullptr, &g_vk.commandPool) != VK_SUCCESS) {
        destroyVulkan();
        return false;
    }

    VkDescriptorSetLayoutBinding bindings[2]{};
    bindings[0].binding = 0;
    bindings[0].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
    bindings[0].descriptorCount = 1;
    bindings[0].stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;

    bindings[1].binding = 1;
    bindings[1].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
    bindings[1].descriptorCount = 1;
    bindings[1].stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;

    VkDescriptorSetLayoutCreateInfo layoutInfo{};
    layoutInfo.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO;
    layoutInfo.bindingCount = 2;
    layoutInfo.pBindings = bindings;
    if (vkCreateDescriptorSetLayout(g_vk.device, &layoutInfo, nullptr, &g_vk.descSetLayout) != VK_SUCCESS) {
        destroyVulkan();
        return false;
    }

    VkPushConstantRange pushRange{};
    pushRange.stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;
    pushRange.offset = 0;
    pushRange.size = sizeof(PushConstData);

    VkPipelineLayoutCreateInfo pipeLayoutInfo{};
    pipeLayoutInfo.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
    pipeLayoutInfo.setLayoutCount = 1;
    pipeLayoutInfo.pSetLayouts = &g_vk.descSetLayout;
    pipeLayoutInfo.pushConstantRangeCount = 1;
    pipeLayoutInfo.pPushConstantRanges = &pushRange;
    if (vkCreatePipelineLayout(g_vk.device, &pipeLayoutInfo, nullptr, &g_vk.pipelineLayout) != VK_SUCCESS) {
        destroyVulkan();
        return false;
    }

    VkShaderModuleCreateInfo modInfo{};
    modInfo.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
    modInfo.codeSize = kEnhanceComputeSpvSize;
    modInfo.pCode = kEnhanceComputeSpv;
    if (vkCreateShaderModule(g_vk.device, &modInfo, nullptr, &g_vk.shaderModule) != VK_SUCCESS) {
        LOGW("vkCreateShaderModule gagal");
        destroyVulkan();
        return false;
    }

    VkComputePipelineCreateInfo cpInfo{};
    cpInfo.sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO;
    cpInfo.stage.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    cpInfo.stage.stage = VK_SHADER_STAGE_COMPUTE_BIT;
    cpInfo.stage.module = g_vk.shaderModule;
    cpInfo.stage.pName = "main";
    cpInfo.layout = g_vk.pipelineLayout;

    if (vkCreateComputePipelines(g_vk.device, VK_NULL_HANDLE, 1, &cpInfo, nullptr, &g_vk.pipeline) != VK_SUCCESS) {
        LOGW("vkCreateComputePipelines gagal");
        destroyVulkan();
        return false;
    }

    VkDescriptorPoolSize poolSize{};
    poolSize.type = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
    poolSize.descriptorCount = 2;

    VkDescriptorPoolCreateInfo dPoolInfo{};
    dPoolInfo.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO;
    dPoolInfo.poolSizeCount = 1;
    dPoolInfo.pPoolSizes = &poolSize;
    dPoolInfo.maxSets = 1;
    if (vkCreateDescriptorPool(g_vk.device, &dPoolInfo, nullptr, &g_vk.descPool) != VK_SUCCESS) {
        destroyVulkan();
        return false;
    }

    g_vk.computeReady = true;
    LOGI("Vulkan Compute Pipeline siap dipakai");
    return true;
#endif
}

bool dispatchVulkanCompute(
        const uint32_t* srcData,
        uint32_t* dstData,
        int width,
        int height,
        const PushConstData& push) {
#if !HAS_VULKAN_SPV
    (void)srcData; (void)dstData; (void)width; (void)height; (void)push;
    return false;
#else
    if (!ensureVulkanReady()) return false;

    const VkDeviceSize byteSize = static_cast<VkDeviceSize>(width) * static_cast<VkDeviceSize>(height) * sizeof(uint32_t);

    VkBufferCreateInfo bufInfo{};
    bufInfo.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
    bufInfo.size = byteSize;
    bufInfo.usage = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;
    bufInfo.sharingMode = VK_SHARING_MODE_EXCLUSIVE;

    VkBuffer inBuf = VK_NULL_HANDLE, outBuf = VK_NULL_HANDLE;
    VkDeviceMemory inMem = VK_NULL_HANDLE, outMem = VK_NULL_HANDLE;

    if (vkCreateBuffer(g_vk.device, &bufInfo, nullptr, &inBuf) != VK_SUCCESS ||
        vkCreateBuffer(g_vk.device, &bufInfo, nullptr, &outBuf) != VK_SUCCESS) {
        if (inBuf) vkDestroyBuffer(g_vk.device, inBuf, nullptr);
        if (outBuf) vkDestroyBuffer(g_vk.device, outBuf, nullptr);
        return false;
    }

    VkMemoryRequirements memReq;
    vkGetBufferMemoryRequirements(g_vk.device, inBuf, &memReq);
    uint32_t memIdx = findMemoryType(
        g_vk.physicalDevice,
        memReq.memoryTypeBits,
        VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT
    );
    if (memIdx == UINT32_MAX) {
        vkDestroyBuffer(g_vk.device, inBuf, nullptr);
        vkDestroyBuffer(g_vk.device, outBuf, nullptr);
        return false;
    }

    VkMemoryAllocateInfo allocInfo{};
    allocInfo.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    allocInfo.allocationSize = memReq.size;
    allocInfo.memoryTypeIndex = memIdx;

    if (vkAllocateMemory(g_vk.device, &allocInfo, nullptr, &inMem) != VK_SUCCESS ||
        vkAllocateMemory(g_vk.device, &allocInfo, nullptr, &outMem) != VK_SUCCESS) {
        if (inMem) vkFreeMemory(g_vk.device, inMem, nullptr);
        if (outMem) vkFreeMemory(g_vk.device, outMem, nullptr);
        vkDestroyBuffer(g_vk.device, inBuf, nullptr);
        vkDestroyBuffer(g_vk.device, outBuf, nullptr);
        return false;
    }

    vkBindBufferMemory(g_vk.device, inBuf, inMem, 0);
    vkBindBufferMemory(g_vk.device, outBuf, outMem, 0);

    void* mappedIn = nullptr;
    vkMapMemory(g_vk.device, inMem, 0, byteSize, 0, &mappedIn);
    std::memcpy(mappedIn, srcData, static_cast<size_t>(byteSize));
    vkUnmapMemory(g_vk.device, inMem);

    VkDescriptorSetAllocateInfo dsAlloc{};
    dsAlloc.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO;
    dsAlloc.descriptorPool = g_vk.descPool;
    dsAlloc.descriptorSetCount = 1;
    dsAlloc.pSetLayouts = &g_vk.descSetLayout;

    VkDescriptorSet descSet = VK_NULL_HANDLE;
    vkAllocateDescriptorSets(g_vk.device, &dsAlloc, &descSet);

    VkDescriptorBufferInfo inDesc{inBuf, 0, byteSize};
    VkDescriptorBufferInfo outDesc{outBuf, 0, byteSize};

    VkWriteDescriptorSet writes[2]{};
    writes[0].sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
    writes[0].dstSet = descSet;
    writes[0].dstBinding = 0;
    writes[0].descriptorCount = 1;
    writes[0].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
    writes[0].pBufferInfo = &inDesc;

    writes[1].sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
    writes[1].dstSet = descSet;
    writes[1].dstBinding = 1;
    writes[1].descriptorCount = 1;
    writes[1].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
    writes[1].pBufferInfo = &outDesc;

    vkUpdateDescriptorSets(g_vk.device, 2, writes, 0, nullptr);

    VkCommandBufferAllocateInfo cmdAlloc{};
    cmdAlloc.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
    cmdAlloc.commandPool = g_vk.commandPool;
    cmdAlloc.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    cmdAlloc.commandBufferCount = 1;

    VkCommandBuffer cmd = VK_NULL_HANDLE;
    vkAllocateCommandBuffers(g_vk.device, &cmdAlloc, &cmd);

    VkCommandBufferBeginInfo beginInfo{};
    beginInfo.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
    beginInfo.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    vkBeginCommandBuffer(cmd, &beginInfo);

    vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, g_vk.pipeline);
    vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, g_vk.pipelineLayout, 0, 1, &descSet, 0, nullptr);
    vkCmdPushConstants(cmd, g_vk.pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(PushConstData), &push);

    uint32_t gx = static_cast<uint32_t>((width + 15) / 16);
    uint32_t gy = static_cast<uint32_t>((height + 15) / 16);
    vkCmdDispatch(cmd, gx, gy, 1);

    vkEndCommandBuffer(cmd);

    VkSubmitInfo submitInfo{};
    submitInfo.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
    submitInfo.commandBufferCount = 1;
    submitInfo.pCommandBuffers = &cmd;

    vkQueueSubmit(g_vk.computeQueue, 1, &submitInfo, VK_NULL_HANDLE);
    vkQueueWaitIdle(g_vk.computeQueue);

    void* mappedOut = nullptr;
    vkMapMemory(g_vk.device, outMem, 0, byteSize, 0, &mappedOut);
    std::memcpy(dstData, mappedOut, static_cast<size_t>(byteSize));
    vkUnmapMemory(g_vk.device, outMem);

    vkFreeCommandBuffers(g_vk.device, g_vk.commandPool, 1, &cmd);
    vkFreeMemory(g_vk.device, inMem, nullptr);
    vkFreeMemory(g_vk.device, outMem, nullptr);
    vkDestroyBuffer(g_vk.device, inBuf, nullptr);
    vkDestroyBuffer(g_vk.device, outBuf, nullptr);
    return true;
#endif
}

} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_zeinatsu_clearvibe_engine_VulkanComputeBridge_nativeIsComputeSupported(
        JNIEnv* /* env */,
        jobject /* thiz */) {
    return ensureVulkanReady() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_zeinatsu_clearvibe_engine_VulkanComputeBridge_nativeProcessBitmap(
        JNIEnv* env,
        jobject /* thiz */,
        jobject inputBitmap,
        jobject outputBitmap,
        jfloat sharpness,
        jfloat denoise,
        jfloat clarity) {
    AndroidBitmapInfo inInfo, outInfo;
    if (AndroidBitmap_getInfo(env, inputBitmap, &inInfo) < 0) return JNI_FALSE;
    if (AndroidBitmap_getInfo(env, outputBitmap, &outInfo) < 0) return JNI_FALSE;
    if (inInfo.width != outInfo.width || inInfo.height != outInfo.height) return JNI_FALSE;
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

    const int w = static_cast<int>(inInfo.width);
    const int h = static_cast<int>(inInfo.height);
    std::vector<uint32_t> srcPacked(static_cast<size_t>(w) * static_cast<size_t>(h));
    std::vector<uint32_t> dstPacked(static_cast<size_t>(w) * static_cast<size_t>(h));

    for (int y = 0; y < h; ++y) {
        const auto* row = reinterpret_cast<const uint32_t*>(
            reinterpret_cast<const uint8_t*>(inPixels) + y * inInfo.stride
        );
        std::copy(row, row + w, srcPacked.data() + y * w);
    }

    PushConstData push{w, h, sharpness, denoise, clarity};
    bool ok = dispatchVulkanCompute(srcPacked.data(), dstPacked.data(), w, h, push);

    if (ok) {
        for (int y = 0; y < h; ++y) {
            auto* row = reinterpret_cast<uint32_t*>(
                reinterpret_cast<uint8_t*>(outPixels) + y * outInfo.stride
            );
            std::copy(dstPacked.data() + y * w, dstPacked.data() + (y + 1) * w, row);
        }
    }

    AndroidBitmap_unlockPixels(env, outputBitmap);
    AndroidBitmap_unlockPixels(env, inputBitmap);
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_zeinatsu_clearvibe_engine_VulkanComputeBridge_nativeRelease(
        JNIEnv* /* env */,
        jobject /* thiz */) {
    destroyVulkan();
}
