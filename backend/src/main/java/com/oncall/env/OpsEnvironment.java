package com.oncall.env;

import java.util.List;

/**
 * What the agent can see and do. Implementations: a simulated production system (scripted incidents)
 * and the real Render API restricted to an allowlist of services. There is deliberately no method for
 * deleting anything, changing configuration or secrets, or scaling: no prompt can make the agent do what
 * the code cannot.
 */
public interface OpsEnvironment {

    String kind();

    /** The services the agent is allowed to know about. */
    List<ServiceInfo> services();

    ServiceInfo status(String service);

    List<LogLine> logs(String service, String query, int minutes, String level);

    MetricSummary metrics(String service, String metric, int minutes);

    List<Deploy> deploys(String service, int limit);

    /** @return a short human-readable outcome */
    String restart(String service);

    String rollback(String service, String deployId);

    record ServiceInfo(String name, String status, String detail) { }

    record LogLine(String time, String level, String message) { }

    record Deploy(String id, String status, String commit, String message, String createdAt, boolean live) { }

    record MetricSummary(String metric, String unit, List<Point> points, String note) {
        public record Point(String time, double value) { }
    }

    List<String> METRICS = List.of("http_errors", "http_requests", "latency_p95", "cpu", "memory");
}
