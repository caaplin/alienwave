FROM rust:1.83-alpine AS builder
RUN apk add --no-cache musl-dev
WORKDIR /app
COPY Cargo.toml ./
COPY src ./src
RUN cargo build --release && strip /app/target/release/alienwave-chat-backend

FROM alpine:3.20
RUN adduser -D -H app && mkdir -p /data && chown app:app /data
COPY --from=builder /app/target/release/alienwave-chat-backend /usr/local/bin/alienwave-chat-backend
USER app
VOLUME /data
ENV BIND_ADDR=0.0.0.0:8080
ENV DB_PATH=/data/chat.db
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=3s --start-period=5s --retries=3 CMD wget -qO- http://127.0.0.1:8080/healthz || exit 1
ENTRYPOINT ["alienwave-chat-backend"]
