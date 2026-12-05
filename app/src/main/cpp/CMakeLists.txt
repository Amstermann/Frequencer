cmake_minimum_required(VERSION 3.22.1)
project(frequncer LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(oboe REQUIRED CONFIG)

add_library(frequncer SHARED
    Analyzer.cpp
    DrumExport.cpp
    DrumKit.cpp
    MusicInfo.cpp
    AudioEngine.cpp
    StemSeparator.cpp
    jni_bridge.cpp)

# Analysis and stem separation are heavy; optimise them even in debug builds.
target_compile_options(frequncer PRIVATE -O2)

target_link_libraries(frequncer oboe::oboe log)
