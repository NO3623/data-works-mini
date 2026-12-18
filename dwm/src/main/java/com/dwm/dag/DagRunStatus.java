package com.dwm.dag;

/** DAG 运行状态。PAUSED 不是终态。 */
public enum DagRunStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    SUCCESS,
    FAILED,
    PARTIAL_SUCCESS,
    CANCELLED,
    INTERRUPTED;

    public boolean isActive() {
        return this == QUEUED || this == RUNNING || this == PAUSED;
    }

    public boolean isTerminal() {
        return this == SUCCESS || this == FAILED || this == PARTIAL_SUCCESS
                || this == CANCELLED || this == INTERRUPTED;
    }

    /** 终态聚合优先级：FAILED > CANCELLED > INTERRUPTED > PARTIAL_SUCCESS > SUCCESS。 */
    public int terminalPriority() {
        return switch (this) {
            case FAILED -> 0;
            case CANCELLED -> 1;
            case INTERRUPTED -> 2;
            case PARTIAL_SUCCESS -> 3;
            case SUCCESS -> 4;
            default -> 99;
        };
    }

    public static DagRunStatus parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
    }
}
