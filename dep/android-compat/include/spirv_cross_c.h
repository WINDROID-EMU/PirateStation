#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef uint32_t SpvId;
typedef uint32_t spvc_bool;
typedef uint32_t spvc_variable_id;
typedef uint32_t spvc_type_id;

typedef struct spvc_context_s* spvc_context;
typedef struct spvc_parsed_ir_s* spvc_parsed_ir;
typedef struct spvc_compiler_s* spvc_compiler;
typedef struct spvc_compiler_options_s* spvc_compiler_options;
typedef struct spvc_resources_s* spvc_resources;
typedef struct spvc_type_s* spvc_type;
typedef struct spvc_set_s* spvc_set;

#define SPVC_C_API_VERSION_MAJOR 0
#define SPVC_C_API_VERSION_MINOR 64
#define SPVC_C_API_VERSION_PATCH 0

#define SPVC_TRUE ((spvc_bool)1)
#define SPVC_FALSE ((spvc_bool)0)

typedef enum spvc_result {
  SPVC_SUCCESS = 0,
  SPVC_ERROR_INVALID_SPIRV = -1,
  SPVC_ERROR_UNSUPPORTED_SPIRV = -2,
  SPVC_ERROR_OUT_OF_MEMORY = -3,
  SPVC_ERROR_INVALID_ARGUMENT = -4,
} spvc_result;

typedef enum spvc_backend {
  SPVC_BACKEND_NONE = 0,
  SPVC_BACKEND_GLSL = 1,
  SPVC_BACKEND_HLSL = 2,
  SPVC_BACKEND_MSL = 3,
  SPVC_BACKEND_CPP = 4,
  SPVC_BACKEND_JSON = 5,
} spvc_backend;

typedef enum spvc_capture_mode {
  SPVC_CAPTURE_MODE_COPY = 0,
  SPVC_CAPTURE_MODE_TAKE_OWNERSHIP = 1,
} spvc_capture_mode;

typedef enum spvc_resource_type {
  SPVC_RESOURCE_TYPE_UNKNOWN = 0,
  SPVC_RESOURCE_TYPE_UNIFORM_BUFFER = 1,
  SPVC_RESOURCE_TYPE_STORAGE_BUFFER = 2,
  SPVC_RESOURCE_TYPE_STAGE_INPUT = 3,
  SPVC_RESOURCE_TYPE_STAGE_OUTPUT = 4,
  SPVC_RESOURCE_TYPE_SUBPASS_INPUT = 5,
  SPVC_RESOURCE_TYPE_STORAGE_IMAGE = 6,
  SPVC_RESOURCE_TYPE_SAMPLED_IMAGE = 7,
  SPVC_RESOURCE_TYPE_ATOMIC_COUNTER = 8,
  SPVC_RESOURCE_TYPE_PUSH_CONSTANT = 9,
  SPVC_RESOURCE_TYPE_SEPARATE_IMAGE = 10,
  SPVC_RESOURCE_TYPE_SEPARATE_SAMPLERS = 11,
  SPVC_RESOURCE_TYPE_ACCELERATION_STRUCTURE = 12,
  SPVC_RESOURCE_TYPE_RAY_QUERY = 13,
} spvc_resource_type;

typedef enum spvc_basetype {
  SPVC_BASETYPE_UNKNOWN = 0,
  SPVC_BASETYPE_VOID = 1,
  SPVC_BASETYPE_BOOLEAN = 2,
  SPVC_BASETYPE_INT8 = 3,
  SPVC_BASETYPE_UINT8 = 4,
  SPVC_BASETYPE_INT16 = 5,
  SPVC_BASETYPE_UINT16 = 6,
  SPVC_BASETYPE_INT32 = 7,
  SPVC_BASETYPE_UINT32 = 8,
  SPVC_BASETYPE_INT64 = 9,
  SPVC_BASETYPE_UINT64 = 10,
  SPVC_BASETYPE_ATOMIC_COUNTER = 11,
  SPVC_BASETYPE_FP16 = 12,
  SPVC_BASETYPE_FP32 = 13,
  SPVC_BASETYPE_FP64 = 14,
  SPVC_BASETYPE_STRUCT = 15,
  SPVC_BASETYPE_IMAGE = 16,
  SPVC_BASETYPE_SAMPLED_IMAGE = 17,
  SPVC_BASETYPE_SAMPLER = 18,
  SPVC_BASETYPE_ACCELERATION_STRUCTURE = 19,
} spvc_basetype;

typedef enum spvc_compiler_option {
  SPVC_COMPILER_OPTION_UNKNOWN = 0,
  SPVC_COMPILER_OPTION_FORCE_TEMPORARY = 1 | (1 << 24),
  SPVC_COMPILER_OPTION_FLATTEN_MULTIDIMENSIONAL_ARRAYS = 2 | (1 << 24),
  SPVC_COMPILER_OPTION_FIXUP_DEPTH_CONVENTION = 3 | (1 << 24),
  SPVC_COMPILER_OPTION_FLIP_VERTEX_Y = 4 | (1 << 24),
  SPVC_COMPILER_OPTION_GLSL_VERSION = 19 | (2 << 24),
  SPVC_COMPILER_OPTION_GLSL_ES = 20 | (2 << 24),
  SPVC_COMPILER_OPTION_GLSL_VULKAN_SEMANTICS = 21 | (2 << 24),
  SPVC_COMPILER_OPTION_GLSL_SEPARATE_SHADER_OBJECTS = 22 | (2 << 24),
  SPVC_COMPILER_OPTION_GLSL_ENABLE_420PACK_EXTENSION = 23 | (2 << 24),
  SPVC_COMPILER_OPTION_GLSL_SUPPORT_NONZERO_BASE_INSTANCE = 26 | (2 << 24),
  SPVC_COMPILER_OPTION_GLSL_EMIT_PUSH_CONSTANT_AS_UNIFORM_BUFFER = 27 | (2 << 24),
} spvc_compiler_option;

typedef enum SpvExecutionModel_ {
  SpvExecutionModelVertex = 0,
  SpvExecutionModelTessellationControl = 1,
  SpvExecutionModelTessellationEvaluation = 2,
  SpvExecutionModelGeometry = 3,
  SpvExecutionModelFragment = 4,
  SpvExecutionModelGLCompute = 5,
} SpvExecutionModel;

typedef enum SpvDecoration_ {
  SpvDecorationBinding = 33,
  SpvDecorationDescriptorSet = 34,
  SpvDecorationOffset = 35,
  SpvDecorationLocation = 30,
} SpvDecoration;

typedef struct spvc_reflected_resource {
  spvc_variable_id id;
  spvc_type_id base_type_id;
  spvc_type_id type_id;
  const char* name;
} spvc_reflected_resource;

typedef void (*spvc_error_callback)(void* userdata, const char* error);

spvc_result spvc_context_create(spvc_context* context);
void spvc_context_destroy(spvc_context context);
void spvc_context_set_error_callback(spvc_context context, spvc_error_callback cb, void* userdata);
spvc_result spvc_context_parse_spirv(spvc_context context, const SpvId* spirv, size_t word_count, spvc_parsed_ir* parsed_ir);
spvc_result spvc_context_create_compiler(spvc_context context, spvc_backend backend, spvc_parsed_ir parsed_ir, spvc_capture_mode mode, spvc_compiler* compiler);
spvc_result spvc_compiler_create_compiler_options(spvc_compiler compiler, spvc_compiler_options* options);
spvc_result spvc_compiler_create_shader_resources(spvc_compiler compiler, spvc_resources* resources);
SpvExecutionModel spvc_compiler_get_execution_model(spvc_compiler compiler);
spvc_result spvc_compiler_options_set_bool(spvc_compiler_options options, spvc_compiler_option option, spvc_bool value);
spvc_result spvc_compiler_options_set_uint(spvc_compiler_options options, spvc_compiler_option option, unsigned value);
spvc_result spvc_compiler_install_compiler_options(spvc_compiler compiler, spvc_compiler_options options);
spvc_result spvc_compiler_require_extension(spvc_compiler compiler, const char* ext);
spvc_result spvc_compiler_compile(spvc_compiler compiler, const char** source);
void spvc_compiler_set_name(spvc_compiler compiler, spvc_variable_id id, const char* argument);
void spvc_compiler_set_decoration(spvc_compiler compiler, spvc_variable_id id, SpvDecoration decoration, unsigned argument);
unsigned spvc_compiler_get_decoration(spvc_compiler compiler, spvc_variable_id id, SpvDecoration decoration);
const char* spvc_compiler_get_member_name(spvc_compiler compiler, spvc_type_id id, unsigned index);
unsigned spvc_compiler_get_member_decoration(spvc_compiler compiler, spvc_type_id id, unsigned index, SpvDecoration decoration);
spvc_result spvc_compiler_get_declared_struct_size(spvc_compiler compiler, spvc_type struct_type, size_t* size);
spvc_result spvc_compiler_get_declared_struct_member_size(spvc_compiler compiler, spvc_type struct_type, unsigned index, size_t* size);
spvc_result spvc_compiler_get_active_interface_variables(spvc_compiler compiler, spvc_set* set);
spvc_result spvc_compiler_create_shader_resources_for_active_variables(spvc_compiler compiler, spvc_resources* resources, spvc_set active);
spvc_type spvc_compiler_get_type_handle(spvc_compiler compiler, spvc_type_id id);
spvc_result spvc_resources_get_resource_list_for_type(spvc_resources resources, spvc_resource_type type, const spvc_reflected_resource** resource_list, size_t* resource_size);

#ifdef __cplusplus
}
#endif
