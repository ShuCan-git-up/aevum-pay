package io.aevumpay.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * OpenAI-compatible chat completions (DeepSeek, DashScope compatible-mode, OpenAI...).
 * Returns null on any failure so the caller can fall back to rules. Never logs the key or the request.
 */
@Component
public class LlmIntentParser {

    static final String SYSTEM = """
            You turn a payment instruction (English or Chinese) into JSON for a crypto invoice-paying agent.
            Output ONLY a JSON object with keys:
              "merchant": merchant name or 0x address as the user referred to it, or null,
              "maxAmount": number in tUSD8 the user allows at most (e.g. "50 以内" -> 50, "up to 20" -> 20), or null,
              "invoiceId": integer invoice id if the user named one (e.g. "#7", "发票 7"), or null,
              "orderId": merchant order id if named (e.g. "ORDER-2041"), or null,
              "note": one short sentence on how you read it.
            If a known merchant name matches what the user wrote (even loosely, any language), return that exact known name.
            Never invent ids or amounts.""";

    private final AgentProperties props;
    private final ObjectMapper json;
    private final HttpClient http;

    public LlmIntentParser(AgentProperties props, ObjectMapper json) {
        this.props = props;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    }

    public record Result(Intent intent, String error) {}

    public Result parse(String instruction, Collection<String> knownMerchants) {
        if (!props.aiConfigured()) {
            return new Result(null, "AI_API_KEY not set");
        }
        try {
            String user = "Known merchants: " + json.writeValueAsString(knownMerchants) + "\nInstruction: " + instruction;
            Map<String, Object> body = Map.of(
                    "model", props.getAiModel(),
                    "temperature", 0,
                    "response_format", Map.of("type", "json_object"),
                    "messages", List.of(Map.of("role", "system", "content", SYSTEM), Map.of("role", "user", "content", user)));
            String base = props.getAiBaseUrl().replaceAll("/+$", "");
            HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/chat/completions"))
                    .timeout(Duration.ofMillis(props.getAiTimeoutMs()))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + props.getAiApiKey())
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                return new Result(null, "LLM HTTP " + response.statusCode());
            }
            String content = json.readTree(response.body()).path("choices").path(0).path("message").path("content").asText("");
            return new Result(fromJson(json, content, "llm:" + props.getAiModel()), null);
        } catch (Exception e) {
            return new Result(null, "LLM call failed: " + e.getClass().getSimpleName());
        }
    }

    static Intent fromJson(ObjectMapper json, String content, String parser) throws Exception {
        String trimmed = content.trim();
        if (trimmed.startsWith("```")) {
            trimmed = trimmed.replaceAll("^```(?:json)?", "").replaceAll("```$", "").trim();
        }
        JsonNode node = json.readTree(trimmed);
        String merchant = text(node.get("merchant"));
        BigDecimal max = null;
        JsonNode m = node.get("maxAmount");
        if (m != null && !m.isNull() && !m.asText().isBlank()) max = new BigDecimal(m.asText().replaceAll("[^0-9.]", ""));
        Long id = null;
        JsonNode i = node.get("invoiceId");
        if (i != null && !i.isNull() && i.asText().matches("\\d{1,12}")) id = Long.parseLong(i.asText());
        return new Intent(merchant, max, id, text(node.get("orderId")), parser, text(node.get("note")));
    }

    private static String text(JsonNode n) {
        if (n == null || n.isNull()) return null;
        String s = n.asText().trim();
        return s.isEmpty() || "null".equalsIgnoreCase(s) ? null : s;
    }
}
