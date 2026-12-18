#define _POSIX_C_SOURCE 200809L
#include "http_posix.h"

#include <ctype.h>
#include <errno.h>
#include <fcntl.h>
#include <netdb.h>
#include <poll.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>

#ifdef AWCHAT_USE_OPENSSL
#include <openssl/err.h>
#include <openssl/ssl.h>
#endif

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

static int is_ip_literal(const char *host) {
    if (!host || !host[0]) return 0;
    if (strchr(host, ':') != NULL) return 1;
    for (const char *p = host; *p; p++) {
        if (!isdigit((unsigned char)*p) && *p != '.') return 0;
    }
    return 1;
}

int awchat_parse_url(const char *url, AwParsedUrl *out, char *err_buf, size_t err_sz) {
    if (!url || !out) {
        set_err(err_buf, err_sz, "missing url");
        return -1;
    }
    memset(out, 0, sizeof(*out));
    const char *sep = strstr(url, "://");
    if (!sep) {
        set_err(err_buf, err_sz, "url must include http://, https://, ws://, or wss://");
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
        out->is_tls = 1;
    } else if (strcmp(out->scheme, "http") == 0 || strcmp(out->scheme, "ws") == 0) {
        out->is_tls = 0;
    } else {
        set_err(err_buf, err_sz, "unsupported scheme (use http://, https://, ws://, or wss://)");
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

    out->port = out->is_tls ? 443 : 80;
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

void awchat_format_host_header(const AwParsedUrl *url, char *out, size_t out_sz) {
    int default_port = (!url->is_tls && url->port == 80) || (url->is_tls && url->port == 443);
    int v6 = strchr(url->host, ':') != NULL;
    if (default_port) {
        snprintf(out, out_sz, v6 ? "[%s]" : "%s", url->host);
    } else {
        snprintf(out, out_sz, v6 ? "[%s]:%u" : "%s:%u", url->host, (unsigned)url->port);
    }
}

static int tcp_connect_blocking(const char *host, unsigned short port, int timeout_ms) {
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

static int poll_fd(int fd, short events, int timeout_ms) {
    struct pollfd pfd;
    pfd.fd = fd;
    pfd.events = events;
    pfd.revents = 0;
    int pr;
    do {
        pr = poll(&pfd, 1, timeout_ms > 0 ? timeout_ms : 15000);
    } while (pr < 0 && errno == EINTR);
    return pr;
}

int awchat_conn_open(
    AwConn *conn,
    const AwParsedUrl *url,
    int timeout_ms,
    int insecure,
    char *err_buf,
    size_t err_sz
) {
    memset(conn, 0, sizeof(*conn));
    conn->fd = -1;
    conn->helper_pid = -1;
    conn->is_tls = url->is_tls;

    if (!url->is_tls) {
        conn->fd = tcp_connect_blocking(url->host, url->port, timeout_ms);
        if (conn->fd < 0) {
            set_err(err_buf, err_sz, "tcp connect failed");
            return -1;
        }
        return 0;
    }

#ifdef AWCHAT_USE_OPENSSL
    int fd = tcp_connect_blocking(url->host, url->port, timeout_ms);
    if (fd < 0) {
        set_err(err_buf, err_sz, "tls tcp connect failed");
        return -1;
    }

    SSL_CTX *ctx = SSL_CTX_new(TLS_client_method());
    if (!ctx) {
        close(fd);
        set_err(err_buf, err_sz, "openssl ctx init failed");
        return -1;
    }
    if (!insecure) {
        SSL_CTX_set_default_verify_paths(ctx);
        SSL_CTX_set_verify(ctx, SSL_VERIFY_PEER, NULL);
    } else {
        SSL_CTX_set_verify(ctx, SSL_VERIFY_NONE, NULL);
    }

    SSL *ssl = SSL_new(ctx);
    if (!ssl) {
        SSL_CTX_free(ctx);
        close(fd);
        set_err(err_buf, err_sz, "openssl ssl init failed");
        return -1;
    }
    if (!is_ip_literal(url->host)) {
        SSL_set_tlsext_host_name(ssl, url->host);
        if (!insecure) {
            SSL_set1_host(ssl, url->host);
        }
    }
    SSL_set_fd(ssl, fd);

    if (SSL_connect(ssl) != 1) {
        unsigned long e = ERR_get_error();
        char ebuf[160];
        if (e != 0) {
            ERR_error_string_n(e, ebuf, sizeof(ebuf));
            set_err(err_buf, err_sz, ebuf);
        } else {
            set_err(err_buf, err_sz, "tls handshake failed");
        }
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        close(fd);
        return -1;
    }

    conn->fd = fd;
    conn->ssl_ctx = ctx;
    conn->ssl = ssl;
    return 0;
#else
    int sv[2];
    if (socketpair(AF_UNIX, SOCK_STREAM, 0, sv) != 0) {
        set_err(err_buf, err_sz, "socketpair failed");
        return -1;
    }

    char target[300];
    if (strchr(url->host, ':') != NULL) {
        snprintf(target, sizeof(target), "[%s]:%u", url->host, (unsigned)url->port);
    } else {
        snprintf(target, sizeof(target), "%s:%u", url->host, (unsigned)url->port);
    }

    pid_t pid = fork();
    if (pid < 0) {
        close(sv[0]);
        close(sv[1]);
        set_err(err_buf, err_sz, "fork failed");
        return -1;
    }
    if (pid == 0) {
        close(sv[0]);
        if (dup2(sv[1], STDIN_FILENO) < 0 || dup2(sv[1], STDOUT_FILENO) < 0) {
            _exit(127);
        }
        int devnull = open("/dev/null", O_WRONLY);
        if (devnull >= 0) {
            dup2(devnull, STDERR_FILENO);
            close(devnull);
        }
        if (sv[1] > STDERR_FILENO) close(sv[1]);

        const char *argv_child[14];
        int ac = 0;
        argv_child[ac++] = "openssl";
        argv_child[ac++] = "s_client";
        argv_child[ac++] = "-quiet";
        argv_child[ac++] = "-connect";
        argv_child[ac++] = target;
        if (!is_ip_literal(url->host)) {
            argv_child[ac++] = "-servername";
            argv_child[ac++] = url->host;
            if (!insecure) {
                argv_child[ac++] = "-verify_hostname";
                argv_child[ac++] = url->host;
            }
        }
        if (!insecure) {
            argv_child[ac++] = "-verify_return_error";
        }
        argv_child[ac++] = NULL;
        execvp("openssl", (char *const *)argv_child);
        _exit(127);
    }

    close(sv[1]);
    conn->fd = sv[0];
    conn->helper_pid = pid;
    return 0;
#endif
}

int awchat_conn_write_all(AwConn *conn, const void *buf, size_t len, int timeout_ms) {
    const unsigned char *p = (const unsigned char *)buf;
    size_t sent = 0;
    while (sent < len) {
#ifdef AWCHAT_USE_OPENSSL
        if (conn->ssl) {
            int pr = poll_fd(conn->fd, POLLOUT, timeout_ms);
            if (pr <= 0) return -1;
            int n = SSL_write((SSL *)conn->ssl, p + sent, (int)(len - sent));
            if (n <= 0) {
                int err = SSL_get_error((SSL *)conn->ssl, n);
                if (err == SSL_ERROR_WANT_READ) {
                    if (poll_fd(conn->fd, POLLIN, timeout_ms) <= 0) return -1;
                    continue;
                }
                if (err == SSL_ERROR_WANT_WRITE) continue;
                return -1;
            }
            sent += (size_t)n;
            continue;
        }
#endif
        int pr = poll_fd(conn->fd, POLLOUT, timeout_ms);
        if (pr <= 0) return -1;
        ssize_t n = write(conn->fd, p + sent, len - sent);
        if (n < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        if (n == 0) return -1;
        sent += (size_t)n;
    }
    return 0;
}

ssize_t awchat_conn_read(AwConn *conn, void *buf, size_t cap, int timeout_ms) {
#ifdef AWCHAT_USE_OPENSSL
    if (conn->ssl) {
        for (;;) {
            if (SSL_pending((SSL *)conn->ssl) == 0) {
                int pr = poll_fd(conn->fd, POLLIN, timeout_ms);
                if (pr == 0) return -2;
                if (pr < 0) return -1;
            }
            int n = SSL_read((SSL *)conn->ssl, buf, (int)cap);
            if (n > 0) return (ssize_t)n;
            int err = SSL_get_error((SSL *)conn->ssl, n);
            if (err == SSL_ERROR_ZERO_RETURN) return 0;
            if (err == SSL_ERROR_WANT_READ) {
                if (poll_fd(conn->fd, POLLIN, timeout_ms) <= 0) return -2;
                continue;
            }
            if (err == SSL_ERROR_WANT_WRITE) {
                if (poll_fd(conn->fd, POLLOUT, timeout_ms) <= 0) return -2;
                continue;
            }
            return -1;
        }
    }
#endif
    for (;;) {
        int pr = poll_fd(conn->fd, POLLIN, timeout_ms);
        if (pr == 0) return -2;
        if (pr < 0) return -1;
        ssize_t n = read(conn->fd, buf, cap);
        if (n < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        return n;
    }
}

void awchat_conn_close(AwConn *conn) {
    if (!conn) return;
#ifdef AWCHAT_USE_OPENSSL
    if (conn->ssl) {
        SSL_shutdown((SSL *)conn->ssl);
        SSL_free((SSL *)conn->ssl);
        conn->ssl = NULL;
    }
    if (conn->ssl_ctx) {
        SSL_CTX_free((SSL_CTX *)conn->ssl_ctx);
        conn->ssl_ctx = NULL;
    }
#endif
    if (conn->fd >= 0) {
        close(conn->fd);
        conn->fd = -1;
    }
    if (conn->helper_pid > 0) {
        int st = 0;
        if (waitpid(conn->helper_pid, &st, WNOHANG) == 0) {
            kill(conn->helper_pid, SIGTERM);
            waitpid(conn->helper_pid, &st, 0);
        }
        conn->helper_pid = -1;
    }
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
    int insecure,
    AwHttpResp *out_resp,
    char *err_buf,
    size_t err_sz
) {
    memset(out_resp, 0, sizeof(*out_resp));
    AwConn conn;
    if (awchat_conn_open(&conn, url, timeout_ms, insecure, err_buf, err_sz) != 0) {
        return -1;
    }

    char full_route[600];
    snprintf(full_route, sizeof(full_route), "%s%s", url->base_path, route);
    size_t body_len = json_body ? strlen(json_body) : 0;

    char host_hdr[300];
    awchat_format_host_header(url, host_hdr, sizeof(host_hdr));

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
        "Host: %s\r\n"
        "%s"
        "Content-Type: application/json\r\n"
        "Content-Length: %zu\r\n"
        "Connection: close\r\n\r\n",
        method,
        full_route,
        host_hdr,
        auth_hdr,
        body_len
    );
    if (hlen <= 0 || (size_t)hlen >= sizeof(hdr)) {
        awchat_conn_close(&conn);
        set_err(err_buf, err_sz, "request header overflow");
        return -1;
    }

    if (awchat_conn_write_all(&conn, hdr, (size_t)hlen, timeout_ms) != 0 ||
        (body_len > 0 && awchat_conn_write_all(&conn, json_body, body_len, timeout_ms) != 0)) {
        awchat_conn_close(&conn);
        set_err(err_buf, err_sz, "tls/socket write failed");
        return -1;
    }

    size_t cap = 16384;
    size_t len = 0;
    char *raw = (char *)malloc(cap);
    if (!raw) {
        awchat_conn_close(&conn);
        set_err(err_buf, err_sz, "out of memory");
        return -1;
    }

    for (;;) {
        if (len + 4096 + 1 > cap) {
            if (cap >= AWCHAT_MAX_HTTP_BODY) break;
            size_t ncap = cap * 2;
            if (ncap > AWCHAT_MAX_HTTP_BODY) ncap = AWCHAT_MAX_HTTP_BODY;
            char *tmp = (char *)realloc(raw, ncap);
            if (!tmp) break;
            raw = tmp;
            cap = ncap;
        }
        ssize_t n = awchat_conn_read(&conn, raw + len, cap - len - 1, timeout_ms);
        if (n <= 0) break;
        len += (size_t)n;
    }
    awchat_conn_close(&conn);
    raw[len] = '\0';

    if (len == 0) {
        free(raw);
        set_err(err_buf, err_sz, url->is_tls ? "tls handshake or verify failed (try --insecure for self-signed)" : "empty response");
        return -1;
    }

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
