package com.oncall.incident;

import com.fasterxml.jackson.databind.JsonNode;

public record Approval(long id, long incidentId, String toolCallId, String tool, JsonNode args, String reason, String status,
                       String requestedAt, String decidedAt, String decidedBy, String note) {
}
