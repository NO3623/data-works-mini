package com.dwm.ops;

import java.util.List;

/** 运维指引静态目录：覆盖常见故障与危险动作说明；命令仅作展示，平台不执行。 */
public final class RunbookCatalog {

    private RunbookCatalog() {
    }

    public static List<OpsViews.RunbookView> list() {
        return List.of(
                new OpsViews.RunbookView(
                        "hive-container-down",
                        "Hive 容器未启动 / HS2 拒绝连接",
                        "HIVE",
                        "WARN",
                        "JDBC 探活为 DOWN；执行/采样报连接被拒绝、Could not open client transport 或 TTransportException。",
                        List.of(
                                "查看 Hive 容器与 HS2 日志，确认容器是否启动、端口 10000 是否监听。",
                                "容器未启动时先在宿主机按既有 compose 启动并等待 healthy（首次约 1-2 分钟）。",
                                "用 beeline 执行 select 1 冒烟确认 HS2 可用，再回到平台重新查看探活与 hive 健康分组。"),
                        List.of(
                                "docker compose ps",
                                "docker compose up -d",
                                "docker compose exec hive beeline -u 'jdbc:hive2://localhost:10000/default' -e 'select 1'"),
                        List.of(
                                "以上命令仅作展示，平台不会执行。",
                                "不要修改未批准的 Hive compose 配置（内存、重启策略、日志轮转等）。"),
                        false),
                new OpsViews.RunbookView(
                        "query-timeout-stuck",
                        "查询超时卡死",
                        "EXECUTION",
                        "WARN",
                        "任务长时间 RUNNING、状态变为 TIMEOUT，或前端结果一直未返回。",
                        List.of(
                                "在执行列表核对任务状态、开始时间与等待原因，确认是否达到 query-timeout-sec。",
                                "对确认卡死的运行中任务调用取消接口；30 秒未结束会强制断连作为兜底。",
                                "写任务取消或超时后必须校验目标表行数/分区/抽样；追加类语句先查重复数据，重写类语句重跑覆盖。",
                                "等待 HS2 自行终止本地 MR 作业，平台不清理 Hive 侧数据。"),
                        List.of(
                                "（通过平台）POST /api/v1/teams/{teamId}/executions/{taskId}/cancel",
                                "docker compose logs --tail=200 hive-minicluster"),
                        List.of(
                                "写入可能不完整，请校验目标表。",
                                "不要手工删除 Hive warehouse 中的中间结果，除非已完成备份并走危险动作留痕流程。"),
                        false),
                new OpsViews.RunbookView(
                        "derby-lock",
                        "Hive Derby 元数据库锁",
                        "HIVE",
                        "WARN",
                        "DDL 或元数据查询长时间无响应，HS2 日志出现 Derby 锁等待或另外的 HS2 实例占用同一 metastore_db。",
                        List.of(
                                "确认是否有多个 HS2 进程或残留会话同时占用同一 Derby 目录。",
                                "停止残留会话，确认无运行中写任务后由人工在宿主机重启 Hive 容器。",
                                "重启后执行 select 1 与 SHOW DATABASES 验证元数据访问恢复。"),
                        List.of(
                                "docker compose logs --tail=200 hive-minicluster",
                                "docker compose restart hive-minicluster"),
                        List.of(
                                "重启前确认无运行中写任务并已备份。",
                                "不要并发启动多个 HS2 实例共用同一 Derby 元数据目录。",
                                "以上命令仅作展示，平台不会执行。"),
                        false),
                new OpsViews.RunbookView(
                        "postgres-down",
                        "PostgreSQL 宕机",
                        "DATABASE",
                        "DANGER",
                        "平台无法登录、/actuator/health/readiness 失败，日志出现数据库连接拒绝或连接池耗尽。",
                        List.of(
                                "确认 dwm-postgres 容器状态与磁盘空间，查看数据库日志。",
                                "恢复数据库服务后验证 readiness 与登录；如数据损坏，先确认可用备份再人工恢复。",
                                "恢复后检查执行队列、锁表与 DAG 运行状态，必要时按重启对账口径人工确认。"),
                        List.of(
                                "docker compose ps dwm-postgres",
                                "docker compose logs --tail=200 dwm-postgres",
                                "pg_isready -h dwm-postgres -p 5432"),
                        List.of(
                                "禁止对生产库执行 flyway clean 或直接删除已应用迁移。",
                                "恢复前先备份当前数据目录；主密钥与数据库备份必须分开保存。",
                                "以上命令仅作展示，平台不会执行。"),
                        false),
                new OpsViews.RunbookView(
                        "disk-full",
                        "磁盘 / 数据卷空间不足",
                        "HOST",
                        "DANGER",
                        "写入失败、PostgreSQL 报磁盘满、Hive 任务失败或探活异常。",
                        List.of(
                                "检查 Docker 磁盘占用与 Hive 数据卷 /opt/hive/data 使用率。",
                                "暂停提交写任务，清理可安全删除的临时日志；warehouse 数据清理必须先备份并走危险动作留痕。",
                                "扩容或释放空间后逐项验证 PostgreSQL、Hive 与平台 readiness。"),
                        List.of(
                                "docker system df",
                                "docker compose exec hive df -h /opt/hive/data"),
                        List.of(
                                "清理 warehouse 前必须备份并停止写入，平台不自动删除任何数据。",
                                "不要清理正在使用中的 Derby 日志或 PostgreSQL WAL。",
                                "以上命令仅作展示，平台不会执行。"),
                        false),
                new OpsViews.RunbookView(
                        "warehouse-cleanup",
                        "清理 warehouse 危险动作说明",
                        "HIVE",
                        "DANGER",
                        "需要释放 Hive warehouse 空间或回收废弃表数据时。",
                        List.of(
                                "先备份 /opt/hive/data 与 PostgreSQL，并确认相关表可丢弃。",
                                "在平台 POST /teams/{teamId}/ops/actions 提交 CLEAN_WAREHOUSE，带 confirm=true 与操作说明，仅完成审计留痕。",
                                "由人工在维护窗口登录宿主机按审批范围执行清理，并在完成后校验表与分区。"),
                        List.of(
                                "# 以下命令仅展示，禁止由平台自动执行：",
                                "# 1) 备份元数据与数据目录",
                                "docker compose exec hive tar -czf /tmp/hive-data-backup.tar.gz /opt/hive/data",
                                "# 2) 人工确认后仅删除指定库目录（示例）",
                                "rm -rf /opt/hive/data/warehouse/<team_db>"),
                        List.of(
                                "清理 warehouse 会永久丢失 Hive 表数据且不可恢复。",
                                "平台不挂载 docker.sock，不执行任何 docker 命令或删除操作。",
                                "危险动作必须 confirm=true 留痕后由人工执行；不能确认时接口返回 400。"),
                        false));
    }
}
