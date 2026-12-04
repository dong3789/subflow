package com.subflow.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SubFlowPropertiesTest {

    @Test
    @DisplayName("설정이 비어 있으면 API Key 인증은 켜진 채로 시작한다")
    void apiKeyRequiredByDefault() {
        SubFlowProperties properties = new SubFlowProperties(null, null, null, null, null, null, null, null, null);
        assertThat(properties.apiKey().required()).isTrue();
        assertThat(properties.apiKey().adminKeyConfigured()).isFalse();
    }

    @Test
    @DisplayName("관리자 키 원문은 toString 에 나오지 않는다")
    void adminKeyIsMaskedInToString() {
        SubFlowProperties.ApiKey apiKey = new SubFlowProperties.ApiKey(true, "X-Api-Key", "super-secret", "X-Admin-Key");
        assertThat(apiKey.toString()).doesNotContain("super-secret").contains("****");
    }

    @Test
    @DisplayName("웹훅 서명 검증은 기본으로 켜져 있고 시크릿이 없는 provider 는 비어 있다")
    void webhookVerificationOnByDefault() {
        SubFlowProperties properties = new SubFlowProperties(null, null, null, null, null, null, null, null, null);
        assertThat(properties.webhook().verifySignature()).isTrue();
        assertThat(properties.webhook().secretFor("mock")).isEmpty();
    }

    @Test
    @DisplayName("웹훅 시크릿은 provider 이름을 소문자로 찾고, 빈 값은 무시하며, toString 에 나오지 않는다")
    void webhookSecretsLookupAndMasking() {
        java.util.Map<String, String> secrets = new java.util.HashMap<>();
        secrets.put("MOCK", "very-secret-value");
        secrets.put("blank", "  ");
        SubFlowProperties.Webhook webhook = new SubFlowProperties.Webhook(null, null, true, secrets);
        assertThat(webhook.secretFor("mock")).contains("very-secret-value");
        assertThat(webhook.secretFor("Mock")).contains("very-secret-value");
        assertThat(webhook.secretFor("blank")).isEmpty();
        assertThat(webhook.secretFor(null)).isEmpty();
        assertThat(webhook.toString()).doesNotContain("very-secret-value").contains("mock");
    }
}
