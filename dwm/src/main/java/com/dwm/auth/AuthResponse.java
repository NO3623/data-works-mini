package com.dwm.auth;

public record AuthResponse(DwmPrincipal principal, boolean mustChangePassword) {
}
