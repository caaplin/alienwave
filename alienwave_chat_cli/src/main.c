#define _POSIX_C_SOURCE 200809L
#include "config.h"
#include "http_posix.h"
#include "json_util.h"
#include "ws_posix.h"

#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

enum {
    EXIT_OK = 0,
    EXIT_NET = 1,
    EXIT_CONFIG = 2,
    EXIT_HTTP = 3
};

static volatile sig_atomic_t stop_requested = 0;

static void handle_sigint(int sig) {
    (void)sig;
    stop_requested = 1;
}

static void print_usage(void) {
    printf(
        "awchat - Alienwave Chat POSIX C CLI (colocated config.yaml)\n"
        "Usage:\n"
        "  awchat [--config path] [--jsonl|--plain] [--insecure] <command> [args...]\n\n"
        "Commands:\n"
        "  config                               Show resolved config.yaml next to binary\n"
        "  auth --url <url> --key <key> [...]   Save colocated config.yaml (0600)\n"
        "  health                               Check backend /healthz\n"
        "  peers                                List accepted linked peers\n"
        "  requests                             List pending link requests\n"
        "  link <username>                      Send peer link request\n"
        "  accept <req_id> | deny <req_id>      Respond to pending link request\n"
        "  send [target] [msg...]               Send message (uses default_target or stdin)\n"
        "  recv                                 Drain queued offline messages and exit\n"
        "  wait [--timeout ms]                  Block for next incoming WS message\n"
        "  watch                                Stream live WS events (one line per event)\n"
    );
}

static int parse_url_or_die(const AwConfig *cfg, AwParsedUrl *out) {
    if (cfg->url[0] == '\0') {
        fprintf(stderr, "error: missing 'url' in config.yaml (run: awchat auth --url ... --key ...)\n");
        return EXIT_CONFIG;
    }
    char err[256];
    if (awchat_parse_url(cfg->url, out, err, sizeof(err)) != 0) {
        fprintf(stderr, "error: invalid url: %s\n", err);
        return EXIT_CONFIG;
    }
    return EXIT_OK;
}

static int require_key_or_die(const AwConfig *cfg) {
    if (cfg->api_key[0] == '\0') {
        fprintf(stderr, "error: missing 'api_key' in config.yaml (run: awchat auth --url ... --key ...)\n");
        return EXIT_CONFIG;
    }
    return EXIT_OK;
}

static int read_stdin_trimmed(char *buf, size_t cap) {
    size_t total = 0;
    while (total + 1 < cap) {
        ssize_t n = read(STDIN_FILENO, buf + total, cap - 1 - total);
        if (n <= 0) break;
        total += (size_t)n;
    }
    buf[total] = '\0';
    while (total > 0 && (buf[total - 1] == '\n' || buf[total - 1] == '\r' || buf[total - 1] == ' ')) {
        buf[--total] = '\0';
    }
    return total > 0 ? 0 : -1;
}

static void print_formatted_pending(const char *json_body, int plain_mode) {
    if (!plain_mode) {
        printf("%s\n", json_body);
        return;
    }
    const char *p = strstr(json_body, "\"messages\"");
    if (!p) {
        printf("%s\n", json_body);
        return;
    }
    p = strchr(p, '[');
    if (!p) return;
    int count = 0;
    const char *cur = p;
    while ((cur = strchr(cur, '{')) != NULL) {
        int depth = 0;
        int in_str = 0;
        const char *end = cur;
        while (*end) {
            if (*end == '"' && (end == cur || *(end - 1) != '\\')) in_str = !in_str;
            else if (!in_str) {
                if (*end == '{') depth++;
                else if (*end == '}' && --depth == 0) {
                    end++;
                    break;
                }
            }
            end++;
        }
        size_t obj_len = (size_t)(end - cur);
        char *obj = (char *)malloc(obj_len + 1);
        if (!obj) break;
        memcpy(obj, cur, obj_len);
        obj[obj_len] = '\0';

        char from_u[64], from_id[64], text[4096];
        long long seq = 0;
        awchat_json_get_i64(obj, "seq", &seq);
        awchat_json_get_string(obj, "from_username", from_u, sizeof(from_u));
        awchat_json_get_string(obj, "from_id", from_id, sizeof(from_id));
        awchat_json_get_string(obj, "text", text, sizeof(text));
        printf("#%lld @%s (%s): %s\n", seq, from_u[0] ? from_u : "?", from_id, text);
        count++;
        free(obj);
        cur = end;
    }
    if (count == 0) {
        printf("(no pending messages)\n");
    }
}

static void print_ws_event(const char *frame, int plain_mode) {
    if (!plain_mode) {
        printf("%s\n", frame);
        fflush(stdout);
        return;
    }
    char kind[32];
    awchat_json_get_string(frame, "type", kind, sizeof(kind));
    if (strcmp(kind, "message") == 0) {
        char from_u[64], from_id[64], text[4096];
        long long seq = 0;
        awchat_json_get_i64(frame, "seq", &seq);
        awchat_json_get_string(frame, "from_username", from_u, sizeof(from_u));
        awchat_json_get_string(frame, "from_id", from_id, sizeof(from_id));
        awchat_json_get_string(frame, "text", text, sizeof(text));
        printf("#%lld @%s (%s): %s\n", seq, from_u[0] ? from_u : "?", from_id, text);
    } else if (strcmp(kind, "link_request") == 0) {
        char req_id[64], from_u[64];
        awchat_json_get_string(frame, "req_id", req_id, sizeof(req_id));
        awchat_json_get_string(frame, "from_username", from_u, sizeof(from_u));
        printf("[link_request] @%s req_id=%s\n", from_u, req_id);
    } else {
        printf("%s\n", frame);
    }
    fflush(stdout);
}

static int run_http_cmd(
    const AwParsedUrl *url,
    const char *api_key,
    const char *method,
    const char *route,
    const char *body,
    int timeout_ms,
    int insecure,
    int plain_mode,
    int is_pending
) {
    AwHttpResp resp;
    char err[256];
    if (awchat_http_request(url, api_key, method, route, body, timeout_ms, insecure, &resp, err, sizeof(err)) != 0) {
        fprintf(stderr, "error: %s\n", err);
        return EXIT_NET;
    }
    int rc = (resp.status_code >= 200 && resp.status_code < 300) ? EXIT_OK : EXIT_HTTP;
    if (rc == EXIT_OK && is_pending) {
        print_formatted_pending(resp.body ? resp.body : "{}", plain_mode);
    } else {
        FILE *out = rc == EXIT_OK ? stdout : stderr;
        fprintf(out, "%s\n", resp.body ? resp.body : "");
    }
    awchat_http_resp_free(&resp);
    return rc;
}

int main(int argc, char **argv) {
    signal(SIGPIPE, SIG_IGN);

    const char *override_cfg = NULL;
    int force_plain = -1;
    int force_insecure = -1;
    int raw_cfg = 0;

    int i = 1;
    while (i < argc && argv[i][0] == '-') {
        if (strcmp(argv[i], "--config") == 0 && i + 1 < argc) {
            override_cfg = argv[++i];
        } else if (strcmp(argv[i], "--jsonl") == 0 || strcmp(argv[i], "--json") == 0) {
            force_plain = 0;
        } else if (strcmp(argv[i], "--plain") == 0) {
            force_plain = 1;
        } else if (strcmp(argv[i], "--insecure") == 0 || strcmp(argv[i], "-k") == 0) {
            force_insecure = 1;
        } else if (strcmp(argv[i], "--raw") == 0) {
            raw_cfg = 1;
        } else if (strcmp(argv[i], "-h") == 0 || strcmp(argv[i], "--help") == 0) {
            print_usage();
            return EXIT_OK;
        } else {
            fprintf(stderr, "unknown option: %s\n", argv[i]);
            return EXIT_CONFIG;
        }
        i++;
    }

    if (i >= argc) {
        print_usage();
        return EXIT_CONFIG;
    }

    char cfg_path[AWCHAT_MAX_PATH];
    if (awchat_resolve_config_path(argv[0], override_cfg, cfg_path, sizeof(cfg_path)) != 0) {
        fprintf(stderr, "error: failed to resolve config.yaml path\n");
        return EXIT_CONFIG;
    }

    const char *cmd = argv[i++];
    AwConfig cfg;
    int cfg_loaded = (awchat_config_load(cfg_path, &cfg) == 0);
    if (!cfg_loaded) awchat_config_init(&cfg);

    int plain_mode = (force_plain >= 0) ? force_plain : (strcmp(cfg.format, "plain") == 0);
    int insecure = (force_insecure >= 0) ? force_insecure : cfg.tls_insecure;

    if (strcmp(cmd, "config") == 0) {
        char masked[AWCHAT_MAX_KEY];
        if (raw_cfg || strlen(cfg.api_key) <= 10) {
            snprintf(masked, sizeof(masked), "%s", cfg.api_key);
        } else {
            snprintf(masked, sizeof(masked), "%.6s...%s", cfg.api_key, cfg.api_key + strlen(cfg.api_key) - 4);
        }
        printf("path: %s (%s)\nurl: %s\napi_key: %s\ndefault_target: %s\nformat: %s\ntimeout_ms: %d\ntls_insecure: %s\n",
               cfg_path, cfg_loaded ? "loaded" : "missing",
               cfg.url, masked, cfg.default_target, cfg.format, cfg.timeout_ms,
               cfg.tls_insecure ? "true" : "false");
        return cfg_loaded ? EXIT_OK : EXIT_CONFIG;
    }

    if (strcmp(cmd, "auth") == 0) {
        for (; i < argc; i++) {
            if (strcmp(argv[i], "--url") == 0 && i + 1 < argc) {
                snprintf(cfg.url, sizeof(cfg.url), "%s", argv[++i]);
            } else if (strcmp(argv[i], "--key") == 0 && i + 1 < argc) {
                snprintf(cfg.api_key, sizeof(cfg.api_key), "%s", argv[++i]);
            } else if (strcmp(argv[i], "--target") == 0 && i + 1 < argc) {
                snprintf(cfg.default_target, sizeof(cfg.default_target), "%s", argv[++i]);
            } else if (strcmp(argv[i], "--format") == 0 && i + 1 < argc) {
                snprintf(cfg.format, sizeof(cfg.format), "%s", argv[++i]);
            } else if (strcmp(argv[i], "--timeout") == 0 && i + 1 < argc) {
                cfg.timeout_ms = atoi(argv[++i]);
            } else if (strcmp(argv[i], "--insecure") == 0 || strcmp(argv[i], "-k") == 0) {
                cfg.tls_insecure = 1;
            }
        }
        if (force_insecure == 1) cfg.tls_insecure = 1;
        if (cfg.url[0] == '\0' || cfg.api_key[0] == '\0') {
            fprintf(stderr, "usage: awchat auth --url <http://host:port> --key <api_key> [--target <id>]\n");
            return EXIT_CONFIG;
        }
        if (awchat_config_save(cfg_path, &cfg) != 0) {
            fprintf(stderr, "error: failed to write %s\n", cfg_path);
            return EXIT_CONFIG;
        }
        printf("{\"ok\":true,\"config\":\"%s\"}\n", cfg_path);
        return EXIT_OK;
    }

    if (!cfg_loaded) {
        fprintf(stderr, "error: missing %s (run: awchat auth --url ... --key ...)\n", cfg_path);
        return EXIT_CONFIG;
    }

    AwParsedUrl url;
    int prc = parse_url_or_die(&cfg, &url);
    if (prc != EXIT_OK) return prc;

    if (strcmp(cmd, "health") == 0) {
        return run_http_cmd(&url, NULL, "GET", "/healthz", NULL, cfg.timeout_ms, insecure, 0, 0);
    }

    int krc = require_key_or_die(&cfg);
    if (krc != EXIT_OK) return krc;

    if (strcmp(cmd, "peers") == 0) {
        return run_http_cmd(&url, cfg.api_key, "GET", "/api/contacts", NULL, cfg.timeout_ms, insecure, 0, 0);
    }
    if (strcmp(cmd, "requests") == 0) {
        return run_http_cmd(&url, cfg.api_key, "GET", "/api/link/pending", NULL, cfg.timeout_ms, insecure, 0, 0);
    }
    if (strcmp(cmd, "recv") == 0) {
        return run_http_cmd(&url, cfg.api_key, "GET", "/api/messages/pending", NULL, cfg.timeout_ms, insecure, plain_mode, 1);
    }

    if (strcmp(cmd, "link") == 0) {
        if (i >= argc) {
            fprintf(stderr, "usage: awchat link <username>\n");
            return EXIT_CONFIG;
        }
        char esc_u[256], body[384];
        if (awchat_json_escape(argv[i], esc_u, sizeof(esc_u)) != 0) return EXIT_CONFIG;
        snprintf(body, sizeof(body), "{\"username\":\"%s\"}", esc_u);
        return run_http_cmd(&url, cfg.api_key, "POST", "/api/link/request", body, cfg.timeout_ms, insecure, 0, 0);
    }

    if (strcmp(cmd, "accept") == 0 || strcmp(cmd, "deny") == 0) {
        if (i >= argc) {
            fprintf(stderr, "usage: awchat %s <req_id>\n", cmd);
            return EXIT_CONFIG;
        }
        char esc_r[256], body[384];
        if (awchat_json_escape(argv[i], esc_r, sizeof(esc_r)) != 0) return EXIT_CONFIG;
        snprintf(body, sizeof(body), "{\"req_id\":\"%s\",\"decision\":\"%s\"}", esc_r, cmd);
        return run_http_cmd(&url, cfg.api_key, "POST", "/api/link/respond", body, cfg.timeout_ms, insecure, 0, 0);
    }

    if (strcmp(cmd, "send") == 0) {
        int rem = argc - i;
        char target[AWCHAT_MAX_TARGET];
        char text_buf[32768];
        target[0] = '\0';
        text_buf[0] = '\0';

        if (rem == 0) {
            if (cfg.default_target[0] == '\0' || read_stdin_trimmed(text_buf, sizeof(text_buf)) != 0) {
                fprintf(stderr, "usage: awchat send <target_id|username> <message>\n");
                return EXIT_CONFIG;
            }
            snprintf(target, sizeof(target), "%s", cfg.default_target);
        } else if (rem == 1) {
            if (cfg.default_target[0] != '\0') {
                snprintf(target, sizeof(target), "%s", cfg.default_target);
                snprintf(text_buf, sizeof(text_buf), "%s", argv[i]);
            } else {
                snprintf(target, sizeof(target), "%s", argv[i]);
                if (read_stdin_trimmed(text_buf, sizeof(text_buf)) != 0) {
                    fprintf(stderr, "error: empty message (pass text arg or pipe stdin)\n");
                    return EXIT_CONFIG;
                }
            }
        } else {
            snprintf(target, sizeof(target), "%s", argv[i]);
            size_t pos = 0;
            for (int a = i + 1; a < argc; a++) {
                int n = snprintf(text_buf + pos, sizeof(text_buf) - pos, "%s%s", (a > i + 1) ? " " : "", argv[a]);
                if (n < 0 || (size_t)n >= sizeof(text_buf) - pos) break;
                pos += (size_t)n;
            }
        }

        char esc_t[384];
        char *esc_msg = (char *)malloc(sizeof(text_buf) * 2);
        char *body = (char *)malloc(sizeof(text_buf) * 2 + 512);
        if (!esc_msg || !body) {
            free(esc_msg);
            free(body);
            return EXIT_NET;
        }
        awchat_json_escape(target, esc_t, sizeof(esc_t));
        awchat_json_escape(text_buf, esc_msg, sizeof(text_buf) * 2);
        snprintf(body, sizeof(text_buf) * 2 + 512,
                 "{\"target_id\":\"%s\",\"message_content\":\"%s\"}", esc_t, esc_msg);
        int rc = run_http_cmd(&url, cfg.api_key, "POST", "/api/message", body, cfg.timeout_ms, insecure, 0, 0);
        free(esc_msg);
        free(body);
        return rc;
    }

    if (strcmp(cmd, "wait") == 0 || strcmp(cmd, "watch") == 0) {
        int wait_mode = (strcmp(cmd, "wait") == 0);
        int wait_ms = cfg.timeout_ms;
        for (; i < argc; i++) {
            if (strcmp(argv[i], "--timeout") == 0 && i + 1 < argc) {
                wait_ms = atoi(argv[++i]);
            }
        }

        signal(SIGINT, handle_sigint);
        AwWsClient ws;
        char err[256];
        if (awchat_ws_connect(&ws, &url, cfg.api_key, cfg.timeout_ms, insecure, err, sizeof(err)) != 0) {
            fprintf(stderr, "error: ws connect: %s\n", err);
            return EXIT_NET;
        }

        char frame[65536];
        int exit_code = EXIT_OK;
        while (!stop_requested) {
            int poll_ms = wait_mode ? (wait_ms > 0 ? wait_ms : 15000) : 10000;
            int r = awchat_ws_recv_text(&ws, frame, sizeof(frame), poll_ms);
            if (r == 0) {
                char kind[32];
                awchat_json_get_string(frame, "type", kind, sizeof(kind));
                if (wait_mode) {
                    if (strcmp(kind, "message") == 0) {
                        print_ws_event(frame, plain_mode);
                        exit_code = EXIT_OK;
                        break;
                    }
                    continue;
                }
                print_ws_event(frame, plain_mode);
            } else if (r == 2) {
                if (wait_mode) {
                    fprintf(stderr, "error: wait timed out\n");
                    exit_code = EXIT_NET;
                    break;
                }
                if (awchat_ws_send_ping(&ws, cfg.timeout_ms) != 0) {
                    exit_code = EXIT_NET;
                    break;
                }
            } else {
                if (!wait_mode && !stop_requested) exit_code = EXIT_NET;
                break;
            }
        }
        awchat_ws_close(&ws);
        return exit_code;
    }

    fprintf(stderr, "unknown command: %s\n", cmd);
    print_usage();
    return EXIT_CONFIG;
}
