#pragma once

#ifdef __cplusplus
extern "C" {
#endif

typedef void* HANDLE;

void* soundtouch_createInstance(void);
void soundtouch_destroyInstance(void* h);
void soundtouch_setSampleRate(void* h, unsigned int srate);
void soundtouch_setChannels(void* h, unsigned int numChannels);
void soundtouch_setRate(void* h, float newRate);
void soundtouch_setTempo(void* h, float newTempo);
int soundtouch_setSetting(void* h, int settingId, int value);
int soundtouch_getSetting(void* h, int settingId);
void soundtouch_clear(void* h);
void soundtouch_putSamples(void* h, const float* samples, unsigned int numSamples);
unsigned int soundtouch_numSamples(void* h);
unsigned int soundtouch_receiveSamples(void* h, float* outBuffer, unsigned int maxSamples);

#ifdef __cplusplus
}
#endif
