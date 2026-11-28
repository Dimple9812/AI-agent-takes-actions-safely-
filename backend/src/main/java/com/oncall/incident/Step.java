package com.oncall.incident;

import com.fasterxml.jackson.databind.JsonNode;

public record Step(long id, int seq, String at, String kind, String tool, JsonNode args, String content, String decision,
                   String risk, boolean flagged) {
}
