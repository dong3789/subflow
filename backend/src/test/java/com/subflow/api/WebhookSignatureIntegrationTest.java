package com.subflow.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.subflow.domain.billingkey.BillingKey;
import com.subflow.domain.customer.Customer;
import com.subflow.domain.plan.BillingCycle;
import com.subflow.domain.plan.Plan;
import com.subflow.outbox.WebhookSigner;
import com.subflow.support.IntegrationTestSupport;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 서명 검증을 켠 상태(운영 기본값)에서 들어오는 PG 웹훅을 검증한다. (웹훅 경로는 API Key 인증과 무관: 필터 분류는 ApiKeySecurityIntegrationTest) */
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "subflow.webhook.verify-signature=true",
        "subflow.webhook.secrets.mock=it-webhook-secret-0123456789",
        "subflow.api-key.required=false"
})
class WebhookSignatureIntegrationTest extends IntegrationTestSupport {

    private static final String SECRET = "it-webhook-secret-0123456789";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    private String payload(String eventId) throws Exception {
        return objectMapper.writeValueAsString(Map.of("eventId", eventId, "eventType", "PAYMENT_REFUNDED",
                "pgTxId", "tx-unknown", "amount", 100, "reason", "test"));
    }

    private ResultActions send(String provider, String body, String signature) throws Exception {
        MockHttpServletRequestBuilder request = post("/api/v1/webhooks/" + provider)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (signature != null) {
            request.header(WebhookSigner.HEADER, signature);
        }
        return mockMvc.perform(request);
    }

    private String sign(String body, Instant at) {
        return WebhookSigner.sign(SECRET, at, body);
    }

    @Test
    @DisplayName("올바른 서명은 통과한다(provider 이름 대소문자 무관)")
    void validSignature() throws Exception {
        String body = payload("evt-sig-ok");
        send("mock", body, sign(body, Instant.now())).andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value("evt-sig-ok"));
        // provider 이름은 대소문자를 구분하지 않는다.
        send("MOCK", body, sign(body, Instant.now())).andExpect(status().isOk());
    }

    @Test
    @DisplayName("서명 헤더가 없으면 401 INVALID_WEBHOOK_SIGNATURE, 이벤트는 기록되지 않는다")
    void missingSignature() throws Exception {
        send("mock", payload("evt-sig-none"), null).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_WEBHOOK_SIGNATURE"));
        assertThat(webhookInboxRepository.count()).isZero();
    }

    @Test
    @DisplayName("틀린 시크릿·변조된 본문·깨진 헤더는 모두 401")
    void wrongOrTampered() throws Exception {
        String body = payload("evt-sig-bad");
        send("mock", body, WebhookSigner.sign("wrong-secret", Instant.now(), body))
                .andExpect(status().isUnauthorized());
        send("mock", body + " ", sign(body, Instant.now())).andExpect(status().isUnauthorized());
        send("mock", body, "t=abc,v1=deadbeef").andExpect(status().isUnauthorized());
        send("mock", body, "nonsense").andExpect(status().isUnauthorized());
        assertThat(webhookInboxRepository.count()).isZero();
    }

    @Test
    @DisplayName("서명 시각이 허용 오차(5분)를 넘은 과거·미래 요청은 재전송으로 보고 401")
    void staleOrFutureTimestamp() throws Exception {
        String body = payload("evt-sig-old");
        send("mock", body, sign(body, Instant.now().minus(Duration.ofMinutes(10))))
                .andExpect(status().isUnauthorized());
        send("mock", body, sign(body, Instant.now().plus(Duration.ofMinutes(10))))
                .andExpect(status().isUnauthorized());
        send("mock", body, sign(body, Instant.now().minus(Duration.ofMinutes(1)))).andExpect(status().isOk());
    }

    @Test
    @DisplayName("시크릿이 설정되지 않은 provider 는 서명이 있어도 거부한다(fail closed)")
    void unknownProviderRejected() throws Exception {
        String body = payload("evt-sig-unknown");
        send("toss", body, sign(body, Instant.now())).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("서명은 맞지만 본문이 JSON 이 아니거나 필수 필드가 없으면 400")
    void signedButInvalidPayload() throws Exception {
        String notJson = "not-json";
        send("mock", notJson, sign(notJson, Instant.now())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_WEBHOOK_PAYLOAD"));
        String empty = "{}";
        send("mock", empty, sign(empty, Instant.now())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_WEBHOOK_PAYLOAD"));
    }

    @Test
    @DisplayName("응답·오류 본문에 시크릿이 나오지 않는다")
    void secretNeverInResponse() throws Exception {
        String body = payload("evt-sig-leak");
        String response = send("mock", body, "t=1,v1=00").andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain(SECRET);
    }

    @Test
    @DisplayName("서명된 환불 웹훅은 실제로 구독을 해지 처리하고, 같은 이벤트 재전송은 무시한다")
    void signedRefundFlow() throws Exception {
        Plan plan = createPlan("9900", BillingCycle.MONTHLY, 0);
        Customer customer = createCustomer();
        BillingKey billingKey = createBillingKey(customer);
        String created = mockMvc.perform(post("/api/v1/subscriptions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("customerId", customer.getId(),
                                "planId", plan.getId(), "billingKeyId", billingKey.getId(), "quantity", 1))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long subscriptionId = objectMapper.readTree(created).get("id").asLong();
        String renewed = mockMvc.perform(post("/api/v1/subscriptions/{id}/renew", subscriptionId))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String pgTxId = objectMapper.readTree(renewed).get("pgTxId").asText();

        String body = objectMapper.writeValueAsString(Map.of("eventId", "evt-sig-refund",
                "eventType", "PAYMENT_REFUNDED", "pgTxId", pgTxId, "amount", 9900, "reason", "환불 요청"));
        send("mock", body, sign(body, Instant.now())).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROCESSED"))
                .andExpect(jsonPath("$.subscriptionId").value(subscriptionId));
        send("mock", body, sign(body, Instant.now())).andExpect(jsonPath("$.status").value("DUPLICATE_IGNORED"));
        mockMvc.perform(get("/api/v1/subscriptions/{id}", subscriptionId))
                .andExpect(jsonPath("$.status").value("CANCELED"));
    }
}
