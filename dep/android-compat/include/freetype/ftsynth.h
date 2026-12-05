#pragma once
#include <freetype/freetype.h>

#ifdef __cplusplus
extern "C" {
#endif

void FT_GlyphSlot_Embolden(FT_GlyphSlot slot);
void FT_GlyphSlot_Oblique(FT_GlyphSlot slot);

#ifdef __cplusplus
}
#endif
