package com.dwm.project;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class ProjectRequests {

    private ProjectRequests() {
    }

    public record CreateProjectRequest(
            @NotBlank @Pattern(regexp = "^[a-z][a-z0-9_]{1,30}$") String code,
            @NotBlank @Size(max = 128) String name,
            String description) {
    }

    public record UpdateProjectRequest(@NotBlank String name, String description) {
    }
}
