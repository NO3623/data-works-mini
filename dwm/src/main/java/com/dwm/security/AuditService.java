package com.dwm.security;

import com.dwm.auth.DwmPrincipal;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Map;

@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    public static final int CONNECTION_AUDIT_RETENTION_DAYS = 180;
    public static final int HQL_EXECUTION_AUDIT_RETENTION_DAYS = 90;

    private final AuditMapper auditMapper;
    private final ObjectMapper objectMapper;

    public AuditService(AuditMapper auditMapper, ObjectMapper objectMapper) {
        this.auditMapper = auditMapper;
        this.objectMapper = objectMapper;
    }

    public void record(Long teamId, String action, String resourceType, String resourceId,
                       String severity, Map<String, Object> detail) {
        try {
            auditMapper.insert(teamId, currentActorId(), action, resourceType, resourceId,
                    severity, toJson(detail), currentClientIp());
        } catch (Exception ex) {
            // Audit must never block the main flow.
            log.warn("Audit log write failed for action {}: {}", action, ex.getMessage());
        }
    }

    /** 监控只读统计：全局某类审计事件计数（如 CROSS_TEAM_ACCESS_DENIED）。 */
    public long countByAction(String action) {
        return auditMapper.countByAction(action);
    }

    /** 监控只读统计：团队内某类审计事件计数。 */
    public long countByTeamAndAction(Long teamId, String action) {
        return auditMapper.countByTeamAndAction(teamId, action);
    }

    private String toJson(Map<String, Object> detail) throws JsonProcessingException {
        if (detail == null || detail.isEmpty()) {
            return "{}";
        }
        return objectMapper.writeValueAsString(detail);
    }

    private Long currentActorId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof DwmPrincipal principal) {
            return principal.getUserId();
        }
        return null;
    }

    private String currentClientIp() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest().getRemoteAddr();
        }
        return null;
    }
}
