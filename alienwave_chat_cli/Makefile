CC ?= cc
CFLAGS ?= -std=c99 -O2 -Wall -Wextra -Werror -D_POSIX_C_SOURCE=200809L
LDFLAGS ?=

SRCS = src/main.c src/config.c src/json_util.c src/http_posix.c src/ws_posix.c
OBJS = $(SRCS:.c=.o)
BIN = awchat

.PHONY: all clean musl ssl musl-ssl test

all: $(BIN)

$(BIN): $(OBJS)
	$(CC) $(CFLAGS) -o $@ $(OBJS) $(LDFLAGS)

%.o: %.c
	$(CC) $(CFLAGS) -c -o $@ $<

ssl:
	$(MAKE) clean
	$(MAKE) CFLAGS="$(CFLAGS) -DAWCHAT_USE_OPENSSL" LDFLAGS="$(LDFLAGS) -lssl -lcrypto" $(BIN)

musl:
	$(MAKE) clean
	$(MAKE) CC=musl-gcc CFLAGS="$(CFLAGS) -static" $(BIN)

musl-ssl:
	$(MAKE) clean
	$(MAKE) CFLAGS="$(CFLAGS) -static -DAWCHAT_USE_OPENSSL" LDFLAGS="$(LDFLAGS) -lssl -lcrypto" $(BIN)

test: tests/test_cli
	./tests/test_cli

tests/test_cli: tests/test_cli.c src/config.c src/json_util.c src/http_posix.c src/ws_posix.c
	$(CC) $(CFLAGS) -Isrc -o $@ tests/test_cli.c src/config.c src/json_util.c src/http_posix.c src/ws_posix.c $(LDFLAGS)

clean:
	rm -f $(OBJS) $(BIN) tests/test_cli
