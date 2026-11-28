package com.oncall.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SecretsTest {
    @Test
    void masksCommonCredentialShapes() {
        String s = Secrets.mask("key sk-abc123def456ghi and rnd_ABCDEFGHIJ12 and AIzaSyA1234567890abcdefghijk and Bearer eyJhbGciOi.x.y "
                + "DB_PASSWORD=hunter22 api_key: \"q$w\\e1234\"");
        assertThat(s).doesNotContain("sk-abc123", "rnd_ABCD", "AIzaSy", "eyJhbG", "hunter22", "q$w").contains("[REDACTED]");
        assertThat(Secrets.mask("GET /health 200 3ms")).isEqualTo("GET /health 200 3ms");
    }
}
