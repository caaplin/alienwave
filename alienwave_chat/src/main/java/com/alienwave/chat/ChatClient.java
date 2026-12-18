package com.alienwave.chat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Dependency-less HTTP/HTTPS REST client and RFC 6455 WS/WSS client using Android SDK sockets.
 */
public final class ChatClient {

    public static final class HttpResult {
        public final int code;
        public final String body;

        public HttpResult(int code, String body) {
            this.code = code;
            this.body = body;
        }

        public boolean isOk() {
            return code >= 200 && code < 300;
        }
    }

    public static final class AccountResult {
        public final String userId;
        public final String username;
        public final String apiKey;

        public AccountResult(String userId, String username, String apiKey) {
            this.userId = userId;
            this.username = username;
            this.apiKey = apiKey;
        }
    }

    public static final class WsSession {
        private final Socket socket;
        private final BufferedInputStream in;
        private final OutputStream out;
        private final SecureRandom rng = new SecureRandom();
        private volatile boolean closed = false;

        private WsSession(Socket socket, BufferedInputStream in, OutputStream out) {
            this.socket = socket;
            this.in = in;
            this.out = out;
        }

        public synchronized void sendText(String text) throws IOException {
            sendFrame(0x1, text.getBytes(StandardCharsets.UTF_8));
        }

        public synchronized void sendPing() throws IOException {
            sendFrame(0x9, new byte[]{'a', 'w'});
        }

        public synchronized void sendFrame(int opcode, byte[] payload) throws IOException {
            if (closed) {
                throw new IOException("WebSocket closed");
            }
            byte[] encoded = encodeClientFrame(opcode, payload, rng);
            out.write(encoded);
            out.flush();
        }

        public String readTextFrame() throws IOException {
            while (!closed) {
                int b0 = in.read();
                if (b0 < 0) {
                    close();
                    return null;
                }
                int b1 = in.read();
                if (b1 < 0) {
                    close();
                    return null;
                }
                int opcode = b0 & 0x0F;
                boolean masked = (b1 & 0x80) != 0;
                long len = b1 & 0x7F;
                if (len == 126) {
                    int h = readByteOrFail();
                    int l = readByteOrFail();
                    len = ((h & 0xFFL) << 8) | (l & 0xFFL);
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) {
                        len = (len << 8) | (readByteOrFail() & 0xFFL);
                    }
                }
                if (len < 0 || len > 1048576L) {
                    throw new IOException("WS frame too large: " + len);
                }
                byte[] mask = new byte[4];
                if (masked) {
                    readExact(mask, 0, 4);
                }
                byte[] data = new byte[(int) len];
                if (len > 0) {
                    readExact(data, 0, (int) len);
                }
                if (masked) {
                    for (int i = 0; i < data.length; i++) {
                        data[i] = (byte) (data[i] ^ mask[i % 4]);
                    }
                }
                if (opcode == 0x8) {
                    close();
                    return null;
                }
                if (opcode == 0x9) {
                    sendFrame(0xA, data);
                    continue;
                }
                if (opcode == 0xA) {
                    continue;
                }
                if (opcode == 0x1 || opcode == 0x0) {
                    return new String(data, StandardCharsets.UTF_8);
                }
            }
            return null;
        }

        private int readByteOrFail() throws IOException {
            int b = in.read();
            if (b < 0) {
                throw new IOException("Unexpected EOF in WS frame");
            }
            return b;
        }

        private void readExact(byte[] buf, int off, int len) throws IOException {
            int got = 0;
            while (got < len) {
                int r = in.read(buf, off + got, len - got);
                if (r < 0) {
                    throw new IOException("Unexpected EOF in WS payload");
                }
                got += r;
            }
        }

        public void close() {
            closed = true;
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private ChatClient() {
    }

    public static byte[] encodeClientFrame(int opcode, byte[] payload, SecureRandom rng) {
        int len = payload == null ? 0 : payload.length;
        ByteArrayOutputStream bos = new ByteArrayOutputStream(len + 14);
        bos.write(0x80 | (opcode & 0x0F));
        if (len < 126) {
            bos.write(0x80 | len);
        } else if (len <= 65535) {
            bos.write(0x80 | 126);
            bos.write((len >> 8) & 0xFF);
            bos.write(len & 0xFF);
        } else {
            bos.write(0x80 | 127);
            long l = len;
            for (int i = 7; i >= 0; i--) {
                bos.write((int) ((l >> (8 * i)) & 0xFFL));
            }
        }
        byte[] mask = new byte[4];
        rng.nextBytes(mask);
        bos.write(mask, 0, 4);
        for (int i = 0; i < len; i++) {
            bos.write(payload[i] ^ mask[i % 4]);
        }
        return bos.toByteArray();
    }

    public static HttpResult request(String baseUrl, String apiKey, String method,
                                     String route, String jsonBody) throws IOException {
        ChatModel.Endpoint ep = ChatModel.parseEndpoint(baseUrl);
        URL url = new URL(ep.httpBaseUrl() + route);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestMethod(method);
        conn.setRequestProperty("Accept", "application/json");
        if (apiKey != null && !apiKey.trim().isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
        }
        if (jsonBody != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
        }
        int code = conn.getResponseCode();
        InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String body = readStream(stream);
        conn.disconnect();
        return new HttpResult(code, body);
    }

    public static AccountResult registerAccount(String baseUrl, String username, String masterPassword)
            throws Exception {
        JSONObject payload = new JSONObject();
        payload.put("username", username);
        payload.put("master_password", masterPassword);
        HttpResult res = request(baseUrl, null, "POST", "/api/new_account", payload.toString());
        JSONObject obj = safeJson(res.body);
        if (!res.isOk()) {
            throw new IOException(obj.optString("error", "HTTP " + res.code));
        }
        return new AccountResult(
                obj.getString("user_id"),
                obj.getString("username"),
                obj.getString("api_key")
        );
    }

    public static List<ChatModel.Peer> fetchContacts(String baseUrl, String apiKey) throws Exception {
        HttpResult res = request(baseUrl, apiKey, "GET", "/api/contacts", null);
        JSONObject obj = safeJson(res.body);
        if (!res.isOk()) {
            throw new IOException(obj.optString("error", "HTTP " + res.code));
        }
        List<ChatModel.Peer> out = new ArrayList<>();
        JSONArray arr = obj.optJSONArray("contacts");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject p = arr.getJSONObject(i);
                out.add(new ChatModel.Peer(
                        p.optString("user_id"),
                        p.optString("username"),
                        p.optBoolean("online", false),
                        0, "", 0L
                ));
            }
        }
        return out;
    }

    public static List<ChatModel.LinkReq> fetchPendingLinks(String baseUrl, String apiKey) throws Exception {
        HttpResult res = request(baseUrl, apiKey, "GET", "/api/link/pending", null);
        JSONObject obj = safeJson(res.body);
        if (!res.isOk()) {
            throw new IOException(obj.optString("error", "HTTP " + res.code));
        }
        List<ChatModel.LinkReq> out = new ArrayList<>();
        JSONArray arr = obj.optJSONArray("requests");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject r = arr.getJSONObject(i);
                out.add(new ChatModel.LinkReq(
                        r.optString("req_id"),
                        r.optString("from_id"),
                        r.optString("from_username"),
                        r.optString("to_id"),
                        r.optString("to_username"),
                        r.optString("status")
                ));
            }
        }
        return out;
    }

    public static JSONObject requestLink(String baseUrl, String apiKey, String targetUsername) throws Exception {
        JSONObject body = new JSONObject();
        body.put("username", targetUsername);
        HttpResult res = request(baseUrl, apiKey, "POST", "/api/link/request", body.toString());
        JSONObject obj = safeJson(res.body);
        if (!res.isOk()) {
            throw new IOException(obj.optString("error", "HTTP " + res.code));
        }
        return obj;
    }

    public static JSONObject respondLink(String baseUrl, String apiKey, String reqId, boolean accept) throws Exception {
        JSONObject body = new JSONObject();
        body.put("req_id", reqId);
        body.put("decision", accept ? "accept" : "deny");
        HttpResult res = request(baseUrl, apiKey, "POST", "/api/link/respond", body.toString());
        JSONObject obj = safeJson(res.body);
        if (!res.isOk()) {
            throw new IOException(obj.optString("error", "HTTP " + res.code));
        }
        return obj;
    }

    public static long sendMessage(String baseUrl, String apiKey, String targetId, String text) throws Exception {
        JSONObject body = new JSONObject();
        body.put("target_id", targetId);
        body.put("message_content", text);
        HttpResult res = request(baseUrl, apiKey, "POST", "/api/message", body.toString());
        JSONObject obj = safeJson(res.body);
        if (!res.isOk()) {
            throw new IOException(obj.optString("error", "HTTP " + res.code));
        }
        return obj.optLong("seq", System.currentTimeMillis() / 1000L);
    }

    public static List<JSONObject> drainPending(String baseUrl, String apiKey) throws Exception {
        HttpResult res = request(baseUrl, apiKey, "GET", "/api/messages/pending", null);
        JSONObject obj = safeJson(res.body);
        if (!res.isOk()) {
            throw new IOException(obj.optString("error", "HTTP " + res.code));
        }
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = obj.optJSONArray("messages");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                out.add(arr.getJSONObject(i));
            }
        }
        return out;
    }

    public static WsSession openWebSocket(String baseUrl, String apiKey) throws IOException {
        ChatModel.Endpoint ep = ChatModel.parseEndpoint(baseUrl);
        Socket sock;
        if (ep.tls) {
            Socket plain = new Socket();
            plain.connect(new InetSocketAddress(ep.host, ep.port), 10000);
            SSLSocketFactory sf = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket ssl = (SSLSocket) sf.createSocket(plain, ep.host, ep.port, true);
            if (!isIpLiteral(ep.host)) {
                SSLParameters params = ssl.getSSLParameters();
                if (params != null) {
                    params.setServerNames(Collections.singletonList(new SNIHostName(ep.host)));
                    ssl.setSSLParameters(params);
                }
            }
            ssl.setSoTimeout(35000);
            ssl.startHandshake();
            HostnameVerifier hv = HttpsURLConnection.getDefaultHostnameVerifier();
            if (!isIpLiteral(ep.host) && !hv.verify(ep.host, ssl.getSession())) {
                ssl.close();
                throw new IOException("TLS hostname verification failed: " + ep.host);
            }
            sock = ssl;
        } else {
            sock = new Socket();
            sock.connect(new InetSocketAddress(ep.host, ep.port), 10000);
            sock.setSoTimeout(35000);
        }

        byte[] nonce = new byte[16];
        new SecureRandom().nextBytes(nonce);
        String clientKey = Base64.getEncoder().encodeToString(nonce);
        String expectedAccept = ChatModel.computeWsAccept(clientKey);

        OutputStream out = sock.getOutputStream();
        String req = "GET " + ep.wsPath() + " HTTP/1.1\r\n"
                + "Host: " + ep.wsHostHeader() + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Authorization: Bearer " + apiKey.trim() + "\r\n"
                + "Sec-WebSocket-Key: " + clientKey + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n\r\n";
        out.write(req.getBytes(StandardCharsets.US_ASCII));
        out.flush();

        BufferedInputStream in = new BufferedInputStream(sock.getInputStream(), 16384);
        String headers = readHttpHeaders(in);
        if (!headers.contains(" 101 ")) {
            sock.close();
            throw new IOException("WebSocket upgrade rejected");
        }
        String srvAccept = extractHeader(headers, "Sec-WebSocket-Accept");
        if (srvAccept == null || !srvAccept.equals(expectedAccept)) {
            sock.close();
            throw new IOException("Invalid Sec-WebSocket-Accept");
        }
        return new WsSession(sock, in, out);
    }

    private static boolean isIpLiteral(String host) {
        if (host.indexOf(':') >= 0) {
            return true;
        }
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            if (!Character.isDigit(c) && c != '.') {
                return false;
            }
        }
        return true;
    }

    private static String readHttpHeaders(BufferedInputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(1024);
        int state = 0;
        while (bos.size() < 16384) {
            int b = in.read();
            if (b < 0) {
                throw new IOException("EOF during WS handshake");
            }
            bos.write(b);
            if (state == 0 && b == '\r') state = 1;
            else if (state == 1 && b == '\n') state = 2;
            else if (state == 2 && b == '\r') state = 3;
            else if (state == 3 && b == '\n') break;
            else state = (b == '\r') ? 1 : 0;
        }
        return new String(bos.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static String extractHeader(String headers, String name) {
        String lowerName = name.toLowerCase(Locale.US) + ":";
        String[] lines = headers.split("\r\n");
        for (String line : lines) {
            if (line.toLowerCase(Locale.US).startsWith(lowerName)) {
                return line.substring(lowerName.length()).trim();
            }
        }
        return null;
    }

    private static String readStream(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int r;
        while ((r = in.read(buf)) != -1) {
            bos.write(buf, 0, r);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static JSONObject safeJson(String raw) {
        try {
            if (raw != null && !raw.trim().isEmpty()) {
                return new JSONObject(raw);
            }
        } catch (Exception ignored) {
        }
        return new JSONObject();
    }
}
