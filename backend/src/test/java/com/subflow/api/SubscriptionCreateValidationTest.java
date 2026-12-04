package com.subflow.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.subflow.domain.billingkey.BillingKey;
import com.subflow.domain.customer.Customer;
import com.subflow.domain.plan.BillingCycle;
import com.subflow.domain.plan.Plan;
import com.subflow.support.IntegrationTestSupport;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 구독 생성 입력 오류는 500 이 아니라 400 과 명확한 코드로 답한다. */
@AutoConfigureMockMvc
class SubscriptionCreateValidationTest extends IntegrationTestSupport {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    private ResultActions createSubscription(Long customerId, Long planId, Long billingKeyId, Integer quantity)
            throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("customerId", customerId);
        body.put("planId", planId);
        if (billingKeyId != null) {
            body.put("billingKeyId", billingKeyId);
        }
        if (quantity != null) {
            body.put("quantity", quantity);
        }
        return mockMvc.perform(post("/api/v1/subscriptions").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    @Test
    @DisplayName("체험 없는 플랜에 빌링키 없이 구독을 만들면 400 BILLING_KEY_REQUIRED, 구독은 만들어지지 않는다")
    void noTrialWithoutBillingKeyIs400() throws Exception {
        Plan plan = createPlan("9900", BillingCycle.MONTHLY, 0);
        Customer customer = createCustomer();

        createSubscription(customer.getId(), plan.getId(), null, 1)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BILLING_KEY_REQUIRED"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("빌링키")));
        assertThat(subscriptionRepository.count()).isZero();
        assertThat(outboxEventRepository.count()).isZero();
    }

    @Test
    @DisplayName("체험 기간이 있는 플랜은 빌링키 없이도 구독을 만들 수 있다")
    void trialWithoutBillingKeyIsAllowed() throws Exception {
        Plan plan = createPlan("9900", BillingCycle.MONTHLY, 14);
        Customer customer = createCustomer();

        createSubscription(customer.getId(), plan.getId(), null, 1)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("TRIAL"));
    }

    @Test
    @DisplayName("빌링키가 있으면 체험 없는 플랜도 정상 생성된다")
    void noTrialWithBillingKeyIsCreated() throws Exception {
        Plan plan = createPlan("9900", BillingCycle.MONTHLY, 0);
        Customer customer = createCustomer();
        BillingKey billingKey = createBillingKey(customer);

        createSubscription(customer.getId(), plan.getId(), billingKey.getId(), 1)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    @DisplayName("해지된(사용 불가) 빌링키는 400 BILLING_KEY_NOT_USABLE")
    void inactiveBillingKeyIs400() throws Exception {
        Plan plan = createPlan("9900", BillingCycle.MONTHLY, 0);
        Customer customer = createCustomer();
        BillingKey billingKey = createBillingKey(customer);
        billingKey.deactivate();
        billingKeyRepository.save(billingKey);

        createSubscription(customer.getId(), plan.getId(), billingKey.getId(), 1)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BILLING_KEY_NOT_USABLE"));
    }

    @Test
    @DisplayName("수량이 1 미만이면 400")
    void invalidQuantityIs400() throws Exception {
        Plan plan = createPlan("9900", BillingCycle.MONTHLY, 0);
        Customer customer = createCustomer();
        BillingKey billingKey = createBillingKey(customer);

        createSubscription(customer.getId(), plan.getId(), billingKey.getId(), 0)
                .andExpect(status().isBadRequest());
        createSubscription(customer.getId(), plan.getId(), billingKey.getId(), -3)
                .andExpect(status().isBadRequest());
        assertThat(subscriptionRepository.count()).isZero();
    }
}
