package com.oncall.llm;

import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.util.List;

/**
 * One model turn. {@code assistantMessage} is the provider's message object exactly as received; it is
 * appended to the conversation unchanged, so provider-specific fields (such as Gemini thought signatures
 * on tool calls) are sent back on the next request.
 */
public record LlmResponse(ObjectNode assistantMessage, String text, List<ToolCall> toolCalls, int inputTokens,
                          int outputTokens, BigDecimal costUsd, String finishReason) {

    public record ToolCall(String id, String name, String argumentsJson) {
    }
}
