package com.dwm.ops;

/** 危险运维动作仅留痕、不执行；具体操作由人工在维护窗口完成。 */
public enum OpsActionType {

    CLEAN_WAREHOUSE("申请清理 Hive warehouse 数据",
            "仅在确认已完成 PostgreSQL 与 Hive 元数据备份、且业务允许后，由人工登录宿主机在维护窗口清理；"
                    + "平台不挂载 docker.sock，也不会执行任何删除命令。"),
    RESTART_HIVE("申请重启 Hive 容器",
            "由人工确认当前无运行中写任务并完成必要备份后，在宿主机重启 Hive 容器；"
                    + "平台不会连接 docker.sock 或执行 docker 命令。"),
    BACKUP_DATABASE("申请备份数据库",
            "由人工执行 PostgreSQL 备份与主密钥副本保存，并校验备份可用性；平台仅记录审计留痕。");

    private final String label;
    private final String guidance;

    OpsActionType(String label, String guidance) {
        this.label = label;
        this.guidance = guidance;
    }

    public String getLabel() {
        return label;
    }

    public String getGuidance() {
        return guidance;
    }

    public static OpsActionType parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
