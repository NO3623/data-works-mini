package com.dwm.team;

import com.dwm.auth.DwmPrincipal;
import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class TeamIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SysUserMapper userMapper;

    @Autowired
    private TeamMapper teamMapper;

    @Autowired
    private TeamMemberMapper memberMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TeamRoleResolver roleResolver;

    @BeforeEach
    void clearRoleCache() {
        roleResolver.clear();
    }

    @Test
    void createTeamMakesCreatorAdminAndAddMemberByNickname() throws Exception {
        SysUser admin = createUser("teamadmin1", "Team Admin");
        SysUser tester = createUser("teamtester1", "测试小王");

        MvcResult created = mockMvc.perform(post("/teams")
                        .with(user(principal(admin)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"team_alpha\",\"name\":\"Alpha Team\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.code").value("team_alpha"))
                .andReturn();
        long teamId = ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.data.id")).longValue();

        mockMvc.perform(get("/teams/{teamId}/members", teamId).with(user(principal(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].userId").value(admin.getId()))
                .andExpect(jsonPath("$.data[0].teamRole").value("ADMIN"))
                .andExpect(jsonPath("$.data[0].nickname").value("Team Admin"));

        mockMvc.perform(post("/teams/{teamId}/members", teamId)
                        .with(user(principal(admin)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"测试小王\",\"teamRole\":\"TESTER\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.userId").value(tester.getId()))
                .andExpect(jsonPath("$.data.nickname").value("测试小王"))
                .andExpect(jsonPath("$.data.username").value("teamtester1"))
                .andExpect(jsonPath("$.data.teamRole").value("TESTER"));

        mockMvc.perform(get("/teams/{teamId}/members", teamId).with(user(principal(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[1].nickname").value("测试小王"))
                .andExpect(jsonPath("$.data[1].teamRole").value("TESTER"));

        // 同一用户不能重复添加
        mockMvc.perform(post("/teams/{teamId}/members", teamId)
                        .with(user(principal(admin)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"测试小王\",\"teamRole\":\"VIEWER\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void addMemberSupportsUsernameFallbackAndRejectsUnknownOrAmbiguousNicknames() throws Exception {
        SysUser admin = createUser("teamadmin2", "管理员甲");
        SysUser legacy = createUser("legacy_user", null);
        SysUser dup1 = createUser("dupuser1", "重名用户");
        createUser("dupuser2", "重名用户");
        Team team = createTeam("team_beta", "Beta Team");
        addMember(team.getId(), admin.getId(), TeamRole.ADMIN);

        // 未设置昵称的历史用户：回退按用户名匹配
        mockMvc.perform(post("/teams/{teamId}/members", team.getId())
                        .with(user(principal(admin)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"legacy_user\",\"teamRole\":\"VIEWER\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.userId").value(legacy.getId()))
                .andExpect(jsonPath("$.data.teamRole").value("VIEWER"));

        // 不存在的昵称
        mockMvc.perform(post("/teams/{teamId}/members", team.getId())
                        .with(user(principal(admin)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"不存在的昵称\",\"teamRole\":\"VIEWER\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        // 昵称重名需要明确报错
        mockMvc.perform(post("/teams/{teamId}/members", team.getId())
                        .with(user(principal(admin)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"重名用户\",\"teamRole\":\"VIEWER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("多个昵称")));

        // 无效角色
        mockMvc.perform(post("/teams/{teamId}/members", team.getId())
                        .with(user(principal(admin)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"" + dup1.getUsername() + "\",\"teamRole\":\"OWNER\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("无效的团队角色")));
    }

    @Test
    void soleAdminCannotBeDemotedOrRemovedUntilAnotherAdminExists() throws Exception {
        SysUser admin = createUser("soleadmin", "唯一管理员");
        SysUser second = createUser("secondadmin", "第二管理员");
        Team team = createTeam("team_gamma", "Gamma Team");
        addMember(team.getId(), admin.getId(), TeamRole.ADMIN);

        mockMvc.perform(patch("/teams/{teamId}/members/{userId}/role", team.getId(), admin.getId())
                        .with(user(principal(admin)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teamRole\":\"DEVELOPER\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LAST_TEAM_ADMIN"));

        mockMvc.perform(delete("/teams/{teamId}/members/{userId}", team.getId(), admin.getId())
                        .with(user(principal(admin)))
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LAST_TEAM_ADMIN"));

        // 添加第二管理员后，第一位管理员可以被降级
        addMember(team.getId(), second.getId(), TeamRole.ADMIN);
        roleResolver.clear();
        mockMvc.perform(patch("/teams/{teamId}/members/{userId}/role", team.getId(), admin.getId())
                        .with(user(principal(admin)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teamRole\":\"DEVELOPER\"}"))
                .andExpect(status().isOk());

        // 现在第二位是唯一管理员，不能再降级或移除
        roleResolver.clear();
        mockMvc.perform(patch("/teams/{teamId}/members/{userId}/role", team.getId(), second.getId())
                        .with(user(principal(second)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teamRole\":\"VIEWER\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LAST_TEAM_ADMIN"));

        mockMvc.perform(delete("/teams/{teamId}/members/{userId}", team.getId(), second.getId())
                        .with(user(principal(second)))
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LAST_TEAM_ADMIN"));
    }

    @Test
    void testerCanReadButCannotManageAssetsOrTeam() throws Exception {
        SysUser admin = createUser("teamadmin4", "管理员丁");
        SysUser tester = createUser("testerteam", "测试专员");
        Team team = createTeam("team_delta", "Delta Team");
        addMember(team.getId(), admin.getId(), TeamRole.ADMIN);
        addMember(team.getId(), tester.getId(), TeamRole.TESTER);

        mockMvc.perform(get("/teams/{teamId}/projects", team.getId()).with(user(principal(tester))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/teams/{teamId}/projects", team.getId())
                        .with(user(principal(tester)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"tester_proj\",\"name\":\"Tester Project\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_ROLE_INSUFFICIENT"));

        mockMvc.perform(put("/teams/{teamId}", team.getId())
                        .with(user(principal(tester)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Hacked\",\"description\":\"nope\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_ROLE_INSUFFICIENT"));
    }

    @Test
    void testerCanSubmitReadExecutionButViewerCannot() throws Exception {
        SysUser admin = createUser("teamadmin5", "管理员戊");
        SysUser tester = createUser("testerexec", "执行测试员");
        SysUser viewer = createUser("viewerexec", "只读观察员");
        Team team = createTeam("team_epsilon", "Epsilon Team");
        addMember(team.getId(), admin.getId(), TeamRole.ADMIN);
        addMember(team.getId(), tester.getId(), TeamRole.TESTER);
        addMember(team.getId(), viewer.getId(), TeamRole.VIEWER);

        // 创建一个项目与代码库用于提交执行（需要 DEVELOPER，由平台 ADMIN 身份创建）
        SysUser platformAdmin = userMapper.findByUsername("admin");
        MvcResult projectRes = mockMvc.perform(post("/teams/{teamId}/projects", team.getId())
                        .with(user(principal(platformAdmin)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"exec_proj\",\"name\":\"Exec Project\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long projectId = ((Number) JsonPath.read(projectRes.getResponse().getContentAsString(), "$.data.id")).longValue();

        MvcResult repoRes = mockMvc.perform(post("/teams/{teamId}/projects/{projectId}/repositories",
                        team.getId(), projectId)
                        .with(user(principal(platformAdmin)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"exec_repo\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long repositoryId = ((Number) JsonPath.read(repoRes.getResponse().getContentAsString(), "$.data.id")).longValue();

        String body = "{\"sqlText\":\"SELECT 1\"}";

        // TESTER 通过角色校验（后续因未指定连接返回 400，而不是 403）
        mockMvc.perform(post("/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/executions",
                        team.getId(), projectId, repositoryId)
                        .with(user(principal(tester)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        mockMvc.perform(post("/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/executions",
                        team.getId(), projectId, repositoryId)
                        .with(user(principal(viewer)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_ROLE_INSUFFICIENT"));
    }

    private SysUser createUser(String username, String displayName) {
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode("Passw0rd!"));
        user.setDisplayName(displayName);
        user.setEnabled(true);
        user.setGlobalRole("USER");
        user.setAuthSource("LOCAL");
        userMapper.insert(user);
        return user;
    }

    private Team createTeam(String code, String name) {
        Team team = new Team();
        team.setCode(code);
        team.setName(name);
        team.setDescription("test team");
        team.setCreatedBy(1L);
        teamMapper.insert(team);
        return team;
    }

    private void addMember(Long teamId, Long userId, TeamRole role) {
        TeamMember member = new TeamMember();
        member.setTeamId(teamId);
        member.setUserId(userId);
        member.setTeamRole(role.name());
        memberMapper.insert(member);
    }

    private static DwmPrincipal principal(SysUser user) {
        return new DwmPrincipal(user.getId(), user.getUsername(), user.getGlobalRole(), user.getAuthSource());
    }
}
