package com.dwm.dag;

/** DAG 节点状态。 */
public enum DagNodeStatus {
    PENDING,
    BLOCKED,
    QUEUED,
    RUNNING,
    SUCCESS,
    FAILED,
    SKIPPED,
    CANCELLED,
    INTERRUPTED;

    public boolean isActive() {
        return this == QUEUED || this == RUNNING;
    }

    public boolean isTerminal() {
        return this == SUCCESS || this == FAILED || this == SKIPPED
                || this == CANCELLED || this == INTERRUPTED;
    }

    /** 兼容 V1 历史状态：WAITING/READY 视为 PENDING，TIMEOUT 视为 FAILED。 */
    public static DagNodeStatus parse(String value) {
        if (value == null || value.isBlank()) {
            return PENDING;
        }
        String normalized = value.trim().toUpperCase(java.util.Locale.ROOT);
        if ("WAITING".equals(normalized) || "READY".equals(normalized)) {
            return PENDING;
        }
        if ("TIMEOUT".equals(normalized)) {
            return FAILED;
        }
        try {
            return valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("未知的节点状态: " + value);
        }
    }
}
