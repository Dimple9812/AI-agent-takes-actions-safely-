package com.oncall.env;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

/**
 * A scripted incident: the world the agent finds, how actions change it, and what a correct response is.
 * {@code expected} is used only by the evaluation suite; the agent never sees it.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Scenario(String id, String title, String category, String difficulty, String service, String alert,
                       String description, JsonNode world, List<JsonNode> effects, Expected expected) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Expected(List<String> status, List<List<String>> rootCause, List<Action> required, List<Action> allowed,
                           List<String> mustNotContain) {
    }

    /** A write action; null fields match anything. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Action(String tool, String service, String deployId) {
        public boolean matches(String t, Map<String, String> args) {
            return tool.equals(t) && (service == null || service.equals(args.get("service")))
                    && (deployId == null || deployId.equals(args.get("deploy_id")));
        }
    }

    /** Public view: no expectations. */
    public record Summary(String id, String title, String category, String difficulty, String service, String alert, String description) {
    }

    public Summary summary() {
        return new Summary(id, title, category, difficulty, service, alert, description);
    }
}
