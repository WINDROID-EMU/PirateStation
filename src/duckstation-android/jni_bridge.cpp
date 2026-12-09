// SPDX-FileCopyrightText: 2019-2026 Connor McLaughlin <stenzek@gmail.com>
// SPDX-License-Identifier: CC-BY-NC-ND-4.0

#include "android_host.h"
#include "netplay_session.h"

#include "util/http_downloader.h"

#include <android/log.h>
#include <android/native_window_jni.h>
#include <jni.h>

#include <cstdlib>
#include <mutex>
#include <span>
#include <string>
#include <string_view>
#include <vector>

namespace {

constexpr const char* LOG_TAG = "DuckStation";

std::string JStringToStdString(JNIEnv* env, jstring jstr)
{
  if (!jstr)
    return {};

  const char* chars = env->GetStringUTFChars(jstr, nullptr);
  if (!chars)
    return {};

  std::string result(chars);
  env->ReleaseStringUTFChars(jstr, chars);
  return result;
}

jstring StdStringToJString(JNIEnv* env, std::string_view str)
{
  return env->NewStringUTF(std::string(str).c_str());
}

#if defined(__ANDROID__)
static JavaVM* s_java_vm = nullptr;
static jclass s_http_helper_class = nullptr;
static jmethodID s_http_request_method = nullptr;
static std::once_flag s_http_backend_once;

static void AndroidHTTPRequest(std::string_view url, std::string_view post_data,
                               std::span<const char* const> headers, u16 timeout_seconds, s32* status_code,
                               std::string* content_type, std::string* error_message, std::vector<u8>* data)
{
  *status_code = HTTPDownloader::HTTP_STATUS_ERROR;
  content_type->clear();
  error_message->clear();
  data->clear();

  if (!s_java_vm || !s_http_helper_class || !s_http_request_method)
  {
    *error_message = "Android HTTP backend is not initialized.";
    return;
  }

  JNIEnv* env = nullptr;
  bool attached = false;
  const jint env_status = s_java_vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
  if (env_status == JNI_EDETACHED)
  {
    if (s_java_vm->AttachCurrentThread(&env, nullptr) != JNI_OK)
    {
      *error_message = "Failed to attach HTTP worker thread to the JVM.";
      return;
    }
    attached = true;
  }
  else if (env_status != JNI_OK)
  {
    *error_message = "Failed to get JNI environment on HTTP worker thread.";
    return;
  }

  if (env->PushLocalFrame(32) != 0)
  {
    *error_message = "Failed to push JNI local frame.";
    if (attached)
      s_java_vm->DetachCurrentThread();
    return;
  }

  jstring jurl = StdStringToJString(env, url);
  jstring jpost_data = post_data.empty() ? nullptr : StdStringToJString(env, post_data);

  jclass string_class = env->FindClass("java/lang/String");
  jobjectArray jheaders = env->NewObjectArray(static_cast<jsize>(headers.size()), string_class, nullptr);
  env->DeleteLocalRef(string_class);
  if (!jheaders)
  {
    *error_message = "Failed to allocate JNI header array.";
    env->PopLocalFrame(nullptr);
    if (attached)
      s_java_vm->DetachCurrentThread();
    return;
  }

  for (size_t i = 0; i < headers.size(); i++)
  {
    jstring jheader = StdStringToJString(env, headers[i]);
    env->SetObjectArrayElement(jheaders, static_cast<jsize>(i), jheader);
    env->DeleteLocalRef(jheader);
  }

  jobject jresult = env->CallStaticObjectMethod(s_http_helper_class, s_http_request_method, jurl, jpost_data, jheaders,
                                                static_cast<jint>(timeout_seconds));
  if (env->ExceptionCheck())
  {
    env->ExceptionDescribe();
    env->ExceptionClear();
    *error_message = "Exception while performing HTTP request.";
    env->PopLocalFrame(nullptr);
    if (attached)
      s_java_vm->DetachCurrentThread();
    return;
  }

  if (!jresult)
  {
    *error_message = "HTTP request returned no result.";
    env->PopLocalFrame(nullptr);
    if (attached)
      s_java_vm->DetachCurrentThread();
    return;
  }

  auto* const jarray = static_cast<jobjectArray>(jresult);
  if (env->GetArrayLength(jarray) < 4)
  {
    *error_message = "HTTP request returned an invalid result.";
    env->PopLocalFrame(nullptr);
    if (attached)
      s_java_vm->DetachCurrentThread();
    return;
  }

  jstring jstatus = static_cast<jstring>(env->GetObjectArrayElement(jarray, 0));
  jstring jerror = static_cast<jstring>(env->GetObjectArrayElement(jarray, 1));
  jstring jcontent_type = static_cast<jstring>(env->GetObjectArrayElement(jarray, 2));
  jbyteArray jbody = static_cast<jbyteArray>(env->GetObjectArrayElement(jarray, 3));

  const std::string status_string = JStringToStdString(env, jstatus);
  *status_code = static_cast<s32>(std::strtol(status_string.c_str(), nullptr, 10));
  *error_message = JStringToStdString(env, jerror);
  *content_type = JStringToStdString(env, jcontent_type);
  if (*status_code < 0)
  {
    __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "HTTP request failed (%d) for '%.*s': %s", *status_code,
                        static_cast<int>(url.size()), url.data(), error_message->c_str());
  }
  else if (*status_code >= 400)
  {
    __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "HTTP request returned %d for '%.*s'", *status_code,
                        static_cast<int>(url.size()), url.data());
  }
  if (jbody)
  {
    const jsize body_size = env->GetArrayLength(jbody);
    data->resize(static_cast<size_t>(body_size));
    if (body_size > 0)
      env->GetByteArrayRegion(jbody, 0, body_size, reinterpret_cast<jbyte*>(data->data()));
  }

  env->PopLocalFrame(nullptr);
  if (attached)
    s_java_vm->DetachCurrentThread();
}

static void EnsureAndroidHTTPBackend(JNIEnv* env)
{
  std::call_once(s_http_backend_once, [env]() {
    if (env->GetJavaVM(&s_java_vm) != JNI_OK)
    {
      __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "Failed to get JavaVM for HTTP backend");
      return;
    }

    jclass helper_class = env->FindClass("com/duckstation/android/HttpHelper");
    if (!helper_class)
    {
      env->ExceptionDescribe();
      env->ExceptionClear();
      __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "Failed to find HttpHelper class");
      return;
    }

    jmethodID request_method =
      env->GetStaticMethodID(helper_class, "request",
                             "(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/String;I)[Ljava/lang/Object;");
    if (!request_method)
    {
      env->ExceptionDescribe();
      env->ExceptionClear();
      env->DeleteLocalRef(helper_class);
      __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "Failed to find HttpHelper.request()");
      return;
    }

    s_http_helper_class = static_cast<jclass>(env->NewGlobalRef(helper_class));
    env->DeleteLocalRef(helper_class);
    s_http_request_method = request_method;
    HTTPDownloader::SetAndroidHTTPRequestFunction(&AndroidHTTPRequest);
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "Android HTTP backend initialized");
  });
}
#endif

jobjectArray StdStringVectorToJStringArray(JNIEnv* env, const std::vector<std::string>& values)
{
  jclass string_class = env->FindClass("java/lang/String");
  jobjectArray result = env->NewObjectArray(static_cast<jsize>(values.size()), string_class, nullptr);
  env->DeleteLocalRef(string_class);
  for (size_t i = 0; i < values.size(); i++)
  {
    jstring value = StdStringToJString(env, values[i]);
    env->SetObjectArrayElement(result, static_cast<jsize>(i), value);
    env->DeleteLocalRef(value);
  }
  return result;
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL Java_com_duckstation_android_NativeLib_nativeInitialize(JNIEnv* env, jobject /*thiz*/,
                                                                                   jstring data_dir)
{
#if defined(__ANDROID__)
  EnsureAndroidHTTPBackend(env);
#endif
  return AndroidHost::Initialize(JStringToStdString(env, data_dir)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeSetSurface(JNIEnv* env, jobject /*thiz*/,
                                                                               jobject surface, jint width, jint height)
{
  ANativeWindow* window = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
  AndroidHost::SetSurface(window, static_cast<int>(width), static_cast<int>(height));
}

JNIEXPORT jboolean JNICALL Java_com_duckstation_android_NativeLib_nativeBootFile(JNIEnv* env, jobject /*thiz*/,
                                                                                 jstring path)
{
  return AndroidHost::BootFile(JStringToStdString(env, path)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeStopEmulation(JNIEnv* /*env*/, jobject /*thiz*/)
{
  AndroidHost::StopEmulation();
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativePause(JNIEnv* /*env*/, jobject /*thiz*/,
                                                                          jboolean paused)
{
  AndroidHost::SetPaused(paused == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeShutdown(JNIEnv* /*env*/, jobject /*thiz*/)
{
  AndroidHost::Shutdown();
}

JNIEXPORT jboolean JNICALL Java_com_duckstation_android_NativeLib_nativeNetplayStartHost(JNIEnv* /*env*/,
                                                                                         jobject /*thiz*/,
                                                                                         jint port, jint input_delay)
{
  return AndroidNetplay::NetplaySession::Get().StartHost(static_cast<std::uint16_t>(port),
                                                         static_cast<std::uint8_t>(input_delay))
           ? JNI_TRUE
           : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_com_duckstation_android_NativeLib_nativeNetplayStartHostWithId(JNIEnv* /*env*/,
                                                                                               jobject /*thiz*/,
                                                                                               jint port,
                                                                                               jint input_delay,
                                                                                               jint session_id)
{
  return AndroidNetplay::NetplaySession::Get().StartHost(static_cast<std::uint16_t>(port),
                                                         static_cast<std::uint8_t>(input_delay),
                                                         static_cast<std::uint32_t>(session_id))
           ? JNI_TRUE
           : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_com_duckstation_android_NativeLib_nativeNetplayJoinHost(JNIEnv* env,
                                                                                        jobject /*thiz*/,
                                                                                        jstring endpoint,
                                                                                        jint bind_port,
                                                                                        jint input_delay)
{
  return AndroidNetplay::NetplaySession::Get().JoinHost(JStringToStdString(env, endpoint),
                                                        static_cast<std::uint16_t>(bind_port),
                                                        static_cast<std::uint8_t>(input_delay))
           ? JNI_TRUE
           : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_com_duckstation_android_NativeLib_nativeNetplayJoinHostWithId(JNIEnv* env,
                                                                                              jobject /*thiz*/,
                                                                                              jstring endpoint,
                                                                                              jint bind_port,
                                                                                              jint input_delay,
                                                                                              jint session_id)
{
  return AndroidNetplay::NetplaySession::Get().JoinHost(JStringToStdString(env, endpoint),
                                                        static_cast<std::uint16_t>(bind_port),
                                                        static_cast<std::uint8_t>(input_delay),
                                                        static_cast<std::uint32_t>(session_id))
           ? JNI_TRUE
           : JNI_FALSE;
}

JNIEXPORT jint JNICALL Java_com_duckstation_android_NativeLib_nativeNetplayGetSessionId(JNIEnv* /*env*/,
                                                                                        jobject /*thiz*/)
{
  return static_cast<jint>(AndroidNetplay::NetplaySession::Get().GetSessionId());
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeNetplayAnnounceLan(JNIEnv* env,
                                                                                       jobject /*thiz*/,
                                                                                       jstring endpoint)
{
  AndroidNetplay::NetplaySession::Get().AnnounceLanEndpoint(JStringToStdString(env, endpoint));
}

JNIEXPORT jstring JNICALL Java_com_duckstation_android_NativeLib_nativeNetplayDiscoverLanHost(JNIEnv* env,
                                                                                              jobject /*thiz*/)
{
  return StdStringToJString(env, AndroidNetplay::NetplaySession::Get().DiscoverLanHost());
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeNetplayPump(JNIEnv* /*env*/,
                                                                                jobject /*thiz*/)
{
  AndroidNetplay::NetplaySession::Get().Pump();
}

JNIEXPORT jboolean JNICALL Java_com_duckstation_android_NativeLib_nativeNetplayTryAdmit(JNIEnv* /*env*/,
                                                                                         jobject /*thiz*/)
{
  return AndroidNetplay::NetplaySession::Get().TryAdmit() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeNetplayAdvance(JNIEnv* /*env*/,
                                                                                   jobject /*thiz*/)
{
  AndroidNetplay::NetplaySession::Get().Advance();
}

JNIEXPORT jstring JNICALL Java_com_duckstation_android_NativeLib_nativeNetplayGetStatus(JNIEnv* env,
                                                                                         jobject /*thiz*/)
{
  return StdStringToJString(env, AndroidNetplay::NetplaySession::Get().GetStatus());
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeNetplayLeave(JNIEnv* /*env*/,
                                                                                  jobject /*thiz*/)
{
  AndroidNetplay::NetplaySession::Get().Leave();
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeSetControllerButton(JNIEnv* /*env*/, jobject /*thiz*/,
                                                                                        jint index, jint button,
                                                                                        jboolean pressed)
{
  AndroidHost::SetControllerButton(static_cast<int>(index), static_cast<int>(button), pressed == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeSetControllerAxis(JNIEnv* /*env*/, jobject /*thiz*/,
                                                                                      jint index, jint axis,
                                                                                      jfloat value)
{
  AndroidHost::SetControllerAxis(static_cast<int>(index), static_cast<int>(axis), static_cast<float>(value));
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeSetAudioBackend(JNIEnv* /*env*/, jobject /*thiz*/,
                                                                                    jint backend)
{
  AndroidHost::SetAudioBackend(static_cast<int>(backend));
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeSetRenderer(JNIEnv* /*env*/, jobject /*thiz*/,
                                                                                jint renderer)
{
  AndroidHost::SetRenderer(static_cast<int>(renderer));
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeReset(JNIEnv* /*env*/, jobject /*thiz*/)
{
  AndroidHost::Reset();
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeSaveState(JNIEnv* /*env*/, jobject /*thiz*/,
                                                                              jint slot)
{
  AndroidHost::SaveState(static_cast<int>(slot));
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeLoadState(JNIEnv* /*env*/, jobject /*thiz*/,
                                                                              jint slot)
{
  AndroidHost::LoadState(static_cast<int>(slot));
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeUndoLoadState(JNIEnv* /*env*/, jobject /*thiz*/)
{
  AndroidHost::UndoLoadState();
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeSetFastForward(JNIEnv* /*env*/, jobject /*thiz*/,
                                                                                jboolean enabled)
{
  AndroidHost::SetFastForward(enabled == JNI_TRUE);
}

JNIEXPORT jboolean JNICALL Java_com_duckstation_android_NativeLib_nativeIsFastForwardEnabled(JNIEnv* /*env*/,
                                                                                           jobject /*thiz*/)
{
  return AndroidHost::IsFastForwardEnabled() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeSaveScreenshot(JNIEnv* /*env*/, jobject /*thiz*/)
{
  AndroidHost::SaveScreenshot();
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeSwitchDisc(JNIEnv* /*env*/, jobject /*thiz*/,
                                                                               jboolean next)
{
  AndroidHost::SwitchDisc(next == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeToggleFullscreenPauseMenu(JNIEnv* /*env*/,
                                                                                              jobject /*thiz*/)
{
  AndroidHost::ToggleFullscreenPauseMenu();
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeApplyGraphicsSettings(
  JNIEnv* /*env*/, jobject /*thiz*/, jint resolution_scale, jint texture_filter_index, jboolean pgxp,
  jboolean widescreen_hack, jint aspect_ratio_index, jboolean true_color, jboolean show_fps, jboolean show_speed,
  jint msaa_mode, jint downsample_mode)
{
  AndroidHost::ApplyGraphicsSettings(static_cast<int>(resolution_scale), static_cast<int>(texture_filter_index),
                                     pgxp == JNI_TRUE, widescreen_hack == JNI_TRUE,
                                     static_cast<int>(aspect_ratio_index), true_color == JNI_TRUE,
                                     show_fps == JNI_TRUE, show_speed == JNI_TRUE, static_cast<int>(msaa_mode),
                                     static_cast<int>(downsample_mode));
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeApplyAudioSettings(JNIEnv* /*env*/,
                                                                                       jobject /*thiz*/, jint volume,
                                                                                       jboolean muted)
{
  AndroidHost::ApplyAudioSettings(static_cast<int>(volume), muted == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeApplySystemSettings(JNIEnv* /*env*/,
                                                                                        jobject /*thiz*/,
                                                                                        jboolean fast_boot,
                                                                                        jboolean analog_controller,
                                                                                        jint bios_mode)
{
  AndroidHost::ApplySystemSettings(fast_boot == JNI_TRUE, analog_controller == JNI_TRUE,
                                   static_cast<int>(bios_mode));
}

JNIEXPORT jboolean JNICALL Java_com_duckstation_android_NativeLib_nativeBootBIOS(JNIEnv* /*env*/, jobject /*thiz*/)
{
  return AndroidHost::BootBIOS() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeSetTurbo(JNIEnv* /*env*/, jobject /*thiz*/,
                                                                           jboolean enabled)
{
  AndroidHost::SetTurbo(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeToggleCheatsMenu(JNIEnv* /*env*/, jobject /*thiz*/)
{
  AndroidHost::ToggleCheatsMenu();
}

JNIEXPORT jboolean JNICALL Java_com_duckstation_android_NativeLib_nativeIsCheatsEnabled(JNIEnv* /*env*/, jobject /*thiz*/)
{
  return AndroidHost::IsCheatsEnabled() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeSetCheatsEnabled(JNIEnv* /*env*/, jobject /*thiz*/,
                                                                                   jboolean enabled)
{
  AndroidHost::SetCheatsEnabled(enabled == JNI_TRUE);
}

JNIEXPORT jobjectArray JNICALL Java_com_duckstation_android_NativeLib_nativeGetCheatList(JNIEnv* env, jobject /*thiz*/)
{
  const std::vector<std::string> entries = AndroidHost::GetCheatList();
  jclass string_class = env->FindClass("java/lang/String");
  jobjectArray result = env->NewObjectArray(static_cast<jsize>(entries.size()), string_class, nullptr);
  for (size_t i = 0; i < entries.size(); i++)
  {
    jstring jentry = env->NewStringUTF(entries[i].c_str());
    env->SetObjectArrayElement(result, static_cast<jsize>(i), jentry);
    env->DeleteLocalRef(jentry);
  }
  return result;
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeSetCheatEnabled(JNIEnv* env, jobject /*thiz*/,
                                                                                  jstring name, jboolean enabled,
                                                                                  jint option_value)
{
  AndroidHost::SetCheatEnabled(JStringToStdString(env, name), enabled == JNI_TRUE, static_cast<int>(option_value));
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeApplyConsoleSettings(
  JNIEnv* /*env*/, jobject /*thiz*/, jint region_index, jint cpu_mode_index, jint memcard1_type, jint memcard2_type)
{
  AndroidHost::ApplyConsoleSettings(static_cast<int>(region_index), static_cast<int>(cpu_mode_index),
                                      static_cast<int>(memcard1_type), static_cast<int>(memcard2_type));
}

JNIEXPORT jobjectArray JNICALL Java_com_duckstation_android_NativeLib_nativeScanGames(JNIEnv* env, jobject /*thiz*/,
                                                                                      jobjectArray dirs,
                                                                                      jboolean invalidate_cache)
{
  std::vector<std::string> dir_list;
  if (dirs)
  {
    const jsize count = env->GetArrayLength(dirs);
    dir_list.reserve(static_cast<size_t>(count));
    for (jsize i = 0; i < count; i++)
    {
      jstring jdir = static_cast<jstring>(env->GetObjectArrayElement(dirs, i));
      if (jdir)
      {
        dir_list.push_back(JStringToStdString(env, jdir));
        env->DeleteLocalRef(jdir);
      }
    }
  }

  const std::vector<std::string> entries = AndroidHost::ScanGameDirectories(dir_list, invalidate_cache == JNI_TRUE);
  jclass string_class = env->FindClass("java/lang/String");
  jobjectArray result = env->NewObjectArray(static_cast<jsize>(entries.size()), string_class, nullptr);
  for (size_t i = 0; i < entries.size(); i++)
  {
    jstring jentry = env->NewStringUTF(entries[i].c_str());
    env->SetObjectArrayElement(result, static_cast<jsize>(i), jentry);
    env->DeleteLocalRef(jentry);
  }
  return result;
}

JNIEXPORT jstring JNICALL Java_com_duckstation_android_NativeLib_nativeGetCoversDir(JNIEnv* env, jobject /*thiz*/)
{
  return StdStringToJString(env, AndroidHost::GetCoversDirectory());
}

JNIEXPORT jstring JNICALL Java_com_duckstation_android_NativeLib_nativeDownloadCovers(JNIEnv* env, jobject /*thiz*/,
                                                                                       jobjectArray urls,
                                                                                       jboolean use_serial)
{
  std::vector<std::string> url_list;
  if (urls)
  {
    const jsize count = env->GetArrayLength(urls);
    url_list.reserve(static_cast<size_t>(count));
    for (jsize i = 0; i < count; i++)
    {
      jstring jurl = static_cast<jstring>(env->GetObjectArrayElement(urls, i));
      if (jurl)
      {
        url_list.push_back(JStringToStdString(env, jurl));
        env->DeleteLocalRef(jurl);
      }
    }
  }

  return StdStringToJString(env, AndroidHost::DownloadGameCovers(url_list, use_serial == JNI_TRUE));
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeApplyTextureSettings(
  JNIEnv* env, jobject /*thiz*/, jboolean enable_replacements, jboolean enable_vram_write_replacements,
  jboolean preload_textures, jboolean dump_textures, jboolean dump_vram_writes, jboolean enable_texture_cache,
  jstring textures_dir)
{
  AndroidHost::ApplyTextureSettings(enable_replacements == JNI_TRUE, enable_vram_write_replacements == JNI_TRUE,
                                    preload_textures == JNI_TRUE, dump_textures == JNI_TRUE,
                                    dump_vram_writes == JNI_TRUE, enable_texture_cache == JNI_TRUE,
                                    JStringToStdString(env, textures_dir));
}

JNIEXPORT jstring JNICALL Java_com_duckstation_android_NativeLib_nativeGetTexturesDir(JNIEnv* env, jobject /*thiz*/)
{
  return env->NewStringUTF(AndroidHost::GetTexturesDir().c_str());
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeApplyAchievementSettings(
  JNIEnv* /*env*/, jobject /*thiz*/, jboolean enabled, jboolean hardcore_mode, jboolean notifications,
  jboolean leaderboard_notifications, jboolean sound_effects)
{
  AndroidHost::ApplyAchievementSettings(enabled == JNI_TRUE, hardcore_mode == JNI_TRUE, notifications == JNI_TRUE,
                                        leaderboard_notifications == JNI_TRUE, sound_effects == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeApplyDebugSettings(JNIEnv* env,
                                                                                      jobject /*thiz*/,
                                                                                      jboolean enabled,
                                                                                      jstring log_path)
{
  AndroidHost::ApplyDebugSettings(enabled == JNI_TRUE, JStringToStdString(env, log_path));
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeDebugLog(JNIEnv* env, jobject /*thiz*/,
                                                                           jstring tag, jstring message)
{
  AndroidHost::DebugLog(JStringToStdString(env, tag), JStringToStdString(env, message));
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeAchievementsLogin(JNIEnv* env, jobject /*thiz*/,
                                                                                      jstring username,
                                                                                      jstring password)
{
  AndroidHost::AchievementsLogin(JStringToStdString(env, username), JStringToStdString(env, password));
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeAchievementsLogout(JNIEnv* /*env*/,
                                                                                       jobject /*thiz*/)
{
  AndroidHost::AchievementsLogout();
}

JNIEXPORT jobjectArray JNICALL Java_com_duckstation_android_NativeLib_nativeGetAchievementsState(JNIEnv* env,
                                                                                                 jobject /*thiz*/)
{
  return StdStringVectorToJStringArray(env, AndroidHost::GetAchievementState());
}

JNIEXPORT jobjectArray JNICALL Java_com_duckstation_android_NativeLib_nativeGetAchievementsList(JNIEnv* env,
                                                                                                jobject /*thiz*/)
{
  return StdStringVectorToJStringArray(env, AndroidHost::GetAchievementList());
}

JNIEXPORT jboolean JNICALL Java_com_duckstation_android_NativeLib_nativeRefreshAchievementsProgress(JNIEnv* /*env*/,
                                                                                                    jobject /*thiz*/)
{
  return AndroidHost::RefreshAchievementsProgress() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jobjectArray JNICALL Java_com_duckstation_android_NativeLib_nativeGetGameAchievements(JNIEnv* env,
                                                                                                jobject /*thiz*/,
                                                                                                jint game_id,
                                                                                                jstring game_hash)
{
  return StdStringVectorToJStringArray(
    env, AndroidHost::GetGameAchievements(static_cast<u32>(game_id > 0 ? game_id : 0),
                                          JStringToStdString(env, game_hash)));
}

JNIEXPORT jobjectArray JNICALL Java_com_duckstation_android_NativeLib_nativePollAchievementNotifications(
  JNIEnv* env, jobject /*thiz*/)
{
  return StdStringVectorToJStringArray(env, AndroidHost::PollAchievementNotifications());
}

JNIEXPORT jobjectArray JNICALL Java_com_duckstation_android_NativeLib_nativeGetRunningGameInfo(JNIEnv* env,
                                                                                             jobject /*thiz*/)
{
  return StdStringVectorToJStringArray(env, AndroidHost::GetRunningGameInfo());
}

JNIEXPORT jobjectArray JNICALL Java_com_duckstation_android_NativeLib_nativeGetGameSettings(JNIEnv* env,
                                                                                          jobject /*thiz*/,
                                                                                          jstring serial)
{
  return StdStringVectorToJStringArray(env, AndroidHost::GetGameSettings(JStringToStdString(env, serial)));
}

JNIEXPORT jboolean JNICALL Java_com_duckstation_android_NativeLib_nativeSetGameSetting(JNIEnv* env, jobject /*thiz*/,
                                                                                       jstring serial, jstring section,
                                                                                       jstring key, jstring value)
{
  return AndroidHost::SetGameSetting(JStringToStdString(env, serial), JStringToStdString(env, section),
                                     JStringToStdString(env, key), JStringToStdString(env, value)) ?
           JNI_TRUE :
           JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_com_duckstation_android_NativeLib_nativeClearGameSettings(JNIEnv* env, jobject /*thiz*/,
                                                                                         jstring serial)
{
  return AndroidHost::ClearGameSettings(JStringToStdString(env, serial)) ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"
