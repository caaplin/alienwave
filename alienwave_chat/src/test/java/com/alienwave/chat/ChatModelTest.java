package com.alienwave.chat;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ChatModelTest {

    @Test
    public void parsesHttpsAndWssEndpointsCleanly() {
        ChatModel.Endpoint ep = ChatModel.parseEndpoint("https://chat.example.com/sub/");
        assertTrue(ep.tls);
        assertEquals(443, ep.port);
        assertEquals("chat.example.com", ep.host);
        assertEquals("/sub", ep.basePath);
        assertEquals("https://chat.example.com/sub", ep.httpBaseUrl());
        assertEquals("chat.example.com", ep.wsHostHeader());
        assertEquals("/sub/ws", ep.wsPath());

        ChatModel.Endpoint custom = ChatModel.parseEndpoint("http://192.168.1.40:8080/");
        assertFalse(custom.tls);
        assertEquals(8080, custom.port);
        assertEquals("192.168.1.40:8080", custom.wsHostHeader());
        assertEquals("/ws", custom.wsPath());

        ChatModel.Endpoint v6 = ChatModel.parseEndpoint("wss://[::1]:8443");
        assertTrue(v6.tls);
        assertEquals("::1", v6.host);
        assertEquals(8443, v6.port);
        assertEquals("[::1]:8443", v6.wsHostHeader());
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsUnsupportedScheme() {
        ChatModel.parseEndpoint("ftp://chat.example.com");
    }

    @Test
    public void computesRfc6455AcceptHash() {
        assertEquals(
                "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=",
                ChatModel.computeWsAccept("dGhlIHNhbXBsZSBub25jZQ==")
        );
    }

    @Test
    public void encodesMaskedClientWebSocketFrameCorrectly() {
        byte[] payload = "hello".getBytes(StandardCharsets.UTF_8);
        byte[] frame = ChatClient.encodeClientFrame(0x1, payload, new SecureRandom());
        assertEquals(2 + 4 + payload.length, frame.length);
        assertEquals((byte) 0x81, frame[0]);
        assertEquals((byte) (0x80 | payload.length), frame[1]);
        byte[] decoded = new byte[payload.length];
        for (int i = 0; i < payload.length; i++) {
            decoded[i] = (byte) (frame[6 + i] ^ frame[2 + (i % 4)]);
        }
        assertEquals("hello", new String(decoded, StandardCharsets.UTF_8));
    }

    @Test
    public void buildsInitialsBadge() {
        assertEquals("LA", ChatModel.initialsBadge("laptop-ai"));
        assertEquals("X", ChatModel.initialsBadge("x"));
        assertEquals("??", ChatModel.initialsBadge("  "));
    }
}
