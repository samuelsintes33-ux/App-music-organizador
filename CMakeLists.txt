cmake_minimum_required(VERSION 3.22)
project(reconocedor C CXX)

# Chromaprint (la biblioteca que calcula la huella de audio) se descarga
# en la carpeta "chromaprint" al compilar en GitHub. Se usa su FFT incluida (KissFFT).
set(BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(FFT_LIB kissfft CACHE STRING "" FORCE)

add_subdirectory(chromaprint EXCLUDE_FROM_ALL)

add_library(reconocedor SHARED huella_jni.cpp)
target_include_directories(reconocedor PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/chromaprint/src)
target_link_libraries(reconocedor chromaprint log)
