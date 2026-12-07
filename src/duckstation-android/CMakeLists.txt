# SPDX-FileCopyrightText: 2019-2026 Connor McLaughlin <stenzek@gmail.com>
# SPDX-License-Identifier: CC-BY-NC-ND-4.0 + Packaging Restriction

cmake_minimum_required(VERSION 3.19)

set(ANDROID_HOST_SRCS
  android_host.cpp
  android_host.h
  jni_bridge.cpp
  netplay_session.cpp
  netplay_session.h
)

if(CMAKE_SOURCE_DIR STREQUAL CMAKE_CURRENT_SOURCE_DIR)
  project(duckstation-android C CXX)

  get_filename_component(DUCKSTATION_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../.." ABSOLUTE)
  set(CMAKE_MODULE_PATH "${DUCKSTATION_ROOT}/CMakeModules/")
  include(DuckStationUtils)

  detect_operating_system()
  detect_compiler()
  detect_architecture()
  detect_page_size()
  detect_cache_line_size()

  include(DuckStationBuildOptions)
  include(DuckStationCompilerRequirement)

  set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -fno-exceptions -fno-rtti")
  set(CMAKE_POSITION_INDEPENDENT_CODE TRUE)

  find_package(Threads REQUIRED)
  find_package(ZLIB REQUIRED)

  # NOTE: Prebuilt Android dependencies (libcurl, zstd, libbacktrace, cpuinfo, SoundTouch,
  # freetype, harfbuzz, plutosvg, libjpeg-turbo, PNG, WebP, libzip, SQLite3, Shaderc,
  # spirv_cross_c_shared, SDL3) must be provided via CMAKE_PREFIX_PATH / ANDROID_DEPS_DIR
  # when building the full core/util/common graph for Android.
  if(DEFINED ANDROID_DEPS_DIR AND EXISTS "${ANDROID_DEPS_DIR}")
    list(APPEND CMAKE_PREFIX_PATH "${ANDROID_DEPS_DIR}")
  endif()

  set(RNET_ENABLE_ICE OFF CACHE BOOL "" FORCE)
  set(RNET_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
  set(RNET_BUILD_TESTS OFF CACHE BOOL "" FORCE)
  add_subdirectory("${DUCKSTATION_ROOT}/dep" "${CMAKE_CURRENT_BINARY_DIR}/dep")
  add_subdirectory("${DUCKSTATION_ROOT}/src/common" "${CMAKE_CURRENT_BINARY_DIR}/src/common")
  add_subdirectory("${DUCKSTATION_ROOT}/src/util" "${CMAKE_CURRENT_BINARY_DIR}/src/util")
  add_subdirectory("${DUCKSTATION_ROOT}/src/core" "${CMAKE_CURRENT_BINARY_DIR}/src/core")
  add_subdirectory("${DUCKSTATION_ROOT}/src/scmversion" "${CMAKE_CURRENT_BINARY_DIR}/src/scmversion")
endif()

add_library(duckstation-android SHARED
  ${ANDROID_HOST_SRCS}
)

target_include_directories(duckstation-android PRIVATE
  "${CMAKE_CURRENT_SOURCE_DIR}/.."
)

target_link_libraries(duckstation-android PRIVATE
  core
  common
  util
  rcheevos
  recomp_net::recomp_net
  scmversion
  ZLIB::ZLIB
  android
  aaudio
  log
  EGL
  GLESv3
)
