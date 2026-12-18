package com.dwm.execution;

import java.util.Map;

public final class ExecutionRequests {

    private ExecutionRequests() {
    }

    /**
     * Either sqlText or scriptId must be supplied. When both are present, scriptId
     * wins and sqlText is ignored, which keeps script-originated executions auditable.
     */
    public record SubmitExecutionRequest(
            String sqlText,
            Long scriptId,
            Integer scriptVersion,
            String defaultDb,
            Long connectionId,
            Map<String, Object> params,
            Boolean confirm,
            String sourceKey) {
    }

    public record PauseTeamRequest(boolean paused) {
    }
}
