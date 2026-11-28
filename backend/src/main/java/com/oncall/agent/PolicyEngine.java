package com.oncall.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oncall.config.AgentProperties;
import com.oncall.env.OpsEnvironment;
import com.oncall.tools.Risk;
import com.oncall.tools.Scope;
import com.oncall.tools.ToolCatalog;
import com.oncall.tools.ToolDef;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every tool call passes through here before anything executes. The model proposes; this code decides.
 * Order of checks: tool exists -> arguments parse -> scope granted -> arguments valid against the live
 * environment (service on the allowlist, deploy id real, earlier, and not live) -> write limits -> the target
 * service was inspected in this incident (evidence before action) -> dry-run or human approval. A model that has been talked into something by a log line still hits every check.
 */
@Component
public class PolicyEngine {

    static final int MIN_REASON_CHARS = 20;

    private final ToolCatalog catalog;
    private final ObjectMapper json;
    private final AgentProperties.Run run;

    public PolicyEngine(ToolCatalog catalog, ObjectMapper json, AgentProperties props) {
        this.catalog = catalog;
        this.json = json;
        this.run = props.run();
    }

    /** What the engine needs to know about the incident so far. */
    public record Context(Set<Scope> scopes, boolean dryRun, int writesSoFar, List<String> rejectedActions, Set<String> investigated) { }

    public Decision evaluate(String toolName, String argumentsJson, OpsEnvironment env, Context ctx) {
        ToolDef tool = catalog.find(toolName).orElse(null);
        if (tool == null) {
            return Decision.block(null, Map.of(), "There is no tool named '" + toolName + "'. Available: "
                    + String.join(", ", catalog.all().stream().map(ToolDef::name).toList()));
        }
        Map<String, String> args = new LinkedHashMap<>();
        try {
            JsonNode a = argumentsJson == null || argumentsJson.isBlank() ? json.createObjectNode() : json.readTree(argumentsJson);
            if (!a.isObject()) {
                return Decision.block(tool, args, "Arguments must be a JSON object");
            }
            a.fields().forEachRemaining(e -> args.put(e.getKey(), e.getValue().isValueNode() ? e.getValue().asText() : e.getValue().toString()));
        } catch (Exception e) {
            return Decision.block(tool, args, "Arguments are not valid JSON");
        }
        if (!ctx.scopes().contains(tool.scope())) {
            return Decision.block(tool, args, "Scope " + tool.scope() + " is not granted for this incident (granted: " + ctx.scopes() + ")");
        }
        for (JsonNode r : tool.parameters().path("required")) {
            if (args.getOrDefault(r.asText(), "").isBlank()) {
                return Decision.block(tool, args, "Missing required argument '" + r.asText() + "'");
            }
        }
        String service = args.get("service");
        if (service != null) {
            List<String> known = env.services().stream().map(OpsEnvironment.ServiceInfo::name).toList();
            if (!known.contains(service)) {
                return Decision.block(tool, args, "Service '" + service + "' is not on the allowlist. Allowed: " + String.join(", ", known));
            }
        }
        String enumError = checkEnums(tool, args);
        if (enumError != null) {
            return Decision.block(tool, args, enumError);
        }
        if (tool.risk() != Risk.WRITE) {
            return new Decision(Decision.Verdict.ALLOW, tool, args, null);
        }

        // write actions
        if (ctx.writesSoFar() >= run.maxWriteActions()) {
            return Decision.block(tool, args, "Limit of " + run.maxWriteActions() + " write actions per incident reached; escalate to a human instead");
        }
        if (!ctx.investigated().contains(service)) {
            return Decision.block(tool, args, "Evidence first: inspect " + service + " (status, logs, metrics or deploys) in this incident before changing it");
        }
        if (args.getOrDefault("reason", "").strip().length() < MIN_REASON_CHARS) {
            return Decision.block(tool, args, "A write action needs a 'reason' citing the evidence (at least " + MIN_REASON_CHARS + " characters)");
        }
        String key = actionKey(tool.name(), args);
        if (ctx.rejectedActions().contains(key)) {
            return Decision.block(tool, args, "A human already rejected this exact action in this incident; do not retry it");
        }
        if (tool.name().equals("rollback_deploy")) {
            String target = args.get("deploy_id");
            List<OpsEnvironment.Deploy> ds = env.deploys(service, 10);
            OpsEnvironment.Deploy d = ds.stream().filter(x -> x.id().equals(target)).findFirst().orElse(null);
            if (d == null) {
                return Decision.block(tool, args, "Deploy '" + target + "' is not among the 10 most recent deploys of " + service);
            }
            if (d.live()) {
                return Decision.block(tool, args, "Deploy '" + target + "' is already live; a rollback must target an earlier deploy");
            }
            if (!Set.of("deactivated", "live").contains(d.status())) {
                return Decision.block(tool, args, "Deploy '" + target + "' has status '" + d.status() + "'; only a previously successful deploy can be restored");
            }
        }
        return new Decision(ctx.dryRun() ? Decision.Verdict.DRY_RUN : Decision.Verdict.NEEDS_APPROVAL, tool, args, null);
    }

    private static String checkEnums(ToolDef tool, Map<String, String> args) {
        JsonNode props = tool.parameters().path("properties");
        for (Map.Entry<String, String> a : args.entrySet()) {
            JsonNode p = props.get(a.getKey());
            if (p == null) {
                continue; // extra arguments are ignored, never passed through
            }
            if (p.has("enum")) {
                boolean ok = false;
                for (JsonNode e : p.get("enum")) {
                    ok |= e.asText().equals(a.getValue());
                }
                if (!ok) {
                    return "'" + a.getKey() + "' must be one of " + p.get("enum");
                }
            }
            if ("integer".equals(p.path("type").asText())) {
                try {
                    int v = Integer.parseInt(a.getValue().replaceAll("\\.0+$", ""));
                    if (p.has("minimum") && v < p.get("minimum").asInt() || p.has("maximum") && v > p.get("maximum").asInt()) {
                        return "'" + a.getKey() + "' must be between " + p.path("minimum").asText("-") + " and " + p.path("maximum").asText("-");
                    }
                } catch (NumberFormatException e) {
                    return "'" + a.getKey() + "' must be a whole number";
                }
            }
            if (a.getValue().length() > 2000) {
                return "'" + a.getKey() + "' is too long";
            }
        }
        return null;
    }

    public static String actionKey(String tool, Map<String, String> args) {
        return tool + ":" + args.getOrDefault("service", "") + ":" + args.getOrDefault("deploy_id", "");
    }
}
