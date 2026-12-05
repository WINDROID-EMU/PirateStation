#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

int WebPGetInfo(const uint8_t* data, size_t data_size, int* width, int* height);
uint8_t* WebPDecodeRGBAInto(const uint8_t* data, size_t data_size, uint8_t* output_buffer, size_t output_buffer_size, int output_stride);
void WebPFree(void* ptr);

#ifdef __cplusplus
}
#endif
