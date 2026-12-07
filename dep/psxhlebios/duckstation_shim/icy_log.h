#pragma once
#include "fi-printf-redirect.h"
#define log_host(...) Log_VerbosePrintf(__VA_ARGS__)
#define log_error(...) Log_ErrorPrintf(__VA_ARGS__)
