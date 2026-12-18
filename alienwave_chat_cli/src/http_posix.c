#define _POSIX_C_SOURCE 200809L
#include "http_posix.h"

#include <ctype.h>
#include <errno.h>
#include <fcntl.h>
#include <netdb.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <unistd.h>

#define AWCHAT_MAX_HTTP_BODY (2U * 1024U * 1024U)

static void set_err(char *err_buf, size_t err_sz, const char *msg) {
    if (!err_buf || err_sz == 0) return;
    snprintf(err_buf, err_sz, "%s", msg ? msg : "error");
}

static int ascii_strncasecmp(const char *a, const char *b, size_t n) {
    for (size_t i = 0; i < n; i++) {
        int ca = tolower((unsigned char)a[i]);
        int cb = tolower((unsigned char)b[i]);
        if (ca != cb) return ca - cb;
        if (ca == 0) return 0;
    }
    return 0;
}

static const char *ascii_casestr(const char *hay, size_t hay_len, const char *needle) {
    size_t nlen = strlen(needle);
    if (nlen == 0) return hay;
    if (hay_len < nlen) return NULL;
    for (size_t i = 0; i <= hay_len - nlen; i++) {
        if (ascii_strncasecmp(hay + i, needle, nlen) == 0) {
            return hay + i;
        }
    }
    return NULL;
}

int awchat_parse_url(const char *url, AwParsedUrl *out, char *err_buf, size_t err_sz) {
    if (!url || !out) {
        set_err(err_buf, err_sz, "missing url");
        return -1;
    }
    memset(out, 0, sizeof(*out));
    const char *sep = strstr(url, "://");
    if (!sep) {
        set_err(err_buf, err_sz, "url must include http:// or ws://");
        return -1;
    }
    size_t slen = (size_t)(sep - url);
    if (slen >= sizeof(out->scheme)) {
        set_err(err_buf, err_sz, "invalid scheme");
        return -1;
    }
    for (size_t i = 0; i < slen; i++) {
        out->scheme[i] = (char)tolower((unsigned char)url[i]);
    }
    out->scheme[slen] = '\0';

    if (strcmp(out->scheme, "https") == 0 || strcmp(out->scheme, "wss") == 0) {
        set_err(err_buf, err_sz, "https/wss requires a local TLS proxy or tunnel; set http:// in config.yaml");
        return -1;
    }
    if (strcmp(out->scheme, "http") != 0 && strcmp(out->scheme, "ws") != 0) {
        set_err(err_buf, err_sz, "unsupported scheme (use http:// or ws://)");
        return -1;
    }

    const char *auth = sep + 3;
    const char *path = strchr(auth, '/');
    size_t auth_len = path ? (size_t)(path - auth) : strlen(auth);
    if (auth_len == 0 || auth_len >= sizeof(out->host)) {
        set_err(err_buf, err_sz, "missing host in url");
        return -1;
    }

    char auth_buf[256];
    memcpy(auth_buf, auth, auth_len);
    auth_buf[auth_len] = '\0';

    out->port = 80;
    if (auth_buf[0] == '[') {
        char *rb = strchr(auth_buf, ']');
        if (!rb) {
            set_err(err_buf, err_sz, "malformed ipv6 host");
            return -1;
        }
        *rb = '\0';
        snprintf(out->host, sizeof(out->host), "%s", auth_buf + 1);
        if (*(rb + 1) == ':') {
            long p = strtol(rb + 2, NULL, 10);
            if (p <= 0 || p > 65535) {
                set_err(err_buf, err_sz, "invalid port");
                return -1;
            }
            out->port = (unsigned short)p;
        }
    } else {
        char *colon = strrchr(auth_buf, ':');
        if (colon) {
            *colon = '\0';
            long p = strtol(colon + 1, NULL, 10);
            if (p <= 0 || p > 65535) {
                set_err(err_buf, err_sz, "invalid port");
                return -1;
            }
            out->port = (unsigned short)p;
        }
        snprintf(out->host, sizeof(out->host), "%s", auth_buf);
    }

    if (path && path[0] != '\0') {
        snprintf(out->base_path, sizeof(out->base_path), "%s", path);
        size_t blen = strlen(out->base_path);
        while (blen > 0 && out->base_path[blen - 1] == '/') {
            out->base_path[--blen] = '\0';
        }
    }
    return 0;
}

int awchat_tcp_connect(const char *host, unsigned short port, int timeout_ms) {
    char port_str[16];
    snprintf(port_str, sizeof(port_str), "%u", (unsigned)port);

    struct addrinfo hints;
    memset(&hints, 0, sizeof(hints));
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_STREAM;

    struct addrinfo *res = NULL;
    if (getaddrinfo(host, port_str, &hints, &res) != 0) {
        return -1;
    }

    int connected_fd = -1;
    for (struct addrinfo *ai = res; ai != NULL; ai = ai->ai_next) {
        int fd = socket(ai->ai_family, ai->ai_socktype, ai->ai_protocol);
        if (fd < 0) continue;

        int flags = fcntl(fd, F_GETFL, 0);
        if (flags >= 0) {
            fcntl(fd, F_SETFL, flags | O_NONBLOCK);
        }

        int rc = connect(fd, ai->ai_addr, ai->ai_addrlen);
        if (rc == 0) {
            if (flags >= 0) fcntl(fd, F_SETFL, flags);
            connected_fd = fd;
            break;
        }
        if (errno == EINPROGRESS) {
            struct pollfd pfd;
            pfd.fd = fd;
            pfd.events = POLLOUT;
            pfd.revents = 0;
            int pr;
            do {
                pr = poll(&pfd, 1, timeout_ms > 0 ? timeout_ms : 15000);
            } while (pr < 0 && errno == EINTR);

            if (pr > 0 && (pfd.revents & (POLLOUT | POLLERR | POLLHUP))) {
                int err = 0;
                socklen_t elen = sizeof(err);
                if (getsockopt(fd, SOL_SOCKET, SO_ERROR, &err, &elen) == 0 && err == 0) {
                    if (flags >= 0) fcntl(fd, F_SETFL, flags);
                    connected_fd = fd;
                    break;
                }
            }
        }
        close(fd);
    }

    freeaddrinfo(res);
    return connected_fd;
}

int awchat_write_all(int fd, const void *buf, size_t len, int timeout_ms) {
    const unsigned char *p = (const unsigned char *)buf;
    size_t sent = 0;
    while (sent < len) {
        struct pollfd pfd;
        pfd.fd = fd;
        pfd.events = POLLOUT;
        pfd.revents = 0;
        int pr;
        do {
            pr = poll(&pfd, 1, timeout_ms > 0 ? timeout_ms : 15000);
        } while (pr < 0 && errno == EINTR);
        if (pr <= 0) return -1;

        ssize_t n = write(fd, p + sent, len - sent);
        if (n < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        if (n == 0) return -1;
        sent += (size_t)n;
    }
    return 0;
}

static int decode_chunked(const char *src, size_t src_len, char **out_buf, size_t *out_len) {
    char *dst = (char *)malloc(src_len + 1);
    if (!dst) return -1;
    size_t pos = 0;
    size_t w = 0;
    while (pos < src_len) {
        const char *line_end = NULL;
        for (size_t i = pos; i + 1 < src_len; i++) {
            if (src[i] == '\r' && src[i + 1] == '\n') {
                line_end = src + i;
                break;
            }
        }
        if (!line_end) break;
        size_t chunk_sz = (size_t)strtoul(src + pos, NULL, 16);
        pos = (size_t)(line_end - src) + 2;
        if (chunk_sz == 0) break;
        if (pos + chunk_sz > src_len) chunk_sz = src_len - pos;
        memcpy(dst + w, src + pos, chunk_sz);
        w += chunk_sz;
        pos += chunk_sz;
        if (pos + 2 <= src_len && src[pos] == '\r' && src[pos + 1] == '\n') pos += 2;
    }
    dst[w] = '\0';
    *out_buf = dst;
    *out_len = w;
    return 0;
}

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
) {
    memset(out_resp, 0, sizeof(*out_resp));
    int fd = awchat_tcp_connect(url->host, url->port, timeout_ms);
    if (fd < 0) {
        set_err(err_buf, err_sz, "tcp connect failed");
        return -1;
    }

    char full_route[600];
    snprintf(full_route, sizeof(full_route), "%s%s", url->base_path, route);
    size_t body_len = json_body ? strlen(json_body) : 0;

    char auth_hdr[384];
    if (api_key && api_key[0] != '\0') {
        snprintf(auth_hdr, sizeof(auth_hdr), "Authorization: Bearer %s\r\n", api_key);
    } else {
        auth_hdr[0] = '\0';
    }

    char hdr[1536];
    int hlen = snprintf(
        hdr,
        sizeof(hdr),
        "%s %s HTTP/1.1\r\n"
        "Host: %s:%u\r\n"
        "%s"
        "Content-Type: application/json\r\n"
        "Content-Length: %zu\r\n"
        "Connection: close\r\n\r\n",
        method,
        full_route,
        url->host,
        (unsigned)url->port,
        auth_hdr,
        body_len
    );
    if (hlen <= 0 || (size_t)hlen >= sizeof(hdr)) {
        close(fd);
        set_err(err_buf, err_sz, "request header overflow");
        return -1;
    }

    if (awchat_write_all(fd, hdr, (size_t)hlen, timeout_ms) != 0 ||
        (body_len > 0 && awchat_write_all(fd, json_body, body_len, timeout_ms) != 0)) {
        close(fd);
        set_err(err_buf, err_sz, "socket write failed");
        return -1;
    }

    size_t cap = 16384;
    size_t len = 0;
    char *raw = (char *)malloc(cap);
    if (!raw) {
        close(fd);
        set_err(err_buf, err_sz, "out of memory");
        return -1;
    }

    for (;;) {
        struct pollfd pfd;
        pfd.fd = fd;
        pfd.events = POLLIN;
        pfd.revents = 0;
        int pr;
        do {
            pr = poll(&pfd, 1, timeout_ms > 0 ? timeout_ms : 15000);
        } while (pr < 0 && errno == EINTR);
        if (pr <= 0) break;

        if (len + 4096 + 1 > cap) {
            if (cap >= AWCHAT_MAX_HTTP_BODY) break;
            size_t ncap = cap * 2;
            if (ncap > AWCHAT_MAX_HTTP_BODY) ncap = AWCHAT_MAX_HTTP_BODY;
            char *tmp = (char *)realloc(raw, ncap);
            if (!tmp) break;
            raw = tmp;
            cap = ncap;
        }
        ssize_t n = read(fd, raw + len, cap - len - 1);
        if (n < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (n == 0) break;
        len += (size_t)n;
    }
    close(fd);
    raw[len] = '\0';

    const char *hdr_end = NULL;
    for (size_t i = 0; i + 3 < len; i++) {
        if (raw[i] == '\r' && raw[i + 1] == '\n' && raw[i + 2] == '\r' && raw[i + 3] == '\n') {
            hdr_end = raw + i;
            break;
        }
    }
    if (!hdr_end) {
        free(raw);
        set_err(err_buf, err_sz, "invalid http response");
        return -1;
    }

    size_t r_hlen = (size_t)(hdr_end - raw);
    const char *sp = (const char *)memchr(raw, ' ', r_hlen);
    if (!sp) {
        free(raw);
        set_err(err_buf, err_sz, "malformed status line");
        return -1;
    }
    out_resp->status_code = atoi(sp + 1);

    const char *body_start = hdr_end + 4;
    size_t blen = len - (size_t)(body_start - raw);
    if (ascii_casestr(raw, r_hlen, "transfer-encoding: chunked") != NULL) {
        if (decode_chunked(body_start, blen, &out_resp->body, &out_resp->body_len) != 0) {
            free(raw);
            set_err(err_buf, err_sz, "chunk decode failed");
            return -1;
        }
    } else {
        out_resp->body = (char *)malloc(blen + 1);
        if (!out_resp->body) {
            free(raw);
            set_err(err_buf, err_sz, "out of memory");
            return -1;
        }
        memcpy(out_resp->body, body_start, blen);
        out_resp->body[blen] = '\0';
        out_resp->body_len = blen;
    }

    free(raw);
    return 0;
}

void awchat_http_resp_free(AwHttpResp *resp) {
    if (resp && resp->body) {
        free(resp->body);
        resp->body = NULL;
        resp->body_len = 0;
    }
}
