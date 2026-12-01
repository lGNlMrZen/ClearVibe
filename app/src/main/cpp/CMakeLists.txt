cmake_minimum_required(VERSION 3.22.1)
project(clearvibe_ncnn)

set(NCNN_DIR ${CMAKE_CURRENT_SOURCE_DIR}/ncnn/${ANDROID_ABI})

if(EXISTS "${NCNN_DIR}/lib/cmake/ncnn/ncnnConfig.cmake")
    set(ncnn_DIR "${NCNN_DIR}/lib/cmake/ncnn")
    find_package(ncnn REQUIRED)
    add_definitions(-DHAS_NCNN_LIB=1)
else()
    message(WARNING "NCNN prebuilt library not found at ${NCNN_DIR}. Building fallback stub.")
    add_definitions(-DHAS_NCNN_LIB=0)
endif()

add_library(clearvibe_ncnn SHARED
    ncnn_upscaler.cpp
)

find_library(log-lib log)
find_library(jnigraphics-lib jnigraphics)
find_library(android-lib android)

if(TARGET ncnn)
    target_link_libraries(clearvibe_ncnn
        ncnn
        ${jnigraphics-lib}
        ${android-lib}
        ${log-lib}
    )
else()
    target_link_libraries(clearvibe_ncnn
        ${jnigraphics-lib}
        ${android-lib}
        ${log-lib}
    )
endif()
