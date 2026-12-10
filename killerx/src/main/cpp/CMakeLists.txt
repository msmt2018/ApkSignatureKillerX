cmake_minimum_required(VERSION 3.22.1)
project(killerx C)

set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -Wall -Wextra -fvisibility=hidden")
# Android 15+ (16 KB page size) alignment for every produced shared library.
set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,-z,max-page-size=16384")

option(KX_BUILD_LEGACY_HOOKS
       "Build the legacy process-wide hook library (excluded from diagnostics CI)"
       ON)

# The diagnostics target is intentionally independent from libkillerx.
add_library(kxdiagnostics SHARED
        runtime_diagnostics.c)

find_library(log-lib log)
target_link_libraries(kxdiagnostics
        ${log-lib})

if(KX_BUILD_LEGACY_HOOKS)
    # ByteHook is delivered as a prefab package by the Gradle dependency.
    find_package(bytehook REQUIRED CONFIG)

    add_library(killerx SHARED
            killerx.c
            seccomp_trap.c
            svc_killer.c)

    target_link_libraries(killerx
            bytehook::bytehook
            ${log-lib})
endif()
