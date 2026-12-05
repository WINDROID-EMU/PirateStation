#pragma once
#include <freetype/freetype.h>

#ifdef __cplusplus
extern "C" {
#endif

FT_Error FT_New_Size(FT_Face face, FT_Size* size);
FT_Error FT_Done_Size(FT_Size size);
FT_Error FT_Activate_Size(FT_Size size);

#ifdef __cplusplus
}
#endif
