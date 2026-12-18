package com.dwm.catalog;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import com.dwm.connection.ClusterConnection;
import com.dwm.connection.ClusterConnectionMapper;
import com.dwm.connection.ConnectionCryptoService;
import com.dwm.execution.ExecutionService;
import com.dwm.execution.ExecutionSubmission;
import com.dwm.execution.ExecutionViews;
import com.dwm.security.AuditService;
import com.dwm.security.TeamAccessGuard;
import com.dwm.team.Team;
import com.dwm.team.TeamMapper;
import com.dwm.team.TeamRole;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * M7 采样查询：不直连 HS2，而是以只读任务提交到共享执行队列（ExecutionService.submitInternal），
 * 复用 SQL 解析、团队库前缀 fail-closed、并发配额、锁与结果截断。
 */
@Service
public class SampleQueryService {

    private final ExecutionService executionService;
    private final ClusterConnectionMapper connectionMapper;
    private final TeamMapper teamMapper;
    private final TeamAccessGuard accessGuard;
    private final AuditService auditService;
    private final DwmProperties properties;

    public SampleQueryService(ExecutionService executionService,
                              ClusterConnectionMapper connectionMapper,
                              TeamMapper teamMapper,
                              TeamAccessGuard accessGuard,
                              AuditService auditService,
                              DwmProperties properties) {
        this.executionService = executionService;
        this.connectionMapper = connectionMapper;
        this.teamMapper = teamMapper;
        this.accessGuard = accessGuard;
        this.auditService = auditService;
        this.properties = properties;
    }

    public CatalogViews.SampleView sample(Long teamId, Long connectionId, String database, String table,
                                          Integer requestedLimit, DwmPrincipal principal) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        Team team = teamMapper.findById(teamId);
        if (team == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "团队不存在");
        }
        ClusterConnection connection = connectionMapper.findById(connectionId);
        if (connection == null || !teamId.equals(connection.getTeamId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "连接不存在");
        }
        if (!connection.isEnabled()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "连接已停用");
        }
        String db = CatalogIdentifiers.requireTeamPrefix(team, teamId, database, auditService, "SAMPLE");
        String tbl = CatalogIdentifiers.normalizeTable(table);

        int maxLimit = Math.max(1, Math.min(properties.getCatalog().getSampleMaxLimit(),
                properties.getExecution().getResult().getPreview().getMaxRows()));
        int defaultLimit = Math.min(properties.getCatalog().getSampleDefaultLimit(), maxLimit);
        int limit;
        if (requestedLimit == null) {
            limit = defaultLimit;
        } else if (requestedLimit <= 0) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "limit 必须为正数");
        } else {
            limit = Math.min(requestedLimit, maxLimit);
        }

        String sql = "SELECT * FROM " + db + "." + tbl + " LIMIT " + limit;
        boolean platformAdmin = principal != null && "ADMIN".equalsIgnoreCase(principal.getGlobalRole());
        ExecutionViews.TaskView task = executionService.submitInternal(new ExecutionSubmission(
                teamId, null, connectionId, principal == null ? null : principal.getUserId(),
                sql, db, false, platformAdmin, null, null, null, 0));

        auditService.record(teamId, "CATALOG_SAMPLE_SUBMITTED", "catalog", String.valueOf(task.id()), "INFO",
                Map.of("database", db, "table", tbl, "limit", limit));
        return new CatalogViews.SampleView(task.id(), connectionId, db, tbl, limit, maxLimit,
                task.taskType(), task.status(), task.createdAt());
    }
}
