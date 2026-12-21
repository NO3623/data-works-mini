package com.dwm.connection;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ApiResponse;
import com.dwm.config.DwmProperties;
import com.dwm.team.Team;
import com.dwm.team.TeamMapper;
import com.dwm.team.TeamMember;
import com.dwm.team.TeamMemberMapper;
import com.dwm.team.TeamRole;
import com.dwm.team.TeamRoleResolver;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ConnectionIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SysUserMapper userMapper;

    @Autowired
    private TeamMapper teamMapper;

    @Autowired
    private TeamMemberMapper memberMapper;

    @Autowired
    private TeamRoleResolver roleResolver;

    @Autowired
    private ClusterConnectionMapper connectionMapper;

    @Autowired
    private ConnectionCryptoService cryptoService;

    @Autowired
    private DwmProperties properties;

    @Autowired
    private ReencryptState reencryptState;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockBean
    private HiveConnectionTester hiveConnectionTester;

    @Test
    void viewerCanListConnectionsButNeverSeesSecrets() throws Exception {
        String suffix = uuid();
        SysUser owner = createUser("owner-" + suffix, "USER");
        SysUser viewer = createUser("viewer-" + suffix, "USER");
        Team team = createTeam("team" + suffix, owner.getId());
        addMember(team.getId(), viewer.getId(), TeamRole.VIEWER);
        createConnection(team.getId(), owner.getId(), "conn-" + suffix, 1, "Plain@123");

        mockMvc.perform(get("/teams/{teamId}/connections", team.getId())
                        .with(user(principal(viewer))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].passwordSet").value(true))
                .andExpect(content().string(not(containsString("passwordEnc"))))
                .andExpect(content().string(not(containsString("Plain@123"))));
    }

    @Test
    void viewerCannotCreateConnection() throws Exception {
        String suffix = uuid();
        SysUser owner = createUser("cowner-" + suffix, "USER");
        SysUser viewer = createUser("cviewer-" + suffix, "USER");
        Team team = createTeam("cteam" + suffix, owner.getId());
        addMember(team.getId(), viewer.getId(), TeamRole.VIEWER);

        mockMvc.perform(post("/teams/{teamId}/connections", team.getId())
                        .with(user(principal(viewer)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "new-conn",
                                "jdbcUrl", "jdbc:hive2://127.0.0.1:10000/default",
                                "username", "hive",
                                "password", "Plain@123"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_ROLE_INSUFFICIENT"));
    }

    @Test
    void nonMemberCannotListConnections() throws Exception {
        String suffix = uuid();
        SysUser owner = createUser("nowner-" + suffix, "USER");
        SysUser outsider = createUser("nout-" + suffix, "USER");
        Team team = createTeam("nteam" + suffix, owner.getId());

        mockMvc.perform(get("/teams/{teamId}/connections", team.getId())
                        .with(user(principal(outsider))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TEAM_RESOURCE_NOT_FOUND"));
    }

    @Test
    void viewerCanTestConnectionWithMockedDriver() throws Exception {
        String suffix = uuid();
        SysUser owner = createUser("towner-" + suffix, "USER");
        SysUser viewer = createUser("tviewer-" + suffix, "USER");
        Team team = createTeam("tteam" + suffix, owner.getId());
        addMember(team.getId(), viewer.getId(), TeamRole.VIEWER);
        ClusterConnection connection = createConnection(team.getId(), owner.getId(), "tconn-" + suffix, 1, "Plain@123");
        when(hiveConnectionTester.test(anyString(), any(), any())).thenReturn(true);

        mockMvc.perform(post("/teams/{teamId}/connections/{cid}/test", team.getId(), connection.getId())
                        .with(user(principal(viewer)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data").value(true));
    }

    @Test
    void reencryptConvertsOldVersionsAndBlocksWritesWhileRunning() throws Exception {
        String suffix = uuid();
        SysUser owner = createUser("reowner-" + suffix, "USER");
        Team team = createTeam("reteam" + suffix, owner.getId());
        addMember(team.getId(), owner.getId(), TeamRole.ADMIN);
        ClusterConnection legacy = createConnection(team.getId(), owner.getId(), "reconn-" + suffix, 1, "Plain@123");
        SysUser admin = userMapper.findByUsername("admin");
        int totalConnectionsBefore = connectionMapper.findAll().size();
        int previousVersion = properties.getCrypto().getKeyVersion();
        properties.getCrypto().setKeyVersion(2);
        try {
            assertThat(reencryptState.tryStart()).isTrue();
            try {
                mockMvc.perform(post("/teams/{teamId}/connections", team.getId())
                                .with(user(principal(owner)))
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "name", "blocked-" + suffix,
                                        "jdbcUrl", "jdbc:hive2://127.0.0.1:10000/default",
                                        "password", "Plain@123"))))
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.code").value("REENCRYPT_IN_PROGRESS"));
            } finally {
                reencryptState.finish();
            }

            mockMvc.perform(post("/admin/crypto/reencrypt")
                            .with(user(principal(admin)))
                            .with(csrf()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value("OK"));

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (reencryptState.isActive() && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            assertThat(reencryptState.isActive()).isFalse();

            MvcResult statusResult = mockMvc.perform(get("/admin/crypto/status")
                            .with(user(principal(admin))))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode statusData = objectMapper.readTree(statusResult.getResponse().getContentAsString()).get("data");
            long totalCount = 0;
            for (JsonNode count : statusData) {
                totalCount += count.asLong();
            }
            assertThat(totalCount).isEqualTo(totalConnectionsBefore);
            assertThat(statusData.path("2").asLong()).isGreaterThanOrEqualTo(1);

            ClusterConnection updated = connectionMapper.findById(legacy.getId());
            assertThat(updated.getKeyVersion()).isEqualTo(2);
            assertThat(cryptoService.decrypt(team.getId(), 2, updated.getPasswordEnc())).isEqualTo("Plain@123");
        } finally {
            properties.getCrypto().setKeyVersion(previousVersion);
        }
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
        team.setDescription("test");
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

    private ClusterConnection createConnection(Long teamId, Long createdBy, String name,
                                               int keyVersion, String plaintext) {
        ClusterConnection connection = new ClusterConnection();
        connection.setTeamId(teamId);
        connection.setName(name);
        connection.setJdbcUrl("jdbc:hive2://127.0.0.1:10000/default");
        connection.setClusterRef("127.0.0.1:10000");
        connection.setUsername("hive");
        connection.setPasswordEnc(cryptoService.encrypt(teamId, keyVersion, plaintext));
        connection.setKeyVersion(keyVersion);
        connection.setExtraParams("{}");
        connection.setEnabled(true);
        connection.setMaxConcurrency(1);
        connection.setCreatedBy(createdBy);
        connection.setUpdatedBy(createdBy);
        connectionMapper.insert(connection);
        return connection;
    }

    private static DwmPrincipal principal(SysUser user) {
        return new DwmPrincipal(user.getId(), user.getUsername(), user.getGlobalRole(), user.getAuthSource());
    }

    private static String uuid() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }
}
