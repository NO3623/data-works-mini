package com.dwm.security;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    private final TeamAccessGuard teamAccessGuard;

    public WebMvcConfig(TeamAccessGuard teamAccessGuard) {
        this.teamAccessGuard = teamAccessGuard;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new TeamRoleInterceptor(teamAccessGuard));
    }
}
