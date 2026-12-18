package com.dwm.auth;

import java.util.Optional;

public interface IdentityProvider {

    DwmPrincipal authenticate(String username, String password);

    Optional<DwmPrincipal> findByUsername(String username);

    DwmPrincipal linkAccount(DwmPrincipal localPrincipal, String externalSubject);
}
