package com.orchestrator.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HmacSignerTest {

    @Test
    void signatureIsDeterministicAndSensitiveToTimestampAndPayload() {
        String secret = "whsec_test_secret_123";
        String payload = "{\"eventId\":\"123\",\"status\":\"SUCCESS\"}";

        String sig1 = HmacSigner.sign(secret, 1700000000L, payload);
        String sig2 = HmacSigner.sign(secret, 1700000000L, payload);
        String diffTs = HmacSigner.sign(secret, 1700000001L, payload);
        String diffPayload = HmacSigner.sign(secret, 1700000000L, payload + " ");

        assertThat(sig1).startsWith("v1=").hasSize(67);
        assertThat(sig1).isEqualTo(sig2);
        assertThat(sig1).isNotEqualTo(diffTs);
        assertThat(sig1).isNotEqualTo(diffPayload);
    }
}
