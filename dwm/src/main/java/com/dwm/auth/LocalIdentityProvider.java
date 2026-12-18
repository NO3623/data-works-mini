package com.dwm.auth;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.user.SysUser;
import com.dwm.user.SysUserMapper;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
public class LocalIdentityProvider implements IdentityProvider {

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;

    public LocalIdentityProvider(SysUserMapper userMapper, PasswordEncoder passwordEncoder) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public DwmPrincipal authenticate(String username, String password) {
        SysUser user = userMapper.findByUsername(username);
        if (user == null || !passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new DwmException(ErrorCode.INVALID_CREDENTIALS, ErrorCode.INVALID_CREDENTIALS.getDefaultMessage());
        }
        if (!user.isEnabled()) {
            throw new DwmException(ErrorCode.USER_DISABLED, ErrorCode.USER_DISABLED.getDefaultMessage());
        }
        return toPrincipal(user);
    }

    @Override
    public Optional<DwmPrincipal> findByUsername(String username) {
        SysUser user = userMapper.findByUsername(username);
        return user == null ? Optional.empty() : Optional.of(toPrincipal(user));
    }

    @Override
    public DwmPrincipal linkAccount(DwmPrincipal localPrincipal, String externalSubject) {
        // Local provider does not link external accounts; reserved for SSO implementation.
        return localPrincipal;
    }

    private DwmPrincipal toPrincipal(SysUser user) {
        return new DwmPrincipal(user.getId(), user.getUsername(), user.getGlobalRole(),
                user.getAuthSource(), user.isMustChangePassword());
    }
}
