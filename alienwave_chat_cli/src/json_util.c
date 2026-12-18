#define _POSIX_C_SOURCE 200809L
#include "json_util.h"

#include <ctype.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

int awchat_json_escape(const char *src, char *dst, size_t dst_sz) {
    if (!dst || dst_sz == 0) return -1;
    size_t w = 0;
    for (size_t i = 0; src && src[i] != '\0'; i++) {
        unsigned char c = (unsigned char)src[i];
        const char *rep = NULL;
        char ubuf[7];
        if (c == '"') rep = "\\\"";
        else if (c == '\\') rep = "\\\\";
        else if (c == '\n') rep = "\\n";
        else if (c == '\r') rep = "\\r";
        else if (c == '\t') rep = "\\t";
        else if (c < 0x20) {
            snprintf(ubuf, sizeof(ubuf), "\\u%04x", c);
            rep = ubuf;
        }
        if (rep) {
            size_t rl = strlen(rep);
            if (w + rl >= dst_sz) return -1;
            memcpy(dst + w, rep, rl);
            w += rl;
        } else {
            if (w + 1 >= dst_sz) return -1;
            dst[w++] = (char)c;
        }
    }
    dst[w] = '\0';
    return 0;
}

static const char *skip_ws(const char *p) {
    while (*p && isspace((unsigned char)*p)) p++;
    return p;
}

static const char *find_json_key_value(const char *json, const char *key) {
    if (!json || !key) return NULL;
    size_t klen = strlen(key);
    const char *p = json;
    int in_str = 0;
    while (*p) {
        if (*p == '"' && (p == json || *(p - 1) != '\\')) {
            if (!in_str) {
                const char *start = p + 1;
                const char *end = start;
                while (*end && !(*end == '"' && *(end - 1) != '\\')) end++;
                if ((size_t)(end - start) == klen && strncmp(start, key, klen) == 0 && *end == '"') {
                    const char *after = skip_ws(end + 1);
                    if (*after == ':') {
                        return skip_ws(after + 1);
                    }
                }
                p = *end ? end + 1 : end;
                continue;
            }
            in_str = !in_str;
        }
        p++;
    }
    return NULL;
}

int awchat_json_get_string(const char *json, const char *key, char *out, size_t out_sz) {
    if (!out || out_sz == 0) return -1;
    out[0] = '\0';
    const char *v = find_json_key_value(json, key);
    if (!v || *v != '"') return -1;
    v++;
    size_t w = 0;
    while (*v && *v != '"') {
        if (*v == '\\' && *(v + 1) != '\0') {
            v++;
            char ch = *v;
            if (ch == 'n') ch = '\n';
            else if (ch == 'r') ch = '\r';
            else if (ch == 't') ch = '\t';
            if (w + 1 < out_sz) out[w++] = ch;
        } else {
            if (w + 1 < out_sz) out[w++] = *v;
        }
        v++;
    }
    out[w] = '\0';
    return (*v == '"') ? 0 : -1;
}

int awchat_json_get_i64(const char *json, const char *key, long long *out_val) {
    const char *v = find_json_key_value(json, key);
    if (!v) return -1;
    if (*v != '-' && !isdigit((unsigned char)*v)) return -1;
    char *end = NULL;
    long long parsed = strtoll(v, &end, 10);
    if (end == v) return -1;
    *out_val = parsed;
    return 0;
}
