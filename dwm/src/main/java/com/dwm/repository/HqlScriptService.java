package com.dwm.repository;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.project.ProjectMapper;
import com.dwm.security.AuditService;
import com.dwm.security.TeamAccessGuard;
import com.dwm.team.TeamRole;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@Transactional(readOnly = true)
public class HqlScriptService {

    private final HqlScriptMapper scriptMapper;
    private final HqlScriptVersionMapper versionMapper;
    private final RepositoryMapper repositoryMapper;
    private final ProjectMapper projectMapper;
    private final TeamAccessGuard accessGuard;
    private final AuditService auditService;

    public HqlScriptService(HqlScriptMapper scriptMapper,
                            HqlScriptVersionMapper versionMapper,
                            RepositoryMapper repositoryMapper,
                            ProjectMapper projectMapper,
                            TeamAccessGuard accessGuard,
                            AuditService auditService) {
        this.scriptMapper = scriptMapper;
        this.versionMapper = versionMapper;
        this.repositoryMapper = repositoryMapper;
        this.projectMapper = projectMapper;
        this.accessGuard = accessGuard;
        this.auditService = auditService;
    }

    @Transactional
    public HqlScript create(Long teamId, Long projectId, Long repositoryId, DwmPrincipal principal,
                            String name, String description, String defaultDb,
                            Integer timeoutSec, Boolean enabled, String content) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireRepository(teamId, projectId, repositoryId);
        if (scriptMapper.countByRepositoryAndName(repositoryId, name) > 0) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "代码库内脚本名已存在");
        }
        HqlScript script = new HqlScript();
        script.setRepositoryId(repositoryId);
        script.setName(name);
        script.setDescription(description);
        script.setDefaultDb(defaultDb);
        script.setTimeoutSec(timeoutSec == null ? 600 : timeoutSec);
        script.setEnabled(enabled == null || enabled);
        script.setCurrentVersion(1);
        scriptMapper.insert(script);
        addVersion(script, content, principal.getUserId(), 1);

        auditService.record(teamId, "SCRIPT_CREATED", "hql_script",
                String.valueOf(script.getId()), "INFO", Map.of("name", name));
        return script;
    }

    public List<HqlScript> list(Long teamId, Long projectId, Long repositoryId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        requireRepository(teamId, projectId, repositoryId);
        return scriptMapper.findByRepository(repositoryId);
    }

    public HqlScript get(Long teamId, Long projectId, Long repositoryId, Long scriptId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        requireRepository(teamId, projectId, repositoryId);
        return requireScript(repositoryId, scriptId);
    }

    @Transactional
    public HqlScript update(Long teamId, Long projectId, Long repositoryId, Long scriptId,
                            String name, String description, String defaultDb,
                            Integer timeoutSec, Boolean enabled) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireRepository(teamId, projectId, repositoryId);
        HqlScript script = requireScript(repositoryId, scriptId);
        script.setName(name);
        script.setDescription(description);
        script.setDefaultDb(defaultDb);
        script.setTimeoutSec(timeoutSec == null ? script.getTimeoutSec() : timeoutSec);
        script.setEnabled(enabled == null ? script.isEnabled() : enabled);
        scriptMapper.update(script);
        auditService.record(teamId, "SCRIPT_UPDATED", "hql_script",
                String.valueOf(scriptId), "INFO", Map.of());
        return script;
    }

    @Transactional
    public HqlScriptVersion saveVersion(Long teamId, Long projectId, Long repositoryId,
                                        Long scriptId, DwmPrincipal principal, String content) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireRepository(teamId, projectId, repositoryId);
        HqlScript script = requireScript(repositoryId, scriptId);
        HqlScriptVersion version = addVersion(script, content, principal.getUserId(), script.getCurrentVersion() + 1);
        auditService.record(teamId, "SCRIPT_VERSION_SAVED", "hql_script",
                String.valueOf(scriptId), "INFO", Map.of("versionNo", version.getVersionNo()));
        return version;
    }

    public HqlScriptVersion getVersion(Long teamId, Long projectId, Long repositoryId,
                                       Long scriptId, int versionNo) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        requireRepository(teamId, projectId, repositoryId);
        requireScript(repositoryId, scriptId);
        HqlScriptVersion version = versionMapper.find(scriptId, versionNo);
        if (version == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "脚本版本不存在");
        }
        return version;
    }

    @Transactional
    public HqlScriptVersion rollback(Long teamId, Long projectId, Long repositoryId,
                                     Long scriptId, DwmPrincipal principal, int versionNo) {
        accessGuard.require(teamId, TeamRole.DEVELOPER);
        requireRepository(teamId, projectId, repositoryId);
        HqlScript script = requireScript(repositoryId, scriptId);
        HqlScriptVersion source = versionMapper.find(scriptId, versionNo);
        if (source == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "脚本版本不存在");
        }
        HqlScriptVersion rollback = addVersion(script, source.getContent(), principal.getUserId(),
                script.getCurrentVersion() + 1);
        auditService.record(teamId, "SCRIPT_ROLLBACK", "hql_script",
                String.valueOf(scriptId), "INFO", Map.of("fromVersion", versionNo,
                "newVersion", rollback.getVersionNo()));
        return rollback;
    }

    public ScriptDiff diff(Long teamId, Long projectId, Long repositoryId,
                           Long scriptId, int fromVersion, int toVersion) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        requireRepository(teamId, projectId, repositoryId);
        requireScript(repositoryId, scriptId);
        HqlScriptVersion from = requireVersion(scriptId, fromVersion);
        HqlScriptVersion to = requireVersion(scriptId, toVersion);
        String[] left = from.getContent() == null ? new String[0] : from.getContent().split("\\R", -1);
        String[] right = to.getContent() == null ? new String[0] : to.getContent().split("\\R", -1);
        int size = Math.max(left.length, right.length);
        List<ScriptDiffLine> lines = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            String leftLine = i < left.length ? left[i] : null;
            String rightLine = i < right.length ? right[i] : null;
            boolean changed = leftLine == null ? rightLine != null : !leftLine.equals(rightLine);
            lines.add(new ScriptDiffLine(i + 1, leftLine, rightLine, changed));
        }
        return new ScriptDiff(fromVersion, toVersion, lines);
    }

    private HqlScriptVersion addVersion(HqlScript script, String content, Long createdBy, int versionNo) {
        HqlScriptVersion version = new HqlScriptVersion();
        version.setScriptId(script.getId());
        version.setVersionNo(versionNo);
        version.setContent(content);
        version.setCreatedBy(createdBy);
        versionMapper.insert(version);
        script.setCurrentVersion(versionNo);
        scriptMapper.updateCurrentVersion(script.getId(), versionNo);
        return version;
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

    private HqlScript requireScript(Long repositoryId, Long scriptId) {
        HqlScript script = scriptMapper.findById(scriptId);
        if (script == null || !repositoryId.equals(script.getRepositoryId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "脚本不存在");
        }
        return script;
    }

    private HqlScriptVersion requireVersion(Long scriptId, int versionNo) {
        HqlScriptVersion version = versionMapper.find(scriptId, versionNo);
        if (version == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "脚本版本不存在");
        }
        return version;
    }

    public record ScriptDiffLine(int line, String from, String to, boolean changed) {
    }

    public record ScriptDiff(int fromVersion, int toVersion, List<ScriptDiffLine> lines) {
    }
}
