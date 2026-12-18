#ifndef AWCHAT_JSON_UTIL_H
#define AWCHAT_JSON_UTIL_H

#include <stddef.h>

int awchat_json_escape(const char *src, char *dst, size_t dst_sz);
int awchat_json_get_string(const char *json, const char *key, char *out, size_t out_sz);
int awchat_json_get_i64(const char *json, const char *key, long long *out_val);

#endif
