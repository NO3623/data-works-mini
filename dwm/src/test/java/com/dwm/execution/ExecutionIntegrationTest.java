package com.dwm.execution;

import com.dwm.auth.DwmPrincipal;
import com.dwm.connection.ClusterConnection;
import com.dwm.connection.ClusterConnectionMapper;
import com.dwm.connection.ConnectionCryptoService;
import com.dwm.config.DwmProperties;
import com.dwm.project.Project;
import com.dwm.project.ProjectMapper;
import com.dwm.repository.HqlScript;
import com.dwm.repository.HqlScriptMapper;
import com.dwm.repository.HqlScriptVersionMapper;
import com.dwm.repository.Repository;
import com.dwm.repository.RepositoryMapper;
import com.dwm.security.AuditService;
import com.dwm.team.Team;
import com.dwm.team.TeamMapper;
import com.dwm.team.TeamMemberMapper;
import com.dwm.team.TeamRole;
import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ExecutionIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private SysUserMapper userMapper;
    @Autowired private TeamMapper teamMapper;
    @Autowired private TeamMemberMapper memberMapper;
    @Autowired private ProjectMapper projectMapper;
    @Autowired private RepositoryMapper repositoryMapper;
    @Autowired private ClusterConnectionMapper connectionMapper;
    @Autowired private HqlScriptMapper scriptMapper;
    @Autowired private HqlScriptVersionMapper versionMapper;
    @Autowired private ExecutionTaskMapper taskMapper;
    @Autowired private ConnectionCryptoService cryptoService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private DwmProperties properties;

    @MockBean private HiveExecutionRunner hiveExecutionRunner;

    @Test
    void submitReadTaskPersistsTeamScopedLowercaseLockKeys() throws Exception {
        Fixture f = fixture("sr");
        MvcResult result = submit(f, f.ownerPrincipal(), Map.of(
                "sqlText", "SELECT * FROM " + f.db() + ".t"), f.ownerPrincipal())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("QUEUED"))
                .andExpect(jsonPath("$.data.taskType").value("READ"))
                .andExpect(jsonPath("$.data.parserMode").value("LEXICAL_FALLBACK"))
                .andExpect(jsonPath("$.data.lockKeys[0]")
                        .value("table:" + f.clusterRef() + ":" + f.db() + ".t"))
                .andReturn();

        Long taskId = taskId(result);
        assertThat(taskMapper.findById(taskId)).isNotNull();
        assertThat(auditCount("HQL_SUBMITTED")).isPositive();
    }

    @Test
    void crossTeamAndUnqualifiedReferencesAreRejectedAtSubmit() throws Exception {
        Fixture f = fixture("gu");
        submit(f, f.ownerPrincipal(), Map.of("sqlText", "SELECT * FROM other_team_dw.t"), f.ownerPrincipal())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CROSS_TEAM_ACCESS_DENIED"));
        assertThat(auditCount("CROSS_TEAM_ACCESS_DENIED")).isPositive();

        submit(f, f.ownerPrincipal(), Map.of("sqlText", "SELECT * FROM t"), f.ownerPrincipal())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNQUALIFIED_TABLE"));
    }

    @Test
    void dangerousDropDatabaseNeedsConfirmAndPlatformAdmin() throws Exception {
        Fixture f = fixture("dd");
        String sql = "DROP DATABASE IF EXISTS " + f.db() + " CASCADE";

        submit(f, f.ownerPrincipal(), Map.of("sqlText", sql, "confirm", true), f.ownerPrincipal())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        SysUser admin = userMapper.findByUsername("admin");
        DwmPrincipal adminPrincipal = ExecutionTestSupport.principal(admin);
        submit(f, adminPrincipal, Map.of("sqlText", sql), adminPrincipal)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("DDL_CONFIRM_REQUIRED"));

        submit(f, adminPrincipal, Map.of("sqlText", sql, "confirm", true), adminPrincipal)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("QUEUED"));
    }

    @Test
    void queueFullReturnsDepthAndViewerCannotSubmit() throws Exception {
        Fixture f = fixture("qf");
        SysUser viewer = ExecutionTestSupport.user(userMapper, passwordEncoder, "vqf" + ExecutionTestSupport.suffix(), "USER");
        ExecutionTestSupport.member(memberMapper, f.team(), viewer, TeamRole.VIEWER);
        DwmPrincipal viewerPrincipal = ExecutionTestSupport.principal(viewer);

        submit(f, viewerPrincipal, Map.of("sqlText", "SELECT * FROM " + f.db() + ".t"), viewerPrincipal)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_ROLE_INSUFFICIENT"));

        submit(f, f.ownerPrincipal(), Map.of("sqlText", "SELECT * FROM " + f.db() + ".t"), f.ownerPrincipal())
                .andExpect(status().isCreated());
        int previous = properties.getExecution().getPerTeamQueueMax();
        properties.getExecution().setPerTeamQueueMax(1);
        try {
            submit(f, f.ownerPrincipal(), Map.of("sqlText", "SELECT * FROM " + f.db() + ".t2"), f.ownerPrincipal())
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.code").value("QUEUE_FULL"))
                    .andExpect(jsonPath("$.data.teamQueueDepth").value(1))
                    .andExpect(jsonPath("$.data.teamQueueMax").value(1));
        } finally {
            properties.getExecution().setPerTeamQueueMax(previous);
        }
    }

    @Test
    void listDetailResultAndCancelQueuedTask() throws Exception {
        Fixture f = fixture("lc");
        MvcResult created = submit(f, f.ownerPrincipal(), Map.of(
                "sqlText", "SELECT * FROM " + f.db() + ".t"), f.ownerPrincipal())
                .andExpect(status().isCreated()).andReturn();
        long taskId = taskId(created);

        mockMvc.perform(get("/teams/{teamId}/executions", f.team().getId())
                        .with(user(f.ownerPrincipal())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));

        mockMvc.perform(get("/teams/{teamId}/executions/{taskId}", f.team().getId(), taskId)
                        .with(user(f.ownerPrincipal())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("QUEUED"))
                .andExpect(jsonPath("$.data.parserNote").isNotEmpty());

        mockMvc.perform(get("/teams/{teamId}/executions/{taskId}/result", f.team().getId(), taskId)
                        .with(user(f.ownerPrincipal())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.truncated").value(false));

        mockMvc.perform(post("/teams/{teamId}/executions/{taskId}/cancel", f.team().getId(), taskId)
                        .with(user(f.ownerPrincipal())).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
        assertThat(taskMapper.findById(taskId)).isNotNull();
    }

    @Test
    void scriptSubmissionSubstitutesParamsAndUsesScriptDefaultDb() throws Exception {
        Fixture f = fixture("sc");
        HqlScript script = ExecutionTestSupport.script(scriptMapper, versionMapper, f.repository(),
                "exec.sql", "SELECT * FROM ${db}.${table}", f.db());

        submit(f, f.ownerPrincipal(), Map.of(
                "scriptId", script.getId(),
                "params", Map.of("db", f.db(), "table", "from_script")), f.ownerPrincipal())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("QUEUED"));
        String sql = taskMapper.findByTeam(f.team().getId()).get(0).getSqlText();
        assertThat(sql).isEqualTo("SELECT * FROM " + f.db() + ".from_script");
    }

    private org.springframework.test.web.servlet.ResultActions submit(Fixture f, DwmPrincipal ignoredActor,
                                                                      Map<String, Object> body,
                                                                      DwmPrincipal actor) throws Exception {
        return mockMvc.perform(post("/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/executions",
                        f.team().getId(), f.project().getId(), f.repository().getId())
                        .with(user(actor)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)));
    }

    private static long taskId(MvcResult result) throws Exception {
        JsonNode data = new ObjectMapper().readTree(result.getResponse().getContentAsString()).get("data");
        return data.get("id").asLong();
    }

    private long auditCount(String action) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM dwm.audit_log WHERE action = ?", Long.class, action);
        return count == null ? 0L : count;
    }

    private Fixture fixture(String prefix) {
        String suffix = ExecutionTestSupport.suffix();
        SysUser owner = ExecutionTestSupport.user(userMapper, passwordEncoder,
                prefix + "-owner-" + suffix, "USER");
        Team team = ExecutionTestSupport.team(teamMapper, "t" + suffix, owner);
        ExecutionTestSupport.member(memberMapper, team, owner, TeamRole.OWNER);
        Project project = ExecutionTestSupport.project(projectMapper, team, "p" + suffix);
        DwmPrincipal ownerPrincipal = ExecutionTestSupport.principal(owner);
        ClusterConnection connection = ExecutionTestSupport.connection(connectionMapper, cryptoService,
                team, owner, "c" + suffix, "cluster-" + suffix);
        Repository repository = ExecutionTestSupport.repository(repositoryMapper, project,
                "r" + suffix, connection.getId());
        return new Fixture(owner, ownerPrincipal, team, project, repository, connection,
                team.getCode() + "_dw");
    }

    private record Fixture(SysUser owner,
                           DwmPrincipal ownerPrincipal,
                           Team team,
                           Project project,
                           Repository repository,
                           ClusterConnection connection,
                           String db) {
        String clusterRef() {
            return connection.getClusterRef();
        }
    }
}
