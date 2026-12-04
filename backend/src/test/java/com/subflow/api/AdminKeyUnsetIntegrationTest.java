package com.subflow.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.subflow.service.ProjectService;
import com.subflow.support.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** 관리자 키를 설정하지 않으면 관리자 API 는 빈 헤더로도 열리지 않는다. */
@AutoConfigureMockMvc
@TestPropertySource(properties = {"subflow.api-key.required=true", "subflow.api-key.admin-key="})
class AdminKeyUnsetIntegrationTest extends IntegrationTestSupport {

    @Autowired private MockMvc mockMvc;
    @Autowired private ProjectService projectService;

    @Test
    @DisplayName("관리자 키 미설정: 빈 헤더·임의 헤더·프로젝트 키 모두 관리자 API 를 통과하지 못한다")
    void adminApiClosedWhenAdminKeyUnset() throws Exception {
        String projectKey = projectService.create("키 미설정 테스트", null, null).apiKey();
        mockMvc.perform(get("/api/v1/admin/summary").header("X-Admin-Key", ""))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/summary").header("X-Admin-Key", "anything"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/admin/summary").header("X-Api-Key", projectKey))
                .andExpect(status().isForbidden());
    }
}
