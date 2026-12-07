#pragma once
#include <cstdio>
#ifdef __ANDROID__
#include <android/log.h>
#define Log_ErrorPrintf(...) __android_log_print(ANDROID_LOG_ERROR, "DuckStationHLE", __VA_ARGS__)
#define Log_VerbosePrintf(...) __android_log_print(ANDROID_LOG_INFO, "DuckStationHLE", __VA_ARGS__)
#define Log_DebugPrintf(...)
#else
#define Log_ErrorPrintf(...) do { std::fprintf(stderr, "[HLEBIOS ERR] " __VA_ARGS__); std::fprintf(stderr, "\n"); } while (0)
#define Log_VerbosePrintf(...) do { std::fprintf(stdout, "[HLEBIOS] " __VA_ARGS__); std::fprintf(stdout, "\n"); } while (0)
#define Log_DebugPrintf(...)
#endif
#define Log_SetChannel(name)
