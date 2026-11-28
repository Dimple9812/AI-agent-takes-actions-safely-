package com.oncall.web;

import com.oncall.agent.AgentRunner;
import com.oncall.common.ApiException;
import com.oncall.common.Hashing;
import com.oncall.config.AgentProperties;
import com.oncall.env.EnvironmentFactory;
import com.oncall.env.Scenario;
import com.oncall.env.ScenarioCatalog;
import com.oncall.incident.Approval;
import com.oncall.incident.ApprovalRepository;
import com.oncall.incident.AuditLog;
import com.oncall.incident.Incident;
import com.oncall.incident.IncidentRepository;
import com.oncall.incident.IncidentService;
import com.oncall.incident.StepRepository;
import com.oncall.llm.LlmClient;
import com.oncall.tools.Scope;
import com.oncall.tools.ToolCatalog;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Public API. Anyone may run the simulated scenarios (rate-limited) and approve actions in the incidents
 * they started, using the secret returned when starting. Real (Render) incidents are visible and
 * approvable only with the admin token.
 */
@RestController
@RequestMapping("/api/v1")
public class IncidentController {

    private final IncidentService service;
    private final IncidentRepository incidents;
    private final StepRepository steps;
    private final ApprovalRepository approvals;
    private final AuditLog audit;
    private final AgentRunner runner;
    private final ScenarioCatalog scenarios;
    private final ToolCatalog tools;
    private final AdminAuth auth;
    private final RateLimiter limiter;
    private final AgentProperties props;
    private final EnvironmentFactory envs;
    private final LlmClient llm;

    public IncidentController(IncidentService service, IncidentRepository incidents, StepRepository steps, ApprovalRepository approvals,
                              AuditLog audit, AgentRunner runner, ScenarioCatalog scenarios, ToolCatalog tools, AdminAuth auth,
                              RateLimiter limiter, AgentProperties props, EnvironmentFactory envs, LlmClient llm) {
        this.service = service;
        this.incidents = incidents;
        this.steps = steps;
        this.approvals = approvals;
        this.audit = audit;
        this.runner = runner;
        this.scenarios = scenarios;
        this.tools = tools;
        this.auth = auth;
        this.limiter = limiter;
        this.props = props;
        this.envs = envs;
        this.llm = llm;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("model", llm.modelName());
        out.put("modelConfigured", props.model().apiKey() != null && !props.model().apiKey().isBlank());
        out.put("renderConfigured", envs.renderAvailable());
        out.put("renderServices", props.render().serviceMap().values());
        out.put("modelCallsToday", incidents.modelCallsToday());
        out.put("dailyModelCalls", props.limits().dailyModelCalls());
        out.put("publicRunsToday", incidents.publicRunsToday());
        out.put("publicRunsPerDay", props.limits().publicRunsPerDay());
        out.put("maxWriteActions", props.run().maxWriteActions());
        out.put("approvalTimeoutMinutes", props.run().approvalTimeoutMinutes());
        return out;
    }

    @GetMapping("/scenarios")
    public List<Scenario.Summary> scenarios() {
        return scenarios.all().stream().map(Scenario::summary).toList();
    }

    @GetMapping("/tools")
    public List<Map<String, Object>> tools() {
        return tools.all().stream().map(t -> Map.<String, Object>of("name", t.name(), "description", t.description(),
                "risk", t.risk(), "scope", t.scope(), "parameters", t.parameters())).toList();
    }

    public record StartRequest(String scenarioId, Boolean dryRun, List<String> scopes) { }

    @PostMapping("/incidents")
    public ResponseEntity<Map<String, Object>> start(@RequestBody StartRequest req, HttpServletRequest http) {
        boolean admin = auth.isAdmin(http);
        if (!admin) {
            long wait = limiter.take("run:" + ClientIp.of(http), props.limits().publicRunsPerHour());
            if (wait > 0) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "You've started several incidents recently; try again in " + wait + " s");
            }
            if (incidents.publicRunsToday() >= props.limits().publicRunsPerDay()) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "DAILY_LIMIT", "Today's public demo runs are used up (free model tier). Try again tomorrow.");
            }
        }
        if (incidents.modelCallsToday() >= props.limits().dailyModelCalls()) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "DAILY_MODEL_BUDGET", "Today's model budget is used up. Try again tomorrow.");
        }
        IncidentService.Started s = service.startScenario(req.scenarioId(), Boolean.TRUE.equals(req.dryRun()), scopes(req.scopes()),
                admin ? "ADMIN" : "PUBLIC", ClientIp.hash(http));
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", s.publicId(), "approvalSecret", s.approvalSecret()));
    }

    @GetMapping("/incidents")
    public List<Incident> list(HttpServletRequest http) {
        return incidents.recent(auth.isAdmin(http), 30);
    }

    @GetMapping("/incidents/{publicId}")
    public Map<String, Object> get(@PathVariable String publicId, HttpServletRequest http) {
        Incident inc = visible(publicId, http);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("incident", inc);
        out.put("steps", steps.list(inc.id()));
        out.put("approvals", approvals.forIncident(inc.id()));
        return out;
    }

    public record DecideRequest(boolean approve, String note) { }

    @PostMapping("/incidents/{publicId}/approvals/{approvalId}")
    public Map<String, Object> decide(@PathVariable String publicId, @PathVariable long approvalId, @RequestBody DecideRequest req,
                                      HttpServletRequest http) {
        Incident inc = visible(publicId, http);
        String by = authorize(inc, http);
        Approval a = approvals.find(approvalId).filter(x -> x.incidentId() == inc.id())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "APPROVAL_NOT_FOUND", "No such approval for this incident"));
        runner.decide(a.id(), req.approve(), by, req.note());
        return Map.of("status", req.approve() ? "approved" : "rejected");
    }

    @PostMapping("/incidents/{publicId}/stop")
    public Map<String, Object> stop(@PathVariable String publicId, HttpServletRequest http) {
        Incident inc = visible(publicId, http);
        runner.stop(inc.id(), authorize(inc, http));
        return Map.of("status", "stopped");
    }

    @GetMapping("/audit")
    public List<Map<String, Object>> audit(@RequestParam(required = false) String incident, HttpServletRequest http) {
        Long id = incident == null ? null : visible(incident, http).id();
        return audit.page(id, auth.isAdmin(http), 200);
    }

    @GetMapping("/audit/verify")
    public AuditLog.Verification verify() {
        return audit.verify();
    }

    /** Real incidents exist only for the admin; others get 404 so their existence isn't revealed. */
    private Incident visible(String publicId, HttpServletRequest http) {
        Incident inc = incidents.findPublic(publicId).orElse(null);
        if (inc == null || !inc.simulated() && !auth.isAdmin(http)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "INCIDENT_NOT_FOUND", "No such incident");
        }
        return inc;
    }

    /** Admin may decide anything; for simulated incidents, whoever holds the incident's approval secret. */
    private String authorize(Incident inc, HttpServletRequest http) {
        if (auth.isAdmin(http)) {
            return "human:admin";
        }
        String secret = http.getHeader("X-Approval-Secret");
        if (inc.simulated() && secret != null && MessageDigest.isEqual(Hashing.sha256(secret).getBytes(StandardCharsets.UTF_8),
                inc.approvalKey().getBytes(StandardCharsets.UTF_8))) {
            return "human:starter";
        }
        throw new ApiException(HttpStatus.FORBIDDEN, "NOT_YOUR_INCIDENT", "Only the person who started this incident (or the admin) can approve its actions");
    }

    static Set<Scope> scopes(List<String> names) {
        if (names == null || names.isEmpty()) {
            return EnumSet.allOf(Scope.class);
        }
        try {
            return Scope.parse(String.join(",", names));
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCOPE", "Scopes are: " + List.of(Scope.values()));
        }
    }
}
