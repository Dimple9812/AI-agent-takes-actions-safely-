package com.oncall.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.oncall.common.ApiException;
import com.oncall.common.Secrets;
import com.oncall.config.AgentProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Minimal client for any OpenAI-compatible chat-completions API (Gemini's compatibility endpoint, OpenAI,
 * Groq...). Written directly on java.net.http rather than a framework client so that assistant messages are
 * replayed byte-for-byte, extra provider fields included, and so that pacing and 429 handling suit a
 * free tier: calls are spaced by a minimum interval and retried with the provider's suggested delay.
 */
@Component
public class OpenAiCompatibleClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleClient.class);
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);
    private static final Pattern RETRY_DELAY = Pattern.compile("\"retryDelay\"\\s*:\\s*\"(\\d+(?:\\.\\d+)?)s\"");

    private final AgentProperties.Model cfg;
    private final ObjectMapper json;
    private final HttpClient http;
    private final Object pace = new Object();
    private long lastCallAt;

    public OpenAiCompatibleClient(AgentProperties props, ObjectMapper json) {
        this.cfg = props.model();
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    }

    @Override
    public String modelName() {
        return cfg.name();
    }

    @Override
    public LlmResponse chat(ArrayNode messages, List<ToolSpec> tools) {
        if (cfg.apiKey() == null || cfg.apiKey().isBlank()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "MODEL_NOT_CONFIGURED", "No model API key is configured on the server");
        }
        ObjectNode body = json.createObjectNode();
        body.put("model", cfg.name());
        body.set("messages", messages);
        body.put("max_tokens", cfg.maxOutputTokens());
        if (!tools.isEmpty()) {
            ArrayNode ts = body.putArray("tools");
            for (ToolSpec t : tools) {
                ObjectNode fn = ts.addObject().put("type", "function").putObject("function");
                fn.put("name", t.name()).put("description", t.description()).set("parameters", t.parameters());
            }
            body.put("tool_choice", "auto");
        }
        String payload = body.toString();
        String url = cfg.baseUrl().replaceAll("/+$", "") + cfg.completionsPath();

        for (int attempt = 0; ; attempt++) {
            waitForSlot();
            HttpResponse<String> r;
            try {
                r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(cfg.timeoutSeconds()))
                        .header("Content-Type", "application/json").header("Authorization", "Bearer " + cfg.apiKey())
                        .POST(HttpRequest.BodyPublishers.ofString(payload)).build(), HttpResponse.BodyHandlers.ofString());
            } catch (IOException e) {
                if (attempt < cfg.maxRetries()) {
                    sleep(backoff(attempt));
                    continue;
                }
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "MODEL_UNREACHABLE", "Model provider unreachable: " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "INTERRUPTED", "Interrupted");
            }
            int s = r.statusCode();
            if (s == 200) {
                return parse(r.body());
            }
            boolean retryable = s == 429 || s >= 500;
            if (retryable && attempt < cfg.maxRetries() && !r.body().contains("insufficient_quota") && !r.body().contains("credit_balance")) {
                long wait = retryAfter(r).orElse(backoff(attempt));
                log.warn("Model provider returned {}; retrying in {} ms", s, wait);
                sleep(wait);
                continue;
            }
            String detail = Secrets.mask(r.body());
            throw new ApiException(s == 429 ? HttpStatus.TOO_MANY_REQUESTS : HttpStatus.BAD_GATEWAY, "MODEL_ERROR",
                    "Model provider returned HTTP " + s + ": " + (detail.length() > 400 ? detail.substring(0, 400) : detail));
        }
    }

    LlmResponse parse(String raw) {
        try {
            JsonNode root = json.readTree(raw);
            JsonNode choice = root.path("choices").path(0);
            JsonNode msgNode = choice.path("message");
            ObjectNode msg = msgNode.isObject() ? ((ObjectNode) msgNode).deepCopy() : json.createObjectNode();
            msg.put("role", "assistant");
            if (!msg.has("content") || msg.get("content").isNull()) {
                msg.put("content", "");
            }
            List<LlmResponse.ToolCall> calls = new ArrayList<>();
            for (JsonNode tc : msg.path("tool_calls")) {
                String args = tc.path("function").path("arguments").isTextual() ? tc.path("function").path("arguments").asText()
                        : tc.path("function").path("arguments").toString();
                calls.add(new LlmResponse.ToolCall(tc.path("id").asText(), tc.path("function").path("name").asText(), args));
            }
            int in = root.path("usage").path("prompt_tokens").asInt(0);
            int out = root.path("usage").path("completion_tokens").asInt(0);
            BigDecimal cost = BigDecimal.valueOf(in).multiply(cfg.inputPricePer1m())
                    .add(BigDecimal.valueOf(out).multiply(cfg.outputPricePer1m())).divide(MILLION, 8, RoundingMode.HALF_UP);
            return new LlmResponse(msg, msg.path("content").asText(""), calls, in, out, cost, choice.path("finish_reason").asText(null));
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "MODEL_BAD_RESPONSE", "Model provider sent an unreadable response");
        }
    }

    /** Spaces calls by min-interval-ms across all threads (free tiers limit requests per minute). */
    private void waitForSlot() {
        synchronized (pace) {
            long now = System.currentTimeMillis();
            long wait = lastCallAt + cfg.minIntervalMs() - now;
            if (wait > 0) {
                sleep(wait);
            }
            lastCallAt = System.currentTimeMillis();
        }
    }

    private java.util.Optional<Long> retryAfter(HttpResponse<String> r) {
        java.util.Optional<String> h = r.headers().firstValue("retry-after");
        if (h.isPresent()) {
            try {
                return java.util.Optional.of(Math.min(90_000L, (long) (Double.parseDouble(h.get()) * 1000)));
            } catch (NumberFormatException ignored) {
                // fall through
            }
        }
        Matcher m = RETRY_DELAY.matcher(r.body());
        return m.find() ? java.util.Optional.of(Math.min(90_000L, (long) (Double.parseDouble(m.group(1)) * 1000) + 500))
                : java.util.Optional.empty();
    }

    private static long backoff(int attempt) {
        return Math.min(60_000L, 2_000L * (1L << attempt));
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
