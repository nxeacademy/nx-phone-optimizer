cmake_minimum_required(VERSION 3.22.1)
project(nxengine CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
add_library(nxengine SHARED
    src/performance_engine.cpp
    src/cpu_monitor.cpp
    src/ram_monitor.cpp
    src/thermal_analyzer.cpp
    src/benchmark_engine.cpp
    src/health_scoring.cpp
    src/statistics.cpp
    src/signal_stats.cpp
    src/benchmark_kernels.cpp
    src/memory_patterns.cpp
    jni/native_bridge.cpp)
target_include_directories(nxengine PRIVATE include)
find_library(log-lib log)
target_link_libraries(nxengine ${log-lib})
