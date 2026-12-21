package com.dwm.repository;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.project.ProjectMapper;
import com.dwm.security.AuditService;
import com.dwm.security.TeamAccessGuard;
import com.dwm.team.TeamRole;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
@Transactional(readOnly = true)
public class RepoTableMetaService {

    private final RepoTableMetaMapper mapper;
    private final RepositoryMapper repositoryMapper;
    private final ProjectMapper projectMapper;
    private final TeamAccessGuard accessGuard;
    private final AuditService auditService;

    public RepoTableMetaService(RepoTableMetaMapper mapper,
                                RepositoryMapper repositoryMapper,
                                ProjectMapper projectMapper,
                                TeamAccessGuard accessGuard,
                                AuditService auditService) {
        this.mapper = mapper;
        this.repositoryMapper = repositoryMapper;
        this.projectMapper = projectMapper;
        this.accessGuard = accessGuard;
        this.auditService = auditService;
    }

    @Transactional
    public RepoTableMeta save(Long teamId, Long projectId, Long repositoryId,
                              Long connectionId, String dbName, String tableName,
                              String columns, String ddl, String partitions) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireRepository(teamId, projectId, repositoryId);
        RepoTableMeta meta = new RepoTableMeta();
        meta.setRepositoryId(repositoryId);
        meta.setConnectionId(connectionId);
        meta.setDbName(dbName);
        meta.setTableName(tableName);
        meta.setColumns(columns == null ? "[]" : columns);
        meta.setDdl(ddl);
        meta.setPartitions(partitions == null ? "[]" : partitions);
        mapper.insert(meta);
        auditService.record(teamId, "TABLE_META_SAVED", "repo_table_meta",
                String.valueOf(meta.getId()), "INFO", Map.of("dbName", dbName, "tableName", tableName));
        return meta;
    }

    public List<RepoTableMeta> list(Long teamId, Long projectId, Long repositoryId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        requireRepository(teamId, projectId, repositoryId);
        return mapper.findByRepository(repositoryId);
    }

    @Transactional
    public RefreshResult refresh(Long teamId, Long projectId, Long repositoryId, Long metaId) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireRepository(teamId, projectId, repositoryId);
        RepoTableMeta meta = mapper.findById(metaId);
        if (meta == null || !repositoryId.equals(meta.getRepositoryId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "元数据不存在");
        }
        auditService.record(teamId, "TABLE_META_REFRESH_PLACEHOLDER", "repo_table_meta",
                String.valueOf(metaId), "INFO", Map.of());
        return new RefreshResult(false, "元数据刷新将在阶段7接入 Hive 后实现");
    }

    private void requireRepository(Long teamId, Long projectId, Long repositoryId) {
        if (projectMapper.findById(projectId) == null
                || !teamId.equals(projectMapper.findById(projectId).getTeamId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "项目不存在");
        }
        Repository repository = repositoryMapper.findActiveById(repositoryId);
        if (repository == null || !projectId.equals(repository.getProjectId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "代码库不存在");
        }
    }

    public record RefreshResult(boolean supported, String message) {
    }
}
