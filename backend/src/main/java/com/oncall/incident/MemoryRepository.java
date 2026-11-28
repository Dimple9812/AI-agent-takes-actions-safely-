package com.oncall.incident;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

/** Lessons from finished incidents, searchable by the agent in later incidents of the same environment. */
@Repository
public class MemoryRepository {

    private final JdbcTemplate jdbc;

    public MemoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void add(long incidentId, String environment, String service, String outcome, String symptoms, String rootCause, String fix) {
        jdbc.update("INSERT INTO memory_notes (incident_id, environment, service, outcome, symptoms, root_cause, fix) VALUES (?, ?, ?, ?, ?, ?, ?)",
                incidentId, environment, service, outcome, symptoms, rootCause, fix);
    }

    public List<Map<String, Object>> search(String environment, String query, int limit) {
        return jdbc.queryForList("""
                WITH q AS (SELECT NULLIF(replace(plainto_tsquery('english', ?)::text, ' & ', ' | '), '')::tsquery AS tsq)
                SELECT to_char(m.created_at, 'YYYY-MM-DD') AS date, m.service, m.outcome, m.symptoms, m.root_cause, m.fix
                FROM memory_notes m, q
                WHERE m.environment = ? AND q.tsq IS NOT NULL AND m.tsv @@ q.tsq
                ORDER BY ts_rank_cd(m.tsv, q.tsq) DESC, m.id DESC LIMIT ?""", query, environment, limit);
    }
}
