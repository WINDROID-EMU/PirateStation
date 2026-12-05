#pragma once

#include <setjmp.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define PNG_LIBPNG_VER_STRING "1.6.59"

#define PNG_COLOR_MASK_PALETTE 1
#define PNG_COLOR_MASK_COLOR   2
#define PNG_COLOR_MASK_ALPHA   4

#define PNG_COLOR_TYPE_GRAY       0
#define PNG_COLOR_TYPE_PALETTE    (PNG_COLOR_MASK_COLOR | PNG_COLOR_MASK_PALETTE)
#define PNG_COLOR_TYPE_RGB        (PNG_COLOR_MASK_COLOR)
#define PNG_COLOR_TYPE_RGB_ALPHA  (PNG_COLOR_MASK_COLOR | PNG_COLOR_MASK_ALPHA)
#define PNG_COLOR_TYPE_GRAY_ALPHA (PNG_COLOR_MASK_ALPHA)
#define PNG_COLOR_TYPE_RGBA       PNG_COLOR_TYPE_RGB_ALPHA

#define PNG_FILLER_BEFORE 0
#define PNG_FILLER_AFTER  1

#define PNG_INFO_tRNS 0x0010u
#define PNG_INTERLACE_NONE 0
#define PNG_COMPRESSION_TYPE_DEFAULT 0
#define PNG_FILTER_TYPE_DEFAULT 0
#define PNG_DISPOSE_OP_NONE 0
#define PNG_DISPOSE_OP_BACKGROUND 1
#define PNG_DISPOSE_OP_PREVIOUS 2
#define PNG_BLEND_OP_SOURCE 0
#define PNG_BLEND_OP_OVER 1

typedef unsigned char png_byte;
typedef png_byte* png_bytep;
typedef png_bytep* png_bytepp;
typedef const png_byte* png_const_bytep;
typedef char* png_charp;
typedef const char* png_const_charp;
typedef uint16_t png_uint_16;
typedef uint32_t png_uint_32;
typedef size_t png_size_t;
typedef void* png_voidp;
typedef const void* png_const_voidp;

typedef struct png_struct_def png_struct;
typedef png_struct* png_structp;
typedef const png_struct* png_const_structp;
typedef png_structp* png_structpp;
typedef const png_struct* png_const_structrp;
typedef png_struct* png_structrp;

typedef struct png_info_def png_info;
typedef png_info* png_infop;
typedef const png_info* png_const_infop;
typedef png_infop* png_infopp;
typedef png_info* png_inforp;
typedef const png_info* png_const_inforp;

typedef void (*png_error_ptr)(png_structp, png_const_charp);
typedef void (*png_rw_ptr)(png_structp, png_bytep, png_size_t);
typedef void (*png_flush_ptr)(png_structp);
typedef void (*png_longjmp_ptr)(jmp_buf, int);

png_structp png_create_read_struct(png_const_charp user_png_ver, png_voidp error_ptr, png_error_ptr error_fn, png_error_ptr warn_fn);
png_structp png_create_write_struct(png_const_charp user_png_ver, png_voidp error_ptr, png_error_ptr error_fn, png_error_ptr warn_fn);
jmp_buf* png_set_longjmp_fn(png_structrp png_ptr, png_longjmp_ptr longjmp_fn, size_t jmp_buf_size);
void png_longjmp(png_const_structrp png_ptr, int val);
png_infop png_create_info_struct(png_const_structrp png_ptr);
void png_write_info(png_structrp png_ptr, png_const_inforp info_ptr);
void png_read_info(png_structrp png_ptr, png_inforp info_ptr);
void png_set_expand_gray_1_2_4_to_8(png_structrp png_ptr);
void png_set_palette_to_rgb(png_structrp png_ptr);
void png_set_tRNS_to_alpha(png_structrp png_ptr);
void png_set_gray_to_rgb(png_structrp png_ptr);
void png_set_filler(png_structrp png_ptr, png_uint_32 filler, int flags);
int png_set_interlace_handling(png_structrp png_ptr);
void png_set_strip_16(png_structrp png_ptr);
void png_read_update_info(png_structrp png_ptr, png_inforp info_ptr);
void png_read_row(png_structrp png_ptr, png_bytep row, png_bytep display_row);
void png_write_row(png_structrp png_ptr, png_const_bytep row);
void png_write_end(png_structrp png_ptr, png_inforp info_ptr);
void png_destroy_read_struct(png_structpp png_ptr_ptr, png_infopp info_ptr_ptr, png_infopp end_info_ptr_ptr);
void png_destroy_write_struct(png_structpp png_ptr_ptr, png_infopp info_ptr_ptr);
void png_set_compression_level(png_structrp png_ptr, int level);
void png_set_error_fn(png_structrp png_ptr, png_voidp error_ptr, png_error_ptr error_fn, png_error_ptr warning_fn);
png_voidp png_get_error_ptr(png_const_structrp png_ptr);
void png_set_write_fn(png_structrp png_ptr, png_voidp io_ptr, png_rw_ptr write_data_fn, png_flush_ptr output_flush_fn);
void png_set_read_fn(png_structrp png_ptr, png_voidp io_ptr, png_rw_ptr read_data_fn);
png_voidp png_get_io_ptr(png_const_structrp png_ptr);
void png_error(png_const_structrp png_ptr, png_const_charp error_message);
png_uint_32 png_get_valid(png_const_structrp png_ptr, png_const_inforp info_ptr, png_uint_32 flag);
void png_set_IHDR(png_const_structrp png_ptr, png_inforp info_ptr, png_uint_32 width, png_uint_32 height, int bit_depth, int color_type, int interlace_method, int compression_method, int filter_method);
png_uint_32 png_get_image_width(png_const_structrp png_ptr, png_const_inforp info_ptr);
png_uint_32 png_get_image_height(png_const_structrp png_ptr, png_const_inforp info_ptr);
png_byte png_get_bit_depth(png_const_structrp png_ptr, png_const_inforp info_ptr);
png_byte png_get_color_type(png_const_structrp png_ptr, png_const_inforp info_ptr);
png_uint_32 png_set_acTL(png_structrp png_ptr, png_inforp info_ptr, png_uint_32 num_frames, png_uint_32 num_plays);
png_uint_32 png_get_num_frames(png_structp png_ptr, png_infop info_ptr);
png_uint_32 png_get_next_frame_width(png_structp png_ptr, png_infop info_ptr);
png_uint_32 png_get_next_frame_height(png_structp png_ptr, png_infop info_ptr);
png_uint_16 png_get_next_frame_delay_num(png_structp png_ptr, png_infop info_ptr);
png_uint_16 png_get_next_frame_delay_den(png_structp png_ptr, png_infop info_ptr);
void png_read_frame_head(png_structp png_ptr, png_infop info_ptr);
void png_write_frame_head(png_structp png_ptr, png_infop info_ptr, png_uint_32 width, png_uint_32 height, png_uint_32 x_offset, png_uint_32 y_offset, png_uint_16 delay_num, png_uint_16 delay_den, png_byte dispose_op, png_byte blend_op);
void png_write_frame_tail(png_structp png_ptr, png_infop info_ptr);

#ifdef __cplusplus
}
#endif
