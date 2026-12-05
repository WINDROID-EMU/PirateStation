#pragma once

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

struct cpuinfo_cache
{
  uint32_t size;
  uint32_t associativity;
  uint32_t sets;
  uint32_t partitions;
  uint32_t line_size;
  uint32_t flags;
  uint32_t processor_start;
  uint32_t processor_count;
};

#define CPUINFO_PACKAGE_NAME_MAX 48

struct cpuinfo_package
{
  char name[CPUINFO_PACKAGE_NAME_MAX];
  uint32_t processor_start;
  uint32_t processor_count;
  uint32_t core_start;
  uint32_t core_count;
  uint32_t cluster_start;
  uint32_t cluster_count;
};

bool cpuinfo_initialize(void);
void cpuinfo_deinitialize(void);

static inline bool cpuinfo_has_x86_avx2(void)
{
  return false;
}

static inline bool cpuinfo_has_x86_sse4_1(void)
{
  return false;
}

uint32_t cpuinfo_get_l1i_caches_count(void);
uint32_t cpuinfo_get_l1d_caches_count(void);
uint32_t cpuinfo_get_l2_caches_count(void);

const struct cpuinfo_cache* cpuinfo_get_l1i_cache(uint32_t index);
const struct cpuinfo_cache* cpuinfo_get_l1d_cache(uint32_t index);
const struct cpuinfo_cache* cpuinfo_get_l2_cache(uint32_t index);

const struct cpuinfo_package* cpuinfo_get_package(uint32_t index);

#ifdef __cplusplus
}
#endif
