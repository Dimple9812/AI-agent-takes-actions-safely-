package com.oncall.incident;

import com.oncall.agent.AgentRunner;
import com.oncall.common.ApiException;
import com.oncall.common.Hashing;
import com.oncall.env.EnvironmentFactory;
import com.oncall.env.OpsEnvironment;
import com.oncall.env.Scenario;
import com.oncall.env.ScenarioCatalog;
import com.oncall.env.SimulatedEnvironment;
import com.oncall.tools.Scope;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Set;

@Service
public class IncidentService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final IncidentRepository incidents;
    private final ScenarioCatalog scenarios;
    private final EnvironmentFactory envs;
    private final AgentRunner runner;
    private final ObjectMapper json;

    public IncidentService(IncidentRepository incidents, ScenarioCatalog scenarios, EnvironmentFactory envs, AgentRunner runner, ObjectMapper json) {
        this.incidents = incidents;
        this.scenarios = scenarios;
        this.envs = envs;
        this.runner = runner;
        this.json = json;
    }

    /** id + the one-time approval secret (only its hash is stored). */
    public record Started(long id, String publicId, String approvalSecret) { }

    public Started startScenario(String scenarioId, boolean dryRun, Set<Scope> scopes, String startedBy, String clientHash) {
        Scenario s = scenarios.find(scenarioId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SCENARIO_NOT_FOUND", "No scenario '" + scenarioId + "'"));
        return create("SIMULATED", s.id(), s.service(), s.title(), s.alert(), dryRun, scopes, startedBy, clientHash,
                SimulatedEnvironment.initialState(s, json));
    }

    public Started startReal(String service, String alert, boolean dryRun, Set<Scope> scopes) {
        OpsEnvironment env = envs.render();
        if (env.services().stream().noneMatch(x -> x.name().equals(service))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_SERVICE", "Service '" + service + "' is not on the allowlist");
        }
        if (alert == null || alert.isBlank() || alert.length() > 1000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ALERT", "Describe the alert in 1 to 1000 characters");
        }
        return create("RENDER", null, service, "Investigation of " + service, alert.strip(), dryRun, scopes, "ADMIN", null, null);
    }

    private Started create(String environment, String scenarioId, String service, String title, String alert, boolean dryRun,
                           Set<Scope> scopes, String startedBy, String clientHash, com.fasterxml.jackson.databind.node.ObjectNode state) {
        Set<Scope> granted = scopes == null || scopes.isEmpty() ? EnumSet.allOf(Scope.class) : EnumSet.copyOf(scopes);
        granted.add(Scope.READ); // finishing and listing are always allowed
        String publicId = token(12);
        String secret = token(24);
        long id = incidents.create(publicId, Hashing.sha256(secret), environment, scenarioId, service, title, alert,
                dryRun ? "DRY_RUN" : "EXECUTE", Scope.format(granted), startedBy, clientHash, state);
        runner.start(id);
        return new Started(id, publicId, secret);
    }

    static String token(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}
