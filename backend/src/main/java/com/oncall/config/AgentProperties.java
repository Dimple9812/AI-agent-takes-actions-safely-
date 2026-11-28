package com.oncall.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

@Validated
@ConfigurationProperties(prefix = "agent")
public record AgentProperties(String adminToken, @NotNull @Valid Model model, @NotNull @Valid Run run,
                              @NotNull @Valid Limits limits, @NotNull @Valid Render render) {

    public record Model(@NotBlank String baseUrl, @NotBlank String completionsPath, String apiKey, @NotBlank String name,
                        @NotNull @DecimalMin("0") BigDecimal inputPricePer1m, @NotNull @DecimalMin("0") BigDecimal outputPricePer1m,
                        @Min(256) int maxOutputTokens, @Min(0) long minIntervalMs, @Min(5) int timeoutSeconds, @Min(0) int maxRetries) {
    }

    public record Run(@Min(3) int maxSteps, @Min(0) int maxWriteActions, @Min(1) int approvalTimeoutMinutes) {
    }

    public record Limits(@Min(1) int publicRunsPerHour, @Min(1) int publicRunsPerDay, @Min(1) int dailyModelCalls) {
    }

    public record Render(@NotBlank String baseUrl, String apiKey, String ownerId, String services) {
        /** "srv-a=llmopt-api,srv-b=rag-system" -> {srv-a: llmopt-api, ...}; malformed entries are ignored. */
        public Map<String, String> serviceMap() {
            Map<String, String> out = new LinkedHashMap<>();
            if (services == null) {
                return out;
            }
            for (String part : services.split(",")) {
                String[] kv = part.trim().split("=", 2);
                if (kv.length == 2 && kv[0].trim().matches("srv-[a-z0-9]+") && kv[1].trim().matches("[A-Za-z0-9._-]{1,63}")) {
                    out.put(kv[0].trim(), kv[1].trim());
                }
            }
            return out;
        }

        public boolean configured() {
            return apiKey != null && !apiKey.isBlank() && ownerId != null && !ownerId.isBlank() && !serviceMap().isEmpty();
        }
    }

    public boolean adminEnabled() {
        return adminToken != null && !adminToken.isBlank();
    }

    @AssertTrue(message = "agent.admin-token must be blank (admin disabled) or at least 32 characters")
    public boolean isAdminTokenStrong() {
        return !adminEnabled() || adminToken.length() >= 32;
    }
}
