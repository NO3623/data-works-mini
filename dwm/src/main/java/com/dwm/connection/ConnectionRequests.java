package com.dwm.connection;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Map;

public final class ConnectionRequests {

    private ConnectionRequests() {
    }

    public record CreateConnectionRequest(
            @NotBlank @Size(max = 128) String name,
            @NotBlank @Size(max = 512) String jdbcUrl,
            String username,
            String password,
            Map<String, Object> extraParams,
            Boolean enabled,
            @Min(1) @Max(3) Integer maxConcurrency) {
    }

    public record UpdateConnectionRequest(
            @NotBlank @Size(max = 128) String name,
            @NotBlank @Size(max = 512) String jdbcUrl,
            String username,
            String password,
            Map<String, Object> extraParams,
            Boolean enabled,
            @Min(1) @Max(3) Integer maxConcurrency) {
    }
}
