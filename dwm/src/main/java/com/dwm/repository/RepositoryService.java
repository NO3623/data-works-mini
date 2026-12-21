package com.dwm.repository;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.project.Project;
import com.dwm.project.ProjectMapper;
import com.dwm.security.AuditService;
import com.dwm.security.TeamAccessGuard;
import com.dwm.team.TeamRole;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@Transactional(readOnly = true)
public class RepositoryService {

    private static final int RESTORE_WINDOW_DAYS = 30;

    private final RepositoryMapper repositoryMapper;
    private final ProjectMapper projectMapper;
    private final HqlScriptMapper scriptMapper;
    private final HqlScriptVersionMapper scriptVersionMapper;
    private final RepoTableMetaMapper tableMetaMapper;
    private final DagCopyMapper dagCopyMapper;
    private final TeamAccessGuard accessGuard;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public RepositoryService(RepositoryMapper repositoryMapper,
                             ProjectMapper projectMapper,
                             HqlScriptMapper scriptMapper,
                             HqlScriptVersionMapper scriptVersionMapper,
                             RepoTableMetaMapper tableMetaMapper,
                             DagCopyMapper dagCopyMapper,
                             TeamAccessGuard accessGuard,
                             AuditService auditService,
                             ObjectMapper objectMapper) {
        this.repositoryMapper = repositoryMapper;
        this.projectMapper = projectMapper;
        this.scriptMapper = scriptMapper;
        this.scriptVersionMapper = scriptVersionMapper;
        this.tableMetaMapper = tableMetaMapper;
        this.dagCopyMapper = dagCopyMapper;
        this.accessGuard = accessGuard;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public Repository create(Long teamId, Long projectId, DwmPrincipal principal,
                             String name, String description, Long defaultConnectionId,
                             Map<String, Object> layout) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireProject(teamId, projectId);
        if (repositoryMapper.countByProjectAndName(projectId, name) > 0) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "项目内代码库名已存在");
        }
        Repository repository = new Repository();
        repository.setProjectId(projectId);
        repository.setName(name);
        repository.setDescription(description);
        repository.setDefaultConnectionId(defaultConnectionId);
        repository.setLayout(toJson(layout));
        repositoryMapper.insert(repository);
        auditService.record(teamId, "REPOSITORY_CREATED", "repository",
                String.valueOf(repository.getId()), "INFO", Map.of("name", name));
        return repository;
    }

    public List<Repository> list(Long teamId, Long projectId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        requireProject(teamId, projectId);
        return repositoryMapper.findByProject(projectId);
    }

    public Repository get(Long teamId, Long projectId, Long repositoryId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        requireProject(teamId, projectId);
        return requireRepository(projectId, repositoryId);
    }

    @Transactional
    public Repository update(Long teamId, Long projectId, Long repositoryId,
                             String name, String description, Long defaultConnectionId,
                             Map<String, Object> layout) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireProject(teamId, projectId);
        Repository repository = requireRepository(projectId, repositoryId);
        repository.setName(name);
        repository.setDescription(description);
        repository.setDefaultConnectionId(defaultConnectionId);
        repository.setLayout(toJson(layout));
        repositoryMapper.update(repository);
        auditService.record(teamId, "REPOSITORY_UPDATED", "repository",
                String.valueOf(repositoryId), "INFO", Map.of());
        return repository;
    }

    @Transactional
    public void delete(Long teamId, Long projectId, Long repositoryId) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireProject(teamId, projectId);
        requireRepository(projectId, repositoryId);
        Map<String, Integer> counts = counts(repositoryId);
        if (counts.values().stream().anyMatch(count -> count > 0)) {
            throw new DwmException(ErrorCode.REPOSITORY_NOT_EMPTY, "代码库非空，不能删除", counts);
        }
        repositoryMapper.softDelete(repositoryId);
        auditService.record(teamId, "REPOSITORY_SOFT_DELETED", "repository",
                String.valueOf(repositoryId), "INFO", Map.of());
    }

    @Transactional
    public void forceDelete(Long teamId, Long projectId, Long repositoryId) {
        accessGuard.require(teamId, TeamRole.ADMIN);
        requireProject(teamId, projectId);
        requireRepository(projectId, repositoryId);
        repositoryMapper.hardDelete(repositoryId);
        auditService.record(teamId, "REPOSITORY_FORCE_DELETED", "repository",
                String.valueOf(repositoryId), "WARN", Map.of());
    }

    @Transactional
    public void restore(Long teamId, Long projectId, Long repositoryId) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireProject(teamId, projectId);
        Repository repository = repositoryMapper.findById(repositoryId);
        if (repository == null || !projectId.equals(repository.getProjectId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "代码库不存在");
        }
        if (repository.getDeletedAt() == null) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "代码库未删除，无需恢复");
        }
        if (repository.getDeletedAt().isBefore(LocalDateTime.now().minusDays(RESTORE_WINDOW_DAYS))) {
            throw new DwmException(ErrorCode.REPOSITORY_DELETED, "代码库已超过 30 天恢复期");
        }
        repositoryMapper.restore(repositoryId);
        auditService.record(teamId, "REPOSITORY_RESTORED", "repository",
                String.valueOf(repositoryId), "INFO", Map.of());
    }

    @Transactional
    public Repository copy(Long teamId, Long sourceId, DwmPrincipal principal,
                           Long targetProjectId, String requestedName) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        Repository source = repositoryMapper.findActiveById(sourceId);
        if (source == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "代码库不存在");
        }
        Project sourceProject = requireProject(teamId, source.getProjectId());
        Project targetProject = projectMapper.findById(targetProjectId);
        if (targetProject == null || !teamId.equals(targetProject.getTeamId())) {
            throw new DwmException(ErrorCode.CROSS_TEAM_COPY_DENIED,
                    "代码库只能复制到同团队项目");
        }
        String name = requestedName == null || requestedName.isBlank()
                ? uniqueName(targetProjectId, source.getName() + "-copy")
                : requestedName;
        if (repositoryMapper.countByProjectAndName(targetProjectId, name) > 0) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "目标项目内代码库名已存在");
        }

        Repository copy = new Repository();
        copy.setProjectId(targetProjectId);
        copy.setName(name);
        copy.setDescription(source.getDescription());
        copy.setDefaultConnectionId(null);
        copy.setLayout(source.getLayout());
        repositoryMapper.insert(copy);

        Map<Long, Long> scriptIdMap = copyScripts(source.getId(), copy.getId(), principal.getUserId());
        copyTableMeta(source.getId(), copy.getId());
        copyDags(source.getId(), copy.getId(), teamId, scriptIdMap);

        auditService.record(teamId, "REPOSITORY_COPIED", "repository",
                String.valueOf(copy.getId()), "INFO", Map.of(
                "sourceRepositoryId", source.getId(),
                "targetProjectId", targetProjectId,
                "sourceTeamId", sourceProject.getTeamId()));
        return copy;
    }

    private Map<Long, Long> copyScripts(Long sourceRepoId, Long targetRepoId, Long createdBy) {
        Map<Long, Long> idMap = new HashMap<>();
        for (HqlScript source : scriptMapper.findByRepository(sourceRepoId)) {
            HqlScriptVersion current = scriptVersionMapper.find(source.getId(), source.getCurrentVersion());
            HqlScript target = new HqlScript();
            target.setRepositoryId(targetRepoId);
            target.setName(source.getName());
            target.setDescription(source.getDescription());
            target.setDefaultDb(source.getDefaultDb());
            target.setTimeoutSec(source.getTimeoutSec());
            target.setCurrentVersion(1);
            target.setEnabled(source.isEnabled());
            scriptMapper.insert(target);

            HqlScriptVersion version = new HqlScriptVersion();
            version.setScriptId(target.getId());
            version.setVersionNo(1);
            version.setContent(current == null ? null : current.getContent());
            version.setCreatedBy(createdBy);
            scriptVersionMapper.insert(version);
            idMap.put(source.getId(), target.getId());
        }
        return idMap;
    }

    private void copyTableMeta(Long sourceRepoId, Long targetRepoId) {
        for (RepoTableMeta meta : tableMetaMapper.findByRepository(sourceRepoId)) {
            RepoTableMeta copy = new RepoTableMeta();
            copy.setRepositoryId(targetRepoId);
            copy.setConnectionId(meta.getConnectionId());
            copy.setDbName(meta.getDbName());
            copy.setTableName(meta.getTableName());
            copy.setColumns(meta.getColumns());
            copy.setDdl(meta.getDdl());
            copy.setPartitions(meta.getPartitions());
            tableMetaMapper.insert(copy);
        }
    }

    private void copyDags(Long sourceRepoId, Long targetRepoId, Long teamId, Map<Long, Long> scriptIdMap) {
        for (Map<String, Object> source : dagCopyMapper.findByRepository(sourceRepoId)) {
            long oldDagId = longValue(source.get("id"));
            GeneratedKey dagKey = new GeneratedKey();
            dagCopyMapper.insertDag(targetRepoId, teamId, stringValue(source.get("name")),
                    intValue(source.get("version")), boolValue(source.get("enabled")),
                    stringValue(source.get("failure_policy")), integerValue(source.get("timeout_sec")),
                    intValue(source.get("max_parallel")), dagKey);
            long newDagId = dagKey.getId();

            Map<Long, Long> nodeIdMap = new HashMap<>();
            for (Map<String, Object> node : dagCopyMapper.findNodes(oldDagId)) {
                long oldNodeId = longValue(node.get("id"));
                Long oldScriptId = nullableLong(node.get("script_id"));
                Long newScriptId = oldScriptId == null ? null : scriptIdMap.get(oldScriptId);
                GeneratedKey nodeKey = new GeneratedKey();
                dagCopyMapper.insertNode(newDagId, stringValue(node.get("name")),
                        stringValue(node.get("node_type")), newScriptId,
                        stringValue(node.get("sql_text")), stringValueOr(node.get("params"), "{}"),
                        intValue(node.get("priority")), intValue(node.get("topo_seq")),
                        intValue(node.get("order_index")), nodeKey);
                nodeIdMap.put(oldNodeId, nodeKey.getId());
            }
            for (Map<String, Object> edge : dagCopyMapper.findEdges(oldDagId)) {
                Long from = nodeIdMap.get(longValue(edge.get("from_node_id")));
                Long to = nodeIdMap.get(longValue(edge.get("to_node_id")));
                if (from != null && to != null) {
                    dagCopyMapper.insertEdge(newDagId, from, to);
                }
            }
        }
    }

    private Map<String, Integer> counts(Long repositoryId) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("scripts", repositoryMapper.countScripts(repositoryId));
        counts.put("samples", repositoryMapper.countSamples(repositoryId));
        counts.put("dags", repositoryMapper.countDags(repositoryId));
        return counts;
    }

    private String uniqueName(Long projectId, String base) {
        String candidate = base;
        int suffix = 2;
        while (repositoryMapper.countByProjectAndName(projectId, candidate) > 0) {
            candidate = base + "-" + suffix++;
        }
        return candidate;
    }

    private Project requireProject(Long teamId, Long projectId) {
        Project project = projectMapper.findById(projectId);
        if (project == null || !teamId.equals(project.getTeamId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "项目不存在");
        }
        return project;
    }

    private Repository requireRepository(Long projectId, Long repositoryId) {
        Repository repository = repositoryMapper.findActiveById(repositoryId);
        if (repository == null || !projectId.equals(repository.getProjectId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "代码库不存在");
        }
        return repository;
    }

    private String toJson(Map<String, Object> value) {
        if (value == null || value.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "layout 无法序列化");
        }
    }

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String stringValueOr(Object value, String fallback) {
        String result = stringValue(value);
        return result == null || result.isBlank() ? fallback : result;
    }

    private static int intValue(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static Integer integerValue(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    private static long longValue(Object value) {
        return value instanceof Number number ? number.longValue() : Long.parseLong(String.valueOf(value));
    }

    private static Long nullableLong(Object value) {
        return value == null ? null : longValue(value);
    }

    private static boolean boolValue(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        return value instanceof Number number && number.intValue() != 0;
    }
}
