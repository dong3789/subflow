package com.subflow.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.subflow.domain.billingkey.BillingKey;
import com.subflow.domain.customer.Customer;
import com.subflow.domain.plan.BillingCycle;
import com.subflow.domain.plan.Plan;
import com.subflow.service.ProjectService;
import com.subflow.support.IntegrationTestSupport;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 프로젝트별 데이터 격리 — 프로젝트 A 의 키로 만든 리소스를 프로젝트 B 의 키로는 보거나 바꿀 수 없다(404).
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "subflow.api-key.required=true",
        "subflow.api-key.admin-key=test-admin-key-0123456789"
})
class ProjectIsolationIntegrationTest extends IntegrationTestSupport {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private ProjectService projectService;

    private String keyA;
    private String keyB;
    private long projectBId;

    // A 의 리소스
    private long planA;
    private long customerA;
    private long billingKeyA;
    private long subscriptionA;

    @BeforeEach
    void setUpTenants() throws Exception {
        keyA = projectService.create("프로젝트 A", null, null).apiKey();
        var b = projectService.create("프로젝트 B", null, null);
        keyB = b.apiKey();
        projectBId = b.project().getId();

        planA = id(createPlan(keyA, "BASIC", Map.of()));
        customerA = id(createCustomer(keyA, "a@example.com", Map.of()));
        billingKeyA = id(mockMvc.perform(post("/api/v1/customers/{id}/billing-keys", customerA)
                        .header("X-Api-Key", keyA).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("pgProvider", "MOCK", "billingKeyToken", "tok-a", "cardLast4", "1234"))))
                .andExpect(status().isCreated()));
        subscriptionA = id(mockMvc.perform(post("/api/v1/subscriptions")
                        .header("X-Api-Key", keyA).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("customerId", customerA, "planId", planA,
                                "billingKeyId", billingKeyA, "quantity", 1))))
                .andExpect(status().isCreated()));
    }

    // ------------------------------------------------------------------ 본인 리소스는 보인다

    @Test
    @DisplayName("자기 프로젝트의 플랜·고객·구독은 조회·청구된다")
    void ownerCanUseOwnResources() throws Exception {
        mockMvc.perform(get("/api/v1/plans/{id}", planA).header("X-Api-Key", keyA)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/customers/{id}", customerA).header("X-Api-Key", keyA)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/subscriptions/{id}", subscriptionA).header("X-Api-Key", keyA))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/subscriptions/{id}/renew", subscriptionA).header("X-Api-Key", keyA))
                .andExpect(status().isOk());
    }

    // ------------------------------------------------------------------ 다른 프로젝트는 404

    @Test
    @DisplayName("다른 프로젝트의 플랜은 조회·단종·활성화 모두 404")
    void otherProjectPlan() throws Exception {
        mockMvc.perform(get("/api/v1/plans/{id}", planA).header("X-Api-Key", keyB))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ENTITY_NOT_FOUND"));
        mockMvc.perform(post("/api/v1/plans/{id}/deactivate", planA).header("X-Api-Key", keyB))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/plans/{id}/activate", planA).header("X-Api-Key", keyB))
                .andExpect(status().isNotFound());
        // A 의 플랜은 B 의 요청으로 단종되지 않았다
        mockMvc.perform(get("/api/v1/plans/{id}", planA).header("X-Api-Key", keyA))
                .andExpect(jsonPath("$.active").value(true));
    }

    @Test
    @DisplayName("플랜 목록은 자기 프로젝트 것만 보인다")
    void planListIsScoped() throws Exception {
        createPlan(keyB, "PRO", Map.of());
        String a = mockMvc.perform(get("/api/v1/plans").param("includeInactive", "true").header("X-Api-Key", keyA))
                .andReturn().getResponse().getContentAsString();
        String b = mockMvc.perform(get("/api/v1/plans").param("includeInactive", "true").header("X-Api-Key", keyB))
                .andReturn().getResponse().getContentAsString();
        assertThat(codes(a)).containsExactly("BASIC");
        assertThat(codes(b)).containsExactly("PRO");
    }

    @Test
    @DisplayName("다른 프로젝트의 고객·빌링키는 조회·등록 모두 404")
    void otherProjectCustomer() throws Exception {
        mockMvc.perform(get("/api/v1/customers/{id}", customerA).header("X-Api-Key", keyB))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/customers/{id}/billing-keys", customerA).header("X-Api-Key", keyB))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/customers/{id}/billing-keys", customerA).header("X-Api-Key", keyB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("pgProvider", "MOCK", "billingKeyToken", "evil", "cardLast4", "9999"))))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("다른 프로젝트의 구독은 조회·변경·해지·복구·이력·청구 모두 404이고 상태는 그대로다")
    void otherProjectSubscription() throws Exception {
        String url = "/api/v1/subscriptions/{id}";
        mockMvc.perform(get(url, subscriptionA).header("X-Api-Key", keyB)).andExpect(status().isNotFound());
        mockMvc.perform(get(url + "/history", subscriptionA).header("X-Api-Key", keyB)).andExpect(status().isNotFound());
        mockMvc.perform(get(url + "/cycle-change/preview", subscriptionA).param("billingCycle", "WEEKLY")
                .header("X-Api-Key", keyB)).andExpect(status().isNotFound());
        for (String path : new String[] {"/renew", "/charge", "/cancel", "/restore"}) {
            mockMvc.perform(post(url + path, subscriptionA).header("X-Api-Key", keyB))
                    .andExpect(status().isNotFound());
        }
        mockMvc.perform(post(url + "/cycle-change", subscriptionA).header("X-Api-Key", keyB)
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("billingCycle", "WEEKLY"))))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(url + "/quantity-change", subscriptionA).header("X-Api-Key", keyB)
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("quantity", 5))))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(url + "/billing-date-change", subscriptionA).header("X-Api-Key", keyB)
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("anchorDay", 10))))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(url + "/plan-change", subscriptionA).header("X-Api-Key", keyB)
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("planId", planA))))
                .andExpect(status().isNotFound());

        mockMvc.perform(get(url, subscriptionA).header("X-Api-Key", keyA))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.quantity").value(1))
                .andExpect(jsonPath("$.billingCycleCount").value(0));
        assertThat(paymentRepository.count()).isZero();
    }

    @Test
    @DisplayName("다른 프로젝트 고객의 구독 목록은 404")
    void otherProjectSubscriptionList() throws Exception {
        mockMvc.perform(get("/api/v1/subscriptions").param("customerId", String.valueOf(customerA))
                .header("X-Api-Key", keyB)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/subscriptions").param("customerId", String.valueOf(customerA))
                .header("X-Api-Key", keyA)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("구독 생성 시 다른 프로젝트의 고객·플랜을 쓰면 404")
    void cannotCreateSubscriptionWithForeignParts() throws Exception {
        long customerB = id(createCustomer(keyB, "b@example.com", Map.of()));
        long planB = id(createPlan(keyB, "PRO", Map.of()));
        // B 가 A 의 플랜으로
        createSubscriptionAs(keyB, customerB, planA).andExpect(status().isNotFound());
        // B 가 A 의 고객으로
        createSubscriptionAs(keyB, customerA, planB).andExpect(status().isNotFound());
        // 자기 것끼리는 된다(체험 없는 플랜은 빌링키가 필요하다)
        long billingKeyB = id(mockMvc.perform(post("/api/v1/customers/{id}/billing-keys", customerB)
                        .header("X-Api-Key", keyB).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("pgProvider", "MOCK", "billingKeyToken", "tok-b", "cardLast4", "4321"))))
                .andExpect(status().isCreated()));
        mockMvc.perform(post("/api/v1/subscriptions").header("X-Api-Key", keyB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("customerId", customerB, "planId", planB,
                                "billingKeyId", billingKeyB, "quantity", 1))))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("플랜 변경에 다른 프로젝트의 플랜을 쓰면 404")
    void cannotChangeToForeignPlan() throws Exception {
        long planB = id(createPlan(keyB, "PRO", Map.of()));
        mockMvc.perform(post("/api/v1/subscriptions/{id}/plan-change", subscriptionA).header("X-Api-Key", keyA)
                        .contentType(MediaType.APPLICATION_JSON).content(json(Map.of("planId", planB))))
                .andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ 생성 시 소속

    @Test
    @DisplayName("요청 본문의 projectId 로 남의 프로젝트에 만들 수 없다 — 항상 키의 프로젝트로 생성된다")
    void projectIdInBodyIsIgnoredWhenAuthenticated() throws Exception {
        long spoofed = id(createPlan(keyA, "SPOOF", Map.of("projectId", projectBId)));
        // B 는 그 플랜을 볼 수 없고, A 는 볼 수 있다
        mockMvc.perform(get("/api/v1/plans/{id}", spoofed).header("X-Api-Key", keyB)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/plans/{id}", spoofed).header("X-Api-Key", keyA)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("같은 플랜 코드·고객 이메일·외부 키를 다른 프로젝트가 써도 충돌하지 않고, 같은 프로젝트 안에서는 409")
    void uniquenessIsPerProject() throws Exception {
        createPlan(keyB, "BASIC", Map.of());
        createCustomer(keyB, "a@example.com", Map.of("externalKey", "ext-1")).andExpect(status().isCreated());
        createCustomer(keyA, "ext@example.com", Map.of("externalKey", "ext-1")).andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/plans").header("X-Api-Key", keyA).contentType(MediaType.APPLICATION_JSON)
                        .content(json(planBody("BASIC", Map.of()))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_CODE_DUPLICATED"));
        createCustomer(keyA, "a@example.com", Map.of()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CUSTOMER_EMAIL_DUPLICATED"));
        createCustomer(keyA, "other@example.com", Map.of("externalKey", "ext-1")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CUSTOMER_EXTERNAL_KEY_DUPLICATED"));
    }

    @Test
    @DisplayName("프로젝트 소속이 없는 기존(레거시) 데이터는 프로젝트 키로 볼 수 없다")
    void legacyUnownedRowsAreHidden() throws Exception {
        Plan legacyPlan = createPlan("LEGACY_PLAN", "1000", BillingCycle.MONTHLY);
        Customer legacyCustomer = createCustomer();
        BillingKey legacyKey = createBillingKey(legacyCustomer);
        var legacySub = createSubscription(legacyPlan, legacyCustomer, legacyKey, T0);

        mockMvc.perform(get("/api/v1/plans/{id}", legacyPlan.getId()).header("X-Api-Key", keyA))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/customers/{id}", legacyCustomer.getId()).header("X-Api-Key", keyA))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/subscriptions/{id}", legacySub.getId()).header("X-Api-Key", keyA))
                .andExpect(status().isNotFound());
        assertThat(codes(mockMvc.perform(get("/api/v1/plans").param("includeInactive", "true")
                .header("X-Api-Key", keyA)).andReturn().getResponse().getContentAsString()))
                .doesNotContain("LEGACY_PLAN");
    }

    // ------------------------------------------------------------------ helpers

    private Map<String, Object> planBody(String code, Map<String, Object> extra) {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("code", code, "name", code, "amount", 9900,
                "billingCycle", "MONTHLY", "trialDays", 0));
        body.putAll(extra);
        return body;
    }

    private ResultActions createPlan(String key, String code, Map<String, Object> extra) throws Exception {
        return mockMvc.perform(post("/api/v1/plans").header("X-Api-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(json(planBody(code, extra))));
    }

    private ResultActions createCustomer(String key, String email, Map<String, Object> extra) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("email", email, "name", "고객"));
        body.putAll(extra);
        return mockMvc.perform(post("/api/v1/customers").header("X-Api-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(json(body)));
    }

    private ResultActions createSubscriptionAs(String key, long customerId, long planId) throws Exception {
        return mockMvc.perform(post("/api/v1/subscriptions").header("X-Api-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("customerId", customerId, "planId", planId, "quantity", 1))));
    }

    private long id(ResultActions actions) throws Exception {
        return objectMapper.readTree(actions.andReturn().getResponse().getContentAsString()).get("id").asLong();
    }

    private java.util.List<String> codes(String planListJson) throws Exception {
        java.util.List<String> codes = new java.util.ArrayList<>();
        for (JsonNode node : objectMapper.readTree(planListJson)) {
            codes.add(node.get("code").asText());
        }
        return codes;
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }
}
