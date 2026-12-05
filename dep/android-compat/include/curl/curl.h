#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef void CURL;
typedef void CURLM;
typedef int64_t curl_off_t;

#define CURL_GLOBAL_ALL 3L

typedef enum {
  CURLE_OK = 0,
  CURLE_UNSUPPORTED_PROTOCOL = 1,
  CURLE_FAILED_INIT = 2,
} CURLcode;

typedef enum {
  CURLM_OK = 0,
  CURLM_BAD_HANDLE = 1,
  CURLM_OUT_OF_MEMORY = 3,
  CURLM_INTERNAL_ERROR = 4,
} CURLMcode;

typedef enum {
  CURLOPT_URL = 10002,
  CURLOPT_WRITEFUNCTION = 20011,
  CURLOPT_WRITEDATA = 10001,
  CURLOPT_NOSIGNAL = 99,
  CURLOPT_PRIVATE = 10103,
  CURLOPT_FOLLOWLOCATION = 52,
  CURLOPT_HTTPHEADER = 10023,
  CURLOPT_USERAGENT = 10018,
  CURLOPT_POST = 47,
  CURLOPT_POSTFIELDS = 10015,
  CURLOPT_POSTFIELDSIZE = 60,
} CURLoption;

typedef enum {
  CURLINFO_RESPONSE_CODE = 0x200002,
  CURLINFO_CONTENT_TYPE = 0x100012,
  CURLINFO_PRIVATE = 0x100015,
  CURLINFO_CONTENT_LENGTH_DOWNLOAD_T = 0x60000F,
} CURLINFO;

typedef enum {
  CURLMSG_NONE = 0,
  CURLMSG_DONE = 1,
} CURLMSG;

struct CURLMsg {
  CURLMSG msg;
  CURL* easy_handle;
  union {
    void* whatever;
    CURLcode result;
  } data;
};

struct curl_slist {
  char* data;
  struct curl_slist* next;
};

struct curl_waitfd;

CURLcode curl_global_init(long flags);
void curl_global_cleanup(void);

CURLM* curl_multi_init(void);
CURLMcode curl_multi_cleanup(CURLM* multi_handle);
CURLMcode curl_multi_wakeup(CURLM* multi_handle);
CURLMcode curl_multi_perform(CURLM* multi_handle, int* running_handles);
CURLMcode curl_multi_poll(CURLM* multi_handle, struct curl_waitfd* extra_fds, unsigned int extra_nfds, int timeout_ms, int* numfds);
CURLMcode curl_multi_add_handle(CURLM* multi_handle, CURL* easy_handle);
CURLMcode curl_multi_remove_handle(CURLM* multi_handle, CURL* easy_handle);
struct CURLMsg* curl_multi_info_read(CURLM* multi_handle, int* msgs_in_queue);
const char* curl_multi_strerror(CURLMcode code);

CURL* curl_easy_init(void);
void curl_easy_cleanup(CURL* curl);
CURLcode curl_easy_setopt(CURL* curl, CURLoption option, ...);
CURLcode curl_easy_getinfo(CURL* curl, CURLINFO info, ...);
const char* curl_easy_strerror(CURLcode code);

struct curl_slist* curl_slist_append(struct curl_slist* list, const char* data);
void curl_slist_free_all(struct curl_slist* list);

#ifdef __cplusplus
}
#endif
