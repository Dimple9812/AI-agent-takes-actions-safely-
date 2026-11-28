package com.oncall.llm;

import com.fasterxml.jackson.databind.node.ArrayNode;

import java.util.List;

public interface LlmClient {
    /** @param messages OpenAI-format messages (system, user, assistant, tool) */
    LlmResponse chat(ArrayNode messages, List<ToolSpec> tools);

    String modelName();
}
