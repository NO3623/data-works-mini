package com.dwm.dag;

import com.dwm.common.ClockProvider;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import com.dwm.execution.ExecutionService;
import com.dwm.execution.ExecutionSubmission;
import com.dwm.execution.ExecutionTask;
import com.dwm.execution.ExecutionTaskMapper;
import com.dwm.execution.ExecutionViews;
import com.dwm.repository.HqlScript;
import com.dwm.repository.HqlScriptMapper;
import com.dwm.repository.HqlScriptVersion;
import com.dwm.repository.HqlScriptVersionMapper;
import com.dwm.repository.Repository;
import com.dwm.repository.RepositoryMapper;
import com.dwm.security.AuditService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DAG 运行推进器：把 execution_task 的完成/失败/取消/中断同步回 dag_run_node，
 * 按失败策略推进后续节点与运行状态；节点任务复用 ExecutionService.submitInternal。
 */
@Service
public class DagRunCoordinator {

    private static final Logger log = LoggerFactory.getLogger(DagRunCoordinator.class);
    private static final Pattern PARAM = Pattern.compile("\\$\\{([A-Za-z0-9_.]+)\\}");

    private final DagRunMapper runMapper;
    private final DagRunNodeMapper runNodeMapper;
    private final RepositoryMapper repositoryMapper;
    private final HqlScriptMapper scriptMapper;
    private final HqlScriptVersionMapper scriptVersionMapper;
    private final ExecutionService executionService;
    private final ExecutionTaskMapper taskMapper;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final ClockProvider clockProvider;
    private final DwmProperties properties;

    public DagRunCoordinator(DagRunMapper runMapper,
                             DagRunNodeMapper runNodeMapper,
                             RepositoryMapper repositoryMapper,
                             HqlScriptMapper scriptMapper,
                             HqlScriptVersionMapper scriptVersionMapper,
                             ExecutionService executionService,
                             ExecutionTaskMapper taskMapper,
                             AuditService auditService,
                             ObjectMapper objectMapper,
                             ClockProvider clockProvider,
                             DwmProperties properties) {
        this.runMapper = runMapper;
        this.runNodeMapper = runNodeMapper;
        this.repositoryMapper = repositoryMapper;
        this.scriptMapper = scriptMapper;
        this.scriptVersionMapper = scriptVersionMapper;
        this.executionService = executionService;
        this.taskMapper = taskMapper;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.clockProvider = clockProvider;
        this.properties = properties;
    }

    /** 触发/重跑提交后调用：派发就绪节点并在必要时更新运行状态。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int advanceRun(Long runId) {
        DagRun run = runMapper.findById(runId);
        if (run == null) {
            return 0;
        }
        DagRunStatus status = DagRunStatus.parse(run.getStatus());
        if (status == null || status.isTerminal() || status == DagRunStatus.PAUSED) {
            return 0;
        }
        return reconcileInternal(run);
    }

    /** 定时轮询入口：只推进 QUEUED/RUNNING 运行，PAUSED 保持不动。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void tick() {
        for (DagRun candidate : runMapper.findSchedulable()) {
            try {
                DagRun run = runMapper.findById(candidate.getId());
                if (run == null) {
                    continue;
                }
                DagRunStatus status = DagRunStatus.parse(run.getStatus());
                if (status == DagRunStatus.PAUSED || status == null || status.isTerminal()) {
                    continue;
                }
                reconcileInternal(run);
            } catch (Exception ex) {
                log.warn("DAG run {} advance failed: {}", candidate.getId(), ex.getMessage());
            }
        }
    }

    /** PAUSED/活跃运行中重试失败节点：attempt 递增、下游 BLOCKED 复位为 PENDING 并自动重新派发。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public DagRun retryNode(Long runId, Long nodeId) {
        DagRun run = requireRun(runId);
        DagRunStatus runStatus = DagRunStatus.parse(run.getStatus());
        if (runStatus == null || runStatus.isTerminal()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "运行已结束，不能重试节点");
        }
        DagSnapshot snapshot = snapshot(run);
        DagFailurePolicy policy = snapshot.policy();
        if (policy != DagFailurePolicy.PAUSE_ON_FAILURE) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "仅 PAUSE_ON_FAILURE 策略的活跃运行支持节点重试");
        }
        DagRunNode node = requireRunNode(runId, nodeId, snapshot);
        DagNodeStatus nodeStatus = DagNodeStatus.parse(node.getStatus());
        if (nodeStatus != DagNodeStatus.FAILED && nodeStatus != DagNodeStatus.INTERRUPTED) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "仅失败或中断节点可重试");
        }
        Integer maxTaskAttempt = taskMapper.maxAttemptByDagNode(runId, nodeId);
        int baseAttempt = Math.max(node.getAttempt(), maxTaskAttempt == null ? -1 : maxTaskAttempt);
        node.setAttempt(baseAttempt + 1);
        node.setStatus(DagNodeStatus.PENDING.name());
        node.setTaskId(null);
        node.setQueuedAt(null);
        node.setStartedAt(null);
        node.setFinishedAt(null);
        node.setError(null);
        node.setSkipReason(null);
        runNodeMapper.update(node);

        List<DagRunNode> runNodes = runNodeMapper.findByRunId(runId);
        Set<Long> downstream = DagRunPlanner.downstreamClosure(Set.of(nodeId), snapshot.edgeSpecs());
        downstream.remove(nodeId);
        for (DagRunNode other : runNodes) {
            if (downstream.contains(other.getNodeId())
                    && DagNodeStatus.parse(other.getStatus()) == DagNodeStatus.BLOCKED) {
                other.setStatus(DagNodeStatus.PENDING.name());
                other.setSkipReason(null);
                other.setFinishedAt(null);
                runNodeMapper.update(other);
            }
        }
        auditService.record(run.getTeamId(), "DAG_NODE_RETRIED", "dag_run_node",
                runId + ":" + nodeId, "INFO", Map.of("attempt", node.getAttempt()));
        reconcileInternal(run);
        return runMapper.findById(runId);
    }

    /** 跳过失败节点：节点置 SKIPPED，其下游 SKIPPED，然后自动评估/重新派发。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public DagRun skipNode(Long runId, Long nodeId) {
        DagRun run = requireRun(runId);
        DagRunStatus runStatus = DagRunStatus.parse(run.getStatus());
        if (runStatus == null || runStatus.isTerminal()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "运行已结束，不能跳过节点");
        }
        DagSnapshot snapshot = snapshot(run);
        DagFailurePolicy policy = snapshot.policy();
        if (policy != DagFailurePolicy.PAUSE_ON_FAILURE) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "仅 PAUSE_ON_FAILURE 策略的活跃运行支持跳过节点");
        }
        DagRunNode node = requireRunNode(runId, nodeId, snapshot);
        DagNodeStatus nodeStatus = DagNodeStatus.parse(node.getStatus());
        if (nodeStatus != DagNodeStatus.FAILED && nodeStatus != DagNodeStatus.INTERRUPTED) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "仅失败或中断节点可跳过");
        }
        Instant now = clockProvider.now();
        node.setStatus(DagNodeStatus.SKIPPED.name());
        node.setSkipReason(DagRunPlanner.SKIP_USER);
        node.setFinishedAt(now);
        runNodeMapper.update(node);

        List<DagRunNode> runNodes = runNodeMapper.findByRunId(runId);
        Set<Long> downstream = DagRunPlanner.downstreamClosure(Set.of(nodeId), snapshot.edgeSpecs());
        downstream.remove(nodeId);
        for (DagRunNode other : runNodes) {
            if (downstream.contains(other.getNodeId()) && isUnfinished(other)) {
                if (DagNodeStatus.parse(other.getStatus()).isActive() && other.getTaskId() != null) {
                    executionService.cancelTaskInternal(other.getTaskId(), "上游节点已跳过");
                }
                other.setStatus(DagNodeStatus.SKIPPED.name());
                other.setSkipReason(DagRunPlanner.SKIP_UPSTREAM_SKIPPED);
                other.setFinishedAt(now);
                runNodeMapper.update(other);
            }
        }
        auditService.record(run.getTeamId(), "DAG_NODE_SKIPPED", "dag_run_node",
                runId + ":" + nodeId, "INFO", Map.of());
        reconcileInternal(run);
        return runMapper.findById(runId);
    }

    /** 单节点取消：节点 CANCELLED，其下游 SKIPPED，同级分支继续。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public DagRun cancelNode(Long runId, Long nodeId) {
        DagRun run = requireRun(runId);
        DagRunStatus runStatus = DagRunStatus.parse(run.getStatus());
        if (runStatus == null || runStatus.isTerminal()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "运行已结束，不能取消节点");
        }
        DagSnapshot snapshot = snapshot(run);
        Instant now = clockProvider.now();
        requireRunNode(runId, nodeId, snapshot);
        syncTasks(run, runNodeMapper.findByRunId(runId), snapshot);
        List<DagRunNode> runNodes = runNodeMapper.findByRunId(runId);
        DagRunNode node = findNode(runNodes, nodeId);
        DagNodeStatus nodeStatus = DagNodeStatus.parse(node.getStatus());
        if (nodeStatus != DagNodeStatus.PENDING && nodeStatus != DagNodeStatus.BLOCKED
                && nodeStatus != DagNodeStatus.QUEUED && nodeStatus != DagNodeStatus.RUNNING) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "当前节点状态不允许取消");
        }
        if (node.getTaskId() != null) {
            executionService.cancelTaskInternal(node.getTaskId(), "用户取消节点");
        }
        node.setStatus(DagNodeStatus.CANCELLED.name());
        node.setFinishedAt(now);
        node.setError("用户取消");
        node.setSkipReason(null);
        runNodeMapper.update(node);

        Set<Long> downstream = DagRunPlanner.downstreamClosure(Set.of(nodeId), snapshot.edgeSpecs());
        downstream.remove(nodeId);
        for (DagRunNode other : runNodes) {
            if (downstream.contains(other.getNodeId()) && isUnfinished(other)) {
                if (DagNodeStatus.parse(other.getStatus()).isActive() && other.getTaskId() != null) {
                    executionService.cancelTaskInternal(other.getTaskId(), "上游节点已取消");
                }
                other.setStatus(DagNodeStatus.SKIPPED.name());
                other.setSkipReason(DagRunPlanner.SKIP_UPSTREAM_CANCELLED);
                other.setFinishedAt(now);
                runNodeMapper.update(other);
            }
        }
        auditService.record(run.getTeamId(), "DAG_NODE_CANCELLED", "dag_run_node",
                runId + ":" + nodeId, "INFO", Map.of());
        reconcileInternal(run);
        return runMapper.findById(runId);
    }

    /** 整图取消：运行中节点走现有取消流程，已入队 CANCELLED，未开始 SKIPPED。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public DagRun cancelRun(Long runId) {
        DagRun run = requireRun(runId);
        DagRunStatus runStatus = DagRunStatus.parse(run.getStatus());
        if (runStatus == null || runStatus.isTerminal()) {
            return run;
        }
        DagSnapshot snapshot = snapshot(run);
        DagFailurePolicy policy = snapshot.policy();
        Instant now = clockProvider.now();
        syncTasks(run, runNodeMapper.findByRunId(runId), snapshot);
        List<DagRunNode> runNodes = runNodeMapper.findByRunId(runId);
        boolean cancelledAnything = false;
        for (DagRunNode node : runNodes) {
            DagNodeStatus status = DagNodeStatus.parse(node.getStatus());
            if (status == DagNodeStatus.RUNNING || status == DagNodeStatus.QUEUED) {
                if (node.getTaskId() != null) {
                    executionService.cancelTaskInternal(node.getTaskId(), "用户取消 DAG 运行");
                }
                node.setStatus(DagNodeStatus.CANCELLED.name());
                node.setFinishedAt(now);
                node.setError("用户取消");
                node.setSkipReason(null);
                runNodeMapper.update(node);
                cancelledAnything = true;
            } else if (status == DagNodeStatus.PENDING || status == DagNodeStatus.BLOCKED) {
                node.setStatus(DagNodeStatus.SKIPPED.name());
                node.setSkipReason(DagRunPlanner.SKIP_RUN_CANCELLED);
                node.setFinishedAt(now);
                runNodeMapper.update(node);
                cancelledAnything = true;
            }
        }
        runNodes = runNodeMapper.findByRunId(runId);
        List<DagNodeStatus> statuses = runNodes.stream().map(n -> DagNodeStatus.parse(n.getStatus())).toList();
        DagRunStatus terminal = aggregateWithCancel(policy, statuses, cancelledAnything);
        run.setStatus(terminal.name());
        run.setStartedAt(run.getStartedAt() != null ? run.getStartedAt() : now);
        run.setFinishedAt(now);
        runMapper.updateStatus(run.getId(), terminal.name(), run.getStartedAt(), now);
        auditService.record(run.getTeamId(), "DAG_RUN_CANCELLED", "dag_run",
                String.valueOf(runId), "INFO", Map.of("status", terminal.name()));
        return runMapper.findById(runId);
    }

    /**
     * 启动对账：RUNNING 任务置 INTERRUPTED（沿用现有对账口径），对应节点置 INTERRUPTED，
     * 其下游 SKIPPED；不自动续跑，PAUSED 运行保持 PAUSED。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reconcileOnStartup() {
        Instant now = clockProvider.now();
        taskMapper.interruptRunning(now);
        for (DagRun candidate : runMapper.findSchedulable()) {
            DagRun run = runMapper.findById(candidate.getId());
            if (run == null) {
                continue;
            }
            DagRunStatus runStatus = DagRunStatus.parse(run.getStatus());
            if (runStatus == null || runStatus.isTerminal() || runStatus == DagRunStatus.PAUSED) {
                continue;
            }
            DagSnapshot snapshot = snapshot(run);
            List<DagRunNode> runNodes = runNodeMapper.findByRunId(run.getId());
            Set<Long> interrupted = new java.util.LinkedHashSet<>();
            for (DagRunNode node : runNodes) {
                DagNodeStatus status = DagNodeStatus.parse(node.getStatus());
                if (node.getTaskId() == null || (status != DagNodeStatus.QUEUED && status != DagNodeStatus.RUNNING)) {
                    continue;
                }
                ExecutionTask task = executionService.findTask(node.getTaskId());
                if (task == null || !"INTERRUPTED".equalsIgnoreCase(task.getStatus())) {
                    continue;
                }
                node.setStatus(DagNodeStatus.INTERRUPTED.name());
                node.setFinishedAt(task.getFinishedAt() != null ? task.getFinishedAt() : now);
                node.setError(task.getErrorMessage() != null ? task.getErrorMessage() : "服务重启导致执行中断");
                runNodeMapper.update(node);
                interrupted.add(node.getNodeId());
            }
            if (!interrupted.isEmpty()) {
                Set<Long> downstream = DagRunPlanner.downstreamClosure(interrupted, snapshot.edgeSpecs());
                downstream.removeAll(interrupted);
                runNodes = runNodeMapper.findByRunId(run.getId());
                for (DagRunNode node : runNodes) {
                    if (downstream.contains(node.getNodeId()) && isUnfinished(node)) {
                        node.setStatus(DagNodeStatus.SKIPPED.name());
                        node.setSkipReason(DagRunPlanner.SKIP_UPSTREAM_INTERRUPTED);
                        node.setFinishedAt(now);
                        runNodeMapper.update(node);
                    }
                }
            }
            run.setStartedAt(run.getStartedAt() != null ? run.getStartedAt() : now);
            reconcileInternal(run);
        }
    }

    /** 运行推进核心：同步任务状态 → 策略推演 → 应用迁移 → 派发就绪节点 → 更新运行状态。 */
    private int reconcileInternal(DagRun run) {
        DagRunStatus currentStatus = DagRunStatus.parse(run.getStatus());
        if (currentStatus == null || currentStatus.isTerminal()) {
            return 0;
        }
        DagSnapshot snapshot = snapshot(run);
        DagFailurePolicy policy = snapshot.policy();
        List<DagRunPlanner.NodeSpec> specs = nodeSpecs(snapshot);
        List<DagRunPlanner.EdgeSpec> edges = snapshot.edgeSpecs();
        int totalDispatched = 0;
        int maxPasses = (specs.isEmpty() ? 1 : specs.size()) + 3;
        for (int pass = 0; pass < maxPasses; pass++) {
            syncTasks(run, runNodeMapper.findByRunId(run.getId()), snapshot);
            List<DagRunNode> runNodes = runNodeMapper.findByRunId(run.getId());
            Map<Long, DagRunNode> byNodeId = new HashMap<>();
            Map<Long, DagNodeStatus> statuses = new LinkedHashMap<>();
            Map<Long, String> skipReasons = new HashMap<>();
            for (DagRunNode node : runNodes) {
                byNodeId.put(node.getNodeId(), node);
                statuses.put(node.getNodeId(), DagNodeStatus.parse(node.getStatus()));
                if (node.getSkipReason() != null) {
                    skipReasons.put(node.getNodeId(), node.getSkipReason());
                }
            }
            DagRunPlanner.Plan plan = DagRunPlanner.plan(policy, specs, edges, statuses, skipReasons,
                    DagRunStatus.parse(run.getStatus()));
            applyTransitions(run, snapshot, byNodeId, plan);
            DispatchOutcome outcome = dispatchReady(run, snapshot, plan.readyNodeIds());
            totalDispatched += outcome.dispatched();
            if (outcome.hadError() && pass < maxPasses - 1) {
                continue;
            }
            applyRunStatus(run, plan.nextRunStatus());
            return totalDispatched;
        }
        return totalDispatched;
    }

    private void applyTransitions(DagRun run, DagSnapshot snapshot, Map<Long, DagRunNode> byNodeId,
                                  DagRunPlanner.Plan plan) {
        Instant now = clockProvider.now();
        for (Map.Entry<Long, DagRunPlanner.NodeTransition> entry : plan.transitions().entrySet()) {
            DagRunNode node = byNodeId.get(entry.getKey());
            if (node == null) {
                continue;
            }
            DagRunPlanner.NodeTransition transition = entry.getValue();
            DagNodeStatus current = DagNodeStatus.parse(node.getStatus());
            if (transition.status() == DagNodeStatus.CANCELLED) {
                if (current == DagNodeStatus.QUEUED && node.getTaskId() != null) {
                    executionService.cancelQueuedTaskInternal(node.getTaskId(),
                            transition.skipReason() == null ? "DAG 取消" : transition.skipReason());
                }
                node.setStatus(DagNodeStatus.CANCELLED.name());
                node.setFinishedAt(now);
                node.setSkipReason(transition.skipReason());
            } else if (transition.status() == DagNodeStatus.SKIPPED) {
                node.setStatus(DagNodeStatus.SKIPPED.name());
                node.setFinishedAt(now);
                node.setSkipReason(transition.skipReason());
            } else if (transition.status() == DagNodeStatus.BLOCKED) {
                node.setStatus(DagNodeStatus.BLOCKED.name());
                node.setSkipReason(null);
            } else {
                node.setStatus(transition.status().name());
            }
            runNodeMapper.update(node);
        }
    }

    private DispatchOutcome dispatchReady(DagRun run, DagSnapshot snapshot, List<Long> readyNodeIds) {
        if (readyNodeIds == null || readyNodeIds.isEmpty()) {
            return new DispatchOutcome(0, false);
        }
        Instant now = clockProvider.now();
        int dispatched = 0;
        boolean hadError = false;
        for (Long nodeId : readyNodeIds) {
            DagRunNode node = findNode(runNodeMapper.findByRunId(run.getId()), nodeId);
            if (node == null || DagNodeStatus.parse(node.getStatus()) != DagNodeStatus.PENDING) {
                continue;
            }
            try {
                ExecutionViews.TaskView task = submitNodeTask(run, snapshot, node);
                node.setStatus(DagNodeStatus.QUEUED.name());
                node.setTaskId(task.id());
                node.setQueuedAt(now);
                node.setSkipReason(null);
                node.setError(null);
                runNodeMapper.update(node);
                dispatched++;
            } catch (DwmException ex) {
                if (ex.getErrorCode() == ErrorCode.QUEUE_FULL) {
                    // 队列已满：保留 PENDING，下一轮调度继续尝试。
                    break;
                }
                node.setStatus(DagNodeStatus.FAILED.name());
                node.setFinishedAt(now);
                node.setError(ex.getErrorCode().name() + ": " + ex.getMessage());
                runNodeMapper.update(node);
                hadError = true;
            } catch (Exception ex) {
                node.setStatus(DagNodeStatus.FAILED.name());
                node.setFinishedAt(now);
                node.setError(ErrorCode.INTERNAL_ERROR.name() + ": "
                        + (ex.getMessage() == null ? "节点任务创建失败" : ex.getMessage()));
                runNodeMapper.update(node);
                hadError = true;
            }
        }
        return new DispatchOutcome(dispatched, hadError);
    }

    private ExecutionViews.TaskView submitNodeTask(DagRun run, DagSnapshot snapshot, DagRunNode node) {
        DagSnapshot.SnapshotNode spec = snapshot.node(node.getNodeId());
        if (spec == null) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "快照中不存在节点 " + node.getNodeId());
        }
        Map<String, Object> params = new LinkedHashMap<>();
        if (spec.params() != null) {
            params.putAll(spec.params());
        }
        params.putAll(parseRunParams(run.getParams()));
        String sqlText;
        String defaultDb = null;
        if (spec.scriptId() != null) {
            HqlScript script = scriptMapper.findById(spec.scriptId());
            if (script == null) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "节点引用的脚本不存在: " + spec.name());
            }
            int versionNo = spec.scriptVersion() == null ? script.getCurrentVersion() : spec.scriptVersion();
            HqlScriptVersion version = scriptVersionMapper.find(script.getId(), versionNo);
            if (version == null) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "节点引用的脚本版本不存在: " + spec.name());
            }
            sqlText = substituteParams(version.getContent(), params);
            defaultDb = script.getDefaultDb();
        } else {
            sqlText = substituteParams(spec.sqlText(), params);
        }
        if (sqlText == null || sqlText.isBlank()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "节点 SQL 为空: " + spec.name());
        }
        Long connectionId = spec.connectionId();
        if (connectionId == null) {
            Repository repository = repositoryMapper.findById(run.getRepositoryId());
            connectionId = repository == null ? null : repository.getDefaultConnectionId();
        }
        if (connectionId == null) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "节点未指定执行连接: " + spec.name());
        }
        String sourceKey = "dag:" + run.getId() + ":" + node.getNodeId();
        return executionService.submitInternal(new ExecutionSubmission(
                run.getTeamId(), run.getRepositoryId(), connectionId, run.getTriggeredBy(),
                sqlText, defaultDb, false, false, sourceKey, run.getId(), node.getNodeId(), node.getAttempt()));
    }

    private void syncTasks(DagRun run, List<DagRunNode> runNodes, DagSnapshot snapshot) {
        Instant now = clockProvider.now();
        for (DagRunNode node : runNodes) {
            DagNodeStatus nodeStatus = DagNodeStatus.parse(node.getStatus());
            if (!nodeStatus.isActive() || node.getTaskId() == null) {
                continue;
            }
            ExecutionTask task = executionService.findTask(node.getTaskId());
            if (task == null) {
                continue;
            }
            MapResult mapped = mapTaskStatus(task);
            if (mapped == null) {
                continue;
            }
            boolean changed = false;
            if (DagNodeStatus.parse(node.getStatus()) != mapped.status()) {
                node.setStatus(mapped.status().name());
                changed = true;
            }
            if (mapped.status() == DagNodeStatus.RUNNING) {
                if (node.getStartedAt() == null) {
                    node.setStartedAt(task.getStartedAt() != null ? task.getStartedAt() : now);
                    changed = true;
                }
                if (!changed) {
                    continue;
                }
            } else if (mapped.status() == DagNodeStatus.QUEUED) {
                if (!changed) {
                    continue;
                }
            } else {
                // A fast task can reach a terminal state between polls; carry its real start time over.
                if (node.getStartedAt() == null && task.getStartedAt() != null) {
                    node.setStartedAt(task.getStartedAt());
                    changed = true;
                }
                node.setFinishedAt(task.getFinishedAt() != null ? task.getFinishedAt() : now);
                node.setError(mapped.error());
                node.setSkipReason(null);
                changed = true;
            }
            if (changed) {
                runNodeMapper.update(node);
            }
        }
    }

    private MapResult mapTaskStatus(ExecutionTask task) {
        String status = task.getStatus() == null ? "" : task.getStatus().toUpperCase(java.util.Locale.ROOT);
        return switch (status) {
            case "SUCCESS" -> new MapResult(DagNodeStatus.SUCCESS, null);
            case "FAILED", "TIMEOUT" -> new MapResult(DagNodeStatus.FAILED, formatTaskError(task));
            case "CANCELLED" -> new MapResult(DagNodeStatus.CANCELLED,
                    task.getErrorMessage() != null ? task.getErrorMessage() : "CANCELLED");
            case "INTERRUPTED" -> new MapResult(DagNodeStatus.INTERRUPTED,
                    task.getErrorMessage() != null ? task.getErrorMessage() : "INTERRUPTED");
            case "RUNNING" -> new MapResult(DagNodeStatus.RUNNING, null);
            case "QUEUED", "WAITING", "DISPATCHED", "PAUSED" -> new MapResult(DagNodeStatus.QUEUED, null);
            default -> null;
        };
    }

    private String formatTaskError(ExecutionTask task) {
        String code = task.getErrorCode();
        String message = task.getErrorMessage();
        if (code == null && message == null) {
            return "任务失败";
        }
        if (code == null) {
            return message;
        }
        if (message == null || message.isBlank()) {
            return code;
        }
        return code + ": " + message;
    }

    private void applyRunStatus(DagRun run, DagRunStatus next) {
        DagRunStatus current = DagRunStatus.parse(run.getStatus());
        if (next == null || next == current) {
            return;
        }
        Instant now = clockProvider.now();
        Instant startedAt = run.getStartedAt() != null ? run.getStartedAt() : now;
        Instant finishedAt = next.isTerminal() ? now : null;
        runMapper.updateStatus(run.getId(), next.name(), startedAt, finishedAt);
        run.setStatus(next.name());
        run.setStartedAt(startedAt);
        run.setFinishedAt(finishedAt);
        if (next.isTerminal()) {
            auditService.record(run.getTeamId(), "DAG_RUN_FINISHED", "dag_run",
                    String.valueOf(run.getId()), "INFO",
                    Map.of("status", next.name(), "previousStatus", current == null ? "" : current.name()));
        }
    }

    private DagRunStatus aggregateWithCancel(DagFailurePolicy policy, List<DagNodeStatus> statuses,
                                             boolean cancelledAnything) {
        List<DagRunStatus> candidates = new ArrayList<>();
        boolean hasFailed = statuses.contains(DagNodeStatus.FAILED);
        boolean hasSuccess = statuses.contains(DagNodeStatus.SUCCESS);
        if (hasFailed) {
            candidates.add(policy == DagFailurePolicy.CONTINUE_ON_FAILURE && hasSuccess
                    ? DagRunStatus.PARTIAL_SUCCESS : DagRunStatus.FAILED);
        }
        if (cancelledAnything || statuses.contains(DagNodeStatus.CANCELLED)) {
            candidates.add(DagRunStatus.CANCELLED);
        }
        if (statuses.contains(DagNodeStatus.INTERRUPTED)) {
            candidates.add(DagRunStatus.INTERRUPTED);
        }
        if (hasSuccess) {
            candidates.add(DagRunStatus.SUCCESS);
        }
        if (candidates.isEmpty()) {
            return DagRunStatus.CANCELLED;
        }
        return candidates.stream()
                .min((left, right) -> Integer.compare(left.terminalPriority(), right.terminalPriority()))
                .orElse(DagRunStatus.CANCELLED);
    }

    private boolean isUnfinished(DagRunNode node) {
        DagNodeStatus status = DagNodeStatus.parse(node.getStatus());
        return status == DagNodeStatus.PENDING || status == DagNodeStatus.BLOCKED
                || status == DagNodeStatus.QUEUED || status == DagNodeStatus.RUNNING;
    }

    private DagRun requireRun(Long runId) {
        DagRun run = runMapper.findByIdForUpdate(runId);
        if (run == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "DAG 运行不存在");
        }
        return run;
    }

    private DagRunNode requireRunNode(Long runId, Long nodeId, DagSnapshot snapshot) {
        if (snapshot.node(nodeId) == null) {
            throw new DwmException(ErrorCode.NOT_DAG_NODE, "节点不属于该 DAG");
        }
        DagRunNode node = findNode(runNodeMapper.findByRunId(runId), nodeId);
        if (node == null) {
            throw new DwmException(ErrorCode.NOT_DAG_NODE, "节点不属于该 DAG");
        }
        return node;
    }

    private static DagRunNode findNode(List<DagRunNode> nodes, Long nodeId) {
        for (DagRunNode node : nodes) {
            if (node.getNodeId() != null && node.getNodeId().equals(nodeId)) {
                return node;
            }
        }
        return null;
    }

    private List<DagRunPlanner.NodeSpec> nodeSpecs(DagSnapshot snapshot) {
        List<DagRunPlanner.NodeSpec> specs = new ArrayList<>();
        if (snapshot.nodes() != null) {
            for (DagSnapshot.SnapshotNode node : snapshot.nodes()) {
                specs.add(new DagRunPlanner.NodeSpec(node.nodeId(), node.priority(), node.topoSeq()));
            }
        }
        return specs;
    }

    DagSnapshot snapshot(DagRun run) {
        return DagSnapshot.parse(objectMapper, run.getGraphSnapshot());
    }

    private Map<String, Object> parseRunParams(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception ex) {
            return Map.of();
        }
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
            String replacement = value == null
                    ? Matcher.quoteReplacement(matcher.group())
                    : Matcher.quoteReplacement(String.valueOf(value));
            matcher.appendReplacement(out, replacement);
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private record DispatchOutcome(int dispatched, boolean hadError) {
    }

    private record MapResult(DagNodeStatus status, String error) {
    }
}
