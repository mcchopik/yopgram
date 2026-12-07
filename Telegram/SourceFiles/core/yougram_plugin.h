/* SPDX-License-Identifier: GPL-2.0-or-later
 * Binary interface attribution: Yougram Plugin SDK 2.4, julfy-0/Yougram master
 * 636782ab13d0e9522a3d4d186cac91fb6d161d8d,
 * plugin-host/src/main/cpp/include/yougram_plugin.h.
 * These C declarations reproduce the public interface for interoperability.
 * The host implementation is original; no upstream helper implementation is included.
 */
#ifndef YOPGRAM_YOUGRAM_PLUGIN_H
#define YOPGRAM_YOUGRAM_PLUGIN_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define YG_PLUGIN_API_VERSION 2u
#define YG_PLUGIN_API_MINOR 4u
#define YG_LOG_DEBUG 0
#define YG_LOG_INFO 1
#define YG_LOG_WARN 2
#define YG_LOG_ERROR 3
#if defined(YG_PLUGIN_HOST)
#define YG_EXPORT
#elif defined(_WIN32)
#define YG_EXPORT __declspec(dllexport)
#else
#define YG_EXPORT __attribute__((visibility("default")))
#endif

typedef struct YgHost {
    uint32_t api_version;
    void* ctx;
    void (*log)(void* ctx, int level, const char* message);
    void (*notify)(void* ctx, const char* title, const char* message);
    char* (*call)(void* ctx, const char* method, const char* args_json);
    void (*free_string)(char* s);
    uint32_t api_minor;
    const char* plugin_id;
    const char* data_dir;
} YgHost;

typedef struct YgPlugin {
    uint32_t api_version;
    void (*on_load)(const YgHost* host);
    void (*on_enable)(void);
    void (*on_disable)(void);
    void (*on_event)(const char* event, const char* json);
    char* (*on_hook)(const char* hook, const char* json);
} YgPlugin;

typedef const YgPlugin* (*YgPluginEntryFn)(void);
YG_EXPORT const YgPlugin* yougram_plugin_entry(void);

#ifdef __cplusplus
}
#endif
#endif