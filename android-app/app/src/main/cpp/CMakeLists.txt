cmake_minimum_required(VERSION 3.22.1)
project("notuapp_usb")

add_library(
    notuapp_usb
    SHARED
    usb_audio_engine.cpp
    usb_audio_jni.cpp
    decoders.c
)

target_compile_options(
    notuapp_usb
    PRIVATE
    $<$<CONFIG:Debug>:-O2>
    $<$<NOT:$<CONFIG:Debug>>:-O3>
    $<$<NOT:$<CONFIG:Debug>>:-DNDEBUG>
    $<$<NOT:$<CONFIG:Debug>>:-ffunction-sections>
    $<$<NOT:$<CONFIG:Debug>>:-fdata-sections>
    $<$<NOT:$<CONFIG:Debug>>:-fvisibility=hidden>
)

target_link_options(
    notuapp_usb
    PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
    $<$<NOT:$<CONFIG:Debug>>:-Wl,--gc-sections>
)

target_include_directories(
    notuapp_usb
    PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/third_party
)

find_library(log-lib log)

target_link_libraries(
    notuapp_usb
    ${log-lib}
)
