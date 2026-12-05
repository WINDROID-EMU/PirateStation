#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct plutosvg_document plutosvg_document_t;
typedef struct plutovg_surface plutovg_surface_t;
typedef struct plutovg_canvas plutovg_canvas_t;

typedef struct plutovg_color {
  float r;
  float g;
  float b;
  float a;
} plutovg_color_t;

const void* plutosvg_ft_svg_hooks(void);
plutosvg_document_t* plutosvg_document_load_from_data(const char* data, int length, float width, float height, void* destroy_func, void* closure);
void plutosvg_document_destroy(plutosvg_document_t* document);
float plutosvg_document_get_width(const plutosvg_document_t* document);
float plutosvg_document_get_height(const plutosvg_document_t* document);
plutovg_surface_t* plutosvg_document_render_to_surface(const plutosvg_document_t* document, const char* id, int width, int height, const plutovg_color_t* current_color, void* palette_func, void* closure);
bool plutosvg_document_render(const plutosvg_document_t* document, const char* id, plutovg_canvas_t* canvas, const plutovg_color_t* current_color, void* palette_func, void* closure);

plutovg_surface_t* plutovg_surface_create(int width, int height);
void plutovg_surface_destroy(plutovg_surface_t* surface);
int plutovg_surface_get_width(const plutovg_surface_t* surface);
int plutovg_surface_get_height(const plutovg_surface_t* surface);
unsigned char* plutovg_surface_get_data(const plutovg_surface_t* surface);
int plutovg_surface_get_stride(const plutovg_surface_t* surface);

plutovg_canvas_t* plutovg_canvas_create(plutovg_surface_t* surface);
void plutovg_canvas_destroy(plutovg_canvas_t* canvas);
void plutovg_canvas_scale(plutovg_canvas_t* canvas, float sx, float sy);

#ifdef __cplusplus
}
#endif
