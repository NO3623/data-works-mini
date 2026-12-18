package com.dwm.auth;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import com.dwm.security.AuditService;
import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

@Service
public class AuthService {

    private final DwmProperties properties;
    private final SysUserMapper userMapper;
    private final IdentityProvider identityProvider;
    private final PasswordEncoder passwordEncoder;
    private final LoginAttemptLimiter loginAttemptLimiter;
    private final AuditService auditService;
    private final SecurityContextRepository securityContextRepository;

    public AuthService(DwmProperties properties,
                       SysUserMapper userMapper,
                       IdentityProvider identityProvider,
                       PasswordEncoder passwordEncoder,
                       LoginAttemptLimiter loginAttemptLimiter,
                       AuditService auditService,
                       SecurityContextRepository securityContextRepository) {
        this.properties = properties;
        this.userMapper = userMapper;
        this.identityProvider = identityProvider;
        this.passwordEncoder = passwordEncoder;
        this.loginAttemptLimiter = loginAttemptLimiter;
        this.auditService = auditService;
        this.securityContextRepository = securityContextRepository;
    }

    @Transactional
    public AuthResponse register(String username, String password, String displayName) {
        if (!properties.getAuth().isRegisterEnabled() || properties.getAuth().isSsoEnabled()) {
            throw new DwmException(ErrorCode.FORBIDDEN, "本地注册已关闭");
        }
        if (userMapper.countByUsername(username) > 0) {
            throw new DwmException(ErrorCode.USERNAME_TAKEN, "用户名已存在");
        }
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setDisplayName(displayName);
        user.setEnabled(true);
        user.setGlobalRole("USER");
        user.setAuthSource("LOCAL");
        user.setMustChangePassword(false);
        userMapper.insert(user);

        DwmPrincipal principal = new DwmPrincipal(user.getId(), user.getUsername(),
                user.getGlobalRole(), user.getAuthSource());
        auditService.record(null, "USER_REGISTER", "sys_user", String.valueOf(user.getId()),
                "INFO", Map.of("username", username));
        return new AuthResponse(principal, false);
    }

    public AuthResponse login(String username, String password,
                              HttpServletRequest request, HttpServletResponse response) {
        if (!properties.getAuth().isLocalLoginEnabled()) {
            throw new DwmException(ErrorCode.FORBIDDEN, "本地登录已关闭");
        }
        loginAttemptLimiter.ensureAllowed(username);
        DwmPrincipal principal;
        try {
            principal = identityProvider.authenticate(username, password);
        } catch (DwmException ex) {
            loginAttemptLimiter.recordFailure(username);
            auditService.record(null, "LOGIN_FAILURE", "sys_user", username, "WARN",
                    Map.of("username", username, "errorCode", ex.getErrorCode().name()));
            throw ex;
        }
        loginAttemptLimiter.clear(username);

        request.getSession();
        request.changeSessionId();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, principal.getAuthorities()));
        securityContextRepository.saveContext(context, request, response);
        SecurityContextHolder.setContext(context);

        auditService.record(null, "LOGIN_SUCCESS", "sys_user", username, "INFO",
                Map.of("username", username));
        SysUser user = userMapper.findById(principal.getUserId());
        return new AuthResponse(principal, user != null && user.isMustChangePassword());
    }

    public void logout(HttpServletRequest request) {
        auditService.record(null, "LOGOUT", "sys_user", currentUsername(), "INFO", Map.of());
        jakarta.servlet.http.HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
    }

    @Transactional
    public void changePassword(String oldPassword, String newPassword) {
        DwmPrincipal principal = currentPrincipal();
        SysUser user = userMapper.findById(principal.getUserId());
        if (user == null) {
            throw new DwmException(ErrorCode.UNAUTHORIZED, "用户不存在");
        }
        if (!passwordEncoder.matches(oldPassword, user.getPasswordHash())) {
            throw new DwmException(ErrorCode.INVALID_CREDENTIALS, "原密码错误");
        }
        userMapper.updatePassword(user.getId(), passwordEncoder.encode(newPassword), false);
        auditService.record(null, "PASSWORD_CHANGED", "sys_user", String.valueOf(user.getId()),
                "INFO", Map.of("username", user.getUsername()));
    }

    public AuthResponse currentUser(Authentication authentication) {
        DwmPrincipal principal = principalOf(authentication);
        SysUser user = userMapper.findById(principal.getUserId());
        return new AuthResponse(principal, user != null && user.isMustChangePassword());
    }

    private DwmPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        DwmPrincipal principal = principalOf(authentication);
        return principal;
    }

    private String currentUsername() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication == null ? "anonymous" : authentication.getName();
    }

    private DwmPrincipal principalOf(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof DwmPrincipal principal)) {
            throw new DwmException(ErrorCode.UNAUTHORIZED, ErrorCode.UNAUTHORIZED.getDefaultMessage());
        }
        return principal;
    }
}
