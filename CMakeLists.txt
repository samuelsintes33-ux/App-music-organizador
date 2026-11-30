cmake_minimum_required(VERSION 3.22)
project(reconocedor C CXX)

# Chromaprint (la biblioteca que calcula la huella de audio) se descarga
# en la carpeta "chromaprint" al compilar en GitHub. Usa su KissFFT incluido.
set(BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(FFT_LIB kissfft CACHE STRING "" FORCE)

# En Android, CMake solo busca archivos dentro del NDK y no encuentra KissFFT.
# Por eso le damos la ruta directamente: asi Chromaprint no tiene que buscarla.
set(KISSFFT_ROOT ${CMAKE_CURRENT_SOURCE_DIR}/chromaprint/src/3rdparty/kissfft CACHE PATH "" FORCE)
set(KISSFFT_SOURCE_DIR ${CMAKE_CURRENT_SOURCE_DIR}/chromaprint/src/3rdparty/kissfft CACHE PATH "" FORCE)

set(CMAKE_POSITION_INDEPENDENT_CODE ON)

add_subdirectory(chromaprint EXCLUDE_FROM_ALL)

add_library(reconocedor SHARED huella_jni.cpp)
target_include_directories(reconocedor PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/chromaprint/src)
target_link_libraries(reconocedor chromaprint log)
