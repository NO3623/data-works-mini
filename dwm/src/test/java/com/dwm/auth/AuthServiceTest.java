package com.dwm.auth;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.team.TeamMemberMapper;
import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AuthServiceTest {

    @Autowired
    private AuthService authService;

    @Autowired
    private SysUserMapper userMapper;

    @Autowired
    private TeamMemberMapper memberMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void registerCreatesUserWithUserRoleAndNoTeams() {
        AuthResponse response = authService.register("alice", "Passw0rd!", "Alice");

        assertThat(response.principal().getGlobalRole()).isEqualTo("USER");
        assertThat(response.mustChangePassword()).isFalse();

        SysUser stored = userMapper.findByUsername("alice");
        assertThat(stored).isNotNull();
        assertThat(stored.getPasswordHash()).isNotEqualTo("Passw0rd!");
        assertThat(passwordEncoder.matches("Passw0rd!", stored.getPasswordHash())).isTrue();
        assertThat(memberMapper.findByUser(stored.getId())).isEmpty();
    }

    @Test
    void duplicateUsernameIsRejected() {
        authService.register("bob", "Passw0rd!", "Bob");

        assertThatThrownBy(() -> authService.register("bob", "Passw0rd!", "Bob Again"))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.USERNAME_TAKEN));
    }
}
