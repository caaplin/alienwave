#ifndef AWCHAT_HTTP_POSIX_H
#define AWCHAT_HTTP_POSIX_H

#include <stddef.h>
#include <sys/types.h>

typedef struct {
    char scheme[16];
    char host[256];
    unsigned short port;
    int is_tls;
    char base_path[256];
} AwParsedUrl;

typedef struct {
    int fd;
    pid_t helper_pid;
    int is_tls;
#ifdef AWCHAT_USE_OPENSSL
    void *ssl_ctx;
    void *ssl;
#endif
} AwConn;

typedef struct {
    int status_code;
    char *body;
    size_t body_len;
} AwHttpResp;

int awchat_parse_url(const char *url, AwParsedUrl *out, char *err_buf, size_t err_sz);
void awchat_format_host_header(const AwParsedUrl *url, char *out, size_t out_sz);

int awchat_conn_open(
    AwConn *conn,
    const AwParsedUrl *url,
    int timeout_ms,
    int insecure,
    char *err_buf,
    size_t err_sz
);
int awchat_conn_write_all(AwConn *conn, const void *buf, size_t len, int timeout_ms);
/* Returns >0 bytes read, 0 EOF, -2 timeout, -1 error */
ssize_t awchat_conn_read(AwConn *conn, void *buf, size_t cap, int timeout_ms);
void awchat_conn_close(AwConn *conn);

int awchat_http_request(
    const AwParsedUrl *url,
    const char *api_key,
    const char *method,
    const char *route,
    const char *json_body,
    int timeout_ms,
    int insecure,
    AwHttpResp *out_resp,
    char *err_buf,
    size_t err_sz
);
void awchat_http_resp_free(AwHttpResp *resp);

#endif
