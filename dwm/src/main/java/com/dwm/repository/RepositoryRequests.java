package com.dwm.repository;

import jakarta.validation.constraints.NotBlank;

import java.util.Map;

public final class RepositoryRequests {

    private RepositoryRequests() {
    }

    public record CreateRepositoryRequest(
            @NotBlank String name,
            String description,
            Long defaultConnectionId,
            Map<String, Object> layout) {
    }

    public record UpdateRepositoryRequest(
            @NotBlank String name,
            String description,
            Long defaultConnectionId,
            Map<String, Object> layout) {
    }

    public record CopyRepositoryRequest(Long targetProjectId, String name) {
    }
}
