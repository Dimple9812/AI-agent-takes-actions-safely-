package com.oncall.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.oncall.llm.ToolSpec;

public record ToolDef(String name, String description, Risk risk, Scope scope, JsonNode parameters) {
    public ToolSpec spec() {
        return new ToolSpec(name, description + " [risk: " + risk.name().toLowerCase() + "]", parameters);
    }
}
