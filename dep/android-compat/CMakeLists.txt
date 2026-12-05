# SPDX-FileCopyrightText: 2019-2026 Connor McLaughlin <stenzek@gmail.com>
# SPDX-License-Identifier: CC-BY-NC-ND-4.0 + Packaging Restriction

set(ANDROID_COMPAT_INCLUDE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/include")

# ---------------------------------------------------------------------------
# zstd shim (backed by NDK zlib deflate)
# ---------------------------------------------------------------------------
add_library(android_zstd STATIC
  src/zstd_shim.cpp
)
add_library(zstd::libzstd_shared ALIAS android_zstd)
target_include_directories(android_zstd PUBLIC "${ANDROID_COMPAT_INCLUDE_DIR}")
target_link_libraries(android_zstd PRIVATE ZLIB::ZLIB)

# ---------------------------------------------------------------------------
# cpuinfo Android ARM64 implementation
# ---------------------------------------------------------------------------
add_library(android_cpuinfo STATIC
  src/cpuinfo_android.cpp
)
add_library(cpuinfo::cpuinfo ALIAS android_cpuinfo)
target_include_directories(android_cpuinfo PUBLIC "${ANDROID_COMPAT_INCLUDE_DIR}")

# ---------------------------------------------------------------------------
# SoundTouch C++ resampler/time-stretch shim
# ---------------------------------------------------------------------------
add_library(android_soundtouch STATIC
  src/soundtouch_shim.cpp
)
add_library(SoundTouch::SoundTouchDLL ALIAS android_soundtouch)
target_include_directories(android_soundtouch PUBLIC "${ANDROID_COMPAT_INCLUDE_DIR}")

# ---------------------------------------------------------------------------
# libcurl stub (prevents link failures in http_downloader.cpp)
# ---------------------------------------------------------------------------
add_library(android_curl STATIC
  src/curl_stub.cpp
)
add_library(CURL::libcurl ALIAS android_curl)
target_include_directories(android_curl PUBLIC "${ANDROID_COMPAT_INCLUDE_DIR}")

# ---------------------------------------------------------------------------
# Header-only INTERFACE targets for dynamically loaded (dlopen) / unused deps
# ---------------------------------------------------------------------------
function(_add_android_compat_header_target target_name)
  string(REPLACE "::" "_" safe_name "${target_name}")
  string(REPLACE "-" "_" safe_name "${safe_name}")
  set(lib_name "android_compat_${safe_name}")
  add_library(${lib_name} INTERFACE)
  add_library(${target_name} ALIAS ${lib_name})
  target_include_directories(${lib_name} INTERFACE "${ANDROID_COMPAT_INCLUDE_DIR}")
endfunction()

_add_android_compat_header_target(SDL3::Headers)
_add_android_compat_header_target(DiscordRPC::discord-rpc)
_add_android_compat_header_target(Shaderc::shaderc_shared)
_add_android_compat_header_target(spirv-cross-c-shared)
_add_android_compat_header_target(SQLite3::sqlite3-shared)
_add_android_compat_header_target(freetype)
_add_android_compat_header_target(harfbuzz::harfbuzz)
_add_android_compat_header_target(plutosvg::plutosvg)
_add_android_compat_header_target(libjpeg-turbo::jpeg)
_add_android_compat_header_target(PNG::png_shared)
_add_android_compat_header_target(libzip::zip)
_add_android_compat_header_target(WebP::webp)
_add_android_compat_header_target(WebP::sharpyuv)
_add_android_compat_header_target(WebP::webpdecoder)
_add_android_compat_header_target(WebP::webpdemux)
_add_android_compat_header_target(WebP::libwebpmux)
