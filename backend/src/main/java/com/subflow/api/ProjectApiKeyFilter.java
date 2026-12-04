package com.subflow.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.subflow.common.error.ErrorResponse;
import com.subflow.config.SubFlowProperties;
import com.subflow.domain.project.Project;
import com.subflow.service.ProjectService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * API Key 인증 필터.
 *
 * <p>{@code subflow.api-key.required=true}(기본값)일 때 요청을 세 가지로 나눈다.
 *
 * <ul>
 *   <li><b>공개</b>: 헬스체크, PG 웹훅 수신, {@code /actuator/health}. 모니터링·PG 가 직접 호출한다.
 *   <li><b>관리자</b>: {@code /api/v1/admin}, {@code /api/v1/projects}, {@code /api/v1/mock-pg},
 *       그 밖의 {@code /actuator}. {@code X-Admin-Key} 가 설정된 관리자 키와 같아야 한다.
 *   <li><b>프로젝트</b>: 그 외 {@code /api/v1/**}. 프로젝트 {@code X-Api-Key} 가 필요하다.
 * </ul>
 *
 * <p>응답 규칙: 키가 없거나 틀리면 401, 유효한 프로젝트 키로 관리자 API 를 부르면 403.
 * 관리자 키가 설정되지 않았으면 관리자 API 는 아무도 통과하지 못한다.
 *
 * <p>Spring Security 대신 필터를 쓴 이유: 세션·사용자·CSRF·CORS 가 없는 헤더 키 방식의 stateless API 라
 * 이 필터 하나로 규칙이 다 표현되고, 이미 있던 API Key 필터를 그대로 키울 수 있다. Security 를 넣으면
 * 기본 보안 헤더·CSRF·인증 체인이 함께 들어와 기존 테스트와 오류 응답 형식(ErrorResponse)을 전부 다시
 * 맞춰야 한다. 사용자 로그인이나 역할 세분화가 필요해지는 시점에 도입을 다시 검토한다.
 */
@Component
public class ProjectApiKeyFilter extends OncePerRequestFilter {

    /** 인증된 프로젝트 ID 를 담는 요청 속성 이름. */
    public static final String PROJECT_ID_ATTRIBUTE = "subflow.projectId";

    private final ProjectService projectService;
    private final SubFlowProperties properties;
    private final ObjectMapper objectMapper;

    public ProjectApiKeyFilter(ProjectService projectService, SubFlowProperties properties,
                               ObjectMapper objectMapper) {
        this.projectService = projectService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        SubFlowProperties.ApiKey config = properties.apiKey();
        String rawKey = request.getHeader(config.headerName());
        Optional<Project> project = projectService.resolveByApiKey(rawKey);
        project.ifPresent(value -> request.setAttribute(PROJECT_ID_ATTRIBUTE, value.getId()));

        if (!config.required()) {
            filterChain.doFilter(request, response);
            return;
        }

        switch (classify(request.getRequestURI())) {
            case PUBLIC -> filterChain.doFilter(request, response);
            case ADMIN -> {
                if (isAdmin(request, config)) {
                    filterChain.doFilter(request, response);
                } else if (project.isPresent()) {
                    reject(request, response, HttpStatus.FORBIDDEN, "ADMIN_KEY_REQUIRED",
                            "관리자 API 는 " + config.adminHeaderName() + " 헤더의 관리자 키가 필요합니다.");
                } else {
                    reject(request, response, HttpStatus.UNAUTHORIZED, "INVALID_API_KEY",
                            "유효한 " + config.adminHeaderName() + " 헤더가 필요합니다.");
                }
            }
            case PROJECT -> {
                if (project.isPresent()) {
                    filterChain.doFilter(request, response);
                } else {
                    reject(request, response, HttpStatus.UNAUTHORIZED, "INVALID_API_KEY",
                            "유효한 " + config.headerName() + " 헤더가 필요합니다.");
                }
            }
        }
    }

    enum AccessLevel { PUBLIC, ADMIN, PROJECT }

    static AccessLevel classify(String path) {
        if (isUnder(path, "/api/v1/health") || isUnder(path, "/api/v1/webhooks")
                || isUnder(path, "/actuator/health")) {
            return AccessLevel.PUBLIC;
        }
        if (isUnder(path, "/api/v1/admin") || isUnder(path, "/api/v1/projects")
                || isUnder(path, "/api/v1/mock-pg") || isUnder(path, "/actuator")) {
            return AccessLevel.ADMIN;
        }
        if (path.startsWith("/api/v1/")) {
            return AccessLevel.PROJECT;
        }
        // API 밖의 경로(없는 경로·오류 페이지 등)는 핸들러가 404 로 정리한다.
        return AccessLevel.PUBLIC;
    }

    /** {@code /a/b} 가 {@code /a/b}, {@code /a/b/...} 와 같고 {@code /a/bc} 와는 다르게 비교한다. */
    private static boolean isUnder(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    private boolean isAdmin(HttpServletRequest request, SubFlowProperties.ApiKey config) {
        if (!config.adminKeyConfigured()) {
            return false;
        }
        String presented = request.getHeader(config.adminHeaderName());
        if (presented == null || presented.isEmpty()) {
            return false;
        }
        // 길이가 달라도 비교 시간이 새지 않도록 해시끼리 상수 시간 비교한다.
        return MessageDigest.isEqual(sha256(presented), sha256(config.adminKey()));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 을 사용할 수 없습니다.", e);
        }
    }

    private void reject(HttpServletRequest request, HttpServletResponse response, HttpStatus status,
                        String code, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(),
                ErrorResponse.of(status.value(), code, message, request.getRequestURI()));
    }
}
