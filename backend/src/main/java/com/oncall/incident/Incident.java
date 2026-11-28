package com.oncall.incident;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.math.BigDecimal;

public record Incident(long id, String publicId, @JsonIgnore String approvalKey, String createdAt, String finishedAt,
                       String environment, String scenarioId, String service, String title, String alert, String mode,
                       String scopes, String status, String startedBy, String summary, String rootCause, int modelCalls,
                       long inputTokens, long outputTokens, BigDecimal costUsd, String error) {

    public boolean simulated() {
        return "SIMULATED".equals(environment);
    }

    public boolean finished() {
        return switch (status) {
            case "RESOLVED", "ESCALATED", "FALSE_ALARM", "FAILED", "STOPPED" -> true;
            default -> false;
        };
    }
}
