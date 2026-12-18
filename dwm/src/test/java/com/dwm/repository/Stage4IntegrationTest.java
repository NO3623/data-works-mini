package com.dwm.repository;

import com.dwm.auth.DwmPrincipal;
import com.dwm.connection.HiveConnectionTester;
import com.dwm.project.DesignDoc;
import com.dwm.project.DesignDocVersionMapper;
import com.dwm.project.Project;
import com.dwm.project.ProjectMapper;
import com.dwm.team.Team;
import com.dwm.team.TeamMapper;
import com.dwm.team.TeamMember;
import com.dwm.team.TeamMemberMapper;
import com.dwm.team.TeamRole;
import com.dwm.team.TeamRoleResolver;
import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class Stage4IntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private SysUserMapper userMapper;
    @Autowired private TeamMapper teamMapper;
    @Autowired private TeamMemberMapper memberMapper;
    @Autowired private TeamRoleResolver roleResolver;
    @Autowired private ProjectMapper projectMapper;
    @Autowired private DesignDocVersionMapper designDocVersionMapper;
    @Autowired private RepositoryMapper repositoryMapper;
    @Autowired private HqlScriptMapper hqlScriptMapper;
    @Autowired private HqlScriptVersionMapper hqlScriptVersionMapper;
    @Autowired private RepoTableMetaMapper tableMetaMapper;
    @Autowired private RepoSampleMapper sampleMapper;
    @Autowired private DagCopyMapper dagCopyMapper;
    @Autowired private PasswordEncoder passwordEncoder;

    @MockBean
    private HiveConnectionTester hiveConnectionTester;

    @Test
    void designDocVersionsAndRollbackCreateNewVersion() throws Exception {
        Fixture f = fixture("dd");
        DesignDoc doc = createDoc(f.project.getId(), "dd-doc", "# v1");

        mockMvc.perform(post("/teams/{teamId}/projects/{projectId}/design-docs/{docId}/versions",
                        f.team.getId(), f.project.getId(), doc.getId())
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"# v2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionNo").value(2));

        mockMvc.perform(post("/teams/{teamId}/projects/{projectId}/design-docs/{docId}/rollback",
                        f.team.getId(), f.project.getId(), doc.getId())
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionNo\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionNo").value(3))
                .andExpect(jsonPath("$.data.content").value("# v1"));

        mockMvc.perform(get("/teams/{teamId}/projects/{projectId}/design-docs/{docId}",
                        f.team.getId(), f.project.getId(), doc.getId())
                        .with(user(f.ownerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.latestVersionNo").value(3));

        assertThat(designDocVersionMapper.findByDoc(doc.getId())).hasSize(3);
    }

    @Test
    void scriptVersionsDiffAndRollback() throws Exception {
        Fixture f = fixture("sc");
        Repository repo = createRepo(f.project.getId(), "sc-repo", null);
        HqlScript script = createScript(repo.getId(), "sc.sql", "SELECT 1;\nSELECT 2;");

        mockMvc.perform(post(scriptPath(f, repo, script) + "/versions")
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"SELECT 1;\\nSELECT 22;\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionNo").value(2));

        mockMvc.perform(get(scriptPath(f, repo, script) + "/diff?from=1&to=2")
                        .with(user(f.ownerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lines[1].changed").value(true));

        mockMvc.perform(post(scriptPath(f, repo, script) + "/rollback")
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionNo\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionNo").value(3))
                .andExpect(jsonPath("$.data.content").value("SELECT 1;\nSELECT 2;"));
    }

    @Test
    void repositorySoftDeleteRestoreAndNonEmptyGuard() throws Exception {
        Fixture f = fixture("rp");
        Repository repo = createRepo(f.project.getId(), "rp-repo", null);

        mockMvc.perform(delete(repoPath(f, repo)).with(user(f.ownerPrincipal)).with(csrf()))
                .andExpect(status().isOk());
        mockMvc.perform(get(projectReposPath(f)).with(user(f.ownerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        mockMvc.perform(post(repoPath(f, repo) + "/restore").with(user(f.ownerPrincipal)).with(csrf()))
                .andExpect(status().isOk());
        mockMvc.perform(get(projectReposPath(f)).with(user(f.ownerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));

        createScript(repo.getId(), "nonempty.sql", "SELECT 1");
        mockMvc.perform(delete(repoPath(f, repo)).with(user(f.ownerPrincipal)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPOSITORY_NOT_EMPTY"))
                .andExpect(jsonPath("$.data.scripts").value(1));
    }

    @Test
    void forceDeleteRequiresOwnerAndNeverCallsHive() throws Exception {
        Fixture f = fixture("fd");
        SysUser developer = createUser("fd-dev-" + suffix(), "USER");
        addMember(f.team.getId(), developer.getId(), TeamRole.DEVELOPER);
        Repository repo = createRepo(f.project.getId(), "fd-repo", null);

        mockMvc.perform(delete(repoPath(f, repo) + "/force").with(user(principal(developer))).with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_ROLE_INSUFFICIENT"));

        mockMvc.perform(delete(repoPath(f, repo) + "/force").with(user(f.ownerPrincipal)).with(csrf()))
                .andExpect(status().isOk());
        assertThat(repositoryMapper.findById(repo.getId())).isNull();
        verifyNoInteractions(hiveConnectionTester);
    }

    @Test
    void copyRepositoryCopiesScriptsMetaDagsButNotSamples() throws Exception {
        Fixture f = fixture("cp");
        Repository source = createRepo(f.project.getId(), "cp-source", 99L);
        HqlScript script = createScript(source.getId(), "cp.sql", "SELECT 1");
        createMeta(source.getId(), 99L, "db", "tbl");
        createSample(source.getId(), 99L, "db", "tbl");
        createDagWithEdge(f.team.getId(), source.getId(), script.getId());
        Project target = createProject(f.team.getId(), "cptarget", "Copy Target");

        mockMvc.perform(post("/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/copy",
                        f.team.getId(), f.project.getId(), source.getId())
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetProjectId", target.getId()))))
                .andExpect(status().isCreated());

        Repository copied = repositoryMapper.findByProject(target.getId()).get(0);
        assertThat(copied.getDefaultConnectionId()).isNull();
        assertThat(hqlScriptMapper.findByRepository(copied.getId())).hasSize(1);
        assertThat(tableMetaMapper.findByRepository(copied.getId())).hasSize(1);
        assertThat(sampleMapper.findByRepository(copied.getId())).isEmpty();
        assertThat(dagCopyMapper.findByRepository(copied.getId())).hasSize(1);
    }

    @Test
    void crossTeamCopyIsRejected() throws Exception {
        Fixture f = fixture("xt");
        Repository source = createRepo(f.project.getId(), "xt-source", null);
        Team otherTeam = createTeam("xtother", createUser("xt-other-owner-" + suffix(), "USER").getId());
        Project otherProject = createProject(otherTeam.getId(), "xtotherproj", "Other");

        mockMvc.perform(post("/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/copy",
                        f.team.getId(), f.project.getId(), source.getId())
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetProjectId", otherProject.getId()))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CROSS_TEAM_COPY_DENIED"));
    }

    @Test
    void viewerCannotWriteAndNonMemberGets404() throws Exception {
        Fixture f = fixture("au");
        SysUser viewer = createUser("au-viewer-" + suffix(), "USER");
        SysUser outsider = createUser("au-outsider-" + suffix(), "USER");
        addMember(f.team.getId(), viewer.getId(), TeamRole.VIEWER);

        Map<String, Object> body = new HashMap<>();
        body.put("name", "changed");
        body.put("description", "x");
        mockMvc.perform(patch("/teams/{teamId}/projects/{projectId}", f.team.getId(), f.project.getId())
                        .with(user(principal(viewer))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_ROLE_INSUFFICIENT"));

        mockMvc.perform(get("/teams/{teamId}/projects/{projectId}", f.team.getId(), f.project.getId())
                        .with(user(principal(outsider))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TEAM_RESOURCE_NOT_FOUND"));
    }

    private Fixture fixture(String prefix) {
        SysUser owner = createUser(prefix + "-owner-" + suffix(), "USER");
        Team team = createTeam(prefix + "team" + suffix(), owner.getId());
        addMember(team.getId(), owner.getId(), TeamRole.OWNER);
        Project project = createProject(team.getId(), prefix + "proj" + suffix(), "Project " + prefix);
        return new Fixture(owner, team, project, principal(owner));
    }

    private SysUser createUser(String username, String globalRole) {
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode("Passw0rd!"));
        user.setDisplayName(username);
        user.setEnabled(true);
        user.setGlobalRole(globalRole);
        user.setAuthSource("LOCAL");
        userMapper.insert(user);
        return user;
    }

    private Team createTeam(String code, Long createdBy) {
        Team team = new Team();
        team.setCode(code);
        team.setName(code);
        team.setCreatedBy(createdBy);
        teamMapper.insert(team);
        return team;
    }

    private void addMember(Long teamId, Long userId, TeamRole role) {
        TeamMember member = new TeamMember();
        member.setTeamId(teamId);
        member.setUserId(userId);
        member.setTeamRole(role.name());
        memberMapper.insert(member);
        roleResolver.evict(userId);
    }

    private Project createProject(Long teamId, String code, String name) {
        Project project = new Project();
        project.setTeamId(teamId);
        project.setCode(code);
        project.setName(name);
        project.setOwnerId(1L);
        projectMapper.insert(project);
        return project;
    }

    private DesignDoc createDoc(Long projectId, String title, String content) {
        DesignDoc doc = new DesignDoc();
        doc.setProjectId(projectId);
        doc.setTitle(title);
        doc.setStatus("DRAFT");
        doc.setLatestVersionNo(1);
        com.dwm.project.DesignDocMapper mapper =
                applicationContextBean(com.dwm.project.DesignDocMapper.class);
        mapper.insert(doc);
        com.dwm.project.DesignDocVersion version = new com.dwm.project.DesignDocVersion();
        version.setDesignDocId(doc.getId());
        version.setVersionNo(1);
        version.setContent(content);
        version.setContentFormat("MARKDOWN");
        designDocVersionMapper.insert(version);
        return doc;
    }

    private Repository createRepo(Long projectId, String name, Long connectionId) {
        Repository repository = new Repository();
        repository.setProjectId(projectId);
        repository.setName(name);
        repository.setDefaultConnectionId(connectionId);
        repository.setLayout("{}");
        repositoryMapper.insert(repository);
        return repository;
    }

    private HqlScript createScript(Long repositoryId, String name, String content) {
        HqlScript script = new HqlScript();
        script.setRepositoryId(repositoryId);
        script.setName(name);
        script.setCurrentVersion(1);
        script.setEnabled(true);
        script.setTimeoutSec(600);
        hqlScriptMapper.insert(script);
        HqlScriptVersion version = new HqlScriptVersion();
        version.setScriptId(script.getId());
        version.setVersionNo(1);
        version.setContent(content);
        hqlScriptVersionMapper.insert(version);
        return script;
    }

    private void createMeta(Long repositoryId, Long connectionId, String db, String table) {
        RepoTableMeta meta = new RepoTableMeta();
        meta.setRepositoryId(repositoryId);
        meta.setConnectionId(connectionId);
        meta.setDbName(db);
        meta.setTableName(table);
        meta.setColumns("[]");
        meta.setPartitions("[]");
        tableMetaMapper.insert(meta);
    }

    private void createSample(Long repositoryId, Long connectionId, String db, String table) {
        RepoSample sample = new RepoSample();
        sample.setRepositoryId(repositoryId);
        sample.setConnectionId(connectionId);
        sample.setDbName(db);
        sample.setTableName(table);
        sample.setSample("[]");
        sampleMapper.insert(sample);
    }

    private void createDagWithEdge(Long teamId, Long repositoryId, Long scriptId) {
        GeneratedKey dagKey = new GeneratedKey();
        dagCopyMapper.insertDag(repositoryId, teamId, "dag-" + suffix(), 1, true,
                "STOP", 600, 1, dagKey);
        GeneratedKey first = new GeneratedKey();
        dagCopyMapper.insertNode(dagKey.getId(), "n1", "HQL", scriptId, "SELECT 1", "{}", 0, 1, 0, first);
        GeneratedKey second = new GeneratedKey();
        dagCopyMapper.insertNode(dagKey.getId(), "n2", "HQL", null, "SELECT 2", "{}", 0, 2, 0, second);
        dagCopyMapper.insertEdge(dagKey.getId(), first.getId(), second.getId());
    }

    private String scriptPath(Fixture f, Repository repo, HqlScript script) {
        return "/teams/" + f.team.getId() + "/projects/" + f.project.getId()
                + "/repositories/" + repo.getId() + "/scripts/" + script.getId();
    }

    private String repoPath(Fixture f, Repository repo) {
        return "/teams/" + f.team.getId() + "/projects/" + f.project.getId()
                + "/repositories/" + repo.getId();
    }

    private String projectReposPath(Fixture f) {
        return "/teams/" + f.team.getId() + "/projects/" + f.project.getId() + "/repositories";
    }

    private static DwmPrincipal principal(SysUser user) {
        return new DwmPrincipal(user.getId(), user.getUsername(), user.getGlobalRole(), user.getAuthSource());
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    @Autowired
    private org.springframework.context.ApplicationContext applicationContext;

    private <T> T applicationContextBean(Class<T> type) {
        return applicationContext.getBean(type);
    }

    private record Fixture(SysUser owner, Team team, Project project, DwmPrincipal ownerPrincipal) {
    }
}
