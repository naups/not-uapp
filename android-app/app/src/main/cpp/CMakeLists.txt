cmake_minimum_required(VERSION 3.22.1)
project("notuapp_usb")

add_library(
    notuapp_usb
    SHARED
    usb_audio_engine.cpp
    usb_audio_jni.cpp
    decoders.c
)

target_link_options(
    notuapp_usb
    PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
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
