package io.aevumpay.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class LlmIntentParserTest {

    final ObjectMapper json = new ObjectMapper();

    HttpServer server(int status, String body, AtomicReference<String> auth) throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/v1/chat/completions", ex -> {
            auth.set(ex.getRequestHeaders().getFirst("Authorization"));
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(status, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        s.start();
        return s;
    }

    AgentProperties props(String key, int port) {
        AgentProperties p = new AgentProperties();
        p.setAiApiKey(key);
        p.setAiBaseUrl("http://127.0.0.1:" + port + "/v1/");
        p.setAiModel("test-model");
        p.setAiTimeoutMs(3000);
        return p;
    }

    @Test
    void noKey_skipsLlm() {
        var r = new LlmIntentParser(props("", 1), json).parse("pay Acme", List.of("Acme"));
        assertNull(r.intent());
        assertEquals("AI_API_KEY not set", r.error());
    }

    @Test
    void llmJson_isParsed() throws Exception {
        String content = "{\"merchant\":\"Acme\",\"maxAmount\":50,\"invoiceId\":null,\"orderId\":null,\"note\":\"ok\"}";
        String body = json.writeValueAsString(java.util.Map.of("choices", List.of(java.util.Map.of("message", java.util.Map.of("content", content)))));
        AtomicReference<String> auth = new AtomicReference<>();
        HttpServer s = server(200, body, auth);
        try {
            var r = new LlmIntentParser(props("sk-test", s.getAddress().getPort()), json).parse("帮我付掉 Acme 50 以内的发票", List.of("Acme"));
            assertNotNull(r.intent());
            assertEquals("Acme", r.intent().merchant());
            assertEquals(0, new BigDecimal("50").compareTo(r.intent().maxAmount()));
            assertEquals("llm:test-model", r.intent().parser());
            assertEquals("Bearer sk-test", auth.get());
        } finally {
            s.stop(0);
        }
    }

    @Test
    void llmError_returnsNull_soServiceFallsBack() throws Exception {
        HttpServer s = server(500, "{}", new AtomicReference<>());
        try {
            var r = new LlmIntentParser(props("sk-test", s.getAddress().getPort()), json).parse("pay Acme up to 5", List.of("Acme"));
            assertNull(r.intent());
            assertTrue(r.error().contains("500"));
        } finally {
            s.stop(0);
        }
    }

    @Test
    void fencedJson_isAccepted() throws Exception {
        Intent i = LlmIntentParser.fromJson(json, "```json\n{\"merchant\":null,\"maxAmount\":\"20\",\"invoiceId\":7}\n```", "llm:x");
        assertEquals(7L, i.invoiceId());
        assertEquals(0, new BigDecimal("20").compareTo(i.maxAmount()));
    }
}
