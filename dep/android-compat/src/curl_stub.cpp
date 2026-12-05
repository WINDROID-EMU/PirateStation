#include <curl/curl.h>

#include <chrono>
#include <condition_variable>
#include <cstdarg>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <mutex>

namespace {

struct EasyHandle
{
  void* private_data = nullptr;
};

struct MultiHandle
{
  std::mutex mutex;
  std::condition_variable cv;
  bool woken = false;
  std::deque<EasyHandle*> completed;
  CURLMsg current_msg{};
};

} // namespace

extern "C" {

CURLcode curl_global_init(long)
{
  return CURLE_OK;
}

void curl_global_cleanup(void)
{
}

CURLM* curl_multi_init(void)
{
  return new MultiHandle();
}

CURLMcode curl_multi_cleanup(CURLM* multi_handle)
{
  delete static_cast<MultiHandle*>(multi_handle);
  return CURLM_OK;
}

CURLMcode curl_multi_wakeup(CURLM* multi_handle)
{
  auto* mh = static_cast<MultiHandle*>(multi_handle);
  if (!mh)
    return CURLM_BAD_HANDLE;
  {
    std::lock_guard<std::mutex> lock(mh->mutex);
    mh->woken = true;
  }
  mh->cv.notify_all();
  return CURLM_OK;
}

CURLMcode curl_multi_perform(CURLM* multi_handle, int* running_handles)
{
  if (!multi_handle)
    return CURLM_BAD_HANDLE;
  if (running_handles)
    *running_handles = 0;
  return CURLM_OK;
}

CURLMcode curl_multi_poll(CURLM* multi_handle, struct curl_waitfd*, unsigned int, int timeout_ms, int* numfds)
{
  auto* mh = static_cast<MultiHandle*>(multi_handle);
  if (!mh)
    return CURLM_BAD_HANDLE;
  if (numfds)
    *numfds = 0;

  std::unique_lock<std::mutex> lock(mh->mutex);
  if (timeout_ms < 0)
  {
    mh->cv.wait(lock, [mh] { return mh->woken || !mh->completed.empty(); });
  }
  else if (timeout_ms > 0)
  {
    mh->cv.wait_for(lock, std::chrono::milliseconds(timeout_ms),
                    [mh] { return mh->woken || !mh->completed.empty(); });
  }
  mh->woken = false;
  return CURLM_OK;
}

CURLMcode curl_multi_add_handle(CURLM* multi_handle, CURL* easy_handle)
{
  auto* mh = static_cast<MultiHandle*>(multi_handle);
  auto* eh = static_cast<EasyHandle*>(easy_handle);
  if (!mh || !eh)
    return CURLM_BAD_HANDLE;

  {
    std::lock_guard<std::mutex> lock(mh->mutex);
    mh->completed.push_back(eh);
    mh->woken = true;
  }
  mh->cv.notify_all();
  return CURLM_OK;
}

CURLMcode curl_multi_remove_handle(CURLM* multi_handle, CURL* easy_handle)
{
  if (!multi_handle || !easy_handle)
    return CURLM_BAD_HANDLE;
  return CURLM_OK;
}

struct CURLMsg* curl_multi_info_read(CURLM* multi_handle, int* msgs_in_queue)
{
  auto* mh = static_cast<MultiHandle*>(multi_handle);
  if (!mh)
  {
    if (msgs_in_queue)
      *msgs_in_queue = 0;
    return nullptr;
  }

  std::lock_guard<std::mutex> lock(mh->mutex);
  if (mh->completed.empty())
  {
    if (msgs_in_queue)
      *msgs_in_queue = 0;
    return nullptr;
  }

  EasyHandle* eh = mh->completed.front();
  mh->completed.pop_front();
  mh->current_msg.msg = CURLMSG_DONE;
  mh->current_msg.easy_handle = eh;
  mh->current_msg.data.result = CURLE_UNSUPPORTED_PROTOCOL;
  if (msgs_in_queue)
    *msgs_in_queue = static_cast<int>(mh->completed.size());
  return &mh->current_msg;
}

const char* curl_multi_strerror(CURLMcode)
{
  return "libcurl is stubbed on Android";
}

CURL* curl_easy_init(void)
{
  return new EasyHandle();
}

void curl_easy_cleanup(CURL* curl)
{
  delete static_cast<EasyHandle*>(curl);
}

#ifdef __clang__
#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wvarargs"
#endif

CURLcode curl_easy_setopt(CURL* curl, CURLoption option, ...)
{
  auto* eh = static_cast<EasyHandle*>(curl);
  if (!eh)
    return CURLE_FAILED_INIT;

  if (option == CURLOPT_PRIVATE)
  {
    va_list args;
    va_start(args, option);
    eh->private_data = va_arg(args, void*);
    va_end(args);
  }
  return CURLE_OK;
}

CURLcode curl_easy_getinfo(CURL* curl, CURLINFO info, ...)
{
  auto* eh = static_cast<EasyHandle*>(curl);
  if (!eh)
    return CURLE_FAILED_INIT;

  va_list args;
  va_start(args, info);
  switch (info)
  {
    case CURLINFO_PRIVATE:
    {
      void** out = va_arg(args, void**);
      if (out)
        *out = eh->private_data;
      break;
    }
    case CURLINFO_RESPONSE_CODE:
    {
      long* out = va_arg(args, long*);
      if (out)
        *out = 0;
      break;
    }
    case CURLINFO_CONTENT_TYPE:
    {
      char** out = va_arg(args, char**);
      if (out)
        *out = nullptr;
      break;
    }
    case CURLINFO_CONTENT_LENGTH_DOWNLOAD_T:
    {
      curl_off_t* out = va_arg(args, curl_off_t*);
      if (out)
        *out = -1;
      break;
    }
    default:
      break;
  }
  va_end(args);
  return CURLE_OK;
}

#ifdef __clang__
#pragma clang diagnostic pop
#endif

const char* curl_easy_strerror(CURLcode)
{
  return "HTTP requests via libcurl are not available on Android";
}

struct curl_slist* curl_slist_append(struct curl_slist* list, const char* data)
{
  auto* node = new curl_slist();
  node->data = data ? strdup(data) : nullptr;
  node->next = nullptr;
  if (!list)
    return node;

  curl_slist* tail = list;
  while (tail->next)
    tail = tail->next;
  tail->next = node;
  return list;
}

void curl_slist_free_all(struct curl_slist* list)
{
  while (list)
  {
    curl_slist* next = list->next;
    std::free(list->data);
    delete list;
    list = next;
  }
}

} // extern "C"
