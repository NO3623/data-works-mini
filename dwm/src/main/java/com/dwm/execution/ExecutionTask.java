package com.dwm.execution;

import java.time.Instant;

public class ExecutionTask {

    private Long id;
    private Long teamId;
    private Long repositoryId;
    private Long connectionId;
    private Long submitterId;
    private String sqlText;
    private String taskType = "READ";
    private String status = "QUEUED";
    private Long queueSeq;
    private int attempt;
    private Instant nextAttemptAt;
    private String waitReason;
    private Instant waitSince;
    private String lockKeys = "[]";
    private Long dagRunId;
    private Long dagNodeId;
    private Instant startedAt;
    private Instant finishedAt;
    private String errorCode;
    private String errorMessage;
    private String sourceKey;
    private String parserMode = "LEXICAL_FALLBACK";
    private Instant createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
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

    public Long getConnectionId() {
        return connectionId;
    }

    public void setConnectionId(Long connectionId) {
        this.connectionId = connectionId;
    }

    public Long getSubmitterId() {
        return submitterId;
    }

    public void setSubmitterId(Long submitterId) {
        this.submitterId = submitterId;
    }

    public String getSqlText() {
        return sqlText;
    }

    public void setSqlText(String sqlText) {
        this.sqlText = sqlText;
    }

    public String getTaskType() {
        return taskType;
    }

    public void setTaskType(String taskType) {
        this.taskType = taskType;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Long getQueueSeq() {
        return queueSeq;
    }

    public void setQueueSeq(Long queueSeq) {
        this.queueSeq = queueSeq;
    }

    public int getAttempt() {
        return attempt;
    }

    public void setAttempt(int attempt) {
        this.attempt = attempt;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public void setNextAttemptAt(Instant nextAttemptAt) {
        this.nextAttemptAt = nextAttemptAt;
    }

    public String getWaitReason() {
        return waitReason;
    }

    public void setWaitReason(String waitReason) {
        this.waitReason = waitReason;
    }

    public Instant getWaitSince() {
        return waitSince;
    }

    public void setWaitSince(Instant waitSince) {
        this.waitSince = waitSince;
    }

    public String getLockKeys() {
        return lockKeys;
    }

    public void setLockKeys(String lockKeys) {
        this.lockKeys = lockKeys;
    }

    public Long getDagRunId() {
        return dagRunId;
    }

    public void setDagRunId(Long dagRunId) {
        this.dagRunId = dagRunId;
    }

    public Long getDagNodeId() {
        return dagNodeId;
    }

    public void setDagNodeId(Long dagNodeId) {
        this.dagNodeId = dagNodeId;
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

    public String getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public String getSourceKey() {
        return sourceKey;
    }

    public void setSourceKey(String sourceKey) {
        this.sourceKey = sourceKey;
    }

    public String getParserMode() {
        return parserMode;
    }

    public void setParserMode(String parserMode) {
        this.parserMode = parserMode;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
