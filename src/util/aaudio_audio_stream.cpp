// SPDX-FileCopyrightText: 2019-2026 Connor McLaughlin <stenzek@gmail.com>
// SPDX-License-Identifier: CC-BY-NC-ND-4.0

#include "audio_stream.h"

#include "common/error.h"
#include "common/log.h"

#include <aaudio/AAudio.h>

#include <atomic>
#include <mutex>
#include <thread>

LOG_CHANNEL(AudioStream);

namespace {

class AAudioAudioStream final : public AudioStream
{
public:
  AAudioAudioStream() = default;
  ~AAudioAudioStream() override;

  bool Initialize(u32 sample_rate, u32 channels, u32 output_latency_frames, bool output_latency_minimal,
                  AudioStreamSource* source, bool auto_start, Error* error);

  bool Start(Error* error) override;
  bool Stop(Error* error) override;

private:
  bool OpenStream(Error* error);
  void CloseStream();
  void RestartStream();

  static aaudio_data_callback_result_t DataCallback(AAudioStream* stream, void* userData, void* audioData,
                                                    int32_t numFrames);
  static void ErrorCallback(AAudioStream* stream, void* userData, aaudio_result_t error);

  AudioStreamSource* m_source = nullptr;
  AAudioStream* m_stream = nullptr;
  u32 m_sample_rate = 0;
  u32 m_channels = 0;
  u32 m_output_latency_frames = 0;
  bool m_output_latency_minimal = false;
  bool m_playing = false;

  std::mutex m_stream_mutex;
  std::mutex m_restart_mutex;
  std::thread m_restart_thread;
  std::atomic<bool> m_closing{false};
  std::atomic<bool> m_restarting{false};
};

} // namespace

AAudioAudioStream::~AAudioAudioStream()
{
  m_closing.store(true, std::memory_order_release);

  {
    std::unique_lock lock(m_restart_mutex);
    if (m_restart_thread.joinable())
    {
      lock.unlock();
      m_restart_thread.join();
    }
  }

  std::unique_lock lock(m_stream_mutex);
  CloseStream();
}

bool AAudioAudioStream::Initialize(u32 sample_rate, u32 channels, u32 output_latency_frames,
                                   bool output_latency_minimal, AudioStreamSource* source, bool auto_start,
                                   Error* error)
{
  m_source = source;
  m_sample_rate = sample_rate;
  m_channels = channels;
  m_output_latency_frames = output_latency_frames;
  m_output_latency_minimal = output_latency_minimal;

  if (!OpenStream(error))
    return false;

  if (auto_start && !Start(error))
  {
    CloseStream();
    return false;
  }

  return true;
}

bool AAudioAudioStream::OpenStream(Error* error)
{
  AAudioStreamBuilder* builder = nullptr;
  aaudio_result_t res = AAudio_createStreamBuilder(&builder);
  if (res != AAUDIO_OK || !builder)
  {
    Error::SetStringFmt(error, "AAudio_createStreamBuilder() failed: {} ({})", AAudio_convertResultToText(res), res);
    return false;
  }

  AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
  AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
  AAudioStreamBuilder_setSampleRate(builder, static_cast<int32_t>(m_sample_rate));
  AAudioStreamBuilder_setChannelCount(builder, static_cast<int32_t>(m_channels));
  AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_I16);
  AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
  if (!m_output_latency_minimal && m_output_latency_frames > 0)
    AAudioStreamBuilder_setBufferCapacityInFrames(builder, static_cast<int32_t>(m_output_latency_frames));
  AAudioStreamBuilder_setDataCallback(builder, DataCallback, this);
  AAudioStreamBuilder_setErrorCallback(builder, ErrorCallback, this);

  res = AAudioStreamBuilder_openStream(builder, &m_stream);
  AAudioStreamBuilder_delete(builder);

  if (res != AAUDIO_OK || !m_stream)
  {
    m_stream = nullptr;
    Error::SetStringFmt(error, "AAudioStreamBuilder_openStream() failed: {} ({})", AAudio_convertResultToText(res),
                        res);
    return false;
  }

  INFO_LOG("AAudio stream opened: {} Hz, {} channels, buffer capacity {} frames, burst {} frames",
           AAudioStream_getSampleRate(m_stream), AAudioStream_getChannelCount(m_stream),
           AAudioStream_getBufferCapacityInFrames(m_stream), AAudioStream_getFramesPerBurst(m_stream));
  return true;
}

void AAudioAudioStream::CloseStream()
{
  if (!m_stream)
    return;

  AAudioStream_close(m_stream);
  m_stream = nullptr;
}

void AAudioAudioStream::RestartStream()
{
  std::unique_lock lock(m_stream_mutex);
  if (m_closing.load(std::memory_order_acquire))
  {
    m_restarting.store(false, std::memory_order_release);
    return;
  }

  CloseStream();

  Error err;
  if (OpenStream(&err))
  {
    if (m_playing)
    {
      const aaudio_result_t res = AAudioStream_requestStart(m_stream);
      if (res != AAUDIO_OK)
        ERROR_LOG("AAudioStream_requestStart() failed after restart: {} ({})", AAudio_convertResultToText(res), res);
    }
  }
  else
  {
    ERROR_LOG("Failed to reopen AAudio stream: {}", err.GetDescription());
  }

  m_restarting.store(false, std::memory_order_release);
}

bool AAudioAudioStream::Start(Error* error)
{
  std::unique_lock lock(m_stream_mutex);
  m_playing = true;

  if (!m_stream)
  {
    Error::SetStringView(error, "AAudio stream is not open");
    return false;
  }

  const aaudio_result_t res = AAudioStream_requestStart(m_stream);
  if (res != AAUDIO_OK)
  {
    Error::SetStringFmt(error, "AAudioStream_requestStart() failed: {} ({})", AAudio_convertResultToText(res), res);
    return false;
  }

  return true;
}

bool AAudioAudioStream::Stop(Error* error)
{
  std::unique_lock lock(m_stream_mutex);
  m_playing = false;

  if (!m_stream)
    return true;

  const aaudio_result_t res = AAudioStream_requestStop(m_stream);
  if (res != AAUDIO_OK)
  {
    Error::SetStringFmt(error, "AAudioStream_requestStop() failed: {} ({})", AAudio_convertResultToText(res), res);
    return false;
  }

  return true;
}

aaudio_data_callback_result_t AAudioAudioStream::DataCallback(AAudioStream* stream, void* userData, void* audioData,
                                                              int32_t numFrames)
{
  AAudioAudioStream* const this_ptr = static_cast<AAudioAudioStream*>(userData);
  this_ptr->m_source->ReadFrames(static_cast<SampleType*>(audioData), static_cast<u32>(numFrames));
  return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

void AAudioAudioStream::ErrorCallback(AAudioStream* stream, void* userData, aaudio_result_t error)
{
  AAudioAudioStream* const this_ptr = static_cast<AAudioAudioStream*>(userData);
  ERROR_LOG("AAudio error callback: {} ({})", AAudio_convertResultToText(error), error);

  if (this_ptr->m_closing.load(std::memory_order_acquire))
    return;

  if (error == AAUDIO_ERROR_DISCONNECTED && !this_ptr->m_restarting.exchange(true, std::memory_order_acq_rel))
  {
    // AAudioStream_close() cannot be called from the error callback thread; restart asynchronously.
    std::unique_lock lock(this_ptr->m_restart_mutex);
    if (this_ptr->m_closing.load(std::memory_order_acquire))
    {
      this_ptr->m_restarting.store(false, std::memory_order_release);
      return;
    }

    if (this_ptr->m_restart_thread.joinable())
      this_ptr->m_restart_thread.join();

    this_ptr->m_restart_thread = std::thread(&AAudioAudioStream::RestartStream, this_ptr);
  }
}

std::unique_ptr<AudioStream> AudioStream::CreateAAudioAudioStream(u32 sample_rate, u32 channels,
                                                                  u32 output_latency_frames,
                                                                  bool output_latency_minimal,
                                                                  AudioStreamSource* source, bool auto_start,
                                                                  Error* error)
{
  std::unique_ptr<AAudioAudioStream> stream = std::make_unique<AAudioAudioStream>();
  if (!stream->Initialize(sample_rate, channels, output_latency_frames, output_latency_minimal, source, auto_start,
                          error))
  {
    stream.reset();
  }

  return stream;
}
