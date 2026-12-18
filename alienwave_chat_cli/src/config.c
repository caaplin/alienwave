#define _POSIX_C_SOURCE 200809L
#include "config.h"

#include <ctype.h>
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static void safe_copy(char *dst, size_t dst_sz, const char *src) {
    if (dst_sz == 0) return;
    if (!src) {
        dst[0] = '\0';
        return;
    }
    size_t len = strlen(src);
    if (len >= dst_sz) len = dst_sz - 1;
    memcpy(dst, src, len);
    dst[len] = '\0';
}

static char *trim_span(char *s) {
    while (*s && isspace((unsigned char)*s)) s++;
    size_t n = strlen(s);
    while (n > 0 && isspace((unsigned char)s[n - 1])) {
        s[--n] = '\0';
    }
    return s;
}

static void strip_quotes_and_comment(char *val) {
    val = trim_span(val);
    size_t n = strlen(val);
    if (n >= 2 && ((val[0] == '"' && val[n - 1] == '"') || (val[0] == '\'' && val[n - 1] == '\''))) {
        val[n - 1] = '\0';
        memmove(val, val + 1, n - 1);
        return;
    }
    for (size_t i = 0; val[i] != '\0'; i++) {
        if (val[i] == '#' && (i == 0 || isspace((unsigned char)val[i - 1]))) {
            val[i] = '\0';
            break;
        }
    }
    trim_span(val);
}

void awchat_config_init(AwConfig *cfg) {
    memset(cfg, 0, sizeof(*cfg));
    safe_copy(cfg->format, sizeof(cfg->format), "jsonl");
    cfg->timeout_ms = 15000;
    cfg->tls_insecure = 0;
}

static int dirname_of(const char *path, char *out, size_t out_sz) {
    const char *slash = strrchr(path, '/');
    if (!slash) {
        safe_copy(out, out_sz, ".");
        return 0;
    }
    size_t dlen = (size_t)(slash - path);
    if (dlen == 0) {
        safe_copy(out, out_sz, "/");
        return 0;
    }
    if (dlen >= out_sz) return -1;
    memcpy(out, path, dlen);
    out[dlen] = '\0';
    return 0;
}

int awchat_resolve_config_path(const char *argv0, const char *override_path, char *out, size_t out_sz) {
    if (override_path && override_path[0] != '\0') {
        if (strlen(override_path) >= out_sz) return -1;
        safe_copy(out, out_sz, override_path);
        return 0;
    }

    char exe_buf[AWCHAT_MAX_PATH];
    char dir_buf[AWCHAT_MAX_PATH];
    ssize_t rl = readlink("/proc/self/exe", exe_buf, sizeof(exe_buf) - 1);
    if (rl > 0) {
        exe_buf[rl] = '\0';
        if (dirname_of(exe_buf, dir_buf, sizeof(dir_buf)) == 0) {
            int n = snprintf(out, out_sz, "%s/config.yaml", dir_buf);
            return (n > 0 && (size_t)n < out_sz) ? 0 : -1;
        }
    }

    if (argv0 && strchr(argv0, '/') != NULL) {
        if (dirname_of(argv0, dir_buf, sizeof(dir_buf)) == 0) {
            int n = snprintf(out, out_sz, "%s/config.yaml", dir_buf);
            return (n > 0 && (size_t)n < out_sz) ? 0 : -1;
        }
    }

    int n = snprintf(out, out_sz, "./config.yaml");
    return (n > 0 && (size_t)n < out_sz) ? 0 : -1;
}

int awchat_config_load(const char *path, AwConfig *cfg) {
    awchat_config_init(cfg);
    FILE *fp = fopen(path, "r");
    if (!fp) return -1;

    char line[4096];
    while (fgets(line, sizeof(line), fp) != NULL) {
        char *p = trim_span(line);
        if (p[0] == '\0' || p[0] == '#') continue;
        char *colon = strchr(p, ':');
        if (!colon) continue;
        *colon = '\0';
        char *key = trim_span(p);
        char *val = trim_span(colon + 1);
        strip_quotes_and_comment(val);
        val = trim_span(val);

        if (strcmp(key, "url") == 0) {
            safe_copy(cfg->url, sizeof(cfg->url), val);
        } else if (strcmp(key, "api_key") == 0) {
            safe_copy(cfg->api_key, sizeof(cfg->api_key), val);
        } else if (strcmp(key, "default_target") == 0) {
            safe_copy(cfg->default_target, sizeof(cfg->default_target), val);
        } else if (strcmp(key, "format") == 0 && val[0] != '\0') {
            safe_copy(cfg->format, sizeof(cfg->format), val);
        } else if (strcmp(key, "timeout_ms") == 0 && val[0] != '\0') {
            int t = atoi(val);
            if (t >= 500 && t <= 600000) cfg->timeout_ms = t;
        } else if (strcmp(key, "tls_insecure") == 0) {
            cfg->tls_insecure = (strcmp(val, "true") == 0 || strcmp(val, "1") == 0 || strcmp(val, "yes") == 0) ? 1 : 0;
        }
    }

    fclose(fp);
    return 0;
}

int awchat_config_save(const char *path, const AwConfig *cfg) {
    char tmp_path[AWCHAT_MAX_PATH + 8];
    int n = snprintf(tmp_path, sizeof(tmp_path), "%s.tmp", path);
    if (n <= 0 || (size_t)n >= sizeof(tmp_path)) return -1;

    int fd = open(tmp_path, O_WRONLY | O_CREAT | O_TRUNC, 0600);
    if (fd < 0) return -1;

    FILE *fp = fdopen(fd, "w");
    if (!fp) {
        close(fd);
        unlink(tmp_path);
        return -1;
    }

    fprintf(fp, "# Alienwave Chat CLI config (colocated next to awchat)\n");
    fprintf(fp, "url: %s\n", cfg->url);
    fprintf(fp, "api_key: %s\n", cfg->api_key);
    if (cfg->default_target[0] != '\0') {
        fprintf(fp, "default_target: %s\n", cfg->default_target);
    }
    fprintf(fp, "format: %s\n", cfg->format[0] ? cfg->format : "jsonl");
    fprintf(fp, "timeout_ms: %d\n", cfg->timeout_ms > 0 ? cfg->timeout_ms : 15000);
    if (cfg->tls_insecure) {
        fprintf(fp, "tls_insecure: true\n");
    }

    if (fflush(fp) != 0) {
        fclose(fp);
        unlink(tmp_path);
        return -1;
    }
    fsync(fileno(fp));
    if (fclose(fp) != 0) {
        unlink(tmp_path);
        return -1;
    }
    if (rename(tmp_path, path) != 0) {
        unlink(tmp_path);
        return -1;
    }
    return 0;
}
