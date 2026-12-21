package com.dwm.execution;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ClockProvider;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import com.dwm.connection.ClusterConnection;
import com.dwm.connection.ClusterConnectionMapper;
import com.dwm.project.Project;
import com.dwm.project.ProjectMapper;
import com.dwm.repository.HqlScript;
import com.dwm.repository.HqlScriptMapper;
import com.dwm.repository.HqlScriptVersion;
import com.dwm.repository.HqlScriptVersionMapper;
import com.dwm.repository.Repository;
import com.dwm.repository.RepositoryMapper;
import com.dwm.security.AuditService;
import com.dwm.security.TeamAccessGuard;
import com.dwm.team.Team;
import com.dwm.team.TeamMapper;
import com.dwm.team.TeamRole;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.exceptions.PersistenceException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@Transactional(readOnly = true)
public class ExecutionService {

    private static final Pattern PARAM = Pattern.compile("\\$\\{([A-Za-z0-9_.]+)\\}");

    private final ExecutionTaskMapper taskMapper;
    private final ExecutionResultMapper resultMapper;
    private final ClusterConnectionMapper connectionMapper;
    private final TeamMapper teamMapper;
    private final ProjectMapper projectMapper;
    private final RepositoryMapper repositoryMapper;
    private final HqlScriptMapper scriptMapper;
    private final HqlScriptVersionMapper scriptVersionMapper;
    private final HiveSqlParser sqlParser;
    private final SqlStatementClassifier classifier;
    private final ResultCollector resultCollector;
    private final ActiveStatementRegistry activeStatements;
    private final LockManager lockManager;
    private final TeamAccessGuard accessGuard;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final ClockProvider clockProvider;
    private final DwmProperties properties;

    public ExecutionService(ExecutionTaskMapper taskMapper,
                            ExecutionResultMapper resultMapper,
                            ClusterConnectionMapper connectionMapper,
                            TeamMapper teamMapper,
                            ProjectMapper projectMapper,
                            RepositoryMapper repositoryMapper,
                            HqlScriptMapper scriptMapper,
                            HqlScriptVersionMapper scriptVersionMapper,
                            HiveSqlParser sqlParser,
                            SqlStatementClassifier classifier,
                            ResultCollector resultCollector,
                            ActiveStatementRegistry activeStatements,
                            LockManager lockManager,
                            TeamAccessGuard accessGuard,
                            AuditService auditService,
                            ObjectMapper objectMapper,
                            ClockProvider clockProvider,
                            DwmProperties properties) {
        this.taskMapper = taskMapper;
        this.resultMapper = resultMapper;
        this.connectionMapper = connectionMapper;
        this.teamMapper = teamMapper;
        this.projectMapper = projectMapper;
        this.repositoryMapper = repositoryMapper;
        this.scriptMapper = scriptMapper;
        this.scriptVersionMapper = scriptVersionMapper;
        this.sqlParser = sqlParser;
        this.classifier = classifier;
        this.resultCollector = resultCollector;
        this.activeStatements = activeStatements;
        this.lockManager = lockManager;
        this.accessGuard = accessGuard;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.clockProvider = clockProvider;
        this.properties = properties;
    }

    @Transactional
    public ExecutionViews.TaskView submit(Authentication authentication,
                                          Long teamId,
                                          Long projectId,
                                          Long repositoryId,
                                          ExecutionRequests.SubmitExecutionRequest request) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        DwmPrincipal principal = principal(authentication);

        Project project = projectMapper.findById(projectId);
        if (project == null || !teamId.equals(project.getTeamId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "项目不存在");
        }
        Repository repository = repositoryMapper.findActiveById(repositoryId);
        if (repository == null || !projectId.equals(repository.getProjectId())) {
            Repository deleted = repositoryMapper.findById(repositoryId);
            if (deleted != null && deleted.getDeletedAt() != null) {
                throw new DwmException(ErrorCode.REPOSITORY_DELETED, "代码库已软删除");
            }
            throw new DwmException(ErrorCode.NOT_FOUND, "代码库不存在");
        }

        String sqlText;
        String defaultDb;
        if (request.scriptId() != null) {
            HqlScript script = scriptMapper.findById(request.scriptId());
            if (script == null || !repositoryId.equals(script.getRepositoryId())) {
                throw new DwmException(ErrorCode.NOT_FOUND, "HQL 脚本不存在");
            }
            if (!script.isEnabled()) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "HQL 脚本已停用");
            }
            int versionNo = request.scriptVersion() == null ? script.getCurrentVersion() : request.scriptVersion();
            HqlScriptVersion version = scriptVersionMapper.find(script.getId(), versionNo);
            if (version == null) {
                throw new DwmException(ErrorCode.NOT_FOUND, "HQL 脚本版本不存在");
            }
            sqlText = substituteParams(version.getContent(), request.params());
            defaultDb = request.defaultDb() == null || request.defaultDb().isBlank()
                    ? script.getDefaultDb()
                    : request.defaultDb();
        } else {
            sqlText = request.sqlText();
            defaultDb = request.defaultDb();
        }
        if (sqlText == null || sqlText.isBlank()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "sqlText 或 scriptId 必须提供其一");
        }

        Long connectionId = request.connectionId() == null
                ? repository.getDefaultConnectionId()
                : request.connectionId();
        if (connectionId == null) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "未指定执行连接");
        }

        String sourceKey = request.sourceKey() == null || request.sourceKey().isBlank()
                ? null
                : request.sourceKey();
        return submitInternal(new ExecutionSubmission(
                teamId, repositoryId, connectionId, principal.getUserId(), sqlText, defaultDb,
                Boolean.TRUE.equals(request.confirm()),
                "ADMIN".equalsIgnoreCase(principal.getGlobalRole()),
                sourceKey, null, null, 0));
    }

    @Transactional
    public ExecutionViews.TaskView submit(Authentication authentication,
                                          Long teamId,
                                          Long repositoryId,
                                          ExecutionRequests.SubmitExecutionRequest request) {
        Repository repository = repositoryMapper.findActiveById(repositoryId);
        if (repository == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "代码库不存在");
        }
        Project project = projectMapper.findById(repository.getProjectId());
        if (project == null || !teamId.equals(project.getTeamId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "代码库不存在");
        }
        return submit(authentication, teamId, repository.getProjectId(), repositoryId, request);
    }

    @Transactional
    public ExecutionViews.TaskView submit(Authentication authentication,
                                          Long repositoryId,
                                          ExecutionRequests.SubmitExecutionRequest request) {
        Repository repository = repositoryMapper.findActiveById(repositoryId);
        if (repository == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "代码库不存在");
        }
        Project project = projectMapper.findById(repository.getProjectId());
        if (project == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "代码库不存在");
        }
        return submit(authentication, project.getTeamId(), repository.getProjectId(), repositoryId, request);
    }

    /** Common entry point for manual submissions and DAG node task creation. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public ExecutionViews.TaskView submitInternal(ExecutionSubmission submission) {
        ExecutionTask existing = findExisting(submission);
        if (existing != null) {
            return view(existing);
        }

        Team team = teamMapper.findById(submission.teamId());
        if (team == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "团队不存在");
        }
        ClusterConnection connection = connectionMapper.findById(submission.connectionId());
        if (connection == null || !submission.teamId().equals(connection.getTeamId()) || !connection.isEnabled()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "执行连接不可用");
        }

        HiveSqlParser.ParsedSql parsed;
        try {
            parsed = sqlParser.parse(submission.sqlText(), team.getCode(), submission.defaultDb());
        } catch (DwmException ex) {
            recordParseDenial(submission.teamId(), ex);
            throw ex;
        }

        if (parsed.dropDatabaseCascade()) {
            if (!submission.confirmDanger()) {
                auditService.recordIndependent(submission.teamId(), "DDL_CONFIRM_REQUIRED", "execution", null,
                        "WARN", Map.of("errorCode", ErrorCode.DDL_CONFIRM_REQUIRED.name()));
                throw new DwmException(ErrorCode.DDL_CONFIRM_REQUIRED, "DROP DATABASE ... CASCADE 需要 confirm=true");
            }
            if (!submission.platformAdmin()) {
                auditService.recordIndependent(submission.teamId(), "DANGEROUS_DDL_DENIED", "execution", null,
                        "WARN", Map.of("errorCode", ErrorCode.FORBIDDEN.name()));
                throw new DwmException(ErrorCode.FORBIDDEN, "危险 DDL 仅平台 ADMIN 可执行");
            }
        }

        StatementType type = classifier.classify(parsed.statements());
        int clusterDepth = taskMapper.countQueuedByConnection(submission.connectionId());
        int teamDepth = taskMapper.countQueuedByTeam(submission.teamId());
        DwmProperties.ExecutionProperties limits = properties.getExecution();
        if (clusterDepth >= limits.getPerClusterQueueMax() || teamDepth >= limits.getPerTeamQueueMax()) {
            Map<String, Object> depth = new LinkedHashMap<>();
            depth.put("clusterQueueDepth", clusterDepth);
            depth.put("clusterQueueMax", limits.getPerClusterQueueMax());
            depth.put("teamQueueDepth", teamDepth);
            depth.put("teamQueueMax", limits.getPerTeamQueueMax());
            throw new DwmException(ErrorCode.QUEUE_FULL, "执行队列已满", depth);
        }

        ExecutionTask task = new ExecutionTask();
        task.setTeamId(submission.teamId());
        task.setRepositoryId(submission.repositoryId());
        task.setConnectionId(submission.connectionId());
        task.setSubmitterId(submission.submitterId());
        task.setSqlText(submission.sqlText());
        task.setTaskType(type.name());
        task.setStatus("QUEUED");
        task.setAttempt(submission.attempt());
        task.setSourceKey(submission.sourceKey());
        task.setDagRunId(submission.dagRunId());
        task.setDagNodeId(submission.dagNodeId());
        task.setParserMode(parsed.parserMode());
        task.setLockKeys("[]");
        try {
            taskMapper.insert(task);
        } catch (DuplicateKeyException ex) {
            ExecutionTask raced = findExisting(submission);
            if (raced != null) {
                return view(raced);
            }
            throw ex;
        } catch (PersistenceException ex) {
            ExecutionTask raced = findExisting(submission);
            if (raced != null) {
                return view(raced);
            }
            throw ex;
        }

        List<String> lockKeys = buildLockKeys(task.getId(), connection.getClusterRef(), parsed.tables(), type);
        String lockKeysJson = toJson(lockKeys);
        taskMapper.updateLockKeys(task.getId(), lockKeysJson);
        task.setLockKeys(lockKeysJson);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("taskId", task.getId());
        detail.put("taskType", type.name());
        detail.put("parserMode", parsed.parserMode());
        detail.put("tableCount", parsed.tables().size());
        detail.put("lockKeyCount", lockKeys.size());
        auditService.record(submission.teamId(), "HQL_SUBMITTED", "execution",
                String.valueOf(task.getId()), "INFO", detail);
        return view(task);
    }

    public List<ExecutionViews.TaskView> list(Long teamId, String status) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        List<ExecutionTask> tasks = status == null || status.isBlank()
                ? taskMapper.findByTeam(teamId)
                : taskMapper.findByTeamAndStatus(teamId, status.trim().toUpperCase(java.util.Locale.ROOT));
        return tasks.stream().map(this::view).toList();
    }

    public ExecutionViews.TaskView get(Long teamId, Long taskId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        return view(requireTask(teamId, taskId));
    }

    public ExecutionViews.ResultView result(Long teamId, Long taskId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        requireTask(teamId, taskId);
        return resultCollector.preview(resultMapper.findByTaskId(taskId));
    }

    @Transactional
    public ExecutionViews.TaskView cancel(Long teamId, Long taskId) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        ExecutionTask task = requireTask(teamId, taskId);
        boolean wasRunning = "RUNNING".equalsIgnoreCase(task.getStatus());
        String message = wasRunning && "WRITE".equalsIgnoreCase(task.getTaskType())
                ? "用户取消；写入可能不完整，请校验目标表"
                : "用户取消";
        int updated = taskMapper.cancel(taskId, clockProvider.now(), message);
        if (updated > 0 && wasRunning) {
            activeStatements.cancel(taskId);
            lockManager.release(taskId);
        }
        auditService.record(teamId, "HQL_CANCELLED", "execution", String.valueOf(taskId),
                "INFO", Map.of("previousStatus", task.getStatus(), "write", "WRITE".equalsIgnoreCase(task.getTaskType())));
        return view(requireTask(teamId, taskId));
    }

    /**
     * 系统触发的取消（DAG 整图/单节点取消、STOP_ON_FAILURE 取消排队节点），不依赖登录态。
     * 运行中的任务沿用同一取消流程：Statement.cancel + 释放锁；写任务附带校验目标表提示。
     */
    @Transactional
    public int cancelTaskInternal(Long taskId, String reason) {
        ExecutionTask task = taskMapper.findById(taskId);
        if (task == null) {
            return 0;
        }
        boolean wasRunning = "RUNNING".equalsIgnoreCase(task.getStatus());
        String base = reason == null || reason.isBlank() ? "DAG 取消" : reason;
        String message = wasRunning && "WRITE".equalsIgnoreCase(task.getTaskType())
                ? base + "；写入可能不完整，请校验目标表"
                : base;
        int updated = taskMapper.cancel(taskId, clockProvider.now(), message);
        if (updated > 0 && wasRunning) {
            activeStatements.cancel(taskId);
            lockManager.release(taskId);
        }
        return updated;
    }

    /** 仅取消尚未开始执行的排队/等待任务，已运行任务不受影响。 */
    @Transactional
    public int cancelQueuedTaskInternal(Long taskId, String reason) {
        String message = reason == null || reason.isBlank() ? "DAG 取消" : reason;
        return taskMapper.cancelQueued(taskId, clockProvider.now(), message);
    }

    public ExecutionViews.QueueView queue() {
        DwmPrincipal principal = currentPrincipal();
        if (!"ADMIN".equalsIgnoreCase(principal.getGlobalRole())) {
            throw new DwmException(ErrorCode.FORBIDDEN, "全局队列监控仅平台 ADMIN 可访问");
        }
        return queueView();
    }

    public ExecutionViews.QueueView queue(Long teamId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        ExecutionViews.QueueView global = queueView();
        Map<Long, Integer> teamOnly = new LinkedHashMap<>();
        Integer count = global.queuedByTeam().get(teamId);
        if (count != null) {
            teamOnly.put(teamId, count);
        }
        return new ExecutionViews.QueueView(global.queued(), global.running(),
                global.byStatus(), global.waitReasons(), teamOnly);
    }

    public ExecutionTask findTask(Long taskId) {
        return taskMapper.findById(taskId);
    }

    /** 当前 RUNNING 任务总数（指标 dwm_hql_active）。 */
    public int runningCount() {
        return taskMapper.countRunning();
    }

    /** 当前 RUNNING 任务按 READ/WRITE 分组计数；无数据时补齐 0。 */
    public Map<String, Integer> runningByType() {
        Map<String, Integer> result = new LinkedHashMap<>();
        result.put("READ", 0);
        result.put("WRITE", 0);
        for (Map<String, Object> row : taskMapper.countRunningByType()) {
            result.put(String.valueOf(row.get("type")), ((Number) row.get("count")).intValue());
        }
        return result;
    }

    /** 当前排队深度（QUEUED + WAITING，指标 dwm_hql_queue_depth）。 */
    public int queueDepth() {
        return taskMapper.countQueued();
    }

    /**
     * 监控聚合统计（只读内部接口，由 monitor 模块在完成权限校验后调用）。
     * teamId 为 null 表示全局视角；非空时只返回该团队的数据。
     */
    public ExecutionViews.StatsView monitorStats(Long teamId) {
        Map<String, Integer> byStatus = new LinkedHashMap<>();
        Map<String, Integer> waitReasons = new LinkedHashMap<>();
        Map<String, Integer> runningByType = new LinkedHashMap<>();
        runningByType.put("READ", 0);
        runningByType.put("WRITE", 0);
        Map<Long, Integer> queuedByTeam = new LinkedHashMap<>();
        Map<Long, Integer> runningByTeam = new LinkedHashMap<>();

        if (teamId == null) {
            fillCounts(byStatus, taskMapper.countByStatus(), "status");
            fillCounts(waitReasons, taskMapper.countWaitReasons(), "reason");
            fillCounts(runningByType, taskMapper.countRunningByType(), "type");
            fillTeamCounts(queuedByTeam, taskMapper.countQueuedByTeamGrouped());
            fillTeamCounts(runningByTeam, taskMapper.countRunningByTeamGrouped());
        } else {
            fillCounts(byStatus, taskMapper.countByStatusForTeam(teamId), "status");
            fillCounts(waitReasons, taskMapper.countWaitReasonsForTeam(teamId), "reason");
            fillCounts(runningByType, taskMapper.countRunningByTypeForTeam(teamId), "type");
            int queued = byStatus.getOrDefault("QUEUED", 0) + byStatus.getOrDefault("WAITING", 0);
            int running = byStatus.getOrDefault("RUNNING", 0);
            if (queued > 0) {
                queuedByTeam.put(teamId, queued);
            }
            if (running > 0) {
                runningByTeam.put(teamId, running);
            }
        }
        return new ExecutionViews.StatsView(byStatus, runningByType, waitReasons, queuedByTeam, runningByTeam);
    }

    private static void fillCounts(Map<String, Integer> target, List<Map<String, Object>> rows, String key) {
        for (Map<String, Object> row : rows) {
            Object value = row.get(key);
            Object count = row.get("count");
            if (value != null && count instanceof Number number) {
                target.put(String.valueOf(value), number.intValue());
            }
        }
    }

    private static void fillTeamCounts(Map<Long, Integer> target, List<Map<String, Object>> rows) {
        for (Map<String, Object> row : rows) {
            Object teamId = row.get("teamId");
            Object count = row.get("count");
            if (teamId instanceof Number id && count instanceof Number number) {
                target.put(id.longValue(), number.intValue());
            }
        }
    }

    public List<String> readLockKeys(ExecutionTask task) {
        if (task == null || task.getLockKeys() == null) {
            return List.of();
        }
        try {
            JsonNode node = objectMapper.readTree(task.getLockKeys());
            if (!node.isArray()) {
                return List.of();
            }
            List<String> keys = new ArrayList<>();
            node.forEach(item -> keys.add(item.asText()));
            return keys;
        } catch (Exception ex) {
            return List.of();
        }
    }

    private ExecutionTask findExisting(ExecutionSubmission submission) {
        if (submission.sourceKey() != null && !submission.sourceKey().isBlank()) {
            ExecutionTask bySource = taskMapper.findBySourceKeyAndAttempt(
                    submission.sourceKey(), submission.attempt());
            if (bySource != null) {
                return bySource;
            }
        }
        if (submission.dagRunId() != null && submission.dagNodeId() != null) {
            return taskMapper.findByDagNodeAttempt(
                    submission.dagRunId(), submission.dagNodeId(), submission.attempt());
        }
        return null;
    }

    private List<String> buildLockKeys(Long taskId, String clusterRef,
                                       java.util.Set<HiveSqlParser.TableReference> tables,
                                       StatementType type) {
        List<String> keys = new ArrayList<>();
        String cluster = clusterRef == null ? "" : clusterRef.toLowerCase(java.util.Locale.ROOT);
        for (HiveSqlParser.TableReference table : tables) {
            if (table.temp()) {
                keys.add(("TEMP:" + taskId + ":" + table.table())
                        .toLowerCase(java.util.Locale.ROOT));
            } else {
                keys.add(("TABLE:" + cluster + ":" + table.db() + "." + table.table())
                        .toLowerCase(java.util.Locale.ROOT));
            }
        }
        if (type == StatementType.WRITE) {
            keys.add(LockManager.GLOBAL_WRITE.toLowerCase(java.util.Locale.ROOT));
        }
        return keys.stream().distinct().sorted().toList();
    }

    private void recordParseDenial(Long teamId, DwmException ex) {
        ErrorCode code = ex.getErrorCode();
        if (code != ErrorCode.INVALID_SQL && code != ErrorCode.CROSS_TEAM_ACCESS_DENIED
                && code != ErrorCode.UNQUALIFIED_TABLE) {
            return;
        }
        auditService.recordIndependent(teamId, "CROSS_TEAM_ACCESS_DENIED", "execution", null, "WARN",
                Map.of("errorCode", code.name(), "phase", "PARSE"));
    }

    private ExecutionViews.QueueView queueView() {
        Map<String, Integer> byStatus = new LinkedHashMap<>();
        for (Map<String, Object> row : taskMapper.countByStatus()) {
            byStatus.put(String.valueOf(row.get("status")), ((Number) row.get("count")).intValue());
        }
        Map<String, Integer> waitReasons = new LinkedHashMap<>();
        for (Map<String, Object> row : taskMapper.countWaitReasons()) {
            waitReasons.put(String.valueOf(row.get("reason")), ((Number) row.get("count")).intValue());
        }
        Map<Long, Integer> queuedByTeam = new LinkedHashMap<>();
        for (Map<String, Object> row : taskMapper.countQueuedByTeamGrouped()) {
            Object teamId = row.get("teamId");
            if (teamId != null) {
                queuedByTeam.put(((Number) teamId).longValue(), ((Number) row.get("count")).intValue());
            }
        }
        return new ExecutionViews.QueueView(
                byStatus.getOrDefault("QUEUED", 0) + byStatus.getOrDefault("WAITING", 0),
                byStatus.getOrDefault("RUNNING", 0),
                byStatus, waitReasons, queuedByTeam);
    }

    private ExecutionTask requireTask(Long teamId, Long taskId) {
        ExecutionTask task = taskMapper.findById(taskId);
        if (task == null || !teamId.equals(task.getTeamId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "执行任务不存在");
        }
        return task;
    }

    private ExecutionViews.TaskView view(ExecutionTask task) {
        return new ExecutionViews.TaskView(
                task.getId(), task.getTeamId(), task.getRepositoryId(), task.getConnectionId(),
                task.getTaskType(), task.getStatus(), task.getQueueSeq(), task.getAttempt(),
                task.getNextAttemptAt(), task.getWaitReason(), task.getWaitSince(),
                readLockKeys(task), task.getDagRunId(), task.getDagNodeId(),
                task.getStartedAt(), task.getFinishedAt(), task.getErrorCode(), task.getErrorMessage(),
                task.getSourceKey(), task.getParserMode(), HiveSqlParser.parserNote(task.getParserMode()),
                task.getCreatedAt());
    }

    private String substituteParams(String content, Map<String, Object> params) {
        if (content == null) {
            return null;
        }
        if (params == null || params.isEmpty()) {
            return content;
        }
        Matcher matcher = PARAM.matcher(content);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            Object value = params.get(matcher.group(1));
            String replacement = value == null ? Matcher.quoteReplacement(matcher.group()) : Matcher.quoteReplacement(String.valueOf(value));
            matcher.appendReplacement(out, replacement);
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new DwmException(ErrorCode.INTERNAL_ERROR, "锁键序列化失败");
        }
    }

    private DwmPrincipal currentPrincipal() {
        org.springframework.security.core.Authentication authentication =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return principal(authentication);
    }

    private static DwmPrincipal principal(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof DwmPrincipal principal)) {
            throw new DwmException(ErrorCode.UNAUTHORIZED, "未认证");
        }
        return principal;
    }
}
