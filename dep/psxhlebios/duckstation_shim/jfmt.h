#pragma once
#define JFMT(x) static_cast<intmax_t>(x)
#include <cstdint>
#include <cstdarg>
#include <cstdio>
#include <string>

inline std::string jfmt(const char* fmt, ...)
{
  char buf[1024];
  va_list ap;
  va_start(ap, fmt);
  std::vsnprintf(buf, sizeof(buf), fmt, ap);
  va_end(ap);
  return std::string(buf);
}
