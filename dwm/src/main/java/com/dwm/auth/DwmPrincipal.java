package com.dwm.auth;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

public class DwmPrincipal implements UserDetails {

    private final Long userId;
    private final String username;
    private final String globalRole;
    private final String authSource;
    private final boolean mustChangePassword;

    public DwmPrincipal(Long userId, String username, String globalRole, String authSource) {
        this(userId, username, globalRole, authSource, false);
    }

    public DwmPrincipal(Long userId, String username, String globalRole, String authSource,
                        boolean mustChangePassword) {
        this.userId = userId;
        this.username = username;
        this.globalRole = globalRole;
        this.authSource = authSource;
        this.mustChangePassword = mustChangePassword;
    }

    public Long getUserId() {
        return userId;
    }

    public String getGlobalRole() {
        return globalRole;
    }

    public String getAuthSource() {
        return authSource;
    }

    public boolean isMustChangePassword() {
        return mustChangePassword;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + globalRole));
    }

    @Override
    public String getPassword() {
        return "";
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }
}
