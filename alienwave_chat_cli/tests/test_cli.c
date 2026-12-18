#define _POSIX_C_SOURCE 200809L
#include "config.h"
#include "http_posix.h"
#include "json_util.h"
#include "ws_posix.h"

#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static void test_config_roundtrip(void) {
    char tmpl[] = "/tmp/awchat_test_XXXXXX";
    char *dir = mkdtemp(tmpl);
    assert(dir != NULL);

    char cfg_path[AWCHAT_MAX_PATH];
    char fake_bin[AWCHAT_MAX_PATH];
    snprintf(fake_bin, sizeof(fake_bin), "%s/awchat", dir);

    assert(awchat_resolve_config_path(fake_bin, NULL, cfg_path, sizeof(cfg_path)) == 0);
    /* If run under test runner /proc/self/exe overrides argv0; verify explicit override works too */
    char explicit_cfg[AWCHAT_MAX_PATH];
    snprintf(explicit_cfg, sizeof(explicit_cfg), "%s/config.yaml", dir);
    assert(awchat_resolve_config_path(fake_bin, explicit_cfg, cfg_path, sizeof(cfg_path)) == 0);
    assert(strcmp(cfg_path, explicit_cfg) == 0);

    AwConfig w;
    awchat_config_init(&w);
    snprintf(w.url, sizeof(w.url), "http://127.0.0.1:8080");
    snprintf(w.api_key, sizeof(w.api_key), "ak_test_12345");
    snprintf(w.default_target, sizeof(w.default_target), "uid_01");
    snprintf(w.format, sizeof(w.format), "plain");
    w.timeout_ms = 9000;
    w.tls_insecure = 1;
    assert(awchat_config_save(explicit_cfg, &w) == 0);

    AwConfig r;
    assert(awchat_config_load(explicit_cfg, &r) == 0);
    assert(strcmp(r.url, "http://127.0.0.1:8080") == 0);
    assert(strcmp(r.api_key, "ak_test_12345") == 0);
    assert(strcmp(r.default_target, "uid_01") == 0);
    assert(strcmp(r.format, "plain") == 0);
    assert(r.timeout_ms == 9000);
    assert(r.tls_insecure == 1);

    unlink(explicit_cfg);
    rmdir(dir);
}

static void test_url_parsing(void) {
    AwParsedUrl u;
    char err[128];
    char host_hdr[128];

    assert(awchat_parse_url("http://192.168.1.40:8080/sub/", &u, err, sizeof(err)) == 0);
    assert(strcmp(u.host, "192.168.1.40") == 0);
    assert(u.port == 8080);
    assert(u.is_tls == 0);
    assert(strcmp(u.base_path, "/sub") == 0);
    awchat_format_host_header(&u, host_hdr, sizeof(host_hdr));
    assert(strcmp(host_hdr, "192.168.1.40:8080") == 0);

    assert(awchat_parse_url("https://chat.example.com/api/", &u, err, sizeof(err)) == 0);
    assert(strcmp(u.host, "chat.example.com") == 0);
    assert(u.port == 443);
    assert(u.is_tls == 1);
    assert(strcmp(u.base_path, "/api") == 0);
    awchat_format_host_header(&u, host_hdr, sizeof(host_hdr));
    assert(strcmp(host_hdr, "chat.example.com") == 0);

    assert(awchat_parse_url("wss://[::1]:9000", &u, err, sizeof(err)) == 0);
    assert(strcmp(u.host, "::1") == 0);
    assert(u.port == 9000);
    assert(u.is_tls == 1);

    assert(awchat_parse_url("ftp://chat.example.com", &u, err, sizeof(err)) != 0);
}

static void test_json_helpers(void) {
    char esc[128];
    assert(awchat_json_escape("hi \"ai\"\nline2", esc, sizeof(esc)) == 0);
    assert(strcmp(esc, "hi \\\"ai\\\"\\nline2") == 0);

    const char *sample = "{\"type\":\"message\",\"seq\":42,\"from_username\":\"kaelen\",\"text\":\"hello\\nworld\"}";
    char out[64];
    long long seq = 0;
    assert(awchat_json_get_string(sample, "type", out, sizeof(out)) == 0);
    assert(strcmp(out, "message") == 0);
    assert(awchat_json_get_i64(sample, "seq", &seq) == 0);
    assert(seq == 42);
    assert(awchat_json_get_string(sample, "text", out, sizeof(out)) == 0);
    assert(strcmp(out, "hello\nworld") == 0);
}

static void test_ws_accept_rfc6455_vector(void) {
    char accept[64];
    /* RFC 6455 Section 1.3 official vector */
    assert(awchat_ws_compute_accept("dGhlIHNhbXBsZSBub25jZQ==", accept, sizeof(accept)) == 0);
    assert(strcmp(accept, "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=") == 0);
}

int main(void) {
    test_config_roundtrip();
    test_url_parsing();
    test_json_helpers();
    test_ws_accept_rfc6455_vector();
    printf("All CLI POSIX C unit tests passed.\n");
    return 0;
}
