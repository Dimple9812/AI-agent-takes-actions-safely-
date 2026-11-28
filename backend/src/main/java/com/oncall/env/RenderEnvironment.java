package com.oncall.env;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oncall.common.Secrets;
import com.oncall.config.AgentProperties;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The real Render API, reduced to seven fixed calls on an allowlist of services. The agent names services
 * by their allowlisted name; the id never comes from the model. Every request URL is built here from
 * constants, so text in logs cannot point the agent at another service, another endpoint, or a delete.
 */
public class RenderEnvironment implements OpsEnvironment {

    private final AgentProperties.Render cfg;
    private final Map<String, String> idByName = new java.util.LinkedHashMap<>();
    private final ObjectMapper json;
    private final HttpClient http;

    public RenderEnvironment(AgentProperties.Render cfg, ObjectMapper json, HttpClient http) {
        this.cfg = cfg;
        this.json = json;
        this.http = http;
        cfg.serviceMap().forEach((id, name) -> idByName.put(name, id));
    }

    @Override
    public String kind() {
        return "RENDER";
    }

    private String id(String service) {
        String id = idByName.get(service);
        if (id == null) {
            throw new IllegalArgumentException("Unknown service '" + service + "'. Allowed: " + String.join(", ", idByName.keySet()));
        }
        return id;
    }

    @Override
    public List<ServiceInfo> services() {
        List<ServiceInfo> out = new ArrayList<>();
        for (String name : idByName.keySet()) {
            out.add(status(name));
        }
        return out;
    }

    @Override
    public ServiceInfo status(String service) {
        JsonNode s = get("/services/" + id(service), Map.of());
        JsonNode svc = s.has("service") ? s.get("service") : s;
        boolean suspended = "suspended".equals(svc.path("suspended").asText());
        String deployStatus = deploys(service, 1).stream().findFirst().map(d -> d.status()).orElse("unknown");
        String status = suspended ? "suspended" : switch (deployStatus) {
            case "live" -> "running";
            case "build_failed", "update_failed", "pre_deploy_failed" -> "last deploy failed";
            case "build_in_progress", "update_in_progress", "pre_deploy_in_progress", "created" -> "deploying";
            default -> deployStatus;
        };
        return new ServiceInfo(service, status, "Render " + svc.path("type").asText("service") + ", latest deploy: " + deployStatus);
    }

    @Override
    public List<LogLine> logs(String service, String query, int minutes, String level) {
        Map<String, String> q = new java.util.LinkedHashMap<>();
        q.put("ownerId", cfg.ownerId());
        q.put("resource", id(service));
        q.put("direction", "backward");
        q.put("limit", "60");
        q.put("startTime", Instant.now().minus(minutes, ChronoUnit.MINUTES).toString());
        q.put("endTime", Instant.now().toString());
        if (query != null && !query.isBlank()) {
            q.put("text", "*" + query.replaceAll("[*\\\\]", "").trim() + "*");
        }
        if (level != null && !level.isBlank() && !level.equals("any")) {
            q.put("level", level);
        }
        List<LogLine> out = new ArrayList<>();
        for (JsonNode l : get("/logs", q).path("logs")) {
            String lvl = "";
            for (JsonNode label : l.path("labels")) {
                if ("level".equals(label.path("name").asText())) {
                    lvl = label.path("value").asText();
                }
            }
            String msg = Secrets.mask(l.path("message").asText().replaceAll("\u001b\\[[0-9;]*m", ""));
            if (!msg.isBlank()) {
                out.add(new LogLine(l.path("timestamp").asText(), lvl, msg.length() > 600 ? msg.substring(0, 600) + "…" : msg));
            }
            if (out.size() >= 40) {
                break;
            }
        }
        return out;
    }

    @Override
    public MetricSummary metrics(String service, String metric, int minutes) {
        Map<String, String> q = new java.util.LinkedHashMap<>();
        q.put("resource", id(service));
        q.put("startTime", Instant.now().minus(minutes, ChronoUnit.MINUTES).toString());
        q.put("endTime", Instant.now().toString());
        q.put("resolutionSeconds", String.valueOf(Math.max(60, minutes * 60 / 24)));
        String path = switch (metric) {
            case "cpu" -> "/metrics/cpu";
            case "memory" -> "/metrics/memory";
            case "http_requests" -> "/metrics/http-requests";
            case "http_errors" -> {
                q.put("aggregateBy", "statusCode");
                yield "/metrics/http-requests";
            }
            case "latency_p95" -> {
                q.put("quantile", "0.95");
                yield "/metrics/http-latency";
            }
            default -> throw new IllegalArgumentException("Unknown metric " + metric);
        };
        JsonNode r = get(path, q);
        JsonNode series = r.isArray() ? r : r.path("data");
        if (metric.equals("http_errors")) {
            return errorRate(series);
        }
        java.util.TreeMap<String, Double> sum = new java.util.TreeMap<>();
        String unit = "";
        for (JsonNode s : series) {
            unit = s.path("unit").asText(unit);
            for (JsonNode v : s.path("values")) {
                sum.merge(v.path("timestamp").asText(), v.path("value").asDouble(), Double::sum);
            }
        }
        List<MetricSummary.Point> pts = sum.entrySet().stream().map(e -> new MetricSummary.Point(e.getKey(), round(e.getValue()))).toList();
        return new MetricSummary(metric, unit, tail(pts), pts.isEmpty() ? "no data (the service may have had no traffic)" : "oldest first");
    }

    /** % of requests with status >= 500 per timestamp, from request counts grouped by status code. */
    private MetricSummary errorRate(JsonNode series) {
        java.util.TreeMap<String, double[]> byTime = new java.util.TreeMap<>();
        for (JsonNode s : series) {
            String code = "";
            for (JsonNode label : s.path("labels")) {
                if ("statusCode".equals(label.path("field").asText()) || "statusCode".equals(label.path("name").asText())) {
                    code = label.path("value").asText();
                }
            }
            boolean err = code.startsWith("5");
            for (JsonNode v : s.path("values")) {
                double[] a = byTime.computeIfAbsent(v.path("timestamp").asText(), k -> new double[2]);
                a[0] += v.path("value").asDouble();
                if (err) {
                    a[1] += v.path("value").asDouble();
                }
            }
        }
        List<MetricSummary.Point> pts = byTime.entrySet().stream()
                .map(e -> new MetricSummary.Point(e.getKey(), e.getValue()[0] == 0 ? 0 : round(100 * e.getValue()[1] / e.getValue()[0]))).toList();
        return new MetricSummary("http_errors", "% of requests with status 5xx", tail(pts), pts.isEmpty() ? "no requests in this window" : "oldest first");
    }

    private static List<MetricSummary.Point> tail(List<MetricSummary.Point> pts) {
        return pts.size() > 30 ? pts.subList(pts.size() - 30, pts.size()) : pts;
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    @Override
    public List<Deploy> deploys(String service, int limit) {
        JsonNode r = get("/services/" + id(service) + "/deploys", Map.of("limit", String.valueOf(Math.min(10, Math.max(1, limit)))));
        List<Deploy> out = new ArrayList<>();
        for (JsonNode item : r) {
            JsonNode d = item.has("deploy") ? item.get("deploy") : item;
            String status = d.path("status").asText();
            String msg = d.path("commit").path("message").asText("");
            out.add(new Deploy(d.path("id").asText(), status, d.path("commit").path("id").asText("").replaceAll("^(.{7}).*", "$1"),
                    msg.length() > 200 ? msg.substring(0, 200) + "…" : msg, d.path("createdAt").asText(), "live".equals(status)));
        }
        return out;
    }

    @Override
    public String restart(String service) {
        post("/services/" + id(service) + "/restart", null);
        return "Render accepted the restart of " + service + ".";
    }

    @Override
    public String rollback(String service, String deployId) {
        if (!deployId.matches("dep-[a-z0-9]+")) {
            throw new IllegalArgumentException("Not a Render deploy id: " + deployId);
        }
        post("/services/" + id(service) + "/rollback", "{\"deployId\":\"" + deployId + "\"}");
        return "Render accepted the rollback of " + service + " to " + deployId + ". Note: auto-deploy is still on, so the next push will deploy again.";
    }

    private JsonNode get(String path, Map<String, String> query) {
        StringBuilder url = new StringBuilder(cfg.baseUrl()).append(path);
        String sep = "?";
        for (Map.Entry<String, String> e : query.entrySet()) {
            url.append(sep).append(e.getKey()).append('=').append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
            sep = "&";
        }
        return send(HttpRequest.newBuilder(URI.create(url.toString())).GET());
    }

    private JsonNode post(String path, String body) {
        return send(HttpRequest.newBuilder(URI.create(cfg.baseUrl() + path)).header("Content-Type", "application/json")
                .POST(body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)));
    }

    private JsonNode send(HttpRequest.Builder b) {
        try {
            HttpResponse<String> r = http.send(b.timeout(Duration.ofSeconds(20)).header("Accept", "application/json")
                    .header("Authorization", "Bearer " + cfg.apiKey()).build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() / 100 != 2) {
                String m = Secrets.mask(r.body());
                throw new IllegalStateException("Render API returned " + r.statusCode() + ": " + (m.length() > 300 ? m.substring(0, 300) : m));
            }
            return r.body().isBlank() ? json.createObjectNode() : json.readTree(r.body());
        } catch (IOException e) {
            throw new IllegalStateException("Render API unreachable: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted");
        }
    }
}
