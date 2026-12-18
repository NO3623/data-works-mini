package com.dwm.security;

import com.dwm.auth.AuthService;
import com.dwm.auth.IdentityProvider;
import com.dwm.auth.LoginAttemptLimiter;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.AuthStartupValidator;
import com.dwm.config.DwmProperties;
import com.dwm.team.TeamRoleResolver;
import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.SecurityContextRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SsoRulesTest {

    @Mock
    private SysUserMapper userMapper;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private IdentityProvider identityProvider;

    @Mock
    private LoginAttemptLimiter loginAttemptLimiter;

    @Mock
    private AuditService auditService;

    @Mock
    private SecurityContextRepository securityContextRepository;

    @Mock
    private TeamRoleResolver teamRoleResolver;

    @Test
    void ssoWithLocalLoginDisabledFailsStartup() {
        DwmProperties properties = new DwmProperties();
        properties.getAuth().setSsoEnabled(true);
        properties.getAuth().setLocalLoginEnabled(false);

        assertThatThrownBy(() -> new AuthStartupValidator(properties).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("local-login-enabled");
    }

    @Test
    void ssoForcesLocalRegistrationOff() {
        DwmProperties properties = new DwmProperties();
        properties.getAuth().setSsoEnabled(true);
        AuthService authService = authService(properties);

        assertThatThrownBy(() -> authService.register("dave", "Passw0rd!", "Dave"))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void lastLocalAdminCannotBeDisabled() {
        DwmProperties properties = new DwmProperties();
        UserServiceStub userService = new UserServiceStub(properties);
        SysUser admin = localAdmin();
        when(userMapper.findById(1L)).thenReturn(admin);
        when(userMapper.countEnabledLocalAdmins()).thenReturn(1L);

        assertThatThrownBy(() -> userService.service().updateEnabled(1L, false))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.LAST_LOCAL_ADMIN));
    }

    @Test
    void lastLocalAdminCannotBeDowngraded() {
        DwmProperties properties = new DwmProperties();
        UserServiceStub userService = new UserServiceStub(properties);
        SysUser admin = localAdmin();
        when(userMapper.findById(1L)).thenReturn(admin);
        when(userMapper.countEnabledLocalAdmins()).thenReturn(1L);

        assertThatThrownBy(() -> userService.service().updateGlobalRole(1L, "USER"))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> assertThat(((DwmException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.LAST_LOCAL_ADMIN));
    }

    private AuthService authService(DwmProperties properties) {
        return new AuthService(properties, userMapper, identityProvider, passwordEncoder,
                loginAttemptLimiter, auditService, securityContextRepository);
    }

    private SysUser localAdmin() {
        SysUser user = new SysUser();
        user.setId(1L);
        user.setUsername("admin");
        user.setGlobalRole("ADMIN");
        user.setAuthSource("LOCAL");
        user.setEnabled(true);
        return user;
    }

    private final class UserServiceStub {
        private final com.dwm.user.UserService service;

        private UserServiceStub(DwmProperties properties) {
            this.service = new com.dwm.user.UserService(userMapper, passwordEncoder,
                    auditService, teamRoleResolver, properties);
        }

        private com.dwm.user.UserService service() {
            return service;
        }
    }
}
