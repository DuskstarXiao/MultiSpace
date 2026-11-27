cmake_minimum_required(VERSION 3.22.1)
project("ms_iohook" LANGUAGES CXX)

find_package(bytehook REQUIRED CONFIG)

add_library(ms_iohook SHARED
    path_mapper.cpp
    io_redirect.cpp
    prop_hook.cpp
    elf_got_hook.cpp
    jni_bridge.cpp
)

target_include_directories(ms_iohook PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})

target_link_libraries(ms_iohook
    bytehook::bytehook
    log
)

# Android 15/16 (API 35/36) 16KB ELF page-size alignment compatibility
target_link_options(ms_iohook PRIVATE "-Wl,-z,max-page-size=16384")
