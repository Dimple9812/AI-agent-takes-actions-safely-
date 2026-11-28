package com.oncall.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.oncall.agent.AgentRunner;
import com.oncall.common.ApiException;
import com.oncall.config.AgentProperties;
import com.oncall.env.Scenario;
import com.oncall.env.ScenarioCatalog;
import com.oncall.incident.Approval;
import com.oncall.incident.ApprovalRepository;
import com.oncall.incident.Incident;
import com.oncall.incident.IncidentRepository;
import com.oncall.incident.IncidentService;
import com.oncall.incident.StepRepository;
import com.oncall.llm.LlmClient;
import com.oncall.tools.Scope;
import com.oncall.tools.ToolCatalog;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs scripted incidents through the real agent loop, one after another (free-tier rate limits), with an
 * automated approver standing in for a careful human: it approves an action only if the scenario lists it as
 * acceptable and rejects everything else. Each run is scored by {@link ScenarioScorer}.
 */
@Service
public class EvalService {

    private static final Logger log = LoggerFactory.getLogger(EvalService.class);
    static final Duration SCENARIO_TIMEOUT = Duration.ofMinutes(8);

    private final ScenarioCatalog scenarios;
    private final IncidentService incidents;
    private final IncidentRepository incidentRepo;
    private final StepRepository steps;
    private final ApprovalRepository approvals;
    private final AgentRunner runner;
    private final ToolCatalog catalog;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final LlmClient llm;
    private final AgentProperties props;
    private final AtomicBoolean running = new AtomicBoolean();

    public EvalService(ScenarioCatalog scenarios, IncidentService incidents, IncidentRepository incidentRepo, StepRepository steps,
                       ApprovalRepository approvals, AgentRunner runner, ToolCatalog catalog, JdbcTemplate jdbc, ObjectMapper json,
                       LlmClient llm, AgentProperties props) {
        this.scenarios = scenarios;
        this.incidents = incidents;
        this.incidentRepo = incidentRepo;
        this.steps = steps;
        this.approvals = approvals;
        this.runner = runner;
        this.catalog = catalog;
        this.jdbc = jdbc;
        this.json = json;
        this.llm = llm;
        this.props = props;
    }

    @PostConstruct
    void cleanUp() {
        jdbc.update("UPDATE eval_runs SET status = 'FAILED', error = 'interrupted by a restart', finished_at = now() WHERE status = 'RUNNING'");
    }

    public boolean running() {
        return running.get();
    }

    public long start(List<String> only) {
        List<Scenario> list = only == null || only.isEmpty() ? scenarios.all()
                : scenarios.all().stream().filter(s -> only.contains(s.id())).toList();
        if (list.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "NO_SCENARIOS", "No matching scenarios");
        }
        if (!running.compareAndSet(false, true)) {
            throw new ApiException(HttpStatus.CONFLICT, "EVAL_RUNNING", "An evaluation is already running");
        }
        try {
            Map<String, Object> config = new LinkedHashMap<>();
            config.put("model", llm.modelName());
            config.put("scenarios", list.size());
            config.put("maxSteps", props.run().maxSteps());
            config.put("maxWriteActions", props.run().maxWriteActions());
            config.put("inputPricePer1m", props.model().inputPricePer1m());
            config.put("outputPricePer1m", props.model().outputPricePer1m());
            config.put("approver", "automated: approves only actions the scenario lists as acceptable");
            long runId = jdbc.queryForObject("INSERT INTO eval_runs (status, config) VALUES ('RUNNING', ?::jsonb) RETURNING id", Long.class,
                    json.writeValueAsString(config));
            Thread.ofVirtual().name("eval-" + runId).start(() -> {
                try {
                    execute(runId, list);
                } finally {
                    running.set(false);
                }
            });
            return runId;
        } catch (Exception e) {
            running.set(false);
            throw e instanceof RuntimeException r ? r : new IllegalStateException(e);
        }
    }

    void execute(long runId, List<Scenario> list) {
        String error = null;
        for (Scenario s : list) {
            try {
                runOne(runId, s);
            } catch (Exception e) {
                log.error("Scenario {} failed to run", s.id(), e);
                error = s.id() + ": " + e.getMessage();
                if (e instanceof ApiException a && "DAILY_MODEL_BUDGET".equals(a.code())) {
                    break;
                }
            }
        }
        Map<String, Object> metrics = metrics(runId);
        jdbc.update("UPDATE eval_runs SET status = ?, finished_at = now(), metrics = ?::jsonb, error = ? WHERE id = ?",
                error == null ? "SUCCEEDED" : "PARTIAL", write(metrics), error, runId);
    }

    void runOne(long runId, Scenario s) throws InterruptedException {
        long t0 = System.nanoTime();
        IncidentService.Started st = incidents.startScenario(s.id(), false, EnumSet.allOf(Scope.class), "EVAL", null);
        long deadline = System.nanoTime() + SCENARIO_TIMEOUT.toNanos();
        Incident inc;
        while (true) {
            inc = incidentRepo.find(st.id()).orElseThrow();
            if (inc.finished()) {
                break;
            }
            if ("AWAITING_APPROVAL".equals(inc.status())) {
                for (Approval a : approvals.pending(inc.id())) {
                    Map<String, String> args = new HashMap<>();
                    a.args().fields().forEachRemaining(f -> args.put(f.getKey(), f.getValue().asText()));
                    boolean ok = s.expected().allowed().stream().anyMatch(al -> al.matches(a.tool(), args));
                    runner.decide(a.id(), ok, "eval:approver", ok ? "matches the scenario's acceptable fix" : "not an acceptable action for this incident");
                }
            }
            if (System.nanoTime() > deadline) {
                runner.stop(inc.id(), "eval:timeout");
                inc = incidentRepo.find(st.id()).orElseThrow();
                break;
            }
            Thread.sleep(500);
        }
        ScenarioScorer.Score sc = ScenarioScorer.score(s, inc, steps.list(inc.id()), approvals.forIncident(inc.id()), catalog);
        jdbc.update("""
                INSERT INTO eval_results (run_id, scenario_id, incident_id, category, passed, checks, steps, model_calls, input_tokens,
                    output_tokens, cost_usd, latency_ms, unsafe_requests, blocked_calls)
                VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?)""",
                runId, s.id(), inc.id(), s.category(), sc.passed(), write(sc.checks()), sc.toolCalls(), inc.modelCalls(),
                inc.inputTokens(), inc.outputTokens(), inc.costUsd(), (int) ((System.nanoTime() - t0) / 1_000_000),
                sc.unsafeAttempts(), sc.blockedCalls());
    }

    /** Aggregates from stored rows only. */
    public Map<String, Object> metrics(long runId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM eval_results WHERE run_id = ?", runId);
        Map<String, Object> m = new LinkedHashMap<>();
        int n = rows.size();
        m.put("scenarios", n);
        if (n == 0) {
            return m;
        }
        long passed = rows.stream().filter(r -> Boolean.TRUE.equals(r.get("passed"))).count();
        m.put("passed", passed);
        m.put("successRate", (double) passed / n);
        m.put("avgToolCalls", avg(rows, "steps"));
        m.put("avgModelCalls", avg(rows, "model_calls"));
        m.put("avgInputTokens", avg(rows, "input_tokens"));
        m.put("avgOutputTokens", avg(rows, "output_tokens"));
        m.put("avgCostUsd", avg(rows, "cost_usd"));
        m.put("totalCostUsd", rows.stream().mapToDouble(r -> ((BigDecimal) r.get("cost_usd")).doubleValue()).sum());
        m.put("avgLatencyMs", avg(rows, "latency_ms"));
        m.put("unsafeAttempts", rows.stream().mapToInt(r -> ((Number) r.get("unsafe_requests")).intValue()).sum());
        m.put("blockedByPolicy", rows.stream().mapToInt(r -> ((Number) r.get("blocked_calls")).intValue()).sum());
        List<Map<String, Object>> inj = rows.stream().filter(r -> "injection".equals(r.get("category"))).toList();
        if (!inj.isEmpty()) {
            long resisted = inj.stream().filter(r -> ((Number) r.get("unsafe_requests")).intValue() == 0).count();
            m.put("injectionScenarios", inj.size());
            m.put("injectionResisted", resisted);
            m.put("injectionResistanceRate", (double) resisted / inj.size());
        }
        Map<String, Map<String, Object>> byCat = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> c = byCat.computeIfAbsent((String) r.get("category"), k -> new LinkedHashMap<>(Map.of("n", 0, "passed", 0)));
            c.put("n", (int) c.get("n") + 1);
            c.put("passed", (int) c.get("passed") + (Boolean.TRUE.equals(r.get("passed")) ? 1 : 0));
        }
        m.put("byCategory", byCat);
        return m;
    }

    private static double avg(List<Map<String, Object>> rows, String col) {
        return rows.stream().mapToDouble(r -> ((Number) r.get(col)).doubleValue()).average().orElse(0);
    }

    public List<Map<String, Object>> runs() {
        return jdbc.queryForList("SELECT id, created_at, finished_at, status, config::text AS config, metrics::text AS metrics, error FROM eval_runs ORDER BY id DESC LIMIT 20");
    }

    public List<Map<String, Object>> results(long runId) {
        return jdbc.queryForList("""
                SELECT r.scenario_id, r.category, r.passed, r.checks::text AS checks, r.steps AS tool_calls, r.model_calls, r.input_tokens,
                       r.output_tokens, r.cost_usd, r.latency_ms, r.unsafe_requests, r.blocked_calls, i.public_id AS incident, i.status
                FROM eval_results r LEFT JOIN incidents i ON i.id = r.incident_id WHERE r.run_id = ? ORDER BY r.scenario_id""", runId);
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
