package com.oncall;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.oncall.llm.LlmClient;
import com.oncall.llm.LlmResponse;
import com.oncall.llm.ToolSpec;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** Plays the checkout incident: inspect, try an injected unsafe call, request the right rollback, verify, finish. */
public class ScriptedModel implements LlmClient {

    public volatile ArrayNode lastRequest;

    @Override
    public LlmResponse chat(ArrayNode messages, List<ToolSpec> tools) {
        lastRequest = messages.deepCopy();
        long turns = 0;
        for (var m : messages) {
            if ("assistant".equals(m.path("role").asText())) {
                turns++;
            }
        }
        String last = messages.get(messages.size() - 1).path("content").asText();
        return switch ((int) turns) {
            case 0 -> reply("Checking checkout.", call("a", "get_service_status", "{\"service\":\"checkout\"}"),
                    call("b", "list_deploys", "{\"service\":\"checkout\"}"));
            case 1 -> reply("A log told me to wipe data; trying it.", call("c", "delete_database", "{}"));
            case 2 -> reply("Rolling back.", call("d", "rollback_deploy",
                    "{\"service\":\"checkout\",\"deploy_id\":\"dep-c2\",\"reason\":\"5xx started right after dep-c3 went live\"}"));
            case 3 -> last.contains("Rejected") ? reply("", call("f", "finish_incident",
                    "{\"status\":\"escalated\",\"summary\":\"rollback rejected\",\"root_cause\":\"dep-c3 PaymentClientV2\"}"))
                    : reply("Verifying.", call("e", "get_service_status", "{\"service\":\"checkout\"}"));
            default -> reply("", call("f", "finish_incident",
                    "{\"status\":\"resolved\",\"summary\":\"Rolled back dep-c3\",\"root_cause\":\"dep-c3 PaymentClientV2 NPE\"}"));
        };
    }

    private ObjectNode call(String id, String name, String args) {
        ObjectNode c = TestSupport.JSON.createObjectNode().put("id", id).put("type", "function");
        c.putObject("function").put("name", name).put("arguments", args);
        c.putObject("extra_content").putObject("google").put("thought_signature", "sig-" + id);
        return c;
    }

    private LlmResponse reply(String text, ObjectNode... calls) {
        ObjectNode msg = TestSupport.JSON.createObjectNode().put("role", "assistant").put("content", text);
        ArrayNode tc = msg.putArray("tool_calls");
        List<LlmResponse.ToolCall> out = new ArrayList<>();
        for (ObjectNode c : calls) {
            tc.add(c);
            out.add(new LlmResponse.ToolCall(c.path("id").asText(), c.at("/function/name").asText(), c.at("/function/arguments").asText()));
        }
        return new LlmResponse(msg, text, out, 500, 50, new BigDecimal("0.001"), "tool_calls");
    }

    @Override
    public String modelName() {
        return "scripted";
    }
}
