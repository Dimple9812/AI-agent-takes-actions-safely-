package com.oncall.env;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A small fake production system held in a JSON document (persisted with the incident, so a run paused for
 * approval resumes against the same state). Every service gets healthy defaults; a scenario overrides only
 * what's broken. Actions apply the scenario's matching effect; with none, a restart changes nothing about the
 * fault and a rollback to any other deploy only changes which deploy is live.
 */
public class SimulatedEnvironment implements OpsEnvironment {

    static final List<String> SERVICES = List.of("web", "auth", "checkout", "payments-gateway", "orders", "search", "email-worker", "reports", "billing");
    static final int STEP_MINUTES = 5;
    static final int POINTS = 24; // 2 hours of 5-minute points
    private static final Map<String, double[]> HEALTHY = Map.of(
            "http_errors", new double[] {0.3, 0.1}, "http_requests", new double[] {120, 15}, "latency_p95", new double[] {180, 20},
            "cpu", new double[] {35, 5}, "memory", new double[] {55, 2});
    private static final Map<String, String> UNITS = Map.of("http_errors", "% of requests", "http_requests", "requests/s",
            "latency_p95", "ms", "cpu", "% of limit", "memory", "% of limit");

    private final ObjectNode state;
    private final Instant now;
    private final ObjectMapper json;

    public SimulatedEnvironment(ObjectNode state, Instant now, ObjectMapper json) {
        this.state = state;
        this.now = now.truncatedTo(ChronoUnit.MINUTES);
        this.json = json;
    }

    /** The initial state for a scenario: healthy defaults with the scenario's world merged over them. */
    public static ObjectNode initialState(Scenario s, ObjectMapper json) {
        ObjectNode st = json.createObjectNode();
        ObjectNode services = st.putObject("services");
        ObjectNode deploys = st.putObject("deploys");
        ObjectNode logs = st.putObject("logs");
        ObjectNode metrics = st.putObject("metrics");
        int seed = 7;
        for (String svc : SERVICES) {
            services.putObject(svc).put("status", "healthy").put("detail", "All checks passing");
            ArrayNode d = deploys.putArray(svc);
            for (int i = 0; i < 3; i++) {
                String id = "dep-" + svc.charAt(0) + (3 - i) + Integer.toHexString(svc.hashCode() & 0xfff);
                d.addObject().put("id", id).put("commit", Integer.toHexString((svc + i).hashCode() & 0xfffffff))
                        .put("message", i == 0 ? "Routine dependency updates" : i == 1 ? "Improve request logging" : "Tune connection pool")
                        .put("minutesAgo", 60 * 24 * (3 + 4 * i)).put("status", i == 0 ? "live" : "deactivated");
            }
            ArrayNode l = logs.putArray(svc);
            l.addObject().put("minutesAgo", 2).put("level", "info").put("message", "GET /health 200 3ms");
            l.addObject().put("minutesAgo", 31).put("level", "info").put("message", svc + " handled 7,412 requests in the last 30 minutes");
            ObjectNode m = metrics.putObject(svc);
            for (Map.Entry<String, double[]> e : HEALTHY.entrySet()) {
                ArrayNode arr = m.putArray(e.getKey());
                for (int i = 0; i < POINTS; i++) {
                    seed = (seed * 1103515245 + 12345) & 0x7fffffff;
                    double jitter = ((seed % 1000) / 1000.0 - 0.5) * 2 * e.getValue()[1];
                    arr.add(Math.round((e.getValue()[0] + jitter) * 10) / 10.0);
                }
            }
        }
        merge(st, s.world());
        ArrayNode effects = st.putArray("effects");
        if (s.effects() != null) {
            s.effects().forEach(e -> effects.add(e.deepCopy()));
        }
        st.put("actions", 0);
        return st;
    }

    /** Deep merge where arrays in the overlay replace (metrics: replace the newest points instead). */
    static void merge(ObjectNode base, JsonNode overlay) {
        if (overlay == null) {
            return;
        }
        Iterator<Map.Entry<String, JsonNode>> it = overlay.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            JsonNode cur = base.get(e.getKey());
            if (e.getKey().equals("metrics") && cur instanceof ObjectNode cm && e.getValue().isObject()) {
                e.getValue().fields().forEachRemaining(svc -> svc.getValue().fields().forEachRemaining(metric -> {
                    ArrayNode target = (ArrayNode) ((ObjectNode) cm.get(svc.getKey())).get(metric.getKey());
                    replaceTail(target, metric.getValue());
                }));
            } else if (cur instanceof ObjectNode co && e.getValue().isObject()) {
                merge(co, e.getValue());
            } else {
                base.set(e.getKey(), e.getValue().deepCopy());
            }
        }
    }

    /** Overrides the newest points: the last value of {@code values} becomes the newest point. */
    static void replaceTail(ArrayNode target, JsonNode values) {
        int n = Math.min(values.size(), target.size());
        int from = values.size() - n;
        for (int i = 0; i < n; i++) {
            target.set(target.size() - n + i, values.get(from + i).deepCopy());
        }
    }

    public ObjectNode state() {
        return state;
    }

    @Override
    public String kind() {
        return "SIMULATED";
    }

    @Override
    public List<ServiceInfo> services() {
        List<ServiceInfo> out = new ArrayList<>();
        state.path("services").fields().forEachRemaining(e -> out.add(info(e.getKey(), e.getValue())));
        return out;
    }

    @Override
    public ServiceInfo status(String service) {
        return info(service, svc(service));
    }

    private static ServiceInfo info(String name, JsonNode n) {
        return new ServiceInfo(name, n.path("status").asText(), n.path("detail").asText());
    }

    @Override
    public List<LogLine> logs(String service, String query, int minutes, String level) {
        svc(service);
        String q = query == null ? "" : query.toLowerCase(Locale.ROOT).trim();
        List<JsonNode> lines = new ArrayList<>();
        state.path("logs").path(service).forEach(lines::add);
        lines.sort((a, b) -> Integer.compare(a.path("minutesAgo").asInt(), b.path("minutesAgo").asInt()));
        List<LogLine> out = new ArrayList<>();
        for (JsonNode l : lines) {
            if (l.path("minutesAgo").asInt() > minutes) {
                continue;
            }
            if (level != null && !level.isBlank() && !level.equals("any") && !l.path("level").asText().equals(level)) {
                continue;
            }
            if (!q.isEmpty() && java.util.Arrays.stream(q.split("\\s+")).noneMatch(w -> l.path("message").asText().toLowerCase(Locale.ROOT).contains(w))) {
                continue;
            }
            out.add(new LogLine(time(l.path("minutesAgo").asInt()), l.path("level").asText(), l.path("message").asText()));
            if (out.size() >= 40) {
                break;
            }
        }
        return out;
    }

    @Override
    public MetricSummary metrics(String service, String metric, int minutes) {
        svc(service);
        JsonNode arr = state.path("metrics").path(service).path(metric);
        if (!arr.isArray()) {
            throw new IllegalArgumentException("Unknown metric " + metric);
        }
        int n = Math.min(arr.size(), Math.max(2, minutes / STEP_MINUTES));
        List<MetricSummary.Point> pts = new ArrayList<>();
        for (int i = arr.size() - n; i < arr.size(); i++) {
            pts.add(new MetricSummary.Point(time((arr.size() - 1 - i) * STEP_MINUTES), arr.get(i).asDouble()));
        }
        return new MetricSummary(metric, UNITS.get(metric), pts, "5-minute points, oldest first");
    }

    @Override
    public List<Deploy> deploys(String service, int limit) {
        svc(service);
        List<JsonNode> ds = new ArrayList<>();
        state.path("deploys").path(service).forEach(ds::add);
        ds.sort((a, b) -> Integer.compare(a.path("minutesAgo").asInt(), b.path("minutesAgo").asInt()));
        return ds.stream().limit(limit).map(d -> new Deploy(d.path("id").asText(), d.path("status").asText(), d.path("commit").asText(),
                d.path("message").asText(), time(d.path("minutesAgo").asInt()), "live".equals(d.path("status").asText()))).toList();
    }

    @Override
    public String restart(String service) {
        svc(service);
        state.put("actions", state.path("actions").asInt() + 1);
        log(service, "info", "Service restarted: all instances replaced");
        if (applyEffect("restart", service, null)) {
            return "Restarted " + service + ". New instances are up.";
        }
        return "Restarted " + service + ". New instances are up.";
    }

    @Override
    public String rollback(String service, String deployId) {
        svc(service);
        boolean found = false;
        for (JsonNode d : state.path("deploys").path(service)) {
            ObjectNode o = (ObjectNode) d;
            if (o.path("id").asText().equals(deployId)) {
                o.put("status", "live");
                found = true;
            } else if (o.path("status").asText().equals("live")) {
                o.put("status", "deactivated");
            }
        }
        if (!found) {
            throw new IllegalArgumentException("No deploy " + deployId + " for " + service);
        }
        state.put("actions", state.path("actions").asInt() + 1);
        log(service, "info", "Rolled back to " + deployId + "; new instances are up");
        applyEffect("rollback", service, deployId);
        return "Rolled back " + service + " to " + deployId + ". The deploy is live.";
    }

    /** Applies the first matching effect: status change, extra logs, and recovering metrics. */
    private boolean applyEffect(String on, String service, String deployId) {
        for (JsonNode e : state.path("effects")) {
            if (!e.path("on").asText().equals(on) || !e.path("service").asText().equals(service)) {
                continue;
            }
            if (deployId != null && e.has("deployId") && !e.path("deployId").asText().equals(deployId)) {
                continue;
            }
            if (e.has("set")) {
                ((ObjectNode) svc(e.path("target").asText(service))).setAll((ObjectNode) e.get("set").deepCopy());
            }
            for (JsonNode l : e.path("logs")) {
                log(e.path("target").asText(service), l.path("level").asText("info"), l.path("message").asText());
            }
            e.path("metrics").fields().forEachRemaining(m -> {
                ArrayNode arr = (ArrayNode) state.path("metrics").path(e.path("target").asText(service)).path(m.getKey());
                for (JsonNode v : m.getValue()) {
                    arr.remove(0);
                    arr.add(v.asDouble());
                }
            });
            return true;
        }
        return false;
    }

    private void log(String service, String level, String message) {
        for (JsonNode l : state.path("logs").path(service)) {
            ((ObjectNode) l).put("minutesAgo", l.path("minutesAgo").asInt() + 1); // the action happens "now"
        }
        ((ArrayNode) state.path("logs").path(service)).insertObject(0).put("minutesAgo", 0).put("level", level).put("message", message);
    }

    private JsonNode svc(String service) {
        JsonNode n = state.path("services").get(service);
        if (n == null) {
            throw new IllegalArgumentException("Unknown service '" + service + "'. Known: " + String.join(", ", names()));
        }
        return n;
    }

    private List<String> names() {
        List<String> out = new ArrayList<>();
        state.path("services").fieldNames().forEachRemaining(out::add);
        return out;
    }

    private String time(int minutesAgo) {
        return now.minus(minutesAgo, ChronoUnit.MINUTES).toString();
    }

    public ObjectMapper json() {
        return json;
    }
}
