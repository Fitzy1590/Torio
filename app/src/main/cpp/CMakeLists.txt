cmake_minimum_required(VERSION 3.22.1)
project(torio_dfn CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# ORT_DIR is the extracted onnxruntime-android AAR (headers/ + jni/<abi>/libonnxruntime.so), set by app/build.gradle.kts.
add_library(onnxruntime SHARED IMPORTED)
set_target_properties(onnxruntime PROPERTIES IMPORTED_LOCATION ${ORT_DIR}/jni/${ANDROID_ABI}/libonnxruntime.so)

add_library(torio_dfn SHARED voice_isolation_jni.cpp dfn_engine.cpp)
target_include_directories(torio_dfn PRIVATE ${ORT_DIR}/headers)
target_compile_options(torio_dfn PRIVATE -O3)
target_link_libraries(torio_dfn onnxruntime log)
target_link_options(torio_dfn PRIVATE -Wl,-z,max-page-size=16384)
