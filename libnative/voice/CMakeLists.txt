# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Voice typing: libavatartype_voice.so, and libavatartype_voice_dot.so for processors that can multiply small numbers four
# at a time (nearly all phones since 2018), which is several times faster. VoiceEngine.java picks one. Only for 64 bit: the
# network needs more speed than 32-bit phones have. The build system wants every library for every processor, so where one
# isn't used it exists but is empty.
# ggml (MIT licence, from whisper.cpp commit c331e9c) is copied as it is; only parts that aren't used were left out.
cmake_minimum_required(VERSION 3.22)
project(avatartype_voice C CXX)

if(ANDROID)
    # Also for the empty ones: phones with memory pages of 16 KB load only libraries aligned to them.
    add_link_options(-Wl,-z,max-page-size=16384)
endif()

set(GGML ${CMAKE_CURRENT_SOURCE_DIR}/ggml)
set(CPU ${GGML}/src/ggml-cpu)
set(SOURCES
    recognizer.cpp mel.cpp
    ${GGML}/src/ggml.c ${GGML}/src/ggml.cpp ${GGML}/src/ggml-alloc.c ${GGML}/src/ggml-backend.cpp ${GGML}/src/ggml-backend-reg.cpp
    ${GGML}/src/ggml-backend-dl.cpp ${GGML}/src/ggml-backend-meta.cpp ${GGML}/src/ggml-quants.c ${GGML}/src/ggml-threading.cpp
    ${GGML}/src/gguf.cpp
    ${CPU}/ggml-cpu.c ${CPU}/ggml-cpu.cpp ${CPU}/binary-ops.cpp ${CPU}/unary-ops.cpp ${CPU}/hbm.cpp ${CPU}/ops.cpp ${CPU}/quants.c
    ${CPU}/repack.cpp ${CPU}/tiled/tiled.cpp ${CPU}/tiled/tiled-kernel.cpp ${CPU}/traits.cpp ${CPU}/vec.cpp ${CPU}/llamafile/sgemm.cpp
)

function(add_voice_library name)
    add_library(${name} SHARED ${SOURCES} ${ARGN})
    target_compile_features(${name} PRIVATE cxx_std_17 c_std_11)
    target_include_directories(${name} PRIVATE ${CMAKE_CURRENT_SOURCE_DIR} ${GGML}/include ${GGML}/src ${CPU})
    target_compile_definitions(${name} PRIVATE GGML_USE_CPU GGML_USE_LLAMAFILE GGML_USE_CPU_REPACK _GNU_SOURCE NDEBUG)
    target_compile_options(${name} PRIVATE -O3 -fvisibility=hidden -Wno-everything)
    if(NOT ANDROID)
        find_package(Threads REQUIRED)
        find_package(JNI REQUIRED)
        target_include_directories(${name} PRIVATE ${JNI_INCLUDE_DIRS})
        target_link_libraries(${name} PRIVATE Threads::Threads)
    else()
        target_link_libraries(${name} PRIVATE log)
        target_link_options(${name} PRIVATE -Wl,--exclude-libs,ALL -Wl,--gc-sections -Wl,-z,max-page-size=16384)
    endif()
endfunction()

if(ANDROID AND NOT CMAKE_ANDROID_ARCH_ABI MATCHES "64")
    add_library(avatartype_voice SHARED empty.c)
    add_library(avatartype_voice_dot SHARED empty.c)
elseif(CMAKE_SYSTEM_PROCESSOR MATCHES "aarch64|arm64")
    set(ARM ${CPU}/arch/arm/quants.c ${CPU}/arch/arm/repack.cpp)
    add_voice_library(avatartype_voice jni.cpp ${ARM})
    add_voice_library(avatartype_voice_dot jni.cpp ${ARM})
    target_compile_options(avatartype_voice_dot PRIVATE -march=armv8.2-a+dotprod+fp16)
else()
    add_voice_library(avatartype_voice jni.cpp ${CPU}/arch/x86/quants.c ${CPU}/arch/x86/repack.cpp)
    target_compile_options(avatartype_voice PRIVATE -msse4.2)
    add_library(avatartype_voice_dot SHARED empty.c)
endif()

# Desktop test, see tools/voice/check.cpp. For Android it runs in an ARM emulator (qemu).
if(VOICE_CHECK)
    get_target_property(FILES ${VOICE_CHECK} SOURCES)
    list(REMOVE_ITEM FILES jni.cpp)
    add_executable(voice_check ../../tools/voice/check.cpp ${FILES})
    foreach(property COMPILE_OPTIONS COMPILE_DEFINITIONS INCLUDE_DIRECTORIES COMPILE_FEATURES)
        get_target_property(VALUE ${VOICE_CHECK} ${property})
        set_target_properties(voice_check PROPERTIES ${property} "${VALUE}")
    endforeach()
    if(ANDROID)
        target_link_options(voice_check PRIVATE -static)
    else()
        find_package(Threads REQUIRED)
        target_link_libraries(voice_check PRIVATE Threads::Threads)
    endif()
endif()
