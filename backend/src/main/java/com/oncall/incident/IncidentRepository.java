package com.oncall.incident;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

@Repository
public class IncidentRepository {

    private static final String COLS = """
            id, public_id, approval_key, created_at, finished_at, environment, scenario_id, service, title, alert, mode, scopes, status,
            started_by, summary, root_cause, model_calls, input_tokens, output_tokens, cost_usd, error""";
    private static final RowMapper<Incident> MAPPER = (rs, i) -> new Incident(rs.getLong(1), rs.getString(2), rs.getString(3),
            ts(rs.getTimestamp(4)), ts(rs.getTimestamp(5)), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9),
            rs.getString(10), rs.getString(11), rs.getString(12), rs.getString(13), rs.getString(14), rs.getString(15), rs.getString(16),
            rs.getInt(17), rs.getLong(18), rs.getLong(19), rs.getBigDecimal(20), rs.getString(21));

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public IncidentRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    static String ts(Timestamp t) {
        return t == null ? null : t.toInstant().toString();
    }

    public long create(String publicId, String approvalKey, String environment, String scenarioId, String service, String title,
                       String alert, String mode, String scopes, String startedBy, String clientHash, ObjectNode simState) {
        return jdbc.queryForObject("""
                INSERT INTO incidents (public_id, approval_key, environment, scenario_id, service, title, alert, mode, scopes, status,
                    started_by, client_hash, sim_state)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'RUNNING', ?, ?, ?::jsonb) RETURNING id""", Long.class,
                publicId, approvalKey, environment, scenarioId, service, title, alert, mode, scopes, startedBy, clientHash,
                simState == null ? null : simState.toString());
    }

    public Optional<Incident> find(long id) {
        return jdbc.query("SELECT " + COLS + " FROM incidents WHERE id = ?", MAPPER, id).stream().findFirst();
    }

    public Optional<Incident> findPublic(String publicId) {
        return jdbc.query("SELECT " + COLS + " FROM incidents WHERE public_id = ?", MAPPER, publicId).stream().findFirst();
    }

    public List<Incident> recent(boolean includeReal, int limit) {
        return jdbc.query("SELECT " + COLS + " FROM incidents WHERE started_by <> 'EVAL' AND (? OR environment = 'SIMULATED') ORDER BY id DESC LIMIT ?",
                MAPPER, includeReal, limit);
    }

    public ArrayNode conversation(long id) {
        try {
            return (ArrayNode) json.readTree(jdbc.queryForObject("SELECT conversation::text FROM incidents WHERE id = ?", String.class, id));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public Optional<ObjectNode> simState(long id) {
        String s = jdbc.queryForObject("SELECT sim_state::text FROM incidents WHERE id = ?", String.class, id);
        try {
            return s == null ? Optional.empty() : Optional.of((ObjectNode) json.readTree(s));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Saves the conversation, environment state and usage after a model turn. */
    public void saveProgress(long id, ArrayNode conversation, ObjectNode simState, int inTokens, int outTokens, BigDecimal cost) {
        jdbc.update("""
                UPDATE incidents SET conversation = ?::jsonb, sim_state = coalesce(?::jsonb, sim_state), model_calls = model_calls + 1,
                    input_tokens = input_tokens + ?, output_tokens = output_tokens + ?, cost_usd = cost_usd + ? WHERE id = ?""",
                conversation.toString(), simState == null ? null : simState.toString(), inTokens, outTokens, cost, id);
    }

    public void saveState(long id, ArrayNode conversation, ObjectNode simState) {
        jdbc.update("UPDATE incidents SET conversation = ?::jsonb, sim_state = coalesce(?::jsonb, sim_state) WHERE id = ?",
                conversation.toString(), simState == null ? null : simState.toString(), id);
    }

    public void setStatus(long id, String status) {
        jdbc.update("UPDATE incidents SET status = ? WHERE id = ?", status, id);
    }

    /** Moves RUNNING -> given status only if still in the expected status (guards double resume). */
    public boolean transition(long id, String from, String to) {
        return jdbc.update("UPDATE incidents SET status = ? WHERE id = ? AND status = ?", to, id, from) == 1;
    }

    public void finish(long id, String status, String summary, String rootCause, String error) {
        jdbc.update("UPDATE incidents SET status = ?, summary = ?, root_cause = ?, error = ?, finished_at = now() WHERE id = ?",
                status, summary, rootCause, error, id);
    }

    public long modelCallsToday() {
        return jdbc.queryForObject("SELECT coalesce(sum(model_calls), 0) FROM incidents WHERE created_at >= date_trunc('day', now())", Long.class);
    }

    public long publicRunsToday() {
        return jdbc.queryForObject("SELECT count(*) FROM incidents WHERE started_by = 'PUBLIC' AND created_at >= date_trunc('day', now())", Long.class);
    }

    /** Runs interrupted by a restart can't continue: their thread is gone. */
    public int failInterrupted() {
        return jdbc.update("UPDATE incidents SET status = 'FAILED', error = 'Interrupted by a server restart', finished_at = now() WHERE status = 'RUNNING'");
    }
}
