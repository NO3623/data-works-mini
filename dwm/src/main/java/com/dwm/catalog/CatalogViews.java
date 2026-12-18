package com.dwm.catalog;

import java.time.Instant;

public final class CatalogViews {

    private CatalogViews() {
    }

    public record ColumnInfo(String name, String type, String comment) {
    }

    public record DdlView(String database, String table, String ddl) {
    }

    /** 采样请求已作为 READ 任务进入共享执行队列，结果通过执行结果接口查看。 */
    public record SampleView(Long taskId,
                             Long connectionId,
                             String database,
                             String table,
                             int limit,
                             int maxLimit,
                             String taskType,
                             String status,
                             Instant createdAt) {
    }
}
