package com.dwm.dag;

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
import com.dwm.team.TeamRole;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.exceptions.PersistenceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** DAG 运行：触发、重跑、查询视图、取消与节点操作（权限 + 委托推进器）。 */
@Service
@Transactional(readOnly = true)
public class DagRunService {

    private static final Logger log = LoggerFactory.getLogger(DagRunService.class);

    private final DagMapper dagMapper;
    private final DagNodeMapper dagNodeMapper;
    private final DagEdgeMapper dagEdgeMapper;
    private final DagRunMapper runMapper;
    private final DagRunNodeMapper runNodeMapper;
    private final RepositoryMapper repositoryMapper;
    private final ProjectMapper projectMapper;
    private final HqlScriptMapper scriptMapper;
    private final HqlScriptVersionMapper scriptVersionMapper;
    private final ClusterConnectionMapper connectionMapper;
    private final DagRunCoordinator coordinator;
    private final TeamAccessGuard accessGuard;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final ClockProvider clockProvider;
    private final DwmProperties properties;

    public DagRunService(DagMapper dagMapper,
                         DagNodeMapper dagNodeMapper,
                         DagEdgeMapper dagEdgeMapper,
                         DagRunMapper runMapper,
                         DagRunNodeMapper runNodeMapper,
                         RepositoryMapper repositoryMapper,
                         ProjectMapper projectMapper,
                         HqlScriptMapper scriptMapper,
                         HqlScriptVersionMapper scriptVersionMapper,
                         ClusterConnectionMapper connectionMapper,
                         DagRunCoordinator coordinator,
                         TeamAccessGuard accessGuard,
                         AuditService auditService,
                         ObjectMapper objectMapper,
                         ClockProvider clockProvider,
                         DwmProperties properties) {
        this.dagMapper = dagMapper;
        this.dagNodeMapper = dagNodeMapper;
        this.dagEdgeMapper = dagEdgeMapper;
        this.runMapper = runMapper;
        this.runNodeMapper = runNodeMapper;
        this.repositoryMapper = repositoryMapper;
        this.projectMapper = projectMapper;
        this.scriptMapper = scriptMapper;
        this.scriptVersionMapper = scriptVersionMapper;
        this.connectionMapper = connectionMapper;
        this.coordinator = coordinator;
        this.accessGuard = accessGuard;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.clockProvider = clockProvider;
        this.properties = properties;
    }

    @Transactional
    public DagViews.RunView trigger(Long teamId, Long dagId, DwmPrincipal principal, Map<String, Object> params) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        Dag dag = dagMapper.findActiveById(dagId);
        if (dag == null || !teamId.equals(dag.getTeamId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "DAG 不存在");
        }
        if (!dag.isEnabled()) {
            throw new DwmException(ErrorCode.DAG_DISABLED, "DAG 已停用，禁止新建运行");
        }
        List<DagNode> nodes = dagNodeMapper.findByDagId(dagId);
        List<DagEdge> edges = dagEdgeMapper.findByDagId(dagId);
        validateRunGraph(teamId, dag, nodes, edges, null);
        DagRun active = findActive(dagId);
        if (active != null) {
            throw activeRunException(active.getId());
        }
        String paramsJson = toJson(params == null ? Map.of() : params, "params");
        DagSnapshot snapshot = buildSnapshot(dag, nodes, edges);
        String snapshotJson = toJson(snapshot, "graph_snapshot");

        DagRun run = new DagRun();
        run.setDagId(dagId);
        run.setDagVersion(dag.getVersion());
        run.setTeamId(teamId);
        run.setRepositoryId(dag.getRepositoryId());
        run.setGraphSnapshot(snapshotJson);
        run.setStatus(DagRunStatus.QUEUED.name());
        run.setParams(paramsJson);
        run.setTriggeredBy(principal.getUserId());
        run.setCreatedBy(principal.getUserId());
        run.setUpdatedBy(principal.getUserId());
        insertRun(run, dagId);
        insertRunNodes(run, snapshot, Set.of(), true);

        scheduleAdvanceAfterCommit(run.getId());
        auditService.record(teamId, "DAG_RUN_TRIGGERED", "dag_run", String.valueOf(run.getId()),
                "INFO", Map.of("dagId", dagId, "dagVersion", dag.getVersion()));
        return toRunView(run);
    }

    @Transactional
    public DagViews.RunView rerun(Long teamId, Long originalRunId, DwmPrincipal principal,
                                  DagRequests.RerunRequest request) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        DagRun original = requireRun(teamId, originalRunId);
        DagRunStatus originalStatus = DagRunStatus.parse(original.getStatus());
        if (originalStatus != null && originalStatus.isActive()) {
            throw activeRunException(original.getId());
        }
        Dag dag = dagMapper.findById(original.getDagId());
        if (dag == null || !teamId.equals(dag.getTeamId()) || dag.getDeletedAt() != null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "DAG 不存在");
        }
        if (!dag.isEnabled()) {
            throw new DwmException(ErrorCode.DAG_DISABLED, "DAG 已停用，禁止新建运行");
        }
        DagRun dagActive = findActive(original.getDagId());
        if (dagActive != null) {
            throw activeRunException(dagActive.getId());
        }
        DagSnapshot snapshot = snapshot(original);
        RerunMode mode;
        try {
            mode = RerunMode.parse(request == null ? null : request.mode());
        } catch (IllegalArgumentException ex) {
            throw new DwmException(ErrorCode.BAD_REQUEST, ex.getMessage());
        }
        List<DagRunNode> originalNodes = runNodeMapper.findByRunId(originalRunId);
        Map<Long, DagNodeStatus> originalStatuses = new LinkedHashMap<>();
        for (DagRunNode node : originalNodes) {
            originalStatuses.put(node.getNodeId(), DagNodeStatus.parse(node.getStatus()));
        }
        List<Long> allNodeIds = snapshot.nodes() == null ? List.of()
                : snapshot.nodes().stream().map(DagSnapshot.SnapshotNode::nodeId).toList();
        Set<Long> scope = DagRerunScope.resolve(mode, originalStatus, originalStatuses,
                snapshot.edgeSpecs(), request == null ? null : request.nodeIds(), allNodeIds);

        DagRun run = new DagRun();
        run.setDagId(original.getDagId());
        run.setDagVersion(original.getDagVersion());
        run.setTeamId(teamId);
        run.setRepositoryId(original.getRepositoryId());
        run.setGraphSnapshot(original.getGraphSnapshot());
        run.setStatus(DagRunStatus.QUEUED.name());
        run.setParams(original.getParams() == null ? "{}" : original.getParams());
        run.setTriggeredBy(principal.getUserId());
        run.setRerunOf(original.getId());
        run.setRerunMode(mode.name());
        run.setCreatedBy(principal.getUserId());
        run.setUpdatedBy(principal.getUserId());
        insertRun(run, original.getDagId());
        insertRunNodes(run, snapshot, scope, false);

        scheduleAdvanceAfterCommit(run.getId());
        auditService.record(teamId, "DAG_RUN_RERUN", "dag_run", String.valueOf(run.getId()), "INFO",
                Map.of("rerunOf", original.getId(), "mode", mode.name(), "scopeSize", scope.size()));
        return toRunView(run);
    }

    /** 监控只读内部接口：当前可调度的活跃运行（QUEUED/RUNNING，不含 PAUSED）。 */
    public List<DagRun> activeRunsForMonitor() {
        return runMapper.findSchedulable();
    }

    public List<DagViews.RunView> list(Long teamId, Long dagId, Long repositoryId, String status) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        DagRunStatus statusFilter = null;
        if (status != null && !status.isBlank()) {
            try {
                statusFilter = DagRunStatus.parse(status);
            } catch (IllegalArgumentException ex) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "未知的运行状态: " + status);
            }
        }
        List<DagViews.RunView> views = new ArrayList<>();
        for (DagRun run : runMapper.findByTeam(teamId)) {
            if (dagId != null && !dagId.equals(run.getDagId())) {
                continue;
            }
            if (repositoryId != null && !repositoryId.equals(run.getRepositoryId())) {
                continue;
            }
            if (statusFilter != null && DagRunStatus.parse(run.getStatus()) != statusFilter) {
                continue;
            }
            views.add(toRunView(run));
        }
        return views;
    }

    public DagViews.RunDetailView get(Long teamId, Long runId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        DagRun run = requireRun(teamId, runId);
        DagSnapshot snapshot = snapshot(run);
        List<DagRunNode> runNodes = runNodeMapper.findByRunId(runId);
        return new DagViews.RunDetailView(toRunView(run), toRunNodeViews(snapshot, runNodes),
                toEdgeViews(snapshot));
    }

    public DagViews.GraphView graph(Long teamId, Long runId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        DagRun run = requireRun(teamId, runId);
        DagSnapshot snapshot = snapshot(run);
        Map<Long, DagRunNode> byNodeId = new HashMap<>();
        for (DagRunNode node : runNodeMapper.findByRunId(runId)) {
            byNodeId.put(node.getNodeId(), node);
        }
        List<DagViews.GraphNodeView> nodes = new ArrayList<>();
        if (snapshot.nodes() != null) {
            for (DagSnapshot.SnapshotNode spec : snapshot.nodes()) {
                DagRunNode state = byNodeId.get(spec.nodeId());
                nodes.add(new DagViews.GraphNodeView(
                        spec.nodeId(), spec.name(), spec.nodeType(), spec.scriptId(), spec.scriptVersion(),
                        spec.sqlText(), spec.connectionId(), spec.priority(), spec.topoSeq(), spec.orderIndex(),
                        state == null ? DagNodeStatus.PENDING.name() : state.getStatus(),
                        state == null ? 0 : state.getAttempt(),
                        state == null ? null : state.getTaskId(),
                        state == null ? null : state.getQueuedAt(),
                        state == null ? null : state.getStartedAt(),
                        state == null ? null : state.getFinishedAt(),
                        state == null ? null : state.getError(),
                        state == null ? null : state.getSkipReason()));
            }
        }
        return new DagViews.GraphView(toRunView(run), nodes, toGraphEdgeViews(snapshot), snapshot.layout());
    }

    public DagViews.TimelineView timeline(Long teamId, Long runId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        DagRun run = requireRun(teamId, runId);
        DagSnapshot snapshot = snapshot(run);
        Map<Long, DagRunNode> byNodeId = new HashMap<>();
        for (DagRunNode node : runNodeMapper.findByRunId(runId)) {
            byNodeId.put(node.getNodeId(), node);
        }
        List<DagViews.TimelineEntry> entries = new ArrayList<>();
        if (snapshot.nodes() != null) {
            for (DagSnapshot.SnapshotNode spec : snapshot.nodes()) {
                DagRunNode state = byNodeId.get(spec.nodeId());
                entries.add(new DagViews.TimelineEntry(
                        spec.nodeId(), spec.name(),
                        state == null ? DagNodeStatus.PENDING.name() : state.getStatus(),
                        state == null ? 0 : state.getAttempt(),
                        state == null ? null : state.getTaskId(),
                        spec.topoSeq(),
                        state == null ? null : state.getQueuedAt(),
                        state == null ? null : state.getStartedAt(),
                        state == null ? null : state.getFinishedAt(),
                        state == null ? null : state.getError(),
                        state == null ? null : state.getSkipReason()));
            }
        }
        entries.sort((left, right) -> {
            int byTopo = Integer.compare(left.topoSeq(), right.topoSeq());
            return byTopo != 0 ? byTopo : Long.compare(left.nodeId(), right.nodeId());
        });
        return new DagViews.TimelineView(run.getId(), run.getStatus(), run.getStartedAt(), run.getFinishedAt(),
                entries);
    }

    @Transactional
    public DagViews.RunView cancelRun(Long teamId, Long runId, DwmPrincipal principal) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireRun(teamId, runId);
        DagRun updated = coordinator.cancelRun(runId);
        auditService.record(teamId, "DAG_RUN_CANCEL_REQUESTED", "dag_run", String.valueOf(runId),
                "INFO", Map.of("actor", String.valueOf(principal.getUserId())));
        return toRunView(updated);
    }

    @Transactional
    public DagViews.RunView cancelNode(Long teamId, Long runId, Long nodeId, DwmPrincipal principal) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireRun(teamId, runId);
        DagRun updated = coordinator.cancelNode(runId, nodeId);
        auditService.record(teamId, "DAG_NODE_CANCEL_REQUESTED", "dag_run_node",
                runId + ":" + nodeId, "INFO", Map.of());
        return toRunView(updated);
    }

    @Transactional
    public DagViews.RunView retryNode(Long teamId, Long runId, Long nodeId, DwmPrincipal principal) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireRun(teamId, runId);
        DagRun updated = coordinator.retryNode(runId, nodeId);
        auditService.record(teamId, "DAG_NODE_RETRY_REQUESTED", "dag_run_node",
                runId + ":" + nodeId, "INFO", Map.of());
        return toRunView(updated);
    }

    @Transactional
    public DagViews.RunView skipNode(Long teamId, Long runId, Long nodeId, DwmPrincipal principal) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireRun(teamId, runId);
        DagRun updated = coordinator.skipNode(runId, nodeId);
        auditService.record(teamId, "DAG_NODE_SKIP_REQUESTED", "dag_run_node",
                runId + ":" + nodeId, "INFO", Map.of());
        return toRunView(updated);
    }

    /** 短路径接口用：先解析运行所属团队，再由服务方法执行 TeamAccessGuard。 */
    public Long resolveTeamIdByRun(Long runId) {
        DagRun run = runMapper.findById(runId);
        if (run == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "DAG 运行不存在");
        }
        return run.getTeamId();
    }

    private void insertRun(DagRun run, Long dagId) {
        try {
            runMapper.insert(run);
        } catch (DuplicateKeyException ex) {
            throw activeFromRace(dagId, ex);
        } catch (PersistenceException ex) {
            throw activeFromRace(dagId, ex);
        }
    }

    private RuntimeException activeFromRace(Long dagId, RuntimeException ex) {
        DagRun raced = findActive(dagId);
        if (raced != null) {
            return activeRunException(raced.getId());
        }
        return ex;
    }

    private void insertRunNodes(DagRun run, DagSnapshot snapshot, Set<Long> scope, boolean allPending) {
        Instant now = clockProvider.now();
        if (snapshot.nodes() == null) {
            return;
        }
        for (DagSnapshot.SnapshotNode spec : snapshot.nodes()) {
            DagRunNode node = new DagRunNode();
            node.setDagRunId(run.getId());
            node.setNodeId(spec.nodeId());
            node.setAttempt(0);
            node.setTopoSeq(spec.topoSeq());
            node.setPriority(spec.priority());
            node.setCreatedBy(run.getCreatedBy());
            boolean inScope = allPending || scope.contains(spec.nodeId());
            if (inScope) {
                node.setStatus(DagNodeStatus.PENDING.name());
            } else {
                node.setStatus(DagNodeStatus.SKIPPED.name());
                node.setSkipReason(DagRunPlanner.SKIP_NOT_IN_RERUN_SCOPE);
                node.setFinishedAt(now);
            }
            runNodeMapper.insert(node);
        }
    }

    private DagRun findActive(Long dagId) {
        List<DagRun> active = runMapper.findActiveByDag(dagId);
        return active.isEmpty() ? null : active.get(0);
    }

    private DwmException activeRunException(Long existingRunId) {
        return new DwmException(ErrorCode.DAG_RUN_ACTIVE, "DAG 已有活跃运行",
                Map.of("existingRunId", existingRunId));
    }

    private void scheduleAdvanceAfterCommit(Long runId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        coordinator.advanceRun(runId);
                    } catch (Exception ex) {
                        log.warn("DAG run {} dispatch after commit failed: {}", runId, ex.getMessage());
                    }
                }
            });
        } else {
            coordinator.advanceRun(runId);
        }
    }

    private DagSnapshot buildSnapshot(Dag dag, List<DagNode> nodes, List<DagEdge> edges) {
        Object layout = Map.of();
        Repository repository = repositoryMapper.findById(dag.getRepositoryId());
        if (repository != null && repository.getLayout() != null && !repository.getLayout().isBlank()) {
            try {
                layout = objectMapper.readValue(repository.getLayout(), Object.class);
            } catch (Exception ex) {
                layout = Map.of();
            }
        }
        List<DagSnapshot.SnapshotNode> snapshotNodes = new ArrayList<>();
        for (DagNode node : nodes) {
            Integer scriptVersion = node.getScriptVersion();
            if (scriptVersion == null && node.getScriptId() != null) {
                HqlScript script = scriptMapper.findById(node.getScriptId());
                if (script != null) {
                    scriptVersion = script.getCurrentVersion();
                }
            }
            snapshotNodes.add(new DagSnapshot.SnapshotNode(
                    node.getId(), node.getName(), node.getNodeType(), node.getScriptId(), scriptVersion,
                    node.getScriptVersionId(), node.getSqlText(), parseParams(node.getParams()),
                    node.getPriority(), node.getTopoSeq(), node.getOrderIndex(), node.getConnectionId()));
        }
        List<DagSnapshot.SnapshotEdge> snapshotEdges = new ArrayList<>();
        for (DagEdge edge : edges) {
            snapshotEdges.add(new DagSnapshot.SnapshotEdge(edge.getFromNodeId(), edge.getToNodeId()));
        }
        DagFailurePolicy policy = DagFailurePolicy.parse(dag.getFailurePolicy());
        return new DagSnapshot(dag.getId(), dag.getName(), dag.getVersion(), policy.name(),
                dag.getTimeoutSec(), dag.getMaxParallel(), layout, snapshotNodes, snapshotEdges);
    }

    private void validateRunGraph(Long teamId, Dag dag, List<DagNode> nodes, List<DagEdge> edges,
                                  List<Long> extra) {
        Map<Long, String> nameById = new HashMap<>();
        List<DagGraphValidator.NodeRef> nodeRefs = new ArrayList<>();
        for (DagNode node : nodes) {
            nameById.put(node.getId(), node.getName());
            nodeRefs.add(new DagGraphValidator.NodeRef(node.getId(), node.getName()));
        }
        List<DagGraphValidator.EdgeRef> edgeRefs = new ArrayList<>();
        for (DagEdge edge : edges) {
            edgeRefs.add(new DagGraphValidator.EdgeRef(edge.getFromNodeId(), edge.getToNodeId()));
        }
        try {
            DagGraphValidator.validate(nodeRefs, edgeRefs,
                    properties.getDag().getMaxNodes(), properties.getDag().getMaxDepth());
        } catch (DagGraphValidator.DagValidationException ex) {
            Map<String, Object> detail = new LinkedHashMap<>(ex.getDetail());
            if (!ex.getCyclePath().isEmpty()) {
                List<String> cycleNames = new ArrayList<>();
                for (Long id : ex.getCyclePath()) {
                    cycleNames.add(nameById.getOrDefault(id, String.valueOf(id)));
                }
                detail.put("cyclePath", cycleNames);
                throw new DwmException(ErrorCode.BAD_REQUEST,
                        "DAG 存在环: " + String.join(" -> ", cycleNames), detail);
            }
            throw new DwmException(ErrorCode.BAD_REQUEST, ex.getMessage(), detail);
        }
        Repository repository = repositoryMapper.findById(dag.getRepositoryId());
        Long defaultConnectionId = repository == null ? null : repository.getDefaultConnectionId();
        if (defaultConnectionId != null) {
            requireTeamConnection(teamId, defaultConnectionId);
        }
        for (DagNode node : nodes) {
            String nodeType = node.getNodeType() == null ? "HQL" : node.getNodeType();
            if (!"HQL".equalsIgnoreCase(nodeType)) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "不支持的节点类型: " + nodeType);
            }
            if (node.getScriptId() != null) {
                HqlScript script = scriptMapper.findById(node.getScriptId());
                if (script == null) {
                    throw new DwmException(ErrorCode.BAD_REQUEST, "节点引用的脚本不存在: " + node.getName());
                }
                Repository scriptRepository = repositoryMapper.findById(script.getRepositoryId());
                Project scriptProject = scriptRepository == null ? null
                        : projectMapper.findById(scriptRepository.getProjectId());
                if (scriptProject == null || !teamId.equals(scriptProject.getTeamId())) {
                    throw new DwmException(ErrorCode.BAD_REQUEST, "节点引用的脚本不属于当前团队");
                }
                int versionNo = node.getScriptVersion() == null ? script.getCurrentVersion() : node.getScriptVersion();
                HqlScriptVersion version = scriptVersionMapper.find(script.getId(), versionNo);
                if (version == null) {
                    throw new DwmException(ErrorCode.BAD_REQUEST, "节点引用的脚本版本不存在");
                }
            } else if (node.getSqlText() == null || node.getSqlText().isBlank()) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "节点必须提供 scriptId 或 sqlText");
            }
            if (node.getConnectionId() != null) {
                requireTeamConnection(teamId, node.getConnectionId());
            } else if (defaultConnectionId == null) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "节点未指定执行连接: " + node.getName());
            }
        }
    }

    private void requireTeamConnection(Long teamId, Long connectionId) {
        ClusterConnection connection = connectionMapper.findById(connectionId);
        if (connection == null || !teamId.equals(connection.getTeamId())) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "节点引用的连接不属于当前团队");
        }
    }

    private DagRun requireRun(Long teamId, Long runId) {
        DagRun run = runMapper.findById(runId);
        if (run == null || !teamId.equals(run.getTeamId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "DAG 运行不存在");
        }
        return run;
    }

    private DagSnapshot snapshot(DagRun run) {
        return DagSnapshot.parse(objectMapper, run.getGraphSnapshot());
    }

    private Map<String, Object> parseParams(String json) {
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

    private String toJson(Object value, String field) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new DwmException(ErrorCode.BAD_REQUEST, field + " 无法序列化");
        }
    }

    private DagViews.RunView toRunView(DagRun run) {
        String policy = null;
        try {
            policy = snapshot(run).policy().name();
        } catch (Exception ignored) {
            // 快照损坏时仍返回运行记录。
        }
        return new DagViews.RunView(run.getId(), run.getDagId(), run.getDagVersion(), run.getTeamId(),
                run.getRepositoryId(), run.getStatus(), policy, parseParams(run.getParams()),
                run.getTriggeredBy(), run.getRerunOf(), run.getRerunMode(), run.getStartedAt(),
                run.getFinishedAt(), run.getCreatedAt(), run.getUpdatedAt());
    }

    private List<DagViews.RunNodeView> toRunNodeViews(DagSnapshot snapshot, List<DagRunNode> runNodes) {
        Map<Long, String> nameByNode = new HashMap<>();
        if (snapshot.nodes() != null) {
            for (DagSnapshot.SnapshotNode node : snapshot.nodes()) {
                nameByNode.put(node.nodeId(), node.name());
            }
        }
        List<DagViews.RunNodeView> views = new ArrayList<>();
        for (DagRunNode node : runNodes) {
            views.add(new DagViews.RunNodeView(node.getNodeId(), nameByNode.get(node.getNodeId()),
                    node.getStatus(), node.getAttempt(), node.getTaskId(), node.getPriority(), node.getTopoSeq(),
                    node.getQueuedAt(), node.getStartedAt(), node.getFinishedAt(), node.getError(),
                    node.getSkipReason()));
        }
        return views;
    }

    private List<DagViews.GraphEdgeView> toGraphEdgeViews(DagSnapshot snapshot) {
        Map<Long, String> nameByNode = new HashMap<>();
        if (snapshot.nodes() != null) {
            for (DagSnapshot.SnapshotNode node : snapshot.nodes()) {
                nameByNode.put(node.nodeId(), node.name());
            }
        }
        List<DagViews.GraphEdgeView> views = new ArrayList<>();
        if (snapshot.edges() != null) {
            for (DagSnapshot.SnapshotEdge edge : snapshot.edges()) {
                views.add(new DagViews.GraphEdgeView(edge.fromNodeId(), edge.toNodeId(),
                        nameByNode.get(edge.fromNodeId()), nameByNode.get(edge.toNodeId())));
            }
        }
        return views;
    }

    private List<DagViews.EdgeView> toEdgeViews(DagSnapshot snapshot) {
        Map<Long, String> nameByNode = new HashMap<>();
        if (snapshot.nodes() != null) {
            for (DagSnapshot.SnapshotNode node : snapshot.nodes()) {
                nameByNode.put(node.nodeId(), node.name());
            }
        }
        List<DagViews.EdgeView> views = new ArrayList<>();
        if (snapshot.edges() != null) {
            int index = 0;
            for (DagSnapshot.SnapshotEdge edge : snapshot.edges()) {
                views.add(new DagViews.EdgeView((long) ++index, edge.fromNodeId(), edge.toNodeId(),
                        nameByNode.get(edge.fromNodeId()), nameByNode.get(edge.toNodeId())));
            }
        }
        return views;
    }
}
