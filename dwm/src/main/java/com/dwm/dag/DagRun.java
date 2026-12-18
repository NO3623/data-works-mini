package com.dwm.dag;

import java.time.Instant;

public class DagRun {

    private Long id;
    private Long dagId;
    private int dagVersion;
    private Long teamId;
    private Long repositoryId;
    private String graphSnapshot = "{}";
    private String status = "QUEUED";
    private String params = "{}";
    private Long triggeredBy;
    private Long rerunOf;
    private String rerunMode;
    private Instant startedAt;
    private Instant finishedAt;
    private Long createdBy;
    private Long updatedBy;
    private Instant createdAt;
    private Instant updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getDagId() {
        return dagId;
    }

    public void setDagId(Long dagId) {
        this.dagId = dagId;
    }

    public int getDagVersion() {
        return dagVersion;
    }

    public void setDagVersion(int dagVersion) {
        this.dagVersion = dagVersion;
    }

    public Long getTeamId() {
        return teamId;
    }

    public void setTeamId(Long teamId) {
        this.teamId = teamId;
    }

    public Long getRepositoryId() {
        return repositoryId;
    }

    public void setRepositoryId(Long repositoryId) {
        this.repositoryId = repositoryId;
    }

    public String getGraphSnapshot() {
        return graphSnapshot;
    }

    public void setGraphSnapshot(String graphSnapshot) {
        this.graphSnapshot = graphSnapshot;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getParams() {
        return params;
    }

    public void setParams(String params) {
        this.params = params;
    }

    public Long getTriggeredBy() {
        return triggeredBy;
    }

    public void setTriggeredBy(Long triggeredBy) {
        this.triggeredBy = triggeredBy;
    }

    public Long getRerunOf() {
        return rerunOf;
    }

    public void setRerunOf(Long rerunOf) {
        this.rerunOf = rerunOf;
    }

    public String getRerunMode() {
        return rerunMode;
    }

    public void setRerunMode(String rerunMode) {
        this.rerunMode = rerunMode;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(Long createdBy) {
        this.createdBy = createdBy;
    }

    public Long getUpdatedBy() {
        return updatedBy;
    }

    public void setUpdatedBy(Long updatedBy) {
        this.updatedBy = updatedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
