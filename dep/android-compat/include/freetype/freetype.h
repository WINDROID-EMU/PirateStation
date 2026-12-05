#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef int FT_Error;
typedef int FT_Int;
typedef unsigned int FT_UInt;
typedef int32_t FT_Int32;
typedef uint32_t FT_UInt32;
typedef long FT_Long;
typedef unsigned long FT_ULong;
typedef signed long FT_Fixed;
typedef signed long FT_Pos;
typedef unsigned char FT_Byte;
typedef void* FT_Pointer;
typedef char FT_String;
typedef unsigned char FT_Bool;

#define FREETYPE_MAJOR 2
#define FREETYPE_MINOR 15
#define FREETYPE_PATCH 0

#define FT_MAKE_TAG(x1, x2, x3, x4) \
  (((FT_ULong)(x1) << 24) | ((FT_ULong)(x2) << 16) | ((FT_ULong)(x3) << 8) | (FT_ULong)(x4))

#define FT_FACE_FLAG_SFNT (1L << 3)
#define FT_IS_SFNT(face) (((face)->face_flags & FT_FACE_FLAG_SFNT) != 0)

#define FT_LOAD_DEFAULT       0x0
#define FT_LOAD_NO_BITMAP     (1L << 3)
#define FT_LOAD_NO_HINTING    (1L << 1)
#define FT_LOAD_NO_AUTOHINT   (1L << 15)
#define FT_LOAD_FORCE_AUTOHINT (1L << 5)
#define FT_LOAD_COLOR         (1L << 20)

#define FT_LOAD_TARGET_(x)    ((FT_Int32)((x) & 15) << 16)
#define FT_LOAD_TARGET_NORMAL FT_LOAD_TARGET_(0)
#define FT_LOAD_TARGET_LIGHT  FT_LOAD_TARGET_(1)
#define FT_LOAD_TARGET_MONO   FT_LOAD_TARGET_(2)

typedef enum FT_Encoding_ {
  FT_ENCODING_NONE = 0,
  FT_ENCODING_UNICODE = FT_MAKE_TAG('u', 'n', 'i', 'c'),
} FT_Encoding;

typedef enum FT_Pixel_Mode_ {
  FT_PIXEL_MODE_NONE = 0,
  FT_PIXEL_MODE_MONO = 1,
  FT_PIXEL_MODE_GRAY = 2,
  FT_PIXEL_MODE_BGRA = 7,
} FT_Pixel_Mode;

typedef enum FT_Render_Mode_ {
  FT_RENDER_MODE_NORMAL = 0,
  FT_RENDER_MODE_LIGHT = 1,
  FT_RENDER_MODE_MONO = 2,
} FT_Render_Mode;

typedef enum FT_Glyph_Format_ {
  FT_GLYPH_FORMAT_NONE = 0,
  FT_GLYPH_FORMAT_BITMAP = FT_MAKE_TAG('b', 'i', 't', 's'),
} FT_Glyph_Format;

typedef enum FT_Size_Request_Type_ {
  FT_SIZE_REQUEST_TYPE_NOMINAL,
  FT_SIZE_REQUEST_TYPE_REAL_DIM,
  FT_SIZE_REQUEST_TYPE_BBOX,
  FT_SIZE_REQUEST_TYPE_CELL,
  FT_SIZE_REQUEST_TYPE_SCALES,
} FT_Size_Request_Type;

typedef struct FT_MemoryRec_* FT_Memory;
typedef void* (*FT_Alloc_Func)(FT_Memory memory, long size);
typedef void (*FT_Free_Func)(FT_Memory memory, void* block);
typedef void* (*FT_Realloc_Func)(FT_Memory memory, long cur_size, long new_size, void* block);

struct FT_MemoryRec_ {
  void* user;
  FT_Alloc_Func alloc;
  FT_Free_Func free;
  FT_Realloc_Func realloc;
};

typedef struct FT_Vector_ {
  FT_Pos x;
  FT_Pos y;
} FT_Vector;

typedef struct FT_Bitmap_ {
  unsigned int rows;
  unsigned int width;
  int pitch;
  unsigned char* buffer;
  unsigned short num_grays;
  unsigned char pixel_mode;
  unsigned char palette_mode;
  void* palette;
} FT_Bitmap;

typedef struct FT_Glyph_Metrics_ {
  FT_Pos width;
  FT_Pos height;
  FT_Pos horiBearingX;
  FT_Pos horiBearingY;
  FT_Pos horiAdvance;
  FT_Pos vertBearingX;
  FT_Pos vertBearingY;
  FT_Pos vertAdvance;
} FT_Glyph_Metrics;

typedef struct FT_GlyphSlotRec_* FT_GlyphSlot;
typedef struct FT_FaceRec_* FT_Face;
typedef struct FT_SizeRec_* FT_Size;
typedef struct FT_LibraryRec_* FT_Library;

struct FT_GlyphSlotRec_ {
  FT_Library library;
  FT_Face face;
  FT_GlyphSlot next;
  FT_UInt glyph_index;
  FT_Glyph_Metrics metrics;
  FT_Fixed linearHoriAdvance;
  FT_Fixed linearVertAdvance;
  FT_Vector advance;
  FT_Glyph_Format format;
  FT_Bitmap bitmap;
  FT_Int bitmap_left;
  FT_Int bitmap_top;
};

typedef struct FT_Size_Metrics_ {
  unsigned short x_ppem;
  unsigned short y_ppem;
  FT_Fixed x_scale;
  FT_Fixed y_scale;
  FT_Pos ascender;
  FT_Pos descender;
  FT_Pos height;
  FT_Pos max_advance;
} FT_Size_Metrics;

struct FT_SizeRec_ {
  FT_Face face;
  FT_Size_Metrics metrics;
};

struct FT_FaceRec_ {
  FT_Long num_faces;
  FT_Long face_index;
  FT_Long face_flags;
  FT_Long style_flags;
  FT_Long num_glyphs;
  FT_String* family_name;
  FT_String* style_name;
  FT_GlyphSlot glyph;
  FT_Size size;
};

typedef struct FT_Size_RequestRec_ {
  FT_Size_Request_Type type;
  FT_Long width;
  FT_Long height;
  FT_UInt horiResolution;
  FT_UInt vertResolution;
} FT_Size_RequestRec, *FT_Size_Request;

FT_Error FT_New_Memory_Face(FT_Library library, const FT_Byte* file_base, FT_Long file_size, FT_Long face_index, FT_Face* aface);
FT_Error FT_Select_Charmap(FT_Face face, FT_Encoding encoding);
FT_Error FT_Done_Face(FT_Face face);
FT_UInt FT_Get_Char_Index(FT_Face face, FT_ULong charcode);
FT_Error FT_Load_Glyph(FT_Face face, FT_UInt glyph_index, FT_Int32 load_flags);
FT_Error FT_Request_Size(FT_Face face, FT_Size_Request req);
FT_Error FT_Render_Glyph(FT_GlyphSlot slot, FT_Render_Mode render_mode);
void FT_Library_Version(FT_Library library, FT_Int* amajor, FT_Int* aminor, FT_Int* apatch);

#ifdef __cplusplus
}
#endif
