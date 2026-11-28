package com.oncall.env;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.oncall.common.ApiException;
import com.oncall.config.AgentProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;

@Component
public class EnvironmentFactory {

    private final AgentProperties props;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public EnvironmentFactory(AgentProperties props, ObjectMapper json) {
        this.props = props;
        this.json = json;
    }

    public OpsEnvironment simulated(ObjectNode state, Instant startedAt) {
        return new SimulatedEnvironment(state, startedAt, json);
    }

    public boolean renderAvailable() {
        return props.render().configured();
    }

    public OpsEnvironment render() {
        if (!renderAvailable()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "RENDER_NOT_CONFIGURED",
                    "Real Render access is not configured (RENDER_API_KEY, RENDER_OWNER_ID, AGENT_RENDER_SERVICES)");
        }
        return new RenderEnvironment(props.render(), json, http);
    }
}
