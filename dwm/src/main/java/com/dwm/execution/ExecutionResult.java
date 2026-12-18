package com.dwm.execution;

public class ExecutionResult {

    private Long id;
    private Long taskId;
    private String columns = "[]";
    private String rows = "[]";
    private boolean truncated;
    private int rowLimit = 5000;
    private long byteLimit = 5242880L;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTaskId() {
        return taskId;
    }

    public void setTaskId(Long taskId) {
        this.taskId = taskId;
    }

    public String getColumns() {
        return columns;
    }

    public void setColumns(String columns) {
        this.columns = columns;
    }

    public String getRows() {
        return rows;
    }

    public void setRows(String rows) {
        this.rows = rows;
    }

    public boolean isTruncated() {
        return truncated;
    }

    public void setTruncated(boolean truncated) {
        this.truncated = truncated;
    }

    public int getRowLimit() {
        return rowLimit;
    }

    public void setRowLimit(int rowLimit) {
        this.rowLimit = rowLimit;
    }

    public long getByteLimit() {
        return byteLimit;
    }

    public void setByteLimit(long byteLimit) {
        this.byteLimit = byteLimit;
    }
}
