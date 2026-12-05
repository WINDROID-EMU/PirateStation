// SPDX-FileCopyrightText: 2019-2026 Connor McLaughlin <stenzek@gmail.com>
// SPDX-License-Identifier: CC-BY-NC-ND-4.0

#include "android_host.h"

#include <android/native_window_jni.h>
#include <jni.h>
#include <string>
#include <vector>

namespace {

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

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL Java_com_duckstation_android_NativeLib_nativeInitialize(JNIEnv* env, jobject /*thiz*/,
                                                                                   jstring data_dir)
{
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

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativePause(JNIEnv* /*env*/, jobject /*thiz*/,
                                                                          jboolean paused)
{
  AndroidHost::SetPaused(paused == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeShutdown(JNIEnv* /*env*/, jobject /*thiz*/)
{
  AndroidHost::Shutdown();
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
  jboolean widescreen_hack, jint aspect_ratio_index, jboolean true_color, jboolean show_fps, jboolean show_speed)
{
  AndroidHost::ApplyGraphicsSettings(static_cast<int>(resolution_scale), static_cast<int>(texture_filter_index),
                                     pgxp == JNI_TRUE, widescreen_hack == JNI_TRUE,
                                     static_cast<int>(aspect_ratio_index), true_color == JNI_TRUE,
                                     show_fps == JNI_TRUE, show_speed == JNI_TRUE);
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
                                                                                        jboolean analog_controller)
{
  AndroidHost::ApplySystemSettings(fast_boot == JNI_TRUE, analog_controller == JNI_TRUE);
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

JNIEXPORT void JNICALL Java_com_duckstation_android_NativeLib_nativeApplyTextureSettings(
  JNIEnv* env, jobject /*thiz*/, jboolean enable_replacements, jboolean enable_vram_write_replacements,
  jboolean preload_textures, jboolean dump_textures, jboolean dump_vram_writes, jstring textures_dir)
{
  AndroidHost::ApplyTextureSettings(enable_replacements == JNI_TRUE, enable_vram_write_replacements == JNI_TRUE,
                                      preload_textures == JNI_TRUE, dump_textures == JNI_TRUE,
                                      dump_vram_writes == JNI_TRUE, JStringToStdString(env, textures_dir));
}

JNIEXPORT jstring JNICALL Java_com_duckstation_android_NativeLib_nativeGetTexturesDir(JNIEnv* env, jobject /*thiz*/)
{
  return env->NewStringUTF(AndroidHost::GetTexturesDir().c_str());
}

} // extern "C"
