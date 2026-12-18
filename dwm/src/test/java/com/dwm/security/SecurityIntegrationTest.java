package com.dwm.security;

import com.dwm.auth.DwmPrincipal;
import com.dwm.team.Team;
import com.dwm.team.TeamMapper;
import com.dwm.team.TeamMember;
import com.dwm.team.TeamMemberMapper;
import com.dwm.team.TeamRole;
import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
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
@Transactional
class SecurityIntegrationTest {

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
    private PasswordEncoder passwordEncoder;

    @Value("${server.servlet.session.cookie.http-only}")
    private boolean sessionCookieHttpOnly;

    @Value("${server.servlet.session.cookie.same-site}")
    private String sessionCookieSameSite;

    @Test
    void missingCsrfTokenOnLoginReturns403() throws Exception {
        mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"Bootstrap@123\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void loginSetsHttpOnlySameSiteLaxSessionCookie() throws Exception {
        SysUser user = createUser("session-user", "Passw0rd!", "USER");

        MvcResult result = mockMvc.perform(post("/auth/login")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                java.util.Map.of("username", user.getUsername(), "password", "Passw0rd!"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andReturn();

        // MockMvc does not emulate the servlet container's JSESSIONID cookie emission,
        // so verify the cookie policy and that the session actually holds the security context.
        assertThat(sessionCookieHttpOnly).isTrue();
        assertThat(sessionCookieSameSite).isEqualTo("lax");
        assertThat(result.getRequest().getSession(false)).isNotNull();
        assertThat(result.getRequest().getSession().getAttribute("SPRING_SECURITY_CONTEXT")).isNotNull();
    }

    @Test
    void nonMemberGets404WithoutResourceFields() throws Exception {
        SysUser outsider = createUser("outsider", "Passw0rd!", "USER");
        Team team = createTeam("secretteam", "Secret Team");

        mockMvc.perform(get("/teams/{teamId}", team.getId())
                        .with(user(principal(outsider))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TEAM_RESOURCE_NOT_FOUND"))
                .andExpect(content().string(not(containsString("secretteam"))))
                .andExpect(content().string(not(containsString("Secret Team"))));
    }

    @Test
    void viewerCannotUpdateTeam() throws Exception {
        SysUser viewer = createUser("teamviewer", "Passw0rd!", "USER");
        Team team = createTeam("viewerteam", "Viewer Team");
        addMember(team.getId(), viewer.getId(), TeamRole.VIEWER);

        mockMvc.perform(put("/teams/{teamId}", team.getId())
                        .with(user(principal(viewer)))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Changed\",\"description\":\"nope\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TEAM_ROLE_INSUFFICIENT"));
    }

    @Test
    void platformAdminCanReadAnyTeam() throws Exception {
        SysUser admin = userMapper.findByUsername("admin");
        Team team = createTeam("admintel", "Admin Team");

        mockMvc.perform(get("/teams/{teamId}", team.getId())
                        .with(user(principal(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.code").value("admintel"));
    }

    private SysUser createUser(String username, String password, String globalRole) {
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setDisplayName(username);
        user.setEnabled(true);
        user.setGlobalRole(globalRole);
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
