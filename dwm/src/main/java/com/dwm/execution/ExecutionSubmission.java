package com.dwm.execution;

/** Shared submission shape for manual HQL runs and DAG node task creation. */
public record ExecutionSubmission(
        Long teamId,
        Long repositoryId,
        Long connectionId,
        Long submitterId,
        String sqlText,
        String defaultDb,
        boolean confirmDanger,
        boolean platformAdmin,
        String sourceKey,
        Long dagRunId,
        Long dagNodeId,
        int attempt) {
}
