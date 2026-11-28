package com.oncall.incident;

import com.fasterxml.jackson.databind.JsonNode;
import com.oncall.common.Hashing;
import com.oncall.common.Secrets;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

/**
 * Append-only, hash-chained record of every decision about an action: requested, allowed, blocked, dry-run,
 * approved, rejected, executed, failed. hash = sha256(prev_hash | at | actor | action | tool | args | decision | detail),
 * so altering or removing a row breaks verification of every row after it. The database also refuses
 * UPDATE and DELETE on the table (trigger).
 */
@Repository
public class AuditLog {

    static final String GENESIS = "0".repeat(64);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public AuditLog(JdbcTemplate jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    public void record(Long incidentId, String environment, String actor, String action, String tool, JsonNode args, String decision, String detail) {
        String argsText = args == null ? null : Secrets.mask(args.toString());
        String d = detail == null ? null : Secrets.mask(detail.length() > 2000 ? detail.substring(0, 2000) : detail);
        tx.executeWithoutResult(s -> {
            // one writer at a time, so each row chains to the true previous row
            jdbc.execute("SELECT pg_advisory_xact_lock(727274)");
            String prev = jdbc.query("SELECT hash FROM audit_log ORDER BY id DESC LIMIT 1", rs -> rs.next() ? rs.getString(1) : GENESIS);
            // hash what Postgres will store and return: jsonb normalises key order and spacing
            String args0 = argsText == null ? null : jdbc.queryForObject("SELECT ?::jsonb::text", String.class, argsText);
            String at = jdbc.queryForObject("SELECT to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.US\"Z\"')", String.class);
            String hash = hash(prev, at, actor, action, tool, args0, decision, d);
            jdbc.update("""
                    INSERT INTO audit_log (at, incident_id, environment, actor, action, tool, args, decision, detail, prev_hash, hash)
                    VALUES (?::timestamptz, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?)""",
                    at, incidentId, environment, actor, action, tool, args0, decision, d, prev, hash);
        });
    }

    static String hash(String prev, String at, String actor, String action, String tool, String args, String decision, String detail) {
        return Hashing.sha256(String.join("|", prev, at, actor, action, nz(tool), nz(args), nz(decision), nz(detail)));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    public List<Map<String, Object>> page(Long incidentId, boolean includeReal, int limit) {
        return jdbc.queryForList("""
                SELECT a.id, to_char(a.at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"') AS at, i.public_id AS incident, a.environment,
                       a.actor, a.action, a.tool, a.args::text AS args, a.decision, a.detail, a.prev_hash, a.hash
                FROM audit_log a LEFT JOIN incidents i ON i.id = a.incident_id
                WHERE (?::bigint IS NULL OR a.incident_id = ?) AND (? OR a.environment IS DISTINCT FROM 'RENDER')
                ORDER BY a.id DESC LIMIT ?""", incidentId, incidentId, includeReal, limit);
    }

    /** Recomputes the whole chain. */
    public Verification verify() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, to_char(at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"') AS at, actor, action, tool, args::text AS args,
                       decision, detail, prev_hash, hash FROM audit_log ORDER BY id""");
        String prev = GENESIS;
        for (Map<String, Object> r : rows) {
            String expect = hash(prev, (String) r.get("at"), (String) r.get("actor"), (String) r.get("action"), (String) r.get("tool"),
                    (String) r.get("args"), (String) r.get("decision"), (String) r.get("detail"));
            if (!prev.equals(r.get("prev_hash")) || !expect.equals(r.get("hash"))) {
                return new Verification(false, rows.size(), ((Number) r.get("id")).longValue());
            }
            prev = (String) r.get("hash");
        }
        return new Verification(true, rows.size(), null);
    }

    public record Verification(boolean valid, int rows, Long firstBadRow) { }
}
