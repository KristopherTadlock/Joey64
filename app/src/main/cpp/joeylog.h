#pragma once
// Every host and core log line goes to logcat (Android) or stderr (Linux) and to the session log file
// (files/logs/<session>-app.log, opened by LogFiles.kt through NativeBridge.openLog). The file is what a tester
// sends: some devices' logd keeps nothing below warning (the Retroid Duo dropped every info line, stats included,
// 2026-11-06), so logcat alone loses them. N64_LOG_ERR=1 still raises info lines to error in logcat, for reading
// them over adb on such devices. Linux: JOEY64_LOG_STDERR=0 silences the stderr copy (the file is still written).
#if defined(__ANDROID__)
#include <android/log.h>
#else
// Android's priority values, so every LOGI/LOGE macro and joeyLog(ANDROID_LOG_INFO, ...) compiles unchanged.
enum {
    ANDROID_LOG_UNKNOWN = 0, ANDROID_LOG_DEFAULT = 1, ANDROID_LOG_VERBOSE = 2, ANDROID_LOG_DEBUG = 3,
    ANDROID_LOG_INFO = 4, ANDROID_LOG_WARN = 5, ANDROID_LOG_ERROR = 6, ANDROID_LOG_FATAL = 7, ANDROID_LOG_SILENT = 8
};
#endif
#include <cstdarg>

void joeyLogOpen(const char* path);   // appends; nullptr closes
void joeyLog(int prio, const char* tag, const char* fmt, ...) __attribute__((format(printf, 3, 4)));
void joeyLogV(int prio, const char* tag, const char* fmt, va_list ap);
// For a fatal signal handler: one finished line (ending in \n) straight to the session file and the platform log,
// no lock, no allocation, no stdio (async-signal-safe as far as write() goes).
void joeyLogRaw(const char* line);
