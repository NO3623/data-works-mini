package com.dwm.catalog;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ClockProvider;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.connection.ClusterConnection;
import com.dwm.connection.ClusterConnectionMapper;
import com.dwm.connection.ConnectionCryptoService;
import com.dwm.execution.ExecutionTask;
import com.dwm.execution.ExecutionTaskMapper;
import com.dwm.team.Team;
import com.dwm.team.TeamMapper;
import com.dwm.team.TeamMember;
import com.dwm.team.TeamMemberMapper;
import com.dwm.team.TeamRole;
import com.dwm.team.TeamRoleResolver;
import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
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

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CatalogIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");

    @Autowired private MockMvc mockMvc;
    @Autowired private SysUserMapper userMapper;
    @Autowired private TeamMapper teamMapper;
    @Autowired private TeamMemberMapper memberMapper;
    @Autowired private TeamRoleResolver roleResolver;
    @Autowired private ClusterConnectionMapper connectionMapper;
    @Autowired private ConnectionCryptoService cryptoService;
    @Autowired private ExecutionTaskMapper taskMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private PasswordEncoder passwordEncoder;

    @MockBean private ClockProvider clockProvider;
    @MockBean private CatalogMetadataClient metadataClient;

    private final AtomicReference<Instant> current = new AtomicReference<>(NOW);

    @BeforeEach
    void setUp() {
        current.set(NOW);
        when(clockProvider.now()).thenAnswer(invocation -> current.get());
        jdbcTemplate.update("DELETE FROM dwm.execution_task");
        jdbcTemplate.update("DELETE FROM dwm.execution_lock");
        jdbcTemplate.update("DELETE FROM dwm.execution_lock_gate");
        jdbcTemplate.update("DELETE FROM dwm.execution_result");
        jdbcTemplate.update("DELETE FROM dwm.audit_log");
    }

    @Test
    void metadataBrowsePermissionsCacheTtlAndConnectionInvalidation() throws Exception {
        Fixture f = fixture("mq");
        when(metadataClient.listDatabases(any())).thenReturn(List.of(f.db, "other_team_db", "default"));
        when(metadataClient.listTables(any(), eq(f.db))).thenReturn(List.of("t2", "t1"));
        when(metadataClient.listColumns(any(), eq(f.db), eq("t1")))
                .thenReturn(List.of(new CatalogViews.ColumnInfo("id", "bigint", "主键")));
        when(metadataClient.listPartitions(any(), eq(f.db), eq("t1"))).thenReturn(List.of("dt=2026-12-18"));
        when(metadataClient.showCreateTable(any(), eq(f.db), eq("t1"))).thenReturn("CREATE TABLE t1 (id bigint)");
        String base = "/teams/" + f.team.getId() + "/connections/" + f.connection.getId() + "/catalog";

        // 只暴露本团队前缀的库
        mockMvc.perform(get(base + "/databases").with(user(f.viewerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0]").value(f.db));
        verify(metadataClient, times(1)).listDatabases(any());

        // 60 秒内缓存命中：不重复调用元数据客户端
        mockMvc.perform(get(base + "/databases").with(user(f.viewerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
        verify(metadataClient, times(1)).listDatabases(any());

        // 超过 60 秒缓存过期，重新查询
        current.set(NOW.plusSeconds(61));
        mockMvc.perform(get(base + "/databases").with(user(f.viewerPrincipal)))
                .andExpect(status().isOk());
        verify(metadataClient, times(2)).listDatabases(any());

        // 表/列/分区/DDL 浏览与对象级缓存
        String tableBase = base + "/databases/" + f.db + "/tables";
        mockMvc.perform(get(tableBase).with(user(f.viewerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0]").value("t1"));
        mockMvc.perform(get(tableBase).with(user(f.viewerPrincipal))).andExpect(status().isOk());
        verify(metadataClient, times(1)).listTables(any(), eq(f.db));

        mockMvc.perform(get(tableBase + "/t1/columns").with(user(f.viewerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("id"))
                .andExpect(jsonPath("$.data[0].type").value("bigint"))
                .andExpect(jsonPath("$.data[0].comment").value("主键"));
        mockMvc.perform(get(tableBase + "/t1/columns").with(user(f.viewerPrincipal))).andExpect(status().isOk());
        verify(metadataClient, times(1)).listColumns(any(), eq(f.db), eq("t1"));

        mockMvc.perform(get(tableBase + "/t1/partitions").with(user(f.viewerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0]").value("dt=2026-12-18"));
        mockMvc.perform(get(tableBase + "/t1/ddl").with(user(f.viewerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.database").value(f.db))
                .andExpect(jsonPath("$.data.table").value("t1"))
                .andExpect(jsonPath("$.data.ddl").value("CREATE TABLE t1 (id bigint)"));

        // 连接修改后缓存立即失效
        clearInvocations(metadataClient);
        String updateBody = "{\"name\":\"" + f.connection.getName() + "\",\"jdbcUrl\":\""
                + f.connection.getJdbcUrl() + "\",\"username\":\"hive\",\"password\":\"\",\"enabled\":true,"
                + "\"maxConcurrency\":1}";
        mockMvc.perform(put("/teams/{teamId}/connections/{connectionId}", f.team.getId(), f.connection.getId())
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(updateBody))
                .andExpect(status().isOk());
        mockMvc.perform(get(base + "/databases").with(user(f.viewerPrincipal)))
                .andExpect(status().isOk());
        verify(metadataClient, times(1)).listDatabases(any());

        // 其他团队库前缀：fail-closed + 审计
        mockMvc.perform(get(base + "/databases/other_team_db/tables").with(user(f.viewerPrincipal)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CROSS_TEAM_ACCESS_DENIED"));
        Long deniedAudit = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM dwm.audit_log WHERE team_id = ? AND action = 'CROSS_TEAM_ACCESS_DENIED'",
                Long.class, f.team.getId());
        assertThat(deniedAudit).isEqualTo(1L);

        // 非成员 404 且响应不含资源字段；跨团队连接 404
        mockMvc.perform(get(base + "/databases").with(user(f.outsiderPrincipal)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TEAM_RESOURCE_NOT_FOUND"))
                .andExpect(content().string(not(containsString(f.db))));
        mockMvc.perform(get("/teams/{teamId}/connections/{connectionId}/catalog/databases",
                        f.team.getId(), 9_999_999L).with(user(f.ownerPrincipal)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void sampleSubmitsReadTaskToSharedQueueWithLimitCapsAndPrefixGuard() throws Exception {
        Fixture f = fixture("sq");
        String base = "/teams/" + f.team.getId() + "/connections/" + f.connection.getId()
                + "/catalog/databases/" + f.db + "/tables/t1/sample";

        // 默认 limit=100，生成 READ 任务进入共享队列
        MvcResult first = mockMvc.perform(post(base).with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.limit").value(100))
                .andExpect(jsonPath("$.data.maxLimit").value(500))
                .andExpect(jsonPath("$.data.taskType").value("READ"))
                .andExpect(jsonPath("$.data.status").value("QUEUED"))
                .andExpect(jsonPath("$.data.database").value(f.db))
                .andExpect(jsonPath("$.data.table").value("t1"))
                .andExpect(jsonPath("$.data.connectionId").value(f.connection.getId()))
                .andReturn();
        long taskId = Json.data(first).get("taskId").asLong();
        ExecutionTask task = taskMapper.findById(taskId);
        assertThat(task).isNotNull();
        assertThat(task.getTeamId()).isEqualTo(f.team.getId());
        assertThat(task.getConnectionId()).isEqualTo(f.connection.getId());
        assertThat(task.getTaskType()).isEqualTo("READ");
        assertThat(task.getStatus()).isEqualTo("QUEUED");
        assertThat(task.getSqlText()).isEqualTo("SELECT * FROM " + f.db + ".t1 LIMIT 100");
        assertThat(task.getSourceKey()).isNull();
        assertThat(task.getDagRunId()).isNull();
        assertThat(task.getParserMode()).isNotBlank();
        assertThat(task.getLockKeys()).contains("table:" + f.connection.getClusterRef().toLowerCase()
                + ":" + f.db + ".t1");

        // limit 超硬上限：夹到 500（与预览上限取小）
        MvcResult capped = mockMvc.perform(post(base).param("limit", "9999")
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.limit").value(500))
                .andReturn();
        long cappedTaskId = Json.data(capped).get("taskId").asLong();
        assertThat(taskMapper.findById(cappedTaskId).getSqlText())
                .isEqualTo("SELECT * FROM " + f.db + ".t1 LIMIT 500");

        // 请求体 limit 生效
        MvcResult bodyLimit = mockMvc.perform(post(base)
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"limit\":25}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.limit").value(25))
                .andReturn();
        assertThat(taskMapper.findById(Json.data(bodyLimit).get("taskId").asLong()).getSqlText())
                .isEqualTo("SELECT * FROM " + f.db + ".t1 LIMIT 25");

        // 非法 limit
        mockMvc.perform(post(base).param("limit", "0")
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        // 目标库不属于本团队前缀：fail-closed，不创建任务并记审计
        mockMvc.perform(post("/teams/{teamId}/connections/{connectionId}/catalog/databases/other_db/tables/t1/sample",
                        f.team.getId(), f.connection.getId())
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CROSS_TEAM_ACCESS_DENIED"));
        Long taskCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM dwm.execution_task WHERE team_id = ?", Long.class, f.team.getId());
        assertThat(taskCount).isEqualTo(3L);
        Long deniedAudit = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM dwm.audit_log WHERE team_id = ? AND action = 'CROSS_TEAM_ACCESS_DENIED'",
                Long.class, f.team.getId());
        assertThat(deniedAudit).isEqualTo(1L);

        // 非法表名
        mockMvc.perform(post("/teams/{teamId}/connections/{connectionId}/catalog/databases/{db}/tables/bad-name/sample",
                        f.team.getId(), f.connection.getId(), f.db)
                        .with(user(f.ownerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        // 权限：VIEWER 提交采样 403；非成员 404
        mockMvc.perform(post(base).with(user(f.viewerPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_ROLE_INSUFFICIENT"));
        mockMvc.perform(post(base).with(user(f.outsiderPrincipal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TEAM_RESOURCE_NOT_FOUND"));

        // VIEWER 可浏览元数据
        when(metadataClient.listTables(any(), eq(f.db))).thenReturn(List.of("t1"));
        mockMvc.perform(get("/teams/{teamId}/connections/{connectionId}/catalog/databases/{db}/tables",
                        f.team.getId(), f.connection.getId(), f.db).with(user(f.viewerPrincipal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0]").value("t1"));
    }

    @Test
    void hiveUnavailableIsGracefulWithout500StackTrace() throws Exception {
        Fixture f = fixture("hu");
        when(metadataClient.listDatabases(any()))
                .thenThrow(new DwmException(ErrorCode.HIVE_UNAVAILABLE, "Hive 不可达或元数据查询失败"));

        mockMvc.perform(get("/teams/{teamId}/connections/{connectionId}/catalog/databases",
                        f.team.getId(), f.connection.getId()).with(user(f.viewerPrincipal)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("HIVE_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("Hive 不可达或元数据查询失败"))
                .andExpect(content().string(not(containsString("Exception"))));
    }

    private Fixture fixture(String prefix) {
        String suffix = suffix();
        SysUser owner = createUser(prefix + "-o-" + suffix, "USER");
        SysUser viewer = createUser(prefix + "-v-" + suffix, "USER");
        SysUser outsider = createUser(prefix + "-x-" + suffix, "USER");
        Team team = new Team();
        team.setCode("t" + suffix);
        team.setName("t" + suffix);
        team.setCreatedBy(owner.getId());
        teamMapper.insert(team);
        member(team, owner, TeamRole.ADMIN);
        member(team, viewer, TeamRole.VIEWER);
        ClusterConnection connection = new ClusterConnection();
        connection.setTeamId(team.getId());
        connection.setName("c" + suffix);
        connection.setJdbcUrl("jdbc:hive2://127.0.0.1:10000/default");
        connection.setClusterRef("127.0.0.1:10000");
        connection.setUsername("hive");
        connection.setPasswordEnc(cryptoService.encrypt(team.getId(), 1, "secret"));
        connection.setKeyVersion(1);
        connection.setEnabled(true);
        connection.setMaxConcurrency(1);
        connection.setCreatedBy(owner.getId());
        connection.setUpdatedBy(owner.getId());
        connectionMapper.insert(connection);
        return new Fixture(principal(owner), principal(viewer), principal(outsider),
                team, connection, team.getCode() + "_dw");
    }

    private SysUser createUser(String username, String globalRole) {
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode("Pass@123"));
        user.setDisplayName(username);
        user.setEnabled(true);
        user.setGlobalRole(globalRole);
        user.setAuthSource("LOCAL");
        userMapper.insert(user);
        return user;
    }

    private void member(Team team, SysUser user, TeamRole role) {
        TeamMember member = new TeamMember();
        member.setTeamId(team.getId());
        member.setUserId(user.getId());
        member.setTeamRole(role.name());
        memberMapper.insert(member);
        roleResolver.evict(user.getId());
    }

    private static DwmPrincipal principal(SysUser user) {
        return new DwmPrincipal(user.getId(), user.getUsername(), user.getGlobalRole(), user.getAuthSource());
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    private record Fixture(DwmPrincipal ownerPrincipal, DwmPrincipal viewerPrincipal,
                           DwmPrincipal outsiderPrincipal, Team team, ClusterConnection connection, String db) {
    }

    private static final class Json {
        private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
                new com.fasterxml.jackson.databind.ObjectMapper();

        static com.fasterxml.jackson.databind.JsonNode data(MvcResult result) throws Exception {
            return MAPPER.readTree(result.getResponse().getContentAsString()).get("data");
        }
    }
}
