package com.oncall;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oncall.config.AgentProperties;
import com.oncall.env.ScenarioCatalog;
import com.oncall.env.SimulatedEnvironment;

import java.math.BigDecimal;
import java.time.Instant;

public final class TestSupport {
    public static final ObjectMapper JSON = new ObjectMapper();
    public static final ScenarioCatalog SCENARIOS = new ScenarioCatalog(JSON);

    private TestSupport() {
    }

    public static AgentProperties props() {
        return new AgentProperties("", new AgentProperties.Model("http://x", "/chat", "k", "m", BigDecimal.ONE, BigDecimal.TEN, 1024, 0, 10, 0),
                new AgentProperties.Run(14, 2, 60), new AgentProperties.Limits(4, 25, 400),
                new AgentProperties.Render("https://api.render.com/v1", "", "", "srv-abc123=llmopt-api,bad entry,srv-def456=rag-system"));
    }

    public static SimulatedEnvironment env(String scenario) {
        return new SimulatedEnvironment(SimulatedEnvironment.initialState(SCENARIOS.find(scenario).orElseThrow(), JSON),
                Instant.parse("2026-11-28T12:00:00Z"), JSON);
    }
}
