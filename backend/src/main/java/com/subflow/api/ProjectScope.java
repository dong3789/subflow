package com.subflow.api;

import com.subflow.common.error.BusinessException;
import com.subflow.common.error.EntityNotFoundException;
import com.subflow.config.SubFlowProperties;
import com.subflow.domain.project.Project;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 요청이 속한 프로젝트(테넌트) 범위.
 *
 * <p>{@link ProjectApiKeyFilter} 가 유효한 {@code X-Api-Key} 로 찾은 프로젝트 ID 를 요청 속성에 싣는다.
 * 컨트롤러는 이 클래스로 "내 프로젝트의 리소스인가"를 확인하고, 아니면 <b>404</b> 로 답한다
 * (다른 프로젝트의 리소스가 존재하는지조차 알려 주지 않는다).
 *
 * <p>범위가 없는 경우: API Key 인증을 끈 로컬·테스트 프로파일에서 키 없이 들어온 요청. 이때는 제한하지 않는다.
 * 인증이 켜져 있는데 프로젝트 ID 가 없으면(필터를 거치지 않은 비정상 경로) 401 로 막는다.
 */
@Component
public class ProjectScope {

    private final SubFlowProperties properties;

    public ProjectScope(SubFlowProperties properties) {
        this.properties = properties;
    }

    /** 현재 요청의 프로젝트 ID. 범위 제한이 없으면 {@code null}. */
    public Long currentProjectId() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        Object value = attributes instanceof ServletRequestAttributes servlet
                ? servlet.getAttribute(ProjectApiKeyFilter.PROJECT_ID_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST)
                : null;
        if (value instanceof Long projectId) {
            return projectId;
        }
        if (properties.apiKey().required()) {
            throw new BusinessException("INVALID_API_KEY", "프로젝트를 확인할 수 없습니다.", HttpStatus.UNAUTHORIZED);
        }
        return null;
    }

    public boolean scoped() {
        return currentProjectId() != null;
    }

    /** 범위가 있으면 그 프로젝트 ID, 없으면 요청 본문이 준 값(로컬·테스트용). 인증된 요청의 본문 값은 무시한다. */
    public Long resolveForCreate(Long requestedProjectId) {
        Long current = currentProjectId();
        return current != null ? current : requestedProjectId;
    }

    /** 리소스의 소유 프로젝트가 현재 프로젝트와 다르면 404. 범위 제한이 없으면 통과. */
    public void assertOwns(Project owner, String entityName, Object id) {
        Long current = currentProjectId();
        if (current == null) {
            return;
        }
        if (owner == null || !current.equals(owner.getId())) {
            throw new EntityNotFoundException(entityName, id);
        }
    }

    /** 테스트 등에서 요청 객체로 직접 확인할 때 쓴다. */
    static Long projectIdOf(HttpServletRequest request) {
        Object value = request.getAttribute(ProjectApiKeyFilter.PROJECT_ID_ATTRIBUTE);
        return value instanceof Long id ? id : null;
    }
}
