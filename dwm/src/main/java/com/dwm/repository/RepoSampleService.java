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
public class RepoSampleService {

    private final RepoSampleMapper mapper;
    private final RepositoryMapper repositoryMapper;
    private final ProjectMapper projectMapper;
    private final TeamAccessGuard accessGuard;
    private final AuditService auditService;

    public RepoSampleService(RepoSampleMapper mapper,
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
    public RepoSample save(Long teamId, Long projectId, Long repositoryId,
                           Long connectionId, String dbName, String tableName,
                           String sample, long rowCount, boolean truncated) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireRepository(teamId, projectId, repositoryId);
        RepoSample entity = new RepoSample();
        entity.setRepositoryId(repositoryId);
        entity.setConnectionId(connectionId);
        entity.setDbName(dbName);
        entity.setTableName(tableName);
        entity.setSample(sample == null ? "[]" : sample);
        entity.setRowCount(rowCount);
        entity.setTruncated(truncated);
        mapper.insert(entity);
        auditService.record(teamId, "SAMPLE_SAVED", "repo_sample",
                String.valueOf(entity.getId()), "INFO", Map.of("dbName", dbName, "tableName", tableName));
        return entity;
    }

    public List<RepoSample> list(Long teamId, Long projectId, Long repositoryId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        requireRepository(teamId, projectId, repositoryId);
        return mapper.findByRepository(repositoryId);
    }

    @Transactional
    public RepoTableMetaService.RefreshResult refresh(Long teamId, Long projectId,
                                                      Long repositoryId, Long sampleId) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireRepository(teamId, projectId, repositoryId);
        RepoSample sample = mapper.findById(sampleId);
        if (sample == null || !repositoryId.equals(sample.getRepositoryId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "样例不存在");
        }
        auditService.record(teamId, "SAMPLE_REFRESH_PLACEHOLDER", "repo_sample",
                String.valueOf(sampleId), "INFO", Map.of());
        return new RepoTableMetaService.RefreshResult(false, "样例刷新将在阶段7接入 Hive 后实现");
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
}
