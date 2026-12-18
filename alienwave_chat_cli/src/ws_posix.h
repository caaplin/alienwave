#ifndef AWCHAT_WS_POSIX_H
#define AWCHAT_WS_POSIX_H

#include "http_posix.h"
#include <stddef.h>

#define AWCHAT_WS_RX_CAP 131072U
#define AWCHAT_WS_MAX_FRAME 65536U

typedef struct {
    AwConn conn;
    unsigned char rx_buf[AWCHAT_WS_RX_CAP];
    size_t rx_len;
    int closed;
} AwWsClient;

void awchat_sha1(const unsigned char *data, size_t len, unsigned char out20[20]);
size_t awchat_base64_encode(const unsigned char *in, size_t len, char *out, size_t out_sz);
int awchat_ws_compute_accept(const char *client_key, char *out_b64, size_t out_sz);

int awchat_ws_connect(
    AwWsClient *ws,
    const AwParsedUrl *url,
    const char *api_key,
    int timeout_ms,
    int insecure,
    char *err_buf,
    size_t err_sz
);
int awchat_ws_send_text(AwWsClient *ws, const char *text, int timeout_ms);
int awchat_ws_send_ping(AwWsClient *ws, int timeout_ms);
/* Returns: 0 = got text, 1 = closed, 2 = timeout, -1 = error */
int awchat_ws_recv_text(AwWsClient *ws, char *out_buf, size_t out_cap, int timeout_ms);
void awchat_ws_close(AwWsClient *ws);

#endif
