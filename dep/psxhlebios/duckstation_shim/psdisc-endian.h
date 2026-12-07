#pragma once
#include <cstdint>
#include <cstring>

template <typename T>
inline T LoadFromLE(const T& val)
{
  return val;
}

template <typename T, typename U>
inline void StoreToLE(T& dst, U val)
{
  dst = static_cast<T>(val);
}
