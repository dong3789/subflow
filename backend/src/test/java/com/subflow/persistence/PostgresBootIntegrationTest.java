package com.subflow.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import com.subflow.outbox.WebhookSigner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 실제 PostgreSQL 16 + Redis 7 에 운영 설정 그대로(Flyway on · ddl-auto validate · Redisson 락 ·
 * API Key 인증 on) 앱을 띄워 보는 테스트.
 *
 * <p>H2 테스트가 못 보는 것(JSONB·부분 유니크 인덱스·Flyway SQL 문법·Hibernate 스키마 검증·Redisson 연결)을
 * 확인한다. Docker 가 없는 환경(로컬 등)에서는 건너뛰고, Docker 가 있는 CI 에서 돈다.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "subflow.scheduler.enabled=false",
        "subflow.api-key.required=true",
        "subflow.api-key.admin-key=it-admin-key-0123456789",
        "subflow.webhook.secrets.mock=pg-it-webhook-secret-0123456789"
})
class PostgresBootIntegrationTest {

    private static final String ADMIN_KEY = "it-admin-key-0123456789";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private TestRestTemplate rest;

    @Test
    @DisplayName("Flyway 마이그레이션이 모두 성공하고 Hibernate 스키마 검증(validate)을 통과해 기동한다")
    void flywayMigrationsApplied() {
        Integer failed = jdbc.queryForObject(
                "select count(*) from flyway_schema_history where success = false", Integer.class);
        Integer applied = jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version is not null", Integer.class);
        assertThat(failed).isZero();
        assertThat(applied).isGreaterThanOrEqualTo(3);
    }

    @Test
    @DisplayName("V3 이후 V2 시드의 고정 기본 키는 무효이고 기본 프로젝트는 남아 있다")
    void seedKeyInvalidated() {
        Integer known = jdbc.queryForObject(
                "select count(*) from projects where api_key_hash = encode(sha256('subflow-default-project-key'::bytea), 'hex')",
                Integer.class);
        Integer defaults = jdbc.queryForObject(
                "select count(*) from projects where api_key_prefix = 'pk_default'", Integer.class);
        assertThat(known).isZero();
        assertThat(defaults).isEqualTo(1);
        ResponseEntity<String> response = exchange(HttpMethod.GET, "/api/v1/plans", null,
                Map.of("X-Api-Key", "subflow-default-project-key"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("헬스는 열려 있고(DB·Redis UP), 키 없이 보호된 API 는 401")
    void healthAndAuth() {
        assertThat(exchange(HttpMethod.GET, "/api/v1/health", null, Map.of()).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        ResponseEntity<String> actuator = exchange(HttpMethod.GET, "/actuator/health", null, Map.of());
        assertThat(actuator.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(actuator.getBody()).contains("\"status\":\"UP\"");
        assertThat(exchange(HttpMethod.GET, "/api/v1/plans", null, Map.of()).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(exchange(HttpMethod.POST, "/api/v1/admin/billing/run", null, Map.of()).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("프로젝트 발급 → 플랜·고객·빌링키·구독 → 당겨받기 → 같은 날 재청구는 409 (PostgreSQL + Redisson 락)")
    @SuppressWarnings("unchecked")
    void endToEndRenewWithRealInfrastructure() {
        Map<String, Object> project = (Map<String, Object>) post("/api/v1/projects",
                Map.of("name", "it-project"), Map.of("X-Admin-Key", ADMIN_KEY), HttpStatus.CREATED);
        String apiKey = (String) project.get("apiKey");
        assertThat(apiKey).isNotBlank();
        Map<String, String> auth = Map.of("X-Api-Key", apiKey);

        Map<String, Object> plan = (Map<String, Object>) post("/api/v1/plans", Map.of(
                "code", "IT_MONTHLY", "name", "IT 플랜", "amount", 9900,
                "billingCycle", "MONTHLY", "trialDays", 0), auth, HttpStatus.CREATED);
        Map<String, Object> customer = (Map<String, Object>) post("/api/v1/customers", Map.of(
                "email", "it@example.com", "name", "IT 고객"), auth, HttpStatus.CREATED);
        Number customerId = (Number) customer.get("id");
        Map<String, Object> billingKey = (Map<String, Object>) post(
                "/api/v1/customers/" + customerId + "/billing-keys", Map.of(
                        "pgProvider", "MOCK", "billingKeyToken", "it-token-1", "cardLast4", "1234"),
                auth, HttpStatus.CREATED);
        Map<String, Object> subscription = (Map<String, Object>) post("/api/v1/subscriptions", Map.of(
                "customerId", customerId, "planId", plan.get("id"),
                "billingKeyId", billingKey.get("id"), "quantity", 1), auth, HttpStatus.CREATED);
        Number subscriptionId = (Number) subscription.get("id");

        post("/api/v1/subscriptions/" + subscriptionId + "/renew", null, auth, HttpStatus.OK);
        ResponseEntity<String> duplicate = exchange(HttpMethod.POST,
                "/api/v1/subscriptions/" + subscriptionId + "/renew", null, auth);
        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(duplicate.getBody()).contains("DUPLICATE_BILLING_ATTEMPT");

        Integer succeeded = jdbc.queryForObject(
                "select count(*) from payments where subscription_id = ? and status = 'SUCCEEDED'",
                Integer.class, subscriptionId.longValue());
        assertThat(succeeded).isEqualTo(1);
    }

    @Test
    @DisplayName("프로젝트 격리(PostgreSQL): 다른 프로젝트 리소스는 404, 같은 플랜 코드·이메일은 프로젝트마다 쓸 수 있다 (V4 인덱스)")
    @SuppressWarnings("unchecked")
    void projectIsolationOnRealPostgres() {
        String keyA = (String) ((Map<String, Object>) post("/api/v1/projects", Map.of("name", "iso-a"),
                Map.of("X-Admin-Key", ADMIN_KEY), HttpStatus.CREATED)).get("apiKey");
        String keyB = (String) ((Map<String, Object>) post("/api/v1/projects", Map.of("name", "iso-b"),
                Map.of("X-Admin-Key", ADMIN_KEY), HttpStatus.CREATED)).get("apiKey");
        Map<String, Object> planBody = Map.of("code", "ISO_PLAN", "name", "격리", "amount", 1000,
                "billingCycle", "MONTHLY", "trialDays", 0);
        Map<String, Object> customerBody = Map.of("email", "iso@example.com", "name", "격리 고객");

        Map<String, Object> planA = (Map<String, Object>) post("/api/v1/plans", planBody,
                Map.of("X-Api-Key", keyA), HttpStatus.CREATED);
        post("/api/v1/customers", customerBody, Map.of("X-Api-Key", keyA), HttpStatus.CREATED);
        // 같은 코드·이메일을 다른 프로젝트가 쓸 수 있다
        post("/api/v1/plans", planBody, Map.of("X-Api-Key", keyB), HttpStatus.CREATED);
        post("/api/v1/customers", customerBody, Map.of("X-Api-Key", keyB), HttpStatus.CREATED);
        // 같은 프로젝트 안에서는 409
        assertThat(exchange(HttpMethod.POST, "/api/v1/plans", planBody, Map.of("X-Api-Key", keyA)).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(exchange(HttpMethod.POST, "/api/v1/customers", customerBody, Map.of("X-Api-Key", keyB))
                .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        // B 는 A 의 플랜을 볼 수 없다
        assertThat(exchange(HttpMethod.GET, "/api/v1/plans/" + planA.get("id"), null, Map.of("X-Api-Key", keyB))
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(exchange(HttpMethod.GET, "/api/v1/plans/" + planA.get("id"), null, Map.of("X-Api-Key", keyA))
                .getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private Object post(String path, Object body, Map<String, String> headers, HttpStatus expected) {
        ResponseEntity<Map> response = rest.exchange(path, HttpMethod.POST, entity(body, headers), Map.class);
        assertThat(response.getStatusCode()).as("POST %s -> %s", path, response.getBody()).isEqualTo(expected);
        return response.getBody();
    }

    @Test
    @DisplayName("웹훅은 API Key 없이 열려 있지만 서명이 없거나 틀리면 401, 올바른 서명은 통과한다")
    void webhookSignatureEnforced() {
        String body = "{\"eventId\":\"pg-it-evt-1\",\"eventType\":\"PAYMENT_REFUNDED\",\"pgTxId\":\"none\"}";
        assertThat(exchange(HttpMethod.POST, "/api/v1/webhooks/mock", body, Map.of()).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(exchange(HttpMethod.POST, "/api/v1/webhooks/mock", body,
                Map.of(WebhookSigner.HEADER, WebhookSigner.sign("wrong", java.time.Instant.now(), body)))
                .getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        ResponseEntity<String> signed = exchange(HttpMethod.POST, "/api/v1/webhooks/mock", body,
                Map.of(WebhookSigner.HEADER,
                        WebhookSigner.sign("pg-it-webhook-secret-0123456789", java.time.Instant.now(), body)));
        assertThat(signed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(signed.getBody()).doesNotContain("pg-it-webhook-secret");
    }

    private ResponseEntity<String> exchange(HttpMethod method, String path, Object body,
                                            Map<String, String> headers) {
        return rest.exchange(path, method, entity(body, headers), String.class);
    }

    private HttpEntity<Object> entity(Object body, Map<String, String> headers) {
        HttpHeaders httpHeaders = new HttpHeaders();
        httpHeaders.setContentType(MediaType.APPLICATION_JSON);
        headers.forEach(httpHeaders::add);
        return new HttpEntity<>(body, httpHeaders);
    }
}
