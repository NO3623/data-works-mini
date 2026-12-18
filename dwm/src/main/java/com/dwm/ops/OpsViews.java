package com.dwm.ops;

import java.time.Instant;
import java.util.List;

public final class OpsViews {

    private OpsViews() {
    }

    /** 命令字段仅作展示，平台不会执行其中任何命令。 */
    public record RunbookView(String id,
                              String title,
                              String category,
                              String dangerLevel,
                              String symptom,
                              List<String> steps,
                              List<String> commands,
                              List<String> warnings,
                              boolean autoExecuted) {
    }

    public record RunbookListView(boolean commandsDisplayOnly, List<RunbookView> runbooks) {
    }

    public record OpsActionView(String action,
                                String actionLabel,
                                String auditAction,
                                boolean auditRecorded,
                                boolean executed,
                                String severity,
                                String message,
                                String guidance,
                                Instant requestedAt) {
    }
}
