#ifndef AWCHAT_HTTP_POSIX_H
#define AWCHAT_HTTP_POSIX_H

#include <stddef.h>

typedef struct {
    char scheme[16];
    char host[256];
    unsigned short port;
    char base_path[256];
} AwParsedUrl;

typedef struct {
    int status_code;
    char *body;
    size_t body_len;
} AwHttpResp;

int awchat_parse_url(const char *url, AwParsedUrl *out, char *err_buf, size_t err_sz);
int awchat_tcp_connect(const char *host, unsigned short port, int timeout_ms);
int awchat_write_all(int fd, const void *buf, size_t len, int timeout_ms);
int awchat_http_request(
    const AwParsedUrl *url,
    const char *api_key,
    const char *method,
    const char *route,
    const char *json_body,
    int timeout_ms,
    AwHttpResp *out_resp,
    char *err_buf,
    size_t err_sz
);
void awchat_http_resp_free(AwHttpResp *resp);

#endif
