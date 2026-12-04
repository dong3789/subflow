package com.subflow.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WebhookSignerTest {

    private static final String SECRET = "unit-test-secret";
    private static final String BODY = "{\"eventId\":\"e1\"}";
    private static final Instant NOW = Instant.parse("2026-12-04T00:00:00Z");
    private static final Duration TOLERANCE = Duration.ofMinutes(5);

    private String sign(Instant at) {
        return WebhookSigner.sign(SECRET, at, BODY);
    }

    @Test
    @DisplayName("서명한 본문은 검증을 통과한다")
    void validSignature() {
        assertThat(WebhookSigner.verify(SECRET, sign(NOW), BODY, NOW, TOLERANCE)).isTrue();
    }

    @Test
    @DisplayName("본문·시크릿이 다르면 거부한다")
    void tamperedBodyOrSecret() {
        assertThat(WebhookSigner.verify(SECRET, sign(NOW), BODY + " ", NOW, TOLERANCE)).isFalse();
        assertThat(WebhookSigner.verify("other", sign(NOW), BODY, NOW, TOLERANCE)).isFalse();
    }

    @Test
    @DisplayName("시각이 허용 오차를 벗어나면 과거·미래 모두 거부하고, 경계 안은 허용한다")
    void timestampTolerance() {
        assertThat(WebhookSigner.verify(SECRET, sign(NOW.minus(Duration.ofMinutes(5))), BODY, NOW, TOLERANCE)).isTrue();
        assertThat(WebhookSigner.verify(SECRET, sign(NOW.minus(Duration.ofMinutes(6))), BODY, NOW, TOLERANCE)).isFalse();
        assertThat(WebhookSigner.verify(SECRET, sign(NOW.plus(Duration.ofMinutes(5))), BODY, NOW, TOLERANCE)).isTrue();
        assertThat(WebhookSigner.verify(SECRET, sign(NOW.plus(Duration.ofMinutes(6))), BODY, NOW, TOLERANCE)).isFalse();
    }

    @Test
    @DisplayName("헤더가 깨졌거나 시크릿이 비어 있으면 예외 없이 거부한다")
    void malformedInputs() {
        assertThat(WebhookSigner.verify(SECRET, null, BODY, NOW, TOLERANCE)).isFalse();
        assertThat(WebhookSigner.verify(SECRET, "", BODY, NOW, TOLERANCE)).isFalse();
        assertThat(WebhookSigner.verify(SECRET, "garbage", BODY, NOW, TOLERANCE)).isFalse();
        assertThat(WebhookSigner.verify(SECRET, "t=abc,v1=00", BODY, NOW, TOLERANCE)).isFalse();
        assertThat(WebhookSigner.verify(SECRET, "t=" + NOW.getEpochSecond(), BODY, NOW, TOLERANCE)).isFalse();
        assertThat(WebhookSigner.verify(SECRET, "v1=00", BODY, NOW, TOLERANCE)).isFalse();
        assertThat(WebhookSigner.verify("", "t=" + NOW.getEpochSecond() + ",v1=00", BODY, NOW, TOLERANCE)).isFalse();
        assertThat(WebhookSigner.verify(null, sign(NOW), BODY, NOW, TOLERANCE)).isFalse();
    }
}
