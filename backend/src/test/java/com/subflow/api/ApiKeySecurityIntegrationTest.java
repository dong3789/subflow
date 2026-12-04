package com.subflow.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.subflow.service.ProjectService;
import com.subflow.support.IntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * API Key·관리자 키 인증 규칙 검증. 테스트 프로파일은 인증을 끄므로 이 클래스만 켠 상태로 띄운다.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "subflow.api-key.required=true",
        "subflow.api-key.admin-key=test-admin-key-0123456789"
})
class ApiKeySecurityIntegrationTest extends IntegrationTestSupport {

    private static final String ADMIN_KEY = "test-admin-key-0123456789";

    @Autowired private MockMvc mockMvc;
    @Autowired private ProjectService projectService;

    private String projectKey;

    @BeforeEach
    void issueProjectKey() {
        projectKey = projectService.create("보안 테스트 프로젝트", null, null).apiKey();
    }

    @Test
    @DisplayName("프로젝트 API 는 키가 없으면 401 INVALID_API_KEY")
    void projectApiWithoutKeyIs401() throws Exception {
        mockMvc.perform(get("/api/v1/plans"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_API_KEY"));
    }

    @Test
    @DisplayName("틀린 프로젝트 키는 401")
    void projectApiWithWrongKeyIs401() throws Exception {
        mockMvc.perform(get("/api/v1/plans").header("X-Api-Key", "wrong-key"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("V2 시드의 고정 기본 키는 더 이상 통하지 않는다(테스트 DB 에는 없으므로 같은 모양의 임의 키로 확인)")
    void guessedKeyIsRejected() throws Exception {
        mockMvc.perform(get("/api/v1/plans").header("X-Api-Key", "subflow-default-project-key"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("유효한 프로젝트 키로는 프로젝트 API 를 쓸 수 있다")
    void projectApiWithValidKeyIs200() throws Exception {
        mockMvc.perform(get("/api/v1/plans").header("X-Api-Key", projectKey))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("관리자 API 는 키가 없으면 401")
    void adminApiWithoutKeyIs401() throws Exception {
        mockMvc.perform(get("/api/v1/admin/summary"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/admin/billing/run"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("일반 프로젝트 키로 관리자 API(결제 배치 등)를 부르면 403")
    void adminApiWithProjectKeyIs403() throws Exception {
        for (String path : new String[] {
                "/api/v1/admin/billing/run", "/api/v1/admin/billing/dunning",
                "/api/v1/admin/reconciliation/run", "/api/v1/admin/outbox/publish",
                "/api/v1/admin/subscriptions/apply-cancellations", "/api/v1/mock-pg/reset"}) {
            mockMvc.perform(post(path).header("X-Api-Key", projectKey))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ADMIN_KEY_REQUIRED"));
        }
        mockMvc.perform(get("/api/v1/admin/summary").header("X-Api-Key", projectKey))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/audit-logs").header("X-Api-Key", projectKey))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("프로젝트 발급·조회와 actuator 지표도 관리자 전용이다")
    void projectManagementAndMetricsAreAdminOnly() throws Exception {
        mockMvc.perform(post("/api/v1/projects").header("X-Api-Key", projectKey)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/projects").header("X-Api-Key", projectKey))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/actuator/metrics"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/metrics").header("X-Api-Key", projectKey))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/actuator/metrics").header("X-Admin-Key", ADMIN_KEY))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("올바른 관리자 키로는 관리자 API 가 동작한다")
    void adminApiWithAdminKeyIs200() throws Exception {
        mockMvc.perform(get("/api/v1/admin/summary").header("X-Admin-Key", ADMIN_KEY))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/admin/billing/run").header("X-Admin-Key", ADMIN_KEY))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/projects").header("X-Admin-Key", ADMIN_KEY))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("틀린 관리자 키는 401, 관리자 키로 프로젝트 API 를 부르는 것도 401")
    void wrongAdminKeyAndAdminKeyOnProjectApi() throws Exception {
        mockMvc.perform(get("/api/v1/admin/summary").header("X-Admin-Key", "nope"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/summary").header("X-Admin-Key", ADMIN_KEY + "x"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/plans").header("X-Admin-Key", ADMIN_KEY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("헬스체크·웹훅 수신·actuator health 는 키 없이 열려 있다")
    void publicEndpointsStayOpen() throws Exception {
        mockMvc.perform(get("/api/v1/health")).andExpect(status().isOk());
        // 테스트 환경에는 Redis 가 없어 health 가 503(DOWN)일 수 있다. 여기서는 인증에 막히지 않는지만 본다.
        mockMvc.perform(get("/actuator/health")).andExpect(result ->
                org.assertj.core.api.Assertions.assertThat(result.getResponse().getStatus()).isIn(200, 503));
        // 웹훅은 인증 대상이 아니다. 본문이 비어 있으므로 401/403 이 아니라 검증 오류(400)가 나와야 한다.
        mockMvc.perform(post("/api/v1/webhooks/mock").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("경로 접두사가 비슷한 다른 경로를 관리자 경로로 오인하지 않는다")
    void classifyIsSegmentAware() {
        org.assertj.core.api.Assertions.assertThat(ProjectApiKeyFilter.classify("/api/v1/administrators"))
                .isEqualTo(ProjectApiKeyFilter.AccessLevel.PROJECT);
        org.assertj.core.api.Assertions.assertThat(ProjectApiKeyFilter.classify("/api/v1/admin/x"))
                .isEqualTo(ProjectApiKeyFilter.AccessLevel.ADMIN);
        org.assertj.core.api.Assertions.assertThat(ProjectApiKeyFilter.classify("/actuator/healthz"))
                .isEqualTo(ProjectApiKeyFilter.AccessLevel.ADMIN);
    }
}
