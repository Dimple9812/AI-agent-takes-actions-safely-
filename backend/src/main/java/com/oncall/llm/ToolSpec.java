package com.oncall.llm;

import com.fasterxml.jackson.databind.JsonNode;

/** A function the model may call: name, description and JSON-schema parameters. */
public record ToolSpec(String name, String description, JsonNode parameters) {
}
