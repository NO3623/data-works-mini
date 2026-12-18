package com.dwm.execution;

import com.dwm.auth.DwmPrincipal;
import com.dwm.connection.ClusterConnection;
import com.dwm.connection.ClusterConnectionMapper;
import com.dwm.connection.ConnectionCryptoService;
import com.dwm.project.Project;
import com.dwm.project.ProjectMapper;
import com.dwm.repository.HqlScript;
import com.dwm.repository.HqlScriptMapper;
import com.dwm.repository.HqlScriptVersion;
import com.dwm.repository.HqlScriptVersionMapper;
import com.dwm.repository.Repository;
import com.dwm.repository.RepositoryMapper;
import com.dwm.team.Team;
import com.dwm.team.TeamMapper;
import com.dwm.team.TeamMember;
import com.dwm.team.TeamMemberMapper;
import com.dwm.team.TeamRole;
import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.UUID;

final class ExecutionTestSupport {

    private ExecutionTestSupport() {
    }

    static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    static SysUser user(SysUserMapper mapper, PasswordEncoder encoder, String username, String globalRole) {
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPasswordHash(encoder.encode("Pass@123"));
        user.setDisplayName(username);
        user.setGlobalRole(globalRole);
        mapper.insert(user);
        return user;
    }

    static DwmPrincipal principal(SysUser user) {
        return new DwmPrincipal(user.getId(), user.getUsername(), user.getGlobalRole(), "LOCAL");
    }

    static Team team(TeamMapper mapper, String code, SysUser owner) {
        Team team = new Team();
        team.setCode(code);
        team.setName(code);
        team.setCreatedBy(owner.getId());
        mapper.insert(team);
        return team;
    }

    static void member(TeamMemberMapper mapper, Team team, SysUser user, TeamRole role) {
        TeamMember member = new TeamMember();
        member.setTeamId(team.getId());
        member.setUserId(user.getId());
        member.setTeamRole(role.name());
        mapper.insert(member);
    }

    static Project project(ProjectMapper mapper, Team team, String code) {
        Project project = new Project();
        project.setTeamId(team.getId());
        project.setCode(code);
        project.setName(code);
        project.setOwnerId(team.getCreatedBy());
        mapper.insert(project);
        return project;
    }

    static Repository repository(RepositoryMapper mapper, Project project, String name, Long connectionId) {
        Repository repository = new Repository();
        repository.setProjectId(project.getId());
        repository.setName(name);
        repository.setDefaultConnectionId(connectionId);
        mapper.insert(repository);
        return repository;
    }

    static ClusterConnection connection(ClusterConnectionMapper mapper, ConnectionCryptoService crypto,
                                        Team team, SysUser owner, String name, String clusterRef) {
        ClusterConnection connection = new ClusterConnection();
        connection.setTeamId(team.getId());
        connection.setName(name);
        connection.setJdbcUrl("jdbc:hive2://127.0.0.1:10000/default");
        connection.setClusterRef(clusterRef);
        connection.setUsername("hive");
        connection.setPasswordEnc(crypto.encrypt(team.getId(), 1, "secret"));
        connection.setKeyVersion(1);
        connection.setCreatedBy(owner.getId());
        connection.setUpdatedBy(owner.getId());
        mapper.insert(connection);
        return connection;
    }

    static HqlScript script(HqlScriptMapper mapper, HqlScriptVersionMapper versionMapper,
                            Repository repository, String name, String content, String defaultDb) {
        HqlScript script = new HqlScript();
        script.setRepositoryId(repository.getId());
        script.setName(name);
        script.setDefaultDb(defaultDb);
        mapper.insert(script);
        HqlScriptVersion version = new HqlScriptVersion();
        version.setScriptId(script.getId());
        version.setVersionNo(1);
        version.setContent(content);
        versionMapper.insert(version);
        return script;
    }
}
