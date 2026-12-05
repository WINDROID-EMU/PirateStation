#pragma once

#include <stdint.h>
#include <time.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct zip zip_t;
typedef struct zip_file zip_file_t;
typedef struct zip_source zip_source_t;
typedef uint64_t zip_uint64_t;
typedef int64_t zip_int64_t;
typedef uint32_t zip_uint32_t;
typedef int32_t zip_int32_t;
typedef uint16_t zip_uint16_t;
typedef uint8_t zip_uint8_t;
typedef uint32_t zip_flags_t;

#define ZIP_RDONLY 16
#define ZIP_ER_INVAL 18
#define ZIP_FL_NOCASE 1u
#define ZIP_FL_ENC_GUESS 0u
#define ZIP_SOURCE_SUPPORTS_SEEKABLE 7LL
#define ZIP_STAT_NAME 0x0001u
#define ZIP_STAT_INDEX 0x0002u
#define ZIP_STAT_SIZE 0x0004u
#define ZIP_STAT_COMP_SIZE 0x0008u
#define ZIP_STAT_MTIME 0x0010u
#define ZIP_STAT_CRC 0x0020u
#define ZIP_STAT_COMP_METHOD 0x0040u
#define ZIP_STAT_ENCRYPTION_METHOD 0x0080u
#define ZIP_STAT_FLAGS 0x0100u

typedef enum zip_source_cmd {
  ZIP_SOURCE_OPEN,
  ZIP_SOURCE_READ,
  ZIP_SOURCE_CLOSE,
  ZIP_SOURCE_STAT,
  ZIP_SOURCE_ERROR,
  ZIP_SOURCE_FREE,
  ZIP_SOURCE_SEEK,
  ZIP_SOURCE_TELL,
  ZIP_SOURCE_BEGIN_WRITE,
  ZIP_SOURCE_COMMIT_WRITE,
  ZIP_SOURCE_ROLLBACK_WRITE,
  ZIP_SOURCE_WRITE,
  ZIP_SOURCE_SEEK_WRITE,
  ZIP_SOURCE_TELL_WRITE,
  ZIP_SOURCE_SUPPORTS,
  ZIP_SOURCE_REMOVE,
} zip_source_cmd_t;

typedef struct zip_error {
  int zip_err;
  int sys_err;
  char* str;
} zip_error_t;

typedef struct zip_stat {
  zip_uint64_t valid;
  const char* name;
  zip_uint64_t index;
  zip_uint64_t size;
  zip_uint64_t comp_size;
  time_t mtime;
  zip_uint32_t crc;
  zip_uint16_t comp_method;
  zip_uint16_t encryption_method;
  zip_uint32_t flags;
} zip_stat_t;

typedef struct zip_source_args_seek {
  zip_int64_t offset;
  int whence;
} zip_source_args_seek_t;

typedef zip_int64_t (*zip_source_callback)(void*, void*, zip_uint64_t, zip_source_cmd_t);

zip_error_t* zip_get_error(zip_t* archive);
void zip_error_set(zip_error_t* error, int ze, int se);
const char* zip_error_strerror(zip_error_t* error);
void zip_error_fini(zip_error_t* error);
zip_t* zip_open_from_source(zip_source_t* src, int flags, zip_error_t* error);
zip_source_t* zip_source_file_create(const char* fname, zip_uint64_t start, zip_int64_t len, zip_error_t* error);
zip_source_t* zip_source_function_create(zip_source_callback fn, void* ud, zip_error_t* error);
zip_source_t* zip_source_buffer_create(const void* data, zip_uint64_t len, int freep, zip_error_t* error);
void zip_source_free(zip_source_t* src);
int zip_close(zip_t* archive);
void zip_discard(zip_t* archive);
zip_int64_t zip_get_num_entries(zip_t* archive, zip_flags_t flags);
const char* zip_get_name(zip_t* archive, zip_uint64_t index, zip_flags_t flags);
zip_int64_t zip_name_locate(zip_t* archive, const char* fname, zip_flags_t flags);
int zip_stat(zip_t* archive, const char* fname, zip_flags_t flags, zip_stat_t* sb);
int zip_stat_index(zip_t* archive, zip_uint64_t index, zip_flags_t flags, zip_stat_t* sb);
zip_file_t* zip_fopen(zip_t* archive, const char* fname, zip_flags_t flags);
zip_file_t* zip_fopen_index(zip_t* archive, zip_uint64_t index, zip_flags_t flags);
zip_int64_t zip_fread(zip_file_t* file, void* buf, zip_uint64_t nbytes);
int zip_fclose(zip_file_t* file);

#ifdef __cplusplus
}
#endif
