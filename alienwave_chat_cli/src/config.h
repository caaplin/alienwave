#ifndef AWCHAT_CONFIG_H
#define AWCHAT_CONFIG_H

#include <stddef.h>

#define AWCHAT_MAX_URL 512
#define AWCHAT_MAX_KEY 256
#define AWCHAT_MAX_TARGET 128
#define AWCHAT_MAX_FMT 16
#define AWCHAT_MAX_PATH 1024

typedef struct {
    char url[AWCHAT_MAX_URL];
    char api_key[AWCHAT_MAX_KEY];
    char default_target[AWCHAT_MAX_TARGET];
    char format[AWCHAT_MAX_FMT];
    int timeout_ms;
    int tls_insecure;
} AwConfig;

void awchat_config_init(AwConfig *cfg);
int awchat_resolve_config_path(const char *argv0, const char *override_path, char *out, size_t out_sz);
int awchat_config_load(const char *path, AwConfig *cfg);
int awchat_config_save(const char *path, const AwConfig *cfg);

#endif
