package com.oncall.incident;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class ApprovalRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final RowMapper<Approval> mapper;

    public ApprovalRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
        this.mapper = (rs, i) -> new Approval(rs.getLong("id"), rs.getLong("incident_id"), rs.getString("tool_call_id"), rs.getString("tool"),
                read(rs.getString("args")), rs.getString("reason"), rs.getString("status"), IncidentRepository.ts(rs.getTimestamp("requested_at")),
                IncidentRepository.ts(rs.getTimestamp("decided_at")), rs.getString("decided_by"), rs.getString("note"));
    }

    public long create(long incidentId, String toolCallId, String tool, JsonNode args, String reason) {
        return jdbc.queryForObject("INSERT INTO approvals (incident_id, tool_call_id, tool, args, reason, status) VALUES (?, ?, ?, ?::jsonb, ?, 'PENDING') RETURNING id",
                Long.class, incidentId, toolCallId, tool, args.toString(), reason);
    }

    public Optional<Approval> find(long id) {
        return jdbc.query("SELECT * FROM approvals WHERE id = ?", mapper, id).stream().findFirst();
    }

    public List<Approval> forIncident(long incidentId) {
        return jdbc.query("SELECT * FROM approvals WHERE incident_id = ? ORDER BY id", mapper, incidentId);
    }

    public List<Approval> pending(long incidentId) {
        return jdbc.query("SELECT * FROM approvals WHERE incident_id = ? AND status = 'PENDING' ORDER BY id", mapper, incidentId);
    }

    /** Decides a pending approval exactly once; false if it was already decided (double click, race). */
    public boolean decide(long id, String status, String by, String note) {
        return jdbc.update("UPDATE approvals SET status = ?, decided_at = now(), decided_by = ?, note = ? WHERE id = ? AND status = 'PENDING'",
                status, by, note, id) == 1;
    }

    public int expireOlderThan(int minutes) {
        return jdbc.update("UPDATE approvals SET status = 'EXPIRED', decided_at = now(), decided_by = 'system' WHERE status = 'PENDING' AND requested_at < now() - make_interval(mins => ?)",
                minutes);
    }

    public List<Long> incidentsWithExpired() {
        return jdbc.queryForList("""
                SELECT DISTINCT a.incident_id FROM approvals a JOIN incidents i ON i.id = a.incident_id
                WHERE a.status = 'EXPIRED' AND i.status = 'AWAITING_APPROVAL'""", Long.class);
    }

    private JsonNode read(String s) {
        try {
            return s == null ? null : json.readTree(s);
        } catch (Exception e) {
            return null;
        }
    }
}
