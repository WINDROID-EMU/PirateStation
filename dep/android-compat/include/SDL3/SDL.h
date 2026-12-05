#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef uint32_t SDL_InitFlags;
typedef uint32_t SDL_PropertiesID;
typedef uint32_t SDL_AudioDeviceID;
typedef uint32_t SDL_JoystickID;
typedef int SDL_LogPriority;
#define SDL_LOG_PRIORITY_INVALID  0
#define SDL_LOG_PRIORITY_TRACE    1
#define SDL_LOG_PRIORITY_VERBOSE  2
#define SDL_LOG_PRIORITY_DEBUG    3
#define SDL_LOG_PRIORITY_INFO     4
#define SDL_LOG_PRIORITY_WARN     5
#define SDL_LOG_PRIORITY_ERROR    6
#define SDL_LOG_PRIORITY_CRITICAL 7
#define SDL_LOG_PRIORITY_COUNT    8
typedef int SDL_GamepadType;
typedef int SDL_GamepadButton;
typedef int SDL_GamepadButtonLabel;
typedef int SDL_GamepadAxis;
typedef int SDL_SensorType;
typedef uint64_t SDL_HapticID;
typedef uint16_t SDL_HapticEffectType;

typedef struct SDL_AudioStream SDL_AudioStream;
typedef struct SDL_AudioSpec SDL_AudioSpec;
typedef struct SDL_Gamepad SDL_Gamepad;
typedef struct SDL_Joystick SDL_Joystick;
typedef struct SDL_Haptic SDL_Haptic;
typedef struct SDL_HapticEffect SDL_HapticEffect;
typedef struct SDL_GamepadBinding SDL_GamepadBinding;
typedef union SDL_Event SDL_Event;

typedef struct SDL_GUID {
  uint8_t data[16];
} SDL_GUID;

typedef void (*SDL_LogOutputFunction)(void* userdata, int category, SDL_LogPriority priority, const char* message);
typedef void (*SDL_AudioStreamCallback)(void* userdata, SDL_AudioStream* stream, int additional_amount, int total_amount);

const char* SDL_GetError(void);
void SDL_SetLogOutputFunction(SDL_LogOutputFunction callback, void* userdata);
void SDL_SetLogPriorities(SDL_LogPriority priority);
bool SDL_SetHint(const char* name, const char* value);
bool SDL_InitSubSystem(SDL_InitFlags flags);
void SDL_QuitSubSystem(SDL_InitFlags flags);
bool SDL_PollEvent(SDL_Event* event);
void SDL_free(void* mem);
SDL_AudioStream* SDL_OpenAudioDeviceStream(SDL_AudioDeviceID devid, const SDL_AudioSpec* spec, SDL_AudioStreamCallback callback, void* userdata);
void SDL_DestroyAudioStream(SDL_AudioStream* stream);
bool SDL_ResumeAudioStreamDevice(SDL_AudioStream* stream);
bool SDL_PauseAudioStreamDevice(SDL_AudioStream* stream);
bool SDL_PutAudioStreamData(SDL_AudioStream* stream, const void* buf, int len);
bool SDL_GetBooleanProperty(SDL_PropertiesID props, const char* name, bool default_value);
void SDL_GUIDToString(SDL_GUID guid, char* pszGUID, int cbGUID);
SDL_Gamepad* SDL_OpenGamepad(SDL_JoystickID instance_id);
void SDL_CloseGamepad(SDL_Gamepad* gamepad);
SDL_GamepadType SDL_GetGamepadType(SDL_Gamepad* gamepad);
SDL_GamepadButtonLabel SDL_GetGamepadButtonLabelForType(SDL_GamepadType type, SDL_GamepadButton button);
uint16_t SDL_GetGamepadVendor(SDL_Gamepad* gamepad);
uint16_t SDL_GetGamepadProduct(SDL_Gamepad* gamepad);
bool SDL_SetGamepadLED(SDL_Gamepad* gamepad, uint8_t red, uint8_t green, uint8_t blue);
char** SDL_GetGamepadMappings(int* count);
SDL_Joystick* SDL_GetGamepadJoystick(SDL_Gamepad* gamepad);
const char* SDL_GetGamepadName(SDL_Gamepad* gamepad);
SDL_GamepadBinding** SDL_GetGamepadBindings(SDL_Gamepad* gamepad, int* count);
bool SDL_SetGamepadSensorEnabled(SDL_Gamepad* gamepad, SDL_SensorType type, bool enabled);
int SDL_GetGamepadPlayerIndex(SDL_Gamepad* gamepad);
SDL_PropertiesID SDL_GetGamepadProperties(SDL_Gamepad* gamepad);
int16_t SDL_GetGamepadAxis(SDL_Gamepad* gamepad, SDL_GamepadAxis axis);
bool SDL_GetGamepadButton(SDL_Gamepad* gamepad, SDL_GamepadButton button);
bool SDL_SendGamepadEffect(SDL_Gamepad* gamepad, const void* data, int size);
bool SDL_GamepadHasSensor(SDL_Gamepad* gamepad, SDL_SensorType type);
bool SDL_RumbleGamepad(SDL_Gamepad* gamepad, uint16_t low_frequency_rumble, uint16_t high_frequency_rumble, uint32_t duration_ms);
bool SDL_IsGamepad(SDL_JoystickID instance_id);
SDL_Joystick* SDL_OpenJoystick(SDL_JoystickID instance_id);
void SDL_CloseJoystick(SDL_Joystick* joystick);
const char* SDL_GetJoystickName(SDL_Joystick* joystick);
int SDL_GetJoystickPlayerIndex(SDL_Joystick* joystick);
SDL_GUID SDL_GetJoystickGUID(SDL_Joystick* joystick);
const char* SDL_GetJoystickSerial(SDL_Joystick* joystick);
const char* SDL_GetJoystickPath(SDL_Joystick* joystick);
SDL_PropertiesID SDL_GetJoystickProperties(SDL_Joystick* joystick);
SDL_JoystickID SDL_GetJoystickID(SDL_Joystick* joystick);
int16_t SDL_GetJoystickAxis(SDL_Joystick* joystick, int axis);
bool SDL_GetJoystickButton(SDL_Joystick* joystick, int button);
uint8_t SDL_GetJoystickHat(SDL_Joystick* joystick, int hat);
int SDL_GetNumJoystickAxes(SDL_Joystick* joystick);
int SDL_GetNumJoystickButtons(SDL_Joystick* joystick);
int SDL_GetNumJoystickHats(SDL_Joystick* joystick);
SDL_Haptic* SDL_OpenHapticFromJoystick(SDL_Joystick* joystick);
void SDL_CloseHaptic(SDL_Haptic* haptic);
bool SDL_HapticRumbleSupported(SDL_Haptic* haptic);
bool SDL_InitHapticRumble(SDL_Haptic* haptic);
bool SDL_PlayHapticRumble(SDL_Haptic* haptic, float strength, uint32_t length);
bool SDL_StopHapticRumble(SDL_Haptic* haptic);
uint32_t SDL_GetHapticFeatures(SDL_Haptic* haptic);
int SDL_CreateHapticEffect(SDL_Haptic* haptic, const SDL_HapticEffect* effect);
bool SDL_UpdateHapticEffect(SDL_Haptic* haptic, int effect, const SDL_HapticEffect* data);
void SDL_DestroyHapticEffect(SDL_Haptic* haptic, int effect);
bool SDL_RunHapticEffect(SDL_Haptic* haptic, int effect, uint32_t iterations);
bool SDL_StopHapticEffect(SDL_Haptic* haptic, int effect);

#ifdef __cplusplus
}
#endif
