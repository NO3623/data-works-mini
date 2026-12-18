package com.dwm.auth;

import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class BootstrapAdminInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BootstrapAdminInitializer.class);

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final String bootstrapPassword;

    public BootstrapAdminInitializer(SysUserMapper userMapper,
                                     PasswordEncoder passwordEncoder,
                                     @Value("${DWM_BOOTSTRAP_ADMIN_PASSWORD:}") String bootstrapPassword) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.bootstrapPassword = bootstrapPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        long adminCount = userMapper.countAdmins();
        if (adminCount > 0) {
            if (bootstrapPassword != null && !bootstrapPassword.isBlank()) {
                log.warn("DWM_BOOTSTRAP_ADMIN_PASSWORD is still set although an ADMIN already exists; remove it from .env");
            }
            return;
        }
        if (bootstrapPassword == null || bootstrapPassword.isBlank()) {
            throw new IllegalStateException(
                    "No ADMIN exists in dwm.sys_user and DWM_BOOTSTRAP_ADMIN_PASSWORD is missing");
        }
        SysUser admin = new SysUser();
        admin.setUsername("admin");
        admin.setPasswordHash(passwordEncoder.encode(bootstrapPassword));
        admin.setDisplayName("Administrator");
        admin.setEnabled(true);
        admin.setGlobalRole("ADMIN");
        admin.setAuthSource("LOCAL");
        admin.setMustChangePassword(true);
        userMapper.insert(admin);
        log.info("Bootstrap admin 'admin' created; force password change on first login");
    }
}
