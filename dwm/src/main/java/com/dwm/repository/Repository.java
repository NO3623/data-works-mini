package com.dwm.repository;

import java.time.LocalDateTime;

public class Repository {

    private Long id;
    private Long projectId;
    private String name;
    private String description;
    private Long defaultConnectionId;
    private String layout = "{}";
    private LocalDateTime deletedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getProjectId() {
        return projectId;
    }

    public void setProjectId(Long projectId) {
        this.projectId = projectId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Long getDefaultConnectionId() {
        return defaultConnectionId;
    }

    public void setDefaultConnectionId(Long defaultConnectionId) {
        this.defaultConnectionId = defaultConnectionId;
    }

    public String getLayout() {
        return layout;
    }

    public void setLayout(String layout) {
        this.layout = layout;
    }

    public LocalDateTime getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(LocalDateTime deletedAt) {
        this.deletedAt = deletedAt;
    }
}
