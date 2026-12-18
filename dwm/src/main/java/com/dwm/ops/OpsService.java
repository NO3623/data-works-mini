package com.dwm.ops;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ClockProvider;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.security.AuditService;
import com.dwm.security.TeamAccessGuard;
import com.dwm.team.TeamMapper;
import com.dwm.team.TeamRole;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * M8 运维指引与危险动作留痕：只写 audit_log，不挂 docker.sock、不执行任何命令。
 */
@Service
public class OpsService {

    public static final String OPS_ACTION_AUDIT = "OPS_ACTION_REQUESTED";

    private final TeamAccessGuard accessGuard;
    private final TeamMapper teamMapper;
    private final AuditService auditService;
    private final ClockProvider clockProvider;

    public OpsService(TeamAccessGuard accessGuard,
                      TeamMapper teamMapper,
                      AuditService auditService,
                      ClockProvider clockProvider) {
        this.accessGuard = accessGuard;
        this.teamMapper = teamMapper;
        this.auditService = auditService;
        this.clockProvider = clockProvider;
    }

    public OpsViews.RunbookListView runbooks(Long teamId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        requireTeam(teamId);
        return new OpsViews.RunbookListView(true, RunbookCatalog.list());
    }

    /** 危险动作二次确认：缺失 confirm=true 返回 400；确认后仅写 WARN 审计并返回人工执行指引。 */
    public OpsViews.OpsActionView requestAction(Long teamId, OpsRequests.OpsActionRequest request,
                                                DwmPrincipal principal) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireTeam(teamId);
        if (request == null) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        }
        OpsActionType action = OpsActionType.parse(request.action());
        if (action == null) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "不支持的运维动作，允许值：CLEAN_WAREHOUSE、RESTART_HIVE、BACKUP_DATABASE");
        }
        if (!Boolean.TRUE.equals(request.confirm())) {
            throw new DwmException(ErrorCode.OPS_CONFIRM_REQUIRED,
                    "危险运维动作需要二次确认：请传 confirm=true");
        }
        String note = request.note() == null ? "" : request.note().trim();
        if (note.isEmpty()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "请填写操作说明 note");
        }
        if (note.length() > 500) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "操作说明过长（最多 500 字符）");
        }
        String target = request.target() == null ? null : request.target().trim();
        if (target != null && target.length() > 200) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "target 过长（最多 200 字符）");
        }

        Instant now = clockProvider.now();
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("action", action.name());
        detail.put("actionLabel", action.getLabel());
        detail.put("note", note);
        detail.put("requestedAt", now.toString());
        detail.put("executed", false);
        detail.put("manualRequired", true);
        if (principal != null) {
            detail.put("operatorId", principal.getUserId());
            detail.put("operatorUsername", principal.getUsername());
        }
        if (target != null && !target.isEmpty()) {
            detail.put("target", target);
        }
        auditService.record(teamId, OPS_ACTION_AUDIT, "ops", action.name(), "WARN", detail);

        return new OpsViews.OpsActionView(
                action.name(),
                action.getLabel(),
                OPS_ACTION_AUDIT,
                true,
                false,
                "WARN",
                "已记录审计，需人工执行",
                action.getGuidance(),
                now);
    }

    private void requireTeam(Long teamId) {
        if (teamMapper.findById(teamId) == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "团队不存在");
        }
    }
}
