cmake_minimum_required(VERSION 3.22.1)
project(sra_android C CXX)

find_package(fluidsynth REQUIRED CONFIG)

add_library(sra_android SHARED
    sra_jni.c
    libsracore/smf.c
    libsracore/sracore.c
    libsracore/sracore_chord.c
    libsracore/sracore_engine.c
    libsracore/sracore_style.c
    libsracore/stl.c
    libsracore/sty.c
)

target_include_directories(sra_android PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/libsracore
)

target_link_libraries(sra_android
    PRIVATE
    fluidsynth::fluidsynth
    log
)
