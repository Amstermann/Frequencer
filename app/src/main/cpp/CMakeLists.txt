cmake_minimum_required(VERSION 3.22.1)
project(frequncer LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(oboe REQUIRED CONFIG)

add_library(frequncer SHARED
    Analyzer.cpp
    AudioEngine.cpp
    jni_bridge.cpp)

target_link_libraries(frequncer oboe::oboe log)
