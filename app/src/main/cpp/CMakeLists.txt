cmake_minimum_required(VERSION 3.22.1)
project(clearvibe_vulkan)

set(SPV_HEADER "${CMAKE_CURRENT_BINARY_DIR}/enhance_spv.h")
set(SPV_FILE "${CMAKE_CURRENT_BINARY_DIR}/enhance.spv")
set(COMP_SHADER "${CMAKE_CURRENT_SOURCE_DIR}/enhance.comp")

find_program(GLSLANG_VALIDATOR glslangValidator)
find_program(GLSLC_COMPILER glslc HINTS
    "${ANDROID_NDK}/shader-tools/linux-x86_64"
    "$ENV{ANDROID_NDK_HOME}/shader-tools/linux-x86_64"
)
find_package(Python3 COMPONENTS Interpreter QUIET)

set(SPV_READY 0)

if(EXISTS "${COMP_SHADER}" AND Python3_FOUND)
    if(GLSLANG_VALIDATOR)
        execute_process(
            COMMAND "${GLSLANG_VALIDATOR}" -V "${COMP_SHADER}" -o "${SPV_FILE}"
            RESULT_VARIABLE SPV_RES
        )
    elseif(GLSLC_COMPILER)
        execute_process(
            COMMAND "${GLSLC_COMPILER}" -fshader-stage=compute "${COMP_SHADER}" -o "${SPV_FILE}"
            RESULT_VARIABLE SPV_RES
        )
    else()
        set(SPV_RES 1)
    endif()

    if(SPV_RES EQUAL 0 AND EXISTS "${SPV_FILE}")
        execute_process(
            COMMAND "${Python3_EXECUTABLE}" -c "import sys; data=open(sys.argv[1],'rb').read(); words=[int.from_bytes(data[i:i+4],'little') for i in range(0,len(data),4)]; open(sys.argv[2],'w').write('static const uint32_t kEnhanceComputeSpv[] = {' + ','.join(str(w)+'u' for w in words) + '};\nstatic const size_t kEnhanceComputeSpvSize = sizeof(kEnhanceComputeSpv);\n')" "${SPV_FILE}" "${SPV_HEADER}"
            RESULT_VARIABLE HDR_RES
        )
        if(HDR_RES EQUAL 0 AND EXISTS "${SPV_HEADER}")
            set(SPV_READY 1)
        endif()
    endif()
endif()

if(NOT EXISTS "${SPV_HEADER}")
    file(WRITE "${SPV_HEADER}" "static const uint32_t kEnhanceComputeSpv[] = {0u};\nstatic const size_t kEnhanceComputeSpvSize = 0;\n")
    set(SPV_READY 0)
endif()

add_library(clearvibe_vulkan SHARED
    vulkan_compute_enhancer.cpp
)

target_include_directories(clearvibe_vulkan PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${CMAKE_CURRENT_BINARY_DIR}"
)

target_compile_definitions(clearvibe_vulkan PRIVATE
    HAS_VULKAN_SPV=${SPV_READY}
)

find_library(vulkan-lib vulkan)
find_library(jnigraphics-lib jnigraphics)
find_library(android-lib android)
find_library(log-lib log)

target_link_libraries(clearvibe_vulkan
    ${vulkan-lib}
    ${jnigraphics-lib}
    ${android-lib}
    ${log-lib}
)
