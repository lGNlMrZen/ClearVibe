cmake_minimum_required(VERSION 3.22.1)
project(clearvibe_vulkan)

set(SPV_HEADER "${CMAKE_CURRENT_BINARY_DIR}/enhance_spv.h")
set(COMP_SHADER "${CMAKE_CURRENT_SOURCE_DIR}/enhance.comp")

find_program(GLSLANG_VALIDATOR glslangValidator)

if(GLSLANG_VALIDATOR AND EXISTS "${COMP_SHADER}")
    set(SPV_FILE "${CMAKE_CURRENT_BINARY_DIR}/enhance.spv")
    add_custom_command(
        OUTPUT "${SPV_FILE}"
        COMMAND "${GLSLANG_VALIDATOR}" -V "${COMP_SHADER}" -o "${SPV_FILE}"
        DEPENDS "${COMP_SHADER}"
        COMMENT "Compiling Vulkan compute shader to SPIR-V"
    )
    add_custom_command(
        OUTPUT "${SPV_HEADER}"
        COMMAND python3 -c "import sys; data=open(sys.argv[1],'rb').read(); words=[int.from_bytes(data[i:i+4],'little') for i in range(0,len(data),4)]; open(sys.argv[2],'w').write('static const uint32_t kEnhanceComputeSpv[] = {' + ','.join(str(w)+'u' for w in words) + '};\\nstatic const size_t kEnhanceComputeSpvSize = sizeof(kEnhanceComputeSpv);\\n')" "${SPV_FILE}" "${SPV_HEADER}"
        DEPENDS "${SPV_FILE}"
        COMMENT "Generating SPIR-V C header"
    )
    add_definitions(-DHAS_VULKAN_SPV=1)
else()
    file(WRITE "${SPV_HEADER}" "static const uint32_t kEnhanceComputeSpv[] = {0u};\nstatic const size_t kEnhanceComputeSpvSize = 0;\n")
    add_definitions(-DHAS_VULKAN_SPV=0)
endif()

add_library(clearvibe_vulkan SHARED
    vulkan_compute_enhancer.cpp
)

target_include_directories(clearvibe_vulkan PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${CMAKE_CURRENT_BINARY_DIR}"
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
