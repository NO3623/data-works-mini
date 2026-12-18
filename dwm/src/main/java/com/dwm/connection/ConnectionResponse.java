package com.dwm.connection;

import java.util.Map;

public record ConnectionResponse(
        Long id,
        String name,
        String username,
        String jdbcUrl,
        String clusterRef,
        boolean enabled,
        int keyVersion,
        boolean passwordSet,
        int maxConcurrency,
        Map<String, Object> extraParams) {
}
