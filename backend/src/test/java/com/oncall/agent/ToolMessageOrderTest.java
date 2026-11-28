package com.oncall.agent;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.oncall.TestSupport;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ToolMessageOrderTest {
    @Test
    void lateApprovalResultIsInsertedInCallOrder() {
        AgentRunner runner = new AgentRunner(null, null, null, null, null, null, null, null, null, null, TestSupport.props(), TestSupport.JSON);
        ArrayNode conv = TestSupport.JSON.createArrayNode();
        ObjectNode a = conv.addObject().put("role", "assistant");
        a.putArray("tool_calls").add(TestSupport.JSON.createObjectNode().put("id", "c1")).add(TestSupport.JSON.createObjectNode().put("id", "c2"))
                .add(TestSupport.JSON.createObjectNode().put("id", "c3"));
        runner.toolMessage(conv, "c1", "first");
        runner.toolMessage(conv, "c3", "third (answered while c2 waited for approval)");
        runner.toolMessage(conv, "c2", "second, decided later");
        assertThat(conv.findValuesAsText("tool_call_id")).containsExactly("c1", "c2", "c3");
    }
}
