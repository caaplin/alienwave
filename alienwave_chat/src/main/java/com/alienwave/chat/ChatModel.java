package com.alienwave.chat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Locale;

/**
 * Pure Java models and protocol helpers (endpoint normalization, RFC 6455 accept, timestamps).
 */
public final class ChatModel {

    public static final class Endpoint {
        public final String scheme;
        public final String host;
        public final int port;
        public final boolean tls;
        public final String basePath;

        public Endpoint(String scheme, String host, int port, boolean tls, String basePath) {
            this.scheme = scheme;
            this.host = host;
            this.port = port;
            this.tls = tls;
            this.basePath = basePath;
        }

        public String httpBaseUrl() {
            String httpScheme = tls ? "https" : "http";
            return formatBase(httpScheme);
        }

        public String wsHostHeader() {
            boolean def = (!tls && port == 80) || (tls && port == 443);
            boolean v6 = host.indexOf(':') >= 0;
            String h = v6 ? ("[" + host + "]") : host;
            return def ? h : (h + ":" + port);
        }

        public String wsPath() {
            return basePath + "/ws";
        }

        private String formatBase(String targetScheme) {
            boolean def = (!tls && port == 80) || (tls && port == 443);
            boolean v6 = host.indexOf(':') >= 0;
            String h = v6 ? ("[" + host + "]") : host;
            return targetScheme + "://" + h + (def ? "" : (":" + port)) + basePath;
        }
    }

    public static final class Peer {
        public final String userId;
        public final String username;
        public final boolean online;
        public final int unread;
        public final String lastText;
        public final long lastTs;

        public Peer(String userId, String username, boolean online, int unread, String lastText, long lastTs) {
            this.userId = userId;
            this.username = username;
            this.online = online;
            this.unread = unread;
            this.lastText = lastText == null ? "" : lastText;
            this.lastTs = lastTs;
        }
    }

    public static final class LinkReq {
        public final String reqId;
        public final String fromId;
        public final String fromUsername;
        public final String toId;
        public final String toUsername;
        public final String status;

        public LinkReq(String reqId, String fromId, String fromUsername,
                       String toId, String toUsername, String status) {
            this.reqId = reqId;
            this.fromId = fromId;
            this.fromUsername = fromUsername;
            this.toId = toId;
            this.toUsername = toUsername;
            this.status = status;
        }
    }

    public static final class ChatMsg {
        public final long seq;
        public final String peerId;
        public final boolean outgoing;
        public final String text;
        public final long tsSec;

        public ChatMsg(long seq, String peerId, boolean outgoing, String text, long tsSec) {
            this.seq = seq;
            this.peerId = peerId;
            this.outgoing = outgoing;
            this.text = text == null ? "" : text;
            this.tsSec = tsSec;
        }
    }

    private ChatModel() {
    }

    public static Endpoint parseEndpoint(String rawUrl) {
        if (rawUrl == null) {
            throw new IllegalArgumentException("Missing server URL");
        }
        String trimmed = rawUrl.trim();
        int idx = trimmed.indexOf("://");
        if (idx <= 0) {
            throw new IllegalArgumentException("URL must start with https://, http://, wss://, or ws://");
        }
        String scheme = trimmed.substring(0, idx).toLowerCase(Locale.US);
        boolean tls;
        if ("https".equals(scheme) || "wss".equals(scheme)) {
            tls = true;
        } else if ("http".equals(scheme) || "ws".equals(scheme)) {
            tls = false;
        } else {
            throw new IllegalArgumentException("Unsupported URL scheme: " + scheme);
        }

        String rest = trimmed.substring(idx + 3);
        int slash = rest.indexOf('/');
        String auth = slash >= 0 ? rest.substring(0, slash) : rest;
        String path = slash >= 0 ? rest.substring(slash) : "";
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        if (auth.isEmpty()) {
            throw new IllegalArgumentException("Missing host in URL");
        }

        String host;
        int port = tls ? 443 : 80;
        if (auth.startsWith("[")) {
            int rb = auth.indexOf(']');
            if (rb < 0) {
                throw new IllegalArgumentException("Invalid IPv6 host");
            }
            host = auth.substring(1, rb);
            if (rb + 1 < auth.length() && auth.charAt(rb + 1) == ':') {
                port = parsePort(auth.substring(rb + 2));
            }
        } else {
            int colon = auth.lastIndexOf(':');
            if (colon >= 0) {
                host = auth.substring(0, colon);
                port = parsePort(auth.substring(colon + 1));
            } else {
                host = auth;
            }
        }
        if (host.isEmpty()) {
            throw new IllegalArgumentException("Empty host in URL");
        }
        return new Endpoint(scheme, host, port, tls, path);
    }

    private static int parsePort(String s) {
        try {
            int p = Integer.parseInt(s.trim());
            if (p <= 0 || p > 65535) {
                throw new IllegalArgumentException("Port out of range");
            }
            return p;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid port: " + s);
        }
    }

    public static String computeWsAccept(String clientKey) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            String combined = clientKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
            byte[] digest = sha1.digest(combined.getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String initialsBadge(String username) {
        if (username == null || username.trim().isEmpty()) {
            return "??";
        }
        String u = username.trim().toUpperCase(Locale.US);
        if (u.length() >= 2) {
            return u.substring(0, 2);
        }
        return u;
    }
}
