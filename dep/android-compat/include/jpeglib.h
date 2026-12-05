#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define JPEG_LIB_VERSION 62
#define JMSG_LENGTH_MAX 200
#define JPEG_HEADER_OK 1
#define JPEG_EOI 0xD9
#define TRUE 1
#define FALSE 0

typedef int boolean;
typedef unsigned char JSAMPLE;
typedef JSAMPLE* JSAMPROW;
typedef JSAMPROW* JSAMPARRAY;
typedef unsigned int JDIMENSION;

typedef enum {
  JCS_UNKNOWN = 0,
  JCS_GRAYSCALE = 1,
  JCS_RGB = 2,
  JCS_YCbCr = 3,
  JCS_CMYK = 4,
  JCS_YCCK = 5,
  JCS_EXT_RGB = 6,
  JCS_EXT_RGBX = 7,
  JCS_EXT_BGR = 8,
  JCS_EXT_BGRX = 9,
  JCS_EXT_XBGR = 10,
  JCS_EXT_XRGB = 11,
  JCS_EXT_RGBA = 12,
  JCS_EXT_BGRA = 13,
  JCS_EXT_ABGR = 14,
  JCS_EXT_ARGB = 15,
} J_COLOR_SPACE;

struct jpeg_common_struct;
struct jpeg_decompress_struct;
struct jpeg_compress_struct;
typedef struct jpeg_common_struct* j_common_ptr;
typedef struct jpeg_decompress_struct* j_decompress_ptr;
typedef struct jpeg_compress_struct* j_compress_ptr;

struct jpeg_error_mgr {
  void (*error_exit)(j_common_ptr cinfo);
  void (*emit_message)(j_common_ptr cinfo, int msg_level);
  void (*output_message)(j_common_ptr cinfo);
  void (*format_message)(j_common_ptr cinfo, char* buffer);
  void (*reset_error_mgr)(j_common_ptr cinfo);
  int msg_code;
  int trace_level;
  long num_warnings;
};

struct jpeg_source_mgr {
  const uint8_t* next_input_byte;
  size_t bytes_in_buffer;
  void (*init_source)(j_decompress_ptr cinfo);
  boolean (*fill_input_buffer)(j_decompress_ptr cinfo);
  void (*skip_input_data)(j_decompress_ptr cinfo, long num_bytes);
  boolean (*resync_to_restart)(j_decompress_ptr cinfo, int desired);
  void (*term_source)(j_decompress_ptr cinfo);
};

struct jpeg_destination_mgr {
  uint8_t* next_output_byte;
  size_t free_in_buffer;
  void (*init_destination)(j_compress_ptr cinfo);
  boolean (*empty_output_buffer)(j_compress_ptr cinfo);
  void (*term_destination)(j_compress_ptr cinfo);
};

struct jpeg_common_struct {
  struct jpeg_error_mgr* err;
  void* mem;
  void* progress;
  void* client_data;
  boolean is_decompressor;
  int global_state;
};

struct jpeg_decompress_struct {
  struct jpeg_error_mgr* err;
  void* mem;
  void* progress;
  void* client_data;
  boolean is_decompressor;
  int global_state;
  struct jpeg_source_mgr* src;
  JDIMENSION image_width;
  JDIMENSION image_height;
  int num_components;
  J_COLOR_SPACE jpeg_color_space;
  J_COLOR_SPACE out_color_space;
  int out_color_components;
  int output_components;
  JDIMENSION output_width;
  JDIMENSION output_height;
  JDIMENSION output_scanline;
};

struct jpeg_compress_struct {
  struct jpeg_error_mgr* err;
  void* mem;
  void* progress;
  void* client_data;
  boolean is_decompressor;
  int global_state;
  struct jpeg_destination_mgr* dest;
  JDIMENSION image_width;
  JDIMENSION image_height;
  int input_components;
  J_COLOR_SPACE in_color_space;
  double input_gamma;
  JDIMENSION next_scanline;
};

struct jpeg_error_mgr* jpeg_std_error(struct jpeg_error_mgr* err);
void jpeg_CreateDecompress(j_decompress_ptr cinfo, int version, size_t structsize);
void jpeg_CreateCompress(j_compress_ptr cinfo, int version, size_t structsize);
void jpeg_destroy_decompress(j_decompress_ptr cinfo);
void jpeg_destroy_compress(j_compress_ptr cinfo);
int jpeg_read_header(j_decompress_ptr cinfo, boolean require_image);
boolean jpeg_start_decompress(j_decompress_ptr cinfo);
JDIMENSION jpeg_read_scanlines(j_decompress_ptr cinfo, JSAMPARRAY scanlines, JDIMENSION max_lines);
boolean jpeg_finish_decompress(j_decompress_ptr cinfo);
void jpeg_mem_src(j_decompress_ptr cinfo, const unsigned char* inbuffer, unsigned long insize);
boolean jpeg_resync_to_restart(j_decompress_ptr cinfo, int desired);
void jpeg_set_defaults(j_compress_ptr cinfo);
void jpeg_set_quality(j_compress_ptr cinfo, int quality, boolean force_baseline);
void jpeg_start_compress(j_compress_ptr cinfo, boolean write_all_tables);
JDIMENSION jpeg_write_scanlines(j_compress_ptr cinfo, JSAMPARRAY scanlines, JDIMENSION num_lines);
void jpeg_finish_compress(j_compress_ptr cinfo);

#ifdef __cplusplus
}
#endif
