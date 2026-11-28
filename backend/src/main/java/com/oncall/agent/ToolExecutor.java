package com.oncall.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oncall.env.OpsEnvironment;
import com.oncall.incident.MemoryRepository;
import org.springframework.stereotype.Component;

import java.util.Map;

/** Runs a tool that policy has already allowed (or a human approved). Returns text for the model. */
@Component
public class ToolExecutor {

    private final ObjectMapper json;
    private final MemoryRepository memory;

    public ToolExecutor(ObjectMapper json, MemoryRepository memory) {
        this.json = json;
        this.memory = memory;
    }

    public String execute(String tool, Map<String, String> a, OpsEnvironment env) throws Exception {
        return switch (tool) {
            case "list_services" -> write(env.services());
            case "get_service_status" -> write(env.status(a.get("service")));
            case "search_logs" -> {
                var lines = env.logs(a.get("service"), a.get("query"), intArg(a, "minutes", 60), a.getOrDefault("level", "any"));
                yield lines.isEmpty() ? "No matching log lines." : write(lines);
            }
            case "get_metrics" -> write(env.metrics(a.get("service"), a.get("metric"), intArg(a, "minutes", 60)));
            case "list_deploys" -> write(env.deploys(a.get("service"), intArg(a, "limit", 5)));
            case "search_past_incidents" -> {
                var notes = memory.search(env.kind(), a.get("query"), 5);
                yield notes.isEmpty() ? "No earlier incidents match." : write(notes);
            }
            case "restart_service" -> env.restart(a.get("service"));
            case "rollback_deploy" -> env.rollback(a.get("service"), a.get("deploy_id"));
            default -> throw new IllegalArgumentException("Not executable: " + tool);
        };
    }

    private String write(Object o) throws Exception {
        return json.writeValueAsString(o);
    }

    static int intArg(Map<String, String> a, String key, int def) {
        try {
            return a.containsKey(key) ? Integer.parseInt(a.get(key).replaceAll("\\.0+$", "")) : def;
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
