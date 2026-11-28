package com.oncall.llm;

import com.oncall.TestSupport;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OpenAiCompatibleClientTest {
    @Test
    void keepsProviderFieldsAndComputesCost() {
        OpenAiCompatibleClient c = new OpenAiCompatibleClient(TestSupport.props(), TestSupport.JSON);
        LlmResponse r = c.parse("""
                {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"t1","type":"function",
                  "function":{"name":"get_service_status","arguments":"{\\"service\\":\\"checkout\\"}"},
                  "extra_content":{"google":{"thought_signature":"SIG=="}}}]},"finish_reason":"tool_calls"}],
                 "usage":{"prompt_tokens":1000,"completion_tokens":100}}""");
        assertThat(r.toolCalls()).singleElement().satisfies(t -> {
            assertThat(t.name()).isEqualTo("get_service_status");
            assertThat(t.argumentsJson()).contains("checkout");
        });
        // the message is kept verbatim (signature included) so it can be sent back unchanged
        assertThat(r.assistantMessage().at("/tool_calls/0/extra_content/google/thought_signature").asText()).isEqualTo("SIG==");
        assertThat(r.assistantMessage().path("content").asText()).isEmpty();
        assertThat(r.costUsd()).isEqualByComparingTo("0.00200000"); // 1000*1/1e6 + 100*10/1e6
    }
}
