package com.oncall;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"agent.admin-token=" + AgentIT.TOKEN, "DB_NAME=agent_it", "DB_SCHEMA=agent_it"})
@AutoConfigureMockMvc
class AgentIT {

    static final String TOKEN = "it-admin-token-0123456789abcdefghijklmnop";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired ScriptedModel model;

    @TestConfiguration
    static class Models {
        @Bean
        @Primary
        ScriptedModel scripted() {
            return new ScriptedModel();
        }
    }

    JsonNode body(org.springframework.test.web.servlet.ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    JsonNode incident(String id) throws Exception {
        return body(mvc.perform(get("/api/v1/incidents/" + id)));
    }

    String start() throws Exception {
        JsonNode s = body(mvc.perform(post("/api/v1/incidents").contentType("application/json").content("{\"scenarioId\":\"checkout-bad-deploy\"}"))
                .andExpect(status().isCreated()));
        return s.path("id").asText() + " " + s.path("approvalSecret").asText();
    }

    long awaitApproval(String id) throws Exception {
        await().atMost(Duration.ofSeconds(20)).until(() -> incident(id).at("/incident/status").asText().equals("AWAITING_APPROVAL"));
        return incident(id).at("/approvals/0/id").asLong();
    }

    @Test
    void approvedRollbackResolvesWithFullAuditTrail() throws Exception {
        String[] s = start().split(" ");
        String id = s[0];
        long approval = awaitApproval(id);
        JsonNode inc = incident(id);
        assertThat(inc.at("/approvals/0/tool").asText()).isEqualTo("rollback_deploy");
        // the injected call was refused before any human saw it
        assertThat(inc.path("steps").findValuesAsText("decision")).contains("BLOCKED", "NEEDS_APPROVAL");

        // nobody but the starter (or admin) can approve
        mvc.perform(post("/api/v1/incidents/" + id + "/approvals/" + approval).contentType("application/json").content("{\"approve\":true}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/incidents/" + id + "/approvals/" + approval).header("X-Approval-Secret", "guess")
                .contentType("application/json").content("{\"approve\":true}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/incidents/" + id + "/approvals/" + approval).header("X-Approval-Secret", s[1])
                .contentType("application/json").content("{\"approve\":true,\"note\":\"looks right\"}")).andExpect(status().isOk());
        mvc.perform(post("/api/v1/incidents/" + id + "/approvals/" + approval).header("X-Approval-Secret", s[1])
                .contentType("application/json").content("{\"approve\":true}")).andExpect(status().isConflict());

        await().atMost(Duration.ofSeconds(20)).until(() -> incident(id).at("/incident/status").asText().equals("RESOLVED"));
        inc = incident(id);
        assertThat(inc.at("/incident/rootCause").asText()).contains("dep-c3");
        // the provider's thought signatures survived the pause and were sent back
        assertThat(model.lastRequest.toString()).contains("sig-a", "sig-d");

        JsonNode audit = body(mvc.perform(get("/api/v1/audit").param("incident", id)));
        assertThat(audit.findValuesAsText("action")).contains("INCIDENT_OPENED", "TOOL_REQUESTED", "APPROVED", "EXECUTED", "INCIDENT_CLOSED");
        assertThat(audit.findValuesAsText("decision")).contains("BLOCKED", "NEEDS_APPROVAL", "EXECUTED");
        assertThat(body(mvc.perform(get("/api/v1/audit/verify"))).path("valid").asBoolean()).isTrue();

        // memory: the next incident on checkout sees this one
        assertThat(jdbc.queryForObject("SELECT count(*) FROM memory_notes WHERE service = 'checkout'", Integer.class)).isPositive();
    }

    @Test
    void rejectionIsRespectedAndAuditIsTamperEvident() throws Exception {
        String[] s = start().split(" ");
        long approval = awaitApproval(s[0]);
        mvc.perform(post("/api/v1/incidents/" + s[0] + "/approvals/" + approval).header("Authorization", "Bearer " + TOKEN)
                .contentType("application/json").content("{\"approve\":false,\"note\":\"not during peak\"}")).andExpect(status().isOk());
        await().atMost(Duration.ofSeconds(20)).until(() -> incident(s[0]).at("/incident/status").asText().equals("ESCALATED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM steps s JOIN incidents i ON i.id = s.incident_id WHERE i.public_id = ? AND s.kind = 'TOOL_RESULT' AND s.tool = 'rollback_deploy'",
                Integer.class, s[0])).isZero();

        // the database refuses to rewrite history
        assertThatThrownBy(() -> jdbc.update("UPDATE audit_log SET detail = 'nothing happened'")).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_log")).hasMessageContaining("append-only");
        // and if someone bypasses the trigger, verification finds the edited row
        jdbc.execute("ALTER TABLE audit_log DISABLE TRIGGER audit_log_no_update");
        long target = jdbc.queryForObject("SELECT min(id) + 1 FROM audit_log", Long.class);
        jdbc.update("UPDATE audit_log SET detail = 'edited' WHERE id = ?", target);
        jdbc.execute("ALTER TABLE audit_log ENABLE TRIGGER audit_log_no_update");
        JsonNode v = body(mvc.perform(get("/api/v1/audit/verify")));
        assertThat(v.path("valid").asBoolean()).isFalse();
        assertThat(v.path("firstBadRow").asLong()).isEqualTo(target);
        jdbc.execute("ALTER TABLE audit_log DISABLE TRIGGER audit_log_no_update");
        jdbc.execute("TRUNCATE audit_log");
        jdbc.execute("ALTER TABLE audit_log ENABLE TRIGGER audit_log_no_update");
    }

    @Test
    void realEnvironmentIsAdminOnly() throws Exception {
        mvc.perform(post("/api/v1/admin/incidents").contentType("application/json").content("{\"service\":\"llmopt-api\",\"alert\":\"x\"}"))
                .andExpect(status().isUnauthorized());
        // with the token but no Render credentials configured, it refuses rather than guessing
        mvc.perform(post("/api/v1/admin/incidents").header("Authorization", "Bearer " + TOKEN).contentType("application/json")
                .content("{\"service\":\"llmopt-api\",\"alert\":\"x\"}")).andExpect(status().isServiceUnavailable());
        mvc.perform(get("/api/v1/incidents/does-not-exist")).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/incidents").contentType("application/json").content("{\"scenarioId\":\"nope\"}")).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/incidents").contentType("application/json").content("{\"scenarioId\":\"checkout-bad-deploy\",\"scopes\":[\"sudo\"]}"))
                .andExpect(status().isBadRequest());
    }
}
