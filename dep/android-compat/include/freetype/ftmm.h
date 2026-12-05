#pragma once
#include <freetype/freetype.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct FT_Var_Axis_ {
  FT_String* name;
  FT_Fixed minimum;
  FT_Fixed def;
  FT_Fixed maximum;
  FT_ULong tag;
  FT_UInt strid;
} FT_Var_Axis;

typedef struct FT_MM_Var_ {
  FT_UInt num_axis;
  FT_UInt num_designs;
  FT_UInt num_namedstyles;
  FT_Var_Axis* axis;
} FT_MM_Var;

FT_Error FT_Get_MM_Var(FT_Face face, FT_MM_Var** amaster);
FT_Error FT_Done_MM_Var(FT_Library library, FT_MM_Var* amaster);
FT_Error FT_Set_Var_Design_Coordinates(FT_Face face, FT_UInt num_coords, FT_Fixed* coords);

#ifdef __cplusplus
}
#endif
