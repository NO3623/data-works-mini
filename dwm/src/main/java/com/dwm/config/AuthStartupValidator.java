package com.dwm.config;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class AuthStartupValidator {

    private static final Logger log = LoggerFactory.getLogger(AuthStartupValidator.class);

    private final DwmProperties properties;

    public AuthStartupValidator(DwmProperties properties) {
        this.properties = properties;
    }

    @PostConstruct
    public void validate() {
        DwmProperties.AuthProperties auth = properties.getAuth();
        if (auth.isSsoEnabled() && !auth.isLocalLoginEnabled()) {
            throw new IllegalStateException(
                    "dwm.auth.sso-enabled=true requires dwm.auth.local-login-enabled=true for the emergency admin");
        }
        if (auth.isSsoEnabled() && auth.isRegisterEnabled()) {
            log.warn("dwm.auth.sso-enabled=true: local registration is forced off at runtime");
        }
    }
}
