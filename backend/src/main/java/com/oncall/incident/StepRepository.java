package com.oncall.incident;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class StepRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public StepRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public long add(long incidentId, String kind, String tool, JsonNode args, String content, String decision, String risk, boolean flagged) {
        return jdbc.queryForObject("""
                INSERT INTO steps (incident_id, seq, kind, tool, args, content, decision, risk, flagged)
                VALUES (?, (SELECT coalesce(max(seq), 0) + 1 FROM steps WHERE incident_id = ?), ?, ?, ?::jsonb, ?, ?, ?, ?)
                RETURNING id""", Long.class, incidentId, incidentId, kind, tool, args == null ? null : args.toString(),
                content, decision, risk, flagged);
    }

    public List<Step> list(long incidentId) {
        return jdbc.query("SELECT id, seq, at, kind, tool, args::text, content, decision, risk, flagged FROM steps WHERE incident_id = ? ORDER BY seq",
                (rs, i) -> new Step(rs.getLong(1), rs.getInt(2), IncidentRepository.ts(rs.getTimestamp(3)), rs.getString(4), rs.getString(5),
                        read(rs.getString(6)), rs.getString(7), rs.getString(8), rs.getString(9), rs.getBoolean(10)), incidentId);
    }

    public int count(long incidentId, String kind) {
        return jdbc.queryForObject("SELECT count(*) FROM steps WHERE incident_id = ? AND kind = ?", Integer.class, incidentId, kind);
    }

    private JsonNode read(String s) {
        try {
            return s == null ? null : json.readTree(s);
        } catch (Exception e) {
            return null;
        }
    }
}
