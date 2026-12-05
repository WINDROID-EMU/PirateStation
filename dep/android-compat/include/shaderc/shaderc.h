#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct shaderc_compiler* shaderc_compiler_t;
typedef struct shaderc_compile_options* shaderc_compile_options_t;
typedef struct shaderc_compilation_result* shaderc_compilation_result_t;

typedef enum {
  shaderc_source_language_glsl,
  shaderc_source_language_hlsl,
} shaderc_source_language;

typedef enum {
  shaderc_target_env_vulkan,
  shaderc_target_env_opengl,
  shaderc_target_env_opengl_compat,
  shaderc_target_env_webgpu,
  shaderc_target_env_default = shaderc_target_env_vulkan
} shaderc_target_env;

typedef enum {
  shaderc_env_version_vulkan_1_0 = (((uint32_t)1 << 22)),
  shaderc_env_version_vulkan_1_1 = (((uint32_t)1 << 22) | (1 << 12)),
  shaderc_env_version_vulkan_1_2 = (((uint32_t)1 << 22) | (2 << 12)),
  shaderc_env_version_vulkan_1_3 = (((uint32_t)1 << 22) | (3 << 12)),
  shaderc_env_version_vulkan_1_4 = (((uint32_t)1 << 22) | (4 << 12)),
} shaderc_env_version;

typedef enum {
  shaderc_optimization_level_zero,
  shaderc_optimization_level_size,
  shaderc_optimization_level_performance,
} shaderc_optimization_level;

typedef enum {
  shaderc_vertex_shader,
  shaderc_fragment_shader,
  shaderc_compute_shader,
  shaderc_geometry_shader,
  shaderc_tess_control_shader,
  shaderc_tess_evaluation_shader,
  shaderc_glsl_vertex_shader = shaderc_vertex_shader,
  shaderc_glsl_fragment_shader = shaderc_fragment_shader,
  shaderc_glsl_compute_shader = shaderc_compute_shader,
  shaderc_glsl_geometry_shader = shaderc_geometry_shader,
} shaderc_shader_kind;

typedef enum {
  shaderc_compilation_status_success = 0,
  shaderc_compilation_status_invalid_stage = 1,
  shaderc_compilation_status_compilation_error = 2,
  shaderc_compilation_status_internal_error = 3,
  shaderc_compilation_status_null_result_object = 4,
  shaderc_compilation_status_invalid_assembly = 5,
  shaderc_compilation_status_validation_error = 6,
  shaderc_compilation_status_transformation_error = 7,
  shaderc_compilation_status_configuration_error = 8,
} shaderc_compilation_status;

shaderc_compiler_t shaderc_compiler_initialize(void);
void shaderc_compiler_release(shaderc_compiler_t compiler);
shaderc_compile_options_t shaderc_compile_options_initialize(void);
void shaderc_compile_options_release(shaderc_compile_options_t options);
void shaderc_compile_options_set_source_language(shaderc_compile_options_t options, shaderc_source_language lang);
void shaderc_compile_options_set_generate_debug_info(shaderc_compile_options_t options);
void shaderc_compile_options_set_generate_nonsemantic_debug_info(shaderc_compile_options_t options);
void shaderc_compile_options_set_generate_nonsemantic_debug_source(shaderc_compile_options_t options);
void shaderc_compile_options_set_optimization_level(shaderc_compile_options_t options, shaderc_optimization_level level);
void shaderc_compile_options_set_target_env(shaderc_compile_options_t options, shaderc_target_env target, uint32_t version);
const char* shaderc_compilation_status_to_string(shaderc_compilation_status status);
shaderc_compilation_result_t shaderc_compile_into_spv(const shaderc_compiler_t compiler, const char* source_text, size_t source_text_size, shaderc_shader_kind shader_kind, const char* input_file_name, const char* entry_point_name, const shaderc_compile_options_t additional_options);
void shaderc_result_release(shaderc_compilation_result_t result);
size_t shaderc_result_get_length(const shaderc_compilation_result_t result);
size_t shaderc_result_get_num_warnings(const shaderc_compilation_result_t result);
const char* shaderc_result_get_bytes(const shaderc_compilation_result_t result);
shaderc_compilation_status shaderc_result_get_compilation_status(const shaderc_compilation_result_t result);
const char* shaderc_result_get_error_message(const shaderc_compilation_result_t result);
shaderc_compilation_result_t shaderc_optimize_spv(const shaderc_compiler_t compiler, const uint8_t* spv, size_t spv_size, const shaderc_compile_options_t additional_options);

#ifdef __cplusplus
}
#endif
