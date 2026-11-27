cmake_minimum_required(VERSION 3.22.1)
project("target_native" LANGUAGES CXX)

add_library(target_native SHARED native_probe.cpp)
target_link_libraries(target_native log)
target_link_options(target_native PRIVATE "-Wl,-z,max-page-size=16384")
