package com.dwm.user;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import com.dwm.security.AuditService;
import com.dwm.team.TeamRoleResolver;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
@Transactional(readOnly = true)
public class UserService {

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final TeamRoleResolver roleResolver;
    private final DwmProperties properties;

    public UserService(SysUserMapper userMapper,
                       PasswordEncoder passwordEncoder,
                       AuditService auditService,
                       TeamRoleResolver roleResolver,
                       DwmProperties properties) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.roleResolver = roleResolver;
        this.properties = properties;
    }

    public List<SysUser> listUsers() {
        return userMapper.findAll();
    }

    public SysUser findUser(Long id) {
        SysUser user = userMapper.findById(id);
        if (user == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        return user;
    }

    @Transactional
    public SysUser createUser(String username, String password, String displayName, String globalRole) {
        if (userMapper.countByUsername(username) > 0) {
            throw new DwmException(ErrorCode.USERNAME_TAKEN, "用户名已存在");
        }
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setDisplayName(displayName);
        user.setEnabled(true);
        user.setGlobalRole(normalizeGlobalRole(globalRole));
        user.setAuthSource("LOCAL");
        user.setMustChangePassword(true);
        userMapper.insert(user);
        auditService.record(null, "USER_CREATED", "sys_user", String.valueOf(user.getId()),
                "INFO", Map.of("username", username));
        return user;
    }

    @Transactional
    public void updateEnabled(Long id, boolean enabled) {
        SysUser user = findUser(id);
        if (!enabled && isLastEnabledLocalAdmin(user)) {
            throw new DwmException(ErrorCode.LAST_LOCAL_ADMIN, "不能禁用最后一个本地管理员");
        }
        userMapper.updateEnabled(id, enabled);
        roleResolver.evict(id);
        auditService.record(null, "USER_ENABLED_CHANGED", "sys_user", String.valueOf(id),
                "INFO", Map.of("enabled", enabled));
    }

    @Transactional
    public void updateGlobalRole(Long id, String globalRole) {
        SysUser user = findUser(id);
        String normalized = normalizeGlobalRole(globalRole);
        if ("ADMIN".equals(user.getGlobalRole()) && !"ADMIN".equals(normalized)
                && isLastEnabledLocalAdmin(user)) {
            throw new DwmException(ErrorCode.LAST_LOCAL_ADMIN, "不能降级最后一个本地管理员");
        }
        userMapper.updateGlobalRole(id, normalized);
        roleResolver.evict(id);
        auditService.record(null, "USER_ROLE_CHANGED", "sys_user", String.valueOf(id),
                "INFO", Map.of("globalRole", normalized));
    }

    private boolean isLastEnabledLocalAdmin(SysUser user) {
        return "ADMIN".equals(user.getGlobalRole())
                && "LOCAL".equalsIgnoreCase(user.getAuthSource())
                && user.isEnabled()
                && userMapper.countEnabledLocalAdmins() <= 1;
    }

    private String normalizeGlobalRole(String globalRole) {
        if (globalRole == null || globalRole.isBlank()) {
            return "USER";
        }
        String value = globalRole.trim().toUpperCase();
        if (!value.equals("ADMIN") && !value.equals("USER")) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "globalRole 只能是 ADMIN 或 USER");
        }
        return value;
    }

    public boolean isSsoEnabled() {
        return properties.getAuth().isSsoEnabled();
    }
}
