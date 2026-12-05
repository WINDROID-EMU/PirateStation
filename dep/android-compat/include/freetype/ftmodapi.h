#pragma once
#include <freetype/freetype.h>

#ifdef __cplusplus
extern "C" {
#endif

FT_Error FT_New_Library(FT_Memory memory, FT_Library* alibrary);
FT_Error FT_Done_Library(FT_Library library);
void FT_Add_Default_Modules(FT_Library library);
FT_Error FT_Property_Set(FT_Library library, const FT_String* module_name, const FT_String* property_name, const void* value);

#ifdef __cplusplus
}
#endif
