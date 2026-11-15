cmake_minimum_required(VERSION 3.22.1)
project(flipfield_engine C)

set(ENGINE_SOURCES
    flipfield_engine.c
    edax/board_sse.c
    edax/eval_sse.c
)

# On Android Edax keeps these SIMD routines in their own translation units.
if(ANDROID_ABI STREQUAL "arm64-v8a")
    list(APPEND ENGINE_SOURCES edax/flip_neon_bitscan.c)
elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
    list(APPEND ENGINE_SOURCES
        edax/flip_neon_bitscan.c
        ${ANDROID_NDK}/sources/android/cpufeatures/cpu-features.c
    )
endif()

add_library(flipfield_engine SHARED ${ENGINE_SOURCES})

if(ANDROID_ABI STREQUAL "armeabi-v7a")
    target_include_directories(flipfield_engine PRIVATE
        compat
        ${ANDROID_NDK}/sources/android/cpufeatures
    )
elseif(ANDROID_ABI STREQUAL "x86_64")
    # Clang gives vectorcall functions names like f@@32, which the Android linker reads as symbol versions.
    target_compile_definitions(flipfield_engine PRIVATE __vectorcall=)
endif()

target_compile_definitions(flipfield_engine PRIVATE UNICODE NDEBUG)
target_compile_options(flipfield_engine PRIVATE
    -O3
    -ffast-math
    -fomit-frame-pointer
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -w
)
target_link_options(flipfield_engine PRIVATE -Wl,--gc-sections)
target_link_libraries(flipfield_engine PRIVATE m)
