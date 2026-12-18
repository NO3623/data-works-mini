package com.dwm.dag;

import com.dwm.auth.DwmPrincipal;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** DAG 定义管理：保存校验（节点数/深度/环/重复边/同团队引用）、启停、软删除。 */
@Service
@Transactional(readOnly = true)
public class DagDefinitionService {

    private final DagMapper dagMapper;
    private final DagNodeMapper dagNodeMapper;
    private final DagEdgeMapper dagEdgeMapper;
    private final DagRunMapper dagRunMapper;
    private final RepositoryMapper repositoryMapper;
    private final ProjectMapper projectMapper;
    private final HqlScriptMapper scriptMapper;
    private final HqlScriptVersionMapper scriptVersionMapper;
    private final ClusterConnectionMapper connectionMapper;
    private final TeamAccessGuard accessGuard;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final DwmProperties properties;

    public DagDefinitionService(DagMapper dagMapper,
                                DagNodeMapper dagNodeMapper,
                                DagEdgeMapper dagEdgeMapper,
                                DagRunMapper dagRunMapper,
                                RepositoryMapper repositoryMapper,
                                ProjectMapper projectMapper,
                                HqlScriptMapper scriptMapper,
                                HqlScriptVersionMapper scriptVersionMapper,
                                ClusterConnectionMapper connectionMapper,
                                TeamAccessGuard accessGuard,
                                AuditService auditService,
                                ObjectMapper objectMapper,
                                DwmProperties properties) {
        this.dagMapper = dagMapper;
        this.dagNodeMapper = dagNodeMapper;
        this.dagEdgeMapper = dagEdgeMapper;
        this.dagRunMapper = dagRunMapper;
        this.repositoryMapper = repositoryMapper;
        this.projectMapper = projectMapper;
        this.scriptMapper = scriptMapper;
        this.scriptVersionMapper = scriptVersionMapper;
        this.connectionMapper = connectionMapper;
        this.accessGuard = accessGuard;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    @Transactional
    public DagViews.DagView create(Long teamId, Long projectId, Long repositoryId,
                                   DwmPrincipal principal, DagRequests.SaveDagRequest request) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        Repository repository = requireRepository(teamId, projectId, repositoryId);
        DagFailurePolicy policy = parsePolicy(request.failurePolicy());
        int maxParallel = validateMaxParallel(request.maxParallel());
        Integer timeoutSec = validateTimeout(request.timeoutSec());
        if (dagMapper.findActiveByTeamAndName(teamId, request.name().trim()) != null) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "DAG 名称已存在");
        }
        PreparedGraph graph = prepareGraph(teamId, request);

        Dag dag = new Dag();
        dag.setRepositoryId(repository.getId());
        dag.setTeamId(teamId);
        dag.setName(request.name().trim());
        dag.setVersion(1);
        dag.setEnabled(request.enabled() == null || request.enabled());
        dag.setFailurePolicy(policy.name());
        dag.setTimeoutSec(timeoutSec);
        dag.setMaxParallel(maxParallel);
        dag.setCreatedBy(principal.getUserId());
        dag.setUpdatedBy(principal.getUserId());
        dagMapper.insert(dag);
        saveGraph(dag.getId(), graph);

        auditService.record(teamId, "DAG_CREATED", "dag", String.valueOf(dag.getId()), "INFO",
                Map.of("name", dag.getName(), "nodeCount", graph.nodes().size()));
        return view(dag);
    }

    @Transactional
    public DagViews.DagView update(Long teamId, Long projectId, Long repositoryId, Long dagId,
                                   DwmPrincipal principal, DagRequests.SaveDagRequest request) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        Repository repository = requireRepository(teamId, projectId, repositoryId);
        Dag dag = requireDag(teamId, repository.getId(), dagId);
        DagFailurePolicy policy = parsePolicy(request.failurePolicy());
        int maxParallel = validateMaxParallel(request.maxParallel());
        Integer timeoutSec = validateTimeout(request.timeoutSec());
        Dag sameName = dagMapper.findActiveByTeamAndName(teamId, request.name().trim());
        if (sameName != null && !sameName.getId().equals(dag.getId())) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "DAG 名称已存在");
        }
        PreparedGraph graph = prepareGraph(teamId, request);

        dag.setName(request.name().trim());
        dag.setEnabled(request.enabled() == null ? dag.isEnabled() : request.enabled());
        dag.setFailurePolicy(policy.name());
        dag.setTimeoutSec(timeoutSec);
        dag.setMaxParallel(maxParallel);
        dag.setVersion(dag.getVersion() + 1);
        dag.setUpdatedBy(principal.getUserId());
        dagMapper.update(dag);
        saveGraph(dag.getId(), graph);

        auditService.record(teamId, "DAG_UPDATED", "dag", String.valueOf(dag.getId()), "INFO",
                Map.of("version", dag.getVersion(), "nodeCount", graph.nodes().size()));
        return view(dag);
    }

    @Transactional
    public DagViews.DagView patch(Long teamId, Long projectId, Long repositoryId, Long dagId,
                                  DwmPrincipal principal, DagRequests.PatchDagRequest request) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        Repository repository = requireRepository(teamId, projectId, repositoryId);
        Dag dag = requireDag(teamId, repository.getId(), dagId);
        boolean metadataChanged = false;
        if (request.name() != null && !request.name().isBlank() && !request.name().trim().equals(dag.getName())) {
            Dag sameName = dagMapper.findActiveByTeamAndName(teamId, request.name().trim());
            if (sameName != null && !sameName.getId().equals(dag.getId())) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "DAG 名称已存在");
            }
            dag.setName(request.name().trim());
            metadataChanged = true;
        }
        if (request.enabled() != null) {
            dag.setEnabled(request.enabled());
        }
        if (request.failurePolicy() != null) {
            DagFailurePolicy policy = parsePolicy(request.failurePolicy());
            if (!policy.name().equals(dag.getFailurePolicy())) {
                dag.setFailurePolicy(policy.name());
                metadataChanged = true;
            }
        }
        if (request.timeoutSec() != null) {
            Integer timeoutSec = validateTimeout(request.timeoutSec());
            if (!java.util.Objects.equals(timeoutSec, dag.getTimeoutSec())) {
                dag.setTimeoutSec(timeoutSec);
                metadataChanged = true;
            }
        }
        if (request.maxParallel() != null) {
            int maxParallel = validateMaxParallel(request.maxParallel());
            if (maxParallel != dag.getMaxParallel()) {
                dag.setMaxParallel(maxParallel);
                metadataChanged = true;
            }
        }
        if (metadataChanged) {
            dag.setVersion(dag.getVersion() + 1);
        }
        dag.setUpdatedBy(principal.getUserId());
        dagMapper.update(dag);
        auditService.record(teamId, "DAG_UPDATED", "dag", String.valueOf(dag.getId()), "INFO",
                Map.of("enabled", dag.isEnabled(), "failurePolicy", dag.getFailurePolicy()));
        return view(dag);
    }

    public List<DagViews.DagView> list(Long teamId, Long projectId, Long repositoryId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        Repository repository = requireRepository(teamId, projectId, repositoryId);
        return dagMapper.findByRepository(repository.getId()).stream().map(this::view).toList();
    }

    public DagViews.DagView get(Long teamId, Long projectId, Long repositoryId, Long dagId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        Repository repository = requireRepository(teamId, projectId, repositoryId);
        return view(requireDag(teamId, repository.getId(), dagId));
    }

    @Transactional
    public void delete(Long teamId, Long projectId, Long repositoryId, Long dagId, DwmPrincipal principal) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        Repository repository = requireRepository(teamId, projectId, repositoryId);
        Dag dag = requireDag(teamId, repository.getId(), dagId);
        boolean soft = dagRunMapper.countByDag(dagId) > 0;
        if (soft) {
            dagMapper.softDelete(dagId);
        } else {
            dagEdgeMapper.deleteByDagId(dagId);
            dagNodeMapper.deleteByDagId(dagId);
            dagMapper.hardDelete(dagId);
        }
        auditService.record(teamId, "DAG_DELETED", "dag", String.valueOf(dagId), "INFO",
                Map.of("soft", soft, "name", dag.getName()));
    }

    Dag requireDag(Long teamId, Long repositoryId, Long dagId) {
        Dag dag = dagMapper.findActiveById(dagId);
        if (dag == null || !teamId.equals(dag.getTeamId())
                || (repositoryId != null && !repositoryId.equals(dag.getRepositoryId()))) {
            throw new DwmException(ErrorCode.NOT_FOUND, "DAG 不存在");
        }
        return dag;
    }

    Repository requireRepository(Long teamId, Long projectId, Long repositoryId) {
        Repository repository = repositoryMapper.findActiveById(repositoryId);
        if (repository == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "代码库不存在");
        }
        Project project = projectMapper.findById(repository.getProjectId());
        if (project == null || !teamId.equals(project.getTeamId())
                || (projectId != null && !projectId.equals(project.getId()))) {
            throw new DwmException(ErrorCode.NOT_FOUND, "代码库不存在");
        }
        return repository;
    }

    /** 供运行触发使用：按 DAG 反查所属团队并加载节点与边。 */
    DagViews.DagView requireTeamDagView(Long teamId, Long dagId) {
        Dag dag = dagMapper.findActiveById(dagId);
        if (dag == null || !teamId.equals(dag.getTeamId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "DAG 不存在");
        }
        return view(dag);
    }

    private PreparedGraph prepareGraph(Long teamId, DagRequests.SaveDagRequest request) {
        List<DagRequests.NodeRequest> nodeRequests = request.nodes() == null ? List.of() : request.nodes();
        Map<String, Long> tempIdByName = new LinkedHashMap<>();
        List<DagGraphValidator.NodeRef> nodeRefs = new ArrayList<>();
        int index = 0;
        for (DagRequests.NodeRequest node : nodeRequests) {
            if (node.name() == null || node.name().isBlank()) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "节点名称不能为空");
            }
            if (tempIdByName.containsKey(node.name())) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "节点名称重复: " + node.name());
            }
            Long tempId = (long) -(index + 1);
            tempIdByName.put(node.name(), tempId);
            nodeRefs.add(new DagGraphValidator.NodeRef(tempId, node.name()));
            index++;
        }
        List<DagGraphValidator.EdgeRef> edgeRefs = new ArrayList<>();
        List<DagRequests.EdgeRequest> edgeRequests = request.edges() == null ? List.of() : request.edges();
        for (DagRequests.EdgeRequest edge : edgeRequests) {
            Long from = tempIdByName.get(edge.from());
            Long to = tempIdByName.get(edge.to());
            if (from == null || to == null) {
                throw new DwmException(ErrorCode.BAD_REQUEST,
                        "边引用了不存在的节点: " + edge.from() + " -> " + edge.to());
            }
            edgeRefs.add(new DagGraphValidator.EdgeRef(from, to));
        }
        DagGraphValidator.Result result;
        try {
            result = DagGraphValidator.validate(nodeRefs, edgeRefs,
                    properties.getDag().getMaxNodes(), properties.getDag().getMaxDepth());
        } catch (DagGraphValidator.DagValidationException ex) {
            throw toDwmException(ex, tempIdByName);
        }

        List<ValidatedNode> validatedNodes = new ArrayList<>();
        for (DagRequests.NodeRequest node : nodeRequests) {
            ValidatedNode validated = validateNode(teamId, node, tempIdByName.get(node.name()),
                    result.topoSeq().get(tempIdByName.get(node.name())));
            validatedNodes.add(validated);
        }
        List<ValidatedEdge> validatedEdges = new ArrayList<>();
        for (DagRequests.EdgeRequest edge : edgeRequests) {
            validatedEdges.add(new ValidatedEdge(edge.from(), edge.to()));
        }
        Map<Long, String> tempNames = new LinkedHashMap<>();
        for (DagGraphValidator.NodeRef ref : nodeRefs) {
            tempNames.put(ref.id(), ref.name());
        }
        return new PreparedGraph(validatedNodes, validatedEdges, tempNames);
    }

    private ValidatedNode validateNode(Long teamId, DagRequests.NodeRequest node, Long tempId, int topoSeq) {
        String nodeType = node.nodeType() == null || node.nodeType().isBlank() ? "HQL" : node.nodeType().trim();
        if (!"HQL".equalsIgnoreCase(nodeType)) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "不支持的节点类型: " + nodeType);
        }
        if (node.scriptId() != null) {
            HqlScript script = scriptMapper.findById(node.scriptId());
            if (script == null) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "节点引用的脚本不存在");
            }
            Repository scriptRepository = repositoryMapper.findById(script.getRepositoryId());
            Project scriptProject = scriptRepository == null ? null : projectMapper.findById(scriptRepository.getProjectId());
            if (scriptProject == null || !teamId.equals(scriptProject.getTeamId())) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "节点引用的脚本不属于当前团队");
            }
            if (node.scriptVersion() != null) {
                HqlScriptVersion version = scriptVersionMapper.find(script.getId(), node.scriptVersion());
                if (version == null) {
                    throw new DwmException(ErrorCode.BAD_REQUEST, "节点引用的脚本版本不存在");
                }
            }
            if (node.sqlText() != null && !node.sqlText().isBlank()) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "节点不能同时提供 scriptId 与 sqlText");
            }
        } else if (node.sqlText() == null || node.sqlText().isBlank()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "节点必须提供 scriptId 或 sqlText");
        }
        if (node.connectionId() != null) {
            ClusterConnection connection = connectionMapper.findById(node.connectionId());
            if (connection == null || !teamId.equals(connection.getTeamId())) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "节点引用的连接不属于当前团队");
            }
        }
        String paramsJson;
        try {
            paramsJson = node.params() == null || node.params().isEmpty()
                    ? "{}" : objectMapper.writeValueAsString(node.params());
        } catch (Exception ex) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "节点参数无法序列化");
        }
        return new ValidatedNode(tempId, node.name().trim(), nodeType.toUpperCase(java.util.Locale.ROOT),
                node.scriptId(), node.scriptVersion(), node.sqlText(), paramsJson,
                node.priority() == null ? 0 : node.priority(), topoSeq, node.connectionId());
    }

    private void saveGraph(Long dagId, PreparedGraph graph) {
        dagEdgeMapper.deleteByDagId(dagId);
        dagNodeMapper.deleteByDagId(dagId);
        Map<Long, Long> realIdByTemp = new HashMap<>();
        int orderIndex = 0;
        for (ValidatedNode node : graph.nodes()) {
            DagNode entity = new DagNode();
            entity.setDagId(dagId);
            entity.setName(node.name());
            entity.setNodeType(node.nodeType());
            entity.setScriptId(node.scriptId());
            entity.setScriptVersion(node.scriptVersion());
            entity.setSqlText(node.sqlText());
            entity.setParams(node.paramsJson());
            entity.setPriority(node.priority());
            entity.setTopoSeq(node.topoSeq());
            entity.setOrderIndex(orderIndex++);
            entity.setConnectionId(node.connectionId());
            dagNodeMapper.insert(entity);
            realIdByTemp.put(node.tempId(), entity.getId());
        }
        Map<String, Long> realIdByName = new HashMap<>();
        for (ValidatedNode node : graph.nodes()) {
            realIdByName.put(node.name(), realIdByTemp.get(node.tempId()));
        }
        for (ValidatedEdge edge : graph.edges()) {
            Long from = realIdByName.get(edge.from());
            Long to = realIdByName.get(edge.to());
            if (from == null || to == null) {
                throw new DwmException(ErrorCode.BAD_REQUEST, "边引用了不存在的节点");
            }
            DagEdge entity = new DagEdge();
            entity.setDagId(dagId);
            entity.setFromNodeId(from);
            entity.setToNodeId(to);
            dagEdgeMapper.insert(entity);
        }
    }

    private DwmException toDwmException(DagGraphValidator.DagValidationException ex,
                                        Map<String, Long> tempIdByName) {
        Map<String, Object> detail = new LinkedHashMap<>(ex.getDetail());
        if (!ex.getCyclePath().isEmpty()) {
            Map<Long, String> nameById = new HashMap<>();
            tempIdByName.forEach((name, id) -> nameById.put(id, name));
            List<String> names = new ArrayList<>();
            for (Long id : ex.getCyclePath()) {
                names.add(nameById.getOrDefault(id, String.valueOf(id)));
            }
            detail.put("reason", ex.getReason());
            detail.put("cyclePath", names);
            return new DwmException(ErrorCode.BAD_REQUEST,
                    "DAG 存在环: " + String.join(" -> ", names), detail);
        }
        if (ex.getReason() != null) {
            detail.put("reason", ex.getReason());
        }
        return new DwmException(ErrorCode.BAD_REQUEST, ex.getMessage(), detail);
    }

    private DagFailurePolicy parsePolicy(String value) {
        try {
            return DagFailurePolicy.parse(value);
        } catch (IllegalArgumentException ex) {
            throw new DwmException(ErrorCode.BAD_REQUEST, ex.getMessage());
        }
    }

    private int validateMaxParallel(Integer value) {
        if (value == null) {
            return 1;
        }
        if (value < 1) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "maxParallel 必须为正数");
        }
        return value;
    }

    private Integer validateTimeout(Integer value) {
        if (value == null) {
            return null;
        }
        if (value <= 0) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "timeoutSec 必须为正数");
        }
        return value;
    }

    DagViews.DagView view(Dag dag) {
        return toView(dag, dagNodeMapper.findByDagId(dag.getId()), dagEdgeMapper.findByDagId(dag.getId()));
    }

    private DagViews.DagView toView(Dag dag, List<DagNode> nodes, List<DagEdge> edges) {
        Map<Long, String> nameById = new HashMap<>();
        List<DagViews.NodeView> nodeViews = new ArrayList<>();
        for (DagNode node : nodes) {
            nameById.put(node.getId(), node.getName());
            nodeViews.add(new DagViews.NodeView(
                    node.getId(), node.getName(), node.getNodeType(), node.getScriptId(), node.getScriptVersion(),
                    node.getSqlText(), parseParams(node.getParams()), node.getPriority(), node.getTopoSeq(),
                    node.getOrderIndex(), node.getConnectionId()));
        }
        List<DagViews.EdgeView> edgeViews = new ArrayList<>();
        for (DagEdge edge : edges) {
            edgeViews.add(new DagViews.EdgeView(edge.getId(), edge.getFromNodeId(), edge.getToNodeId(),
                    nameById.get(edge.getFromNodeId()), nameById.get(edge.getToNodeId())));
        }
        return new DagViews.DagView(dag.getId(), dag.getTeamId(), dag.getRepositoryId(), dag.getName(),
                dag.getVersion(), dag.isEnabled(), DagFailurePolicy.parse(dag.getFailurePolicy()).name(),
                dag.getTimeoutSec(), dag.getMaxParallel(), dag.getDeletedAt(), dag.getCreatedAt(),
                dag.getUpdatedAt(), nodeViews, edgeViews);
    }

    Map<String, Object> parseParams(String json) {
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

    private record ValidatedNode(Long tempId, String name, String nodeType, Long scriptId, Integer scriptVersion,
                                 String sqlText, String paramsJson, int priority, int topoSeq, Long connectionId) {
    }

    private record ValidatedEdge(String from, String to) {
    }

    private record PreparedGraph(List<ValidatedNode> nodes, List<ValidatedEdge> edges,
                                 Map<Long, String> tempNames) {
    }
}
