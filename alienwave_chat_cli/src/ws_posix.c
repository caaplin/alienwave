#define _POSIX_C_SOURCE 200809L
#include "ws_posix.h"

#include <ctype.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

static uint32_t rotl32(uint32_t v, int bits) {
    return (v << bits) | (v >> (32 - bits));
}

void awchat_sha1(const unsigned char *data, size_t len, unsigned char out20[20]) {
    uint32_t h[5] = {0x67452301U, 0xEFCDAB89U, 0x98BADCFEU, 0x10325476U, 0xC3D2E1F0U};
    size_t new_len = ((len + 8) / 64 + 1) * 64;
    unsigned char *msg = (unsigned char *)calloc(new_len, 1);
    if (!msg) return;
    if (len > 0) memcpy(msg, data, len);
    msg[len] = 0x80;
    uint64_t bit_len = (uint64_t)len * 8ULL;
    for (int i = 0; i < 8; i++) {
        msg[new_len - 1 - i] = (unsigned char)((bit_len >> (8 * i)) & 0xFFU);
    }

    for (size_t off = 0; off < new_len; off += 64) {
        uint32_t w[80];
        for (int i = 0; i < 16; i++) {
            w[i] = ((uint32_t)msg[off + i * 4] << 24) |
                   ((uint32_t)msg[off + i * 4 + 1] << 16) |
                   ((uint32_t)msg[off + i * 4 + 2] << 8) |
                   ((uint32_t)msg[off + i * 4 + 3]);
        }
        for (int i = 16; i < 80; i++) {
            w[i] = rotl32(w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16], 1);
        }
        uint32_t a = h[0], b = h[1], c = h[2], d = h[3], e = h[4];
        for (int i = 0; i < 80; i++) {
            uint32_t f, k;
            if (i < 20) {
                f = (b & c) | ((~b) & d);
                k = 0x5A827999U;
            } else if (i < 40) {
                f = b ^ c ^ d;
                k = 0x6ED9EBA1U;
            } else if (i < 60) {
                f = (b & c) | (b & d) | (c & d);
                k = 0x8F1BBCDCU;
            } else {
                f = b ^ c ^ d;
                k = 0xCA62C1D6U;
            }
            uint32_t tmp = rotl32(a, 5) + f + e + k + w[i];
            e = d;
            d = c;
            c = rotl32(b, 30);
            b = a;
            a = tmp;
        }
        h[0] += a;
        h[1] += b;
        h[2] += c;
        h[3] += d;
        h[4] += e;
    }
    free(msg);

    for (int i = 0; i < 5; i++) {
        out20[i * 4] = (unsigned char)((h[i] >> 24) & 0xFFU);
        out20[i * 4 + 1] = (unsigned char)((h[i] >> 16) & 0xFFU);
        out20[i * 4 + 2] = (unsigned char)((h[i] >> 8) & 0xFFU);
        out20[i * 4 + 3] = (unsigned char)(h[i] & 0xFFU);
    }
}

size_t awchat_base64_encode(const unsigned char *in, size_t len, char *out, size_t out_sz) {
    static const char TBL[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    size_t w = 0;
    for (size_t i = 0; i < len; i += 3) {
        uint32_t b0 = in[i];
        uint32_t b1 = (i + 1 < len) ? in[i + 1] : 0;
        uint32_t b2 = (i + 2 < len) ? in[i + 2] : 0;
        uint32_t tri = (b0 << 16) | (b1 << 8) | b2;
        if (w + 4 >= out_sz) break;
        out[w++] = TBL[(tri >> 18) & 0x3F];
        out[w++] = TBL[(tri >> 12) & 0x3F];
        out[w++] = (i + 1 < len) ? TBL[(tri >> 6) & 0x3F] : '=';
        out[w++] = (i + 2 < len) ? TBL[tri & 0x3F] : '=';
    }
    if (w < out_sz) out[w] = '\0';
    return w;
}

int awchat_ws_compute_accept(const char *client_key, char *out_b64, size_t out_sz) {
    static const char MAGIC[] = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    char combined[128];
    int n = snprintf(combined, sizeof(combined), "%s%s", client_key, MAGIC);
    if (n <= 0 || (size_t)n >= sizeof(combined)) return -1;
    unsigned char digest[20];
    awchat_sha1((const unsigned char *)combined, (size_t)n, digest);
    awchat_base64_encode(digest, sizeof(digest), out_b64, out_sz);
    return 0;
}

static void fill_random_bytes(unsigned char *buf, size_t len) {
    int rfd = open("/dev/urandom", O_RDONLY);
    if (rfd >= 0) {
        size_t got = 0;
        while (got < len) {
            ssize_t r = read(rfd, buf + got, len - got);
            if (r <= 0) break;
            got += (size_t)r;
        }
        close(rfd);
        if (got == len) return;
    }
    unsigned int seed = (unsigned int)time(NULL) ^ (unsigned int)getpid();
    for (size_t i = 0; i < len; i++) {
        seed = seed * 1103515245U + 12345U;
        buf[i] = (unsigned char)(seed >> 16);
    }
}

static int find_header_ci(const char *hdr, size_t hlen, const char *name, char *val, size_t val_sz) {
    size_t nlen = strlen(name);
    for (size_t i = 0; i < hlen; i++) {
        if (i == 0 || (hdr[i - 1] == '\n')) {
            if (i + nlen + 1 <= hlen) {
                int match = 1;
                for (size_t k = 0; k < nlen; k++) {
                    if (tolower((unsigned char)hdr[i + k]) != tolower((unsigned char)name[k])) {
                        match = 0;
                        break;
                    }
                }
                if (match && hdr[i + nlen] == ':') {
                    size_t v = i + nlen + 1;
                    while (v < hlen && (hdr[v] == ' ' || hdr[v] == '\t')) v++;
                    size_t end = v;
                    while (end < hlen && hdr[end] != '\r' && hdr[end] != '\n') end++;
                    size_t copy = end - v;
                    if (copy >= val_sz) copy = val_sz - 1;
                    memcpy(val, hdr + v, copy);
                    val[copy] = '\0';
                    return 0;
                }
            }
        }
    }
    return -1;
}

int awchat_ws_connect(
    AwWsClient *ws,
    const AwParsedUrl *url,
    const char *api_key,
    int timeout_ms,
    char *err_buf,
    size_t err_sz
) {
    memset(ws, 0, sizeof(*ws));
    ws->fd = -1;

    int fd = awchat_tcp_connect(url->host, url->port, timeout_ms);
    if (fd < 0) {
        snprintf(err_buf, err_sz, "tcp connect failed");
        return -1;
    }

    unsigned char nonce[16];
    char client_key[64];
    fill_random_bytes(nonce, sizeof(nonce));
    awchat_base64_encode(nonce, sizeof(nonce), client_key, sizeof(client_key));

    char expected_accept[64];
    awchat_ws_compute_accept(client_key, expected_accept, sizeof(expected_accept));

    char route[600];
    snprintf(route, sizeof(route), "%s/ws", url->base_path);

    char auth_hdr[384];
    if (api_key && api_key[0] != '\0') {
        snprintf(auth_hdr, sizeof(auth_hdr), "Authorization: Bearer %s\r\n", api_key);
    } else {
        auth_hdr[0] = '\0';
    }

    char req[1536];
    int rlen = snprintf(
        req,
        sizeof(req),
        "GET %s HTTP/1.1\r\n"
        "Host: %s:%u\r\n"
        "Upgrade: websocket\r\n"
        "Connection: Upgrade\r\n"
        "Sec-WebSocket-Key: %s\r\n"
        "Sec-WebSocket-Version: 13\r\n"
        "%s\r\n",
        route,
        url->host,
        (unsigned)url->port,
        client_key,
        auth_hdr
    );
    if (rlen <= 0 || awchat_write_all(fd, req, (size_t)rlen, timeout_ms) != 0) {
        close(fd);
        snprintf(err_buf, err_sz, "ws handshake write failed");
        return -1;
    }

    size_t hdr_end_pos = 0;
    while (hdr_end_pos == 0) {
        struct pollfd pfd;
        pfd.fd = fd;
        pfd.events = POLLIN;
        pfd.revents = 0;
        int pr;
        do {
            pr = poll(&pfd, 1, timeout_ms > 0 ? timeout_ms : 15000);
        } while (pr < 0 && errno == EINTR);
        if (pr <= 0 || ws->rx_len >= 16384) {
            close(fd);
            snprintf(err_buf, err_sz, "ws handshake timeout");
            return -1;
        }
        ssize_t n = read(fd, ws->rx_buf + ws->rx_len, 8192);
        if (n <= 0) {
            close(fd);
            snprintf(err_buf, err_sz, "ws handshake closed");
            return -1;
        }
        ws->rx_len += (size_t)n;
        for (size_t i = 0; i + 3 < ws->rx_len; i++) {
            if (ws->rx_buf[i] == '\r' && ws->rx_buf[i + 1] == '\n' &&
                ws->rx_buf[i + 2] == '\r' && ws->rx_buf[i + 3] == '\n') {
                hdr_end_pos = i + 4;
                break;
            }
        }
    }

    char hdr_copy[16384];
    size_t hlen = hdr_end_pos < sizeof(hdr_copy) ? hdr_end_pos : sizeof(hdr_copy) - 1;
    memcpy(hdr_copy, ws->rx_buf, hlen);
    hdr_copy[hlen] = '\0';

    if (strstr(hdr_copy, " 101 ") == NULL) {
        close(fd);
        snprintf(err_buf, err_sz, "ws upgrade rejected");
        return -1;
    }

    char srv_accept[128];
    if (find_header_ci(hdr_copy, hlen, "Sec-WebSocket-Accept", srv_accept, sizeof(srv_accept)) != 0 ||
        strcmp(srv_accept, expected_accept) != 0) {
        close(fd);
        snprintf(err_buf, err_sz, "ws accept mismatch");
        return -1;
    }

    size_t leftover = ws->rx_len - hdr_end_pos;
    if (leftover > 0) {
        memmove(ws->rx_buf, ws->rx_buf + hdr_end_pos, leftover);
    }
    ws->rx_len = leftover;
    ws->fd = fd;
    return 0;
}

static int ws_send_raw(AwWsClient *ws, unsigned char opcode, const unsigned char *payload, size_t len, int timeout_ms) {
    if (!ws || ws->fd < 0 || ws->closed || len > AWCHAT_WS_MAX_FRAME) return -1;
    unsigned char hdr[14];
    size_t hlen = 0;
    hdr[hlen++] = (unsigned char)(0x80U | (opcode & 0x0FU));
    if (len < 126) {
        hdr[hlen++] = (unsigned char)(0x80U | len);
    } else if (len <= 65535) {
        hdr[hlen++] = 0x80U | 126U;
        hdr[hlen++] = (unsigned char)((len >> 8) & 0xFFU);
        hdr[hlen++] = (unsigned char)(len & 0xFFU);
    } else {
        return -1;
    }
    unsigned char mask[4];
    fill_random_bytes(mask, sizeof(mask));
    memcpy(hdr + hlen, mask, 4);
    hlen += 4;

    unsigned char *frame = (unsigned char *)malloc(hlen + len);
    if (!frame) return -1;
    memcpy(frame, hdr, hlen);
    for (size_t i = 0; i < len; i++) {
        frame[hlen + i] = payload[i] ^ mask[i % 4];
    }
    int rc = awchat_write_all(ws->fd, frame, hlen + len, timeout_ms);
    free(frame);
    return rc;
}

int awchat_ws_send_text(AwWsClient *ws, const char *text, int timeout_ms) {
    return ws_send_raw(ws, 0x1, (const unsigned char *)text, strlen(text), timeout_ms);
}

int awchat_ws_send_ping(AwWsClient *ws, int timeout_ms) {
    return ws_send_raw(ws, 0x9, (const unsigned char *)"aw", 2, timeout_ms);
}

static int ws_fill_rx(AwWsClient *ws, int timeout_ms) {
    if (ws->rx_len >= AWCHAT_WS_RX_CAP) return -1;
    struct pollfd pfd;
    pfd.fd = ws->fd;
    pfd.events = POLLIN;
    pfd.revents = 0;
    int pr;
    do {
        pr = poll(&pfd, 1, timeout_ms);
    } while (pr < 0 && errno == EINTR);
    if (pr == 0) return 2;
    if (pr < 0) return -1;

    ssize_t n = read(ws->fd, ws->rx_buf + ws->rx_len, AWCHAT_WS_RX_CAP - ws->rx_len);
    if (n == 0) {
        ws->closed = 1;
        return 1;
    }
    if (n < 0) {
        if (errno == EINTR) return 2;
        return -1;
    }
    ws->rx_len += (size_t)n;
    return 0;
}

int awchat_ws_recv_text(AwWsClient *ws, char *out_buf, size_t out_cap, int timeout_ms) {
    if (!ws || ws->fd < 0 || ws->closed || out_cap == 0) return 1;

    for (;;) {
        while (ws->rx_len < 2) {
            int rc = ws_fill_rx(ws, timeout_ms);
            if (rc != 0) return rc;
        }

        size_t pos = 2;
        unsigned char b0 = ws->rx_buf[0];
        unsigned char b1 = ws->rx_buf[1];
        unsigned char opcode = b0 & 0x0FU;
        int masked = (b1 & 0x80U) != 0;
        uint64_t plen = b1 & 0x7FU;

        if (plen == 126) {
            while (ws->rx_len < pos + 2) {
                int rc = ws_fill_rx(ws, timeout_ms);
                if (rc != 0) return rc;
            }
            plen = ((uint64_t)ws->rx_buf[pos] << 8) | ws->rx_buf[pos + 1];
            pos += 2;
        } else if (plen == 127) {
            while (ws->rx_len < pos + 8) {
                int rc = ws_fill_rx(ws, timeout_ms);
                if (rc != 0) return rc;
            }
            plen = 0;
            for (int i = 0; i < 8; i++) plen = (plen << 8) | ws->rx_buf[pos + i];
            pos += 8;
        }

        if (plen > AWCHAT_WS_MAX_FRAME) return -1;
        size_t mask_off = pos;
        if (masked) pos += 4;
        size_t total = pos + (size_t)plen;
        while (ws->rx_len < total) {
            int rc = ws_fill_rx(ws, timeout_ms);
            if (rc != 0) return rc;
        }

        unsigned char *payload = ws->rx_buf + pos;
        if (masked) {
            unsigned char *m = ws->rx_buf + mask_off;
            for (size_t i = 0; i < (size_t)plen; i++) payload[i] ^= m[i % 4];
        }

        if (opcode == 0x8) {
            ws->closed = 1;
            return 1;
        }
        if (opcode == 0x9) {
            ws_send_raw(ws, 0xA, payload, (size_t)plen, timeout_ms);
            if (ws->rx_len > total) memmove(ws->rx_buf, ws->rx_buf + total, ws->rx_len - total);
            ws->rx_len -= total;
            continue;
        }
        if (opcode == 0xA) {
            if (ws->rx_len > total) memmove(ws->rx_buf, ws->rx_buf + total, ws->rx_len - total);
            ws->rx_len -= total;
            continue;
        }

        size_t copy = (size_t)plen < out_cap - 1 ? (size_t)plen : out_cap - 1;
        if (copy > 0) memcpy(out_buf, payload, copy);
        out_buf[copy] = '\0';

        if (ws->rx_len > total) memmove(ws->rx_buf, ws->rx_buf + total, ws->rx_len - total);
        ws->rx_len -= total;
        return 0;
    }
}

void awchat_ws_close(AwWsClient *ws) {
    if (ws && ws->fd >= 0) {
        if (!ws->closed) {
            ws_send_raw(ws, 0x8, (const unsigned char *)"", 0, 1000);
        }
        close(ws->fd);
        ws->fd = -1;
        ws->closed = 1;
    }
}
