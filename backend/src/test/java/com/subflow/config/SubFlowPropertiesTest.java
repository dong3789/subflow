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
}
