package com.dwm.common;

public enum ErrorCode {

    OK(200, "OK"),
    BAD_REQUEST(400, "请求参数不合法"),
    UNAUTHORIZED(401, "未认证"),
    FORBIDDEN(403, "无权限"),
    NOT_FOUND(404, "资源不存在"),
    RATE_LIMITED(429, "请求过于频繁"),

    INVALID_CREDENTIALS(401, "用户名或密码错误"),
    USER_DISABLED(403, "用户已禁用"),
    USERNAME_TAKEN(409, "用户名已存在"),
    INVALID_SQL(400, "SQL 解析失败"),
    DDL_CONFIRM_REQUIRED(400, "危险 DDL 需要显式确认"),

    UNQUALIFIED_TABLE(400, "表名未限定库且无默认库"),
    INVALID_JDBC_URL(400, "JDBC URL 不合法"),
    HOST_NOT_ALLOWED(400, "JDBC URL 主机端口不在白名单"),
    NOT_DAG_NODE(400, "节点不属于该 DAG"),
    RERUN_MODE_NOT_ALLOWED(400, "重跑模式不被允许"),

    TEAM_ROLE_INSUFFICIENT(403, "团队角色不足"),
    TEAM_RESOURCE_NOT_FOUND(404, "团队资源不存在"),
    CROSS_TEAM_ACCESS_DENIED(403, "跨团队访问被拒绝"),

    DAG_RUN_ACTIVE(409, "DAG 已有活跃运行"),
    REENCRYPT_IN_PROGRESS(409, "密钥重加密进行中"),
    RESOURCE_NOT_EMPTY(409, "资源非空，不能删除"),
    REPOSITORY_NOT_EMPTY(409, "代码库非空，不能删除"),
    REPOSITORY_DELETED(410, "代码库已软删除"),
    CROSS_TEAM_COPY_DENIED(403, "禁止跨团队复制代码库"),
    DAG_DISABLED(409, "DAG 已停用"),
    LAST_LOCAL_ADMIN(409, "不能停用最后一个本地管理员"),
    LAST_TEAM_ADMIN(409, "团队至少需要保留一名管理员"),

    QUEUE_FULL(429, "队列已满"),

    HIVE_UNAVAILABLE(503, "Hive 不可达或查询失败"),
    OPS_CONFIRM_REQUIRED(400, "危险运维动作需要二次确认 confirm=true"),

    LOCK_WAIT_TIMEOUT(500, "等待锁超时"),
    TIMEOUT(500, "执行超时"),
    INTERRUPTED(500, "执行被中断"),
    INTERNAL_ERROR(500, "内部错误");

    private final int httpStatus;
    private final String defaultMessage;

    ErrorCode(int httpStatus, String defaultMessage) {
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }
}
