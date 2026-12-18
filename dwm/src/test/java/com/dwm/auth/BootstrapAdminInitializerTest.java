package com.dwm.auth;

import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BootstrapAdminInitializerTest {

    @Mock
    private SysUserMapper userMapper;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Test
    void createsAdminFromEnvironmentWhenNoAdminExists() {
        when(userMapper.countAdmins()).thenReturn(0L);
        when(passwordEncoder.encode("Admin@123")).thenReturn("hashed");

        new BootstrapAdminInitializer(userMapper, passwordEncoder, "Admin@123").run(null);

        ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
        verify(userMapper).insert(captor.capture());
        assertThat(captor.getValue().getUsername()).isEqualTo("admin");
        assertThat(captor.getValue().getGlobalRole()).isEqualTo("ADMIN");
        assertThat(captor.getValue().getAuthSource()).isEqualTo("LOCAL");
        assertThat(captor.getValue().getPasswordHash()).isEqualTo("hashed");
        assertThat(captor.getValue().isMustChangePassword()).isTrue();
    }

    @Test
    void existingAdminIsNotRecreatedWhenEnvironmentIsStillSet() {
        when(userMapper.countAdmins()).thenReturn(1L);

        new BootstrapAdminInitializer(userMapper, passwordEncoder, "Admin@123").run(null);

        verify(userMapper, never()).insert(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void missingEnvironmentFailsWhenNoAdminExists() {
        when(userMapper.countAdmins()).thenReturn(0L);

        assertThatThrownBy(() -> new BootstrapAdminInitializer(userMapper, passwordEncoder, "").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DWM_BOOTSTRAP_ADMIN_PASSWORD");
    }
}
