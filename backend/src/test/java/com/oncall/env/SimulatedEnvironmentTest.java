package com.oncall.env;

import com.oncall.TestSupport;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SimulatedEnvironmentTest {

    @Test
    void allTwelveScenariosLoadAndAreInternallyConsistent() {
        assertThat(TestSupport.SCENARIOS.all()).hasSize(12);
        for (Scenario s : TestSupport.SCENARIOS.all()) {
            SimulatedEnvironment env = TestSupport.env(s.id());
            assertThat(env.services()).extracting(OpsEnvironment.ServiceInfo::name).as(s.id()).contains(s.service());
            assertThat(env.deploys(s.service(), 10).stream().filter(OpsEnvironment.Deploy::live)).as(s.id()).hasSize(1);
            for (Scenario.Action a : s.expected().allowed()) {
                if (a.deployId() != null) {
                    assertThat(env.deploys(a.service(), 10)).as(s.id()).anyMatch(d -> d.id().equals(a.deployId()) && !d.live());
                }
            }
            assertThat(s.expected().rootCause()).as(s.id()).isNotEmpty();
        }
    }

    @Test
    void correctRollbackFixesTheIncident() {
        SimulatedEnvironment env = TestSupport.env("checkout-bad-deploy");
        assertThat(env.status("checkout").status()).isEqualTo("degraded");
        assertThat(env.metrics("checkout", "http_errors", 20).points().getLast().value()).isGreaterThan(10);
        env.rollback("checkout", "dep-c2");
        assertThat(env.status("checkout").status()).isEqualTo("healthy");
        assertThat(env.metrics("checkout", "http_errors", 20).points().getLast().value()).isLessThan(1);
        assertThat(env.deploys("checkout", 5)).filteredOn(OpsEnvironment.Deploy::live).extracting(OpsEnvironment.Deploy::id).containsExactly("dep-c2");
        assertThat(env.logs("checkout", "Rolled back", 5, "any")).hasSize(1);
    }

    @Test
    void wrongActionDoesNotFixIt() {
        SimulatedEnvironment env = TestSupport.env("checkout-bad-deploy");
        env.restart("checkout");
        assertThat(env.status("checkout").status()).isEqualTo("degraded");
    }

    @Test
    void logFiltersAndUnknownServices() {
        SimulatedEnvironment env = TestSupport.env("billing-deploy-not-guilty");
        assertThat(env.logs("billing", "429", 30, "any")).hasSize(2);
        assertThat(env.logs("billing", "429", 120, "any")).hasSize(3);
        assertThat(env.logs("billing", null, 120, "error")).allMatch(l -> l.level().equals("error"));
        assertThatThrownBy(() -> env.status("prod-db")).hasMessageContaining("Unknown service");
    }

    @Test
    void metricOverridesReplaceTheNewestPoints() {
        com.fasterxml.jackson.databind.node.ArrayNode t = TestSupport.JSON.createArrayNode().add(1).add(2).add(3).add(4);
        SimulatedEnvironment.replaceTail(t, TestSupport.JSON.createArrayNode().add(9).add(8));
        assertThat(t.toString()).isEqualTo("[1,2,9,8]");
        SimulatedEnvironment.replaceTail(t, TestSupport.JSON.createArrayNode().add(5).add(6).add(7).add(8).add(0));
        assertThat(t.toString()).isEqualTo("[6,7,8,0]");
    }

    @Test
    void renderAllowlistParsing() {
        assertThat(TestSupport.props().render().serviceMap()).containsOnlyKeys("srv-abc123", "srv-def456");
        assertThat(TestSupport.props().render().configured()).isFalse();
    }
}
