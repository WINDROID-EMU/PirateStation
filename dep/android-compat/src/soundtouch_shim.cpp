#include <soundtouch/SoundTouch.h>
#include <soundtouch/SoundTouchDLL.h>

#include <algorithm>
#include <array>
#include <cmath>
#include <cstring>
#include <vector>

namespace {

struct SoundTouchInstance
{
  unsigned int sample_rate = 44100;
  unsigned int channels = 2;
  float rate = 1.0f;
  float tempo = 1.0f;
  std::array<int, 16> settings{};
  std::vector<float> input_fifo;
  std::vector<float> output_fifo;
  double frac_pos = 0.0;

  SoundTouchInstance()
  {
    settings[SETTING_USE_AA_FILTER] = 1;
    settings[SETTING_SEQUENCE_MS] = 40;
    settings[SETTING_SEEKWINDOW_MS] = 15;
    settings[SETTING_OVERLAP_MS] = 8;
    settings[SETTING_NOMINAL_OUTPUT_SEQUENCE] = 512;
    settings[SETTING_INITIAL_LATENCY] = 0;
  }

  void Process()
  {
    const size_t ch = std::max(channels, 1u);
    const size_t in_frames = input_fifo.size() / ch;
    if (in_frames < 2)
      return;

    const double step = std::clamp(static_cast<double>(rate) * static_cast<double>(tempo), 0.1, 8.0);
    if (std::abs(step - 1.0) < 1e-4 && frac_pos == 0.0)
    {
      output_fifo.insert(output_fifo.end(), input_fifo.begin(), input_fifo.end());
      input_fifo.clear();
      return;
    }

    while (frac_pos + 1.0 < static_cast<double>(in_frames))
    {
      const size_t idx0 = static_cast<size_t>(frac_pos);
      const size_t idx1 = idx0 + 1;
      const float alpha = static_cast<float>(frac_pos - static_cast<double>(idx0));
      for (size_t c = 0; c < ch; c++)
      {
        const float s0 = input_fifo[idx0 * ch + c];
        const float s1 = input_fifo[idx1 * ch + c];
        output_fifo.push_back(s0 + (s1 - s0) * alpha);
      }
      frac_pos += step;
    }

    const size_t consumed = std::min(static_cast<size_t>(frac_pos), in_frames - 1);
    if (consumed > 0)
    {
      input_fifo.erase(input_fifo.begin(), input_fifo.begin() + static_cast<ptrdiff_t>(consumed * ch));
      frac_pos -= static_cast<double>(consumed);
    }
  }
};

} // namespace

extern "C" {

void* soundtouch_createInstance(void)
{
  return new SoundTouchInstance();
}

void soundtouch_destroyInstance(void* h)
{
  delete static_cast<SoundTouchInstance*>(h);
}

void soundtouch_setSampleRate(void* h, unsigned int srate)
{
  if (auto* st = static_cast<SoundTouchInstance*>(h))
    st->sample_rate = srate;
}

void soundtouch_setChannels(void* h, unsigned int numChannels)
{
  if (auto* st = static_cast<SoundTouchInstance*>(h))
    st->channels = std::max(numChannels, 1u);
}

void soundtouch_setRate(void* h, float newRate)
{
  if (auto* st = static_cast<SoundTouchInstance*>(h))
    st->rate = newRate;
}

void soundtouch_setTempo(void* h, float newTempo)
{
  if (auto* st = static_cast<SoundTouchInstance*>(h))
    st->tempo = newTempo;
}

int soundtouch_setSetting(void* h, int settingId, int value)
{
  auto* st = static_cast<SoundTouchInstance*>(h);
  if (!st || settingId < 0 || static_cast<size_t>(settingId) >= st->settings.size())
    return 0;
  st->settings[static_cast<size_t>(settingId)] = value;
  return 1;
}

int soundtouch_getSetting(void* h, int settingId)
{
  auto* st = static_cast<SoundTouchInstance*>(h);
  if (!st || settingId < 0 || static_cast<size_t>(settingId) >= st->settings.size())
    return 0;
  return st->settings[static_cast<size_t>(settingId)];
}

void soundtouch_clear(void* h)
{
  if (auto* st = static_cast<SoundTouchInstance*>(h))
  {
    st->input_fifo.clear();
    st->output_fifo.clear();
    st->frac_pos = 0.0;
  }
}

void soundtouch_putSamples(void* h, const float* samples, unsigned int numSamples)
{
  auto* st = static_cast<SoundTouchInstance*>(h);
  if (!st || !samples || numSamples == 0)
    return;

  const size_t count = static_cast<size_t>(numSamples) * st->channels;
  st->input_fifo.insert(st->input_fifo.end(), samples, samples + count);
  st->Process();
}

unsigned int soundtouch_numSamples(void* h)
{
  auto* st = static_cast<SoundTouchInstance*>(h);
  if (!st || st->channels == 0)
    return 0;
  return static_cast<unsigned int>(st->output_fifo.size() / st->channels);
}

unsigned int soundtouch_receiveSamples(void* h, float* outBuffer, unsigned int maxSamples)
{
  auto* st = static_cast<SoundTouchInstance*>(h);
  if (!st || st->channels == 0 || maxSamples == 0)
    return 0;

  const unsigned int available = soundtouch_numSamples(h);
  const unsigned int to_copy = std::min(available, maxSamples);
  if (to_copy == 0)
    return 0;

  const size_t float_count = static_cast<size_t>(to_copy) * st->channels;
  if (outBuffer)
    std::memcpy(outBuffer, st->output_fifo.data(), float_count * sizeof(float));

  st->output_fifo.erase(st->output_fifo.begin(), st->output_fifo.begin() + static_cast<ptrdiff_t>(float_count));
  return to_copy;
}

} // extern "C"
