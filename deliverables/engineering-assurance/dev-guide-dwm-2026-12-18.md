# dwm 开发文档

**日期**：2026-12-18
**适用对象**：dwm（data-works-mini，短尾猫）开发团队
**文档定位**：**实现型开发文档**——开发者据此搭建环境、写代码、配 schema、跑测试。不是设计评审报告。
**上游设计**：`deliverables/engineering-assurance/system-design-dwm-2026-12-18.md`（以下简称「设计稿」）。设计稿正文个别段落仍残留旧值，本文按任务下发的【最终裁定值】书写；冲突时以本文为准，见 §1.2 对照表。

---

## 1. 文档目的与范围

### 1.1 本文要回答什么

| 问题 | 对应章节 |
|---|---|
| 仓库怎么组织、包怎么分、模块谁负责什么 | §3、§7 |
| 本地怎么把后端、前端、PostgreSQL、Hive 连起来 | §4 |
| 有哪些配置项、默认值是多少 | §5 |
| 表怎么建、Flyway 迁移怎么写 | §6 |
| 执行链路、锁、队列、DAG、认证、加密具体怎么实现 | §8 |
| API 怎么统一、错误码是什么 | §9 |
| 前端怎么组织、怎么联调 | §10 |
| 测试怎么写、怎么跑、覆盖率目标 | §11 |
| 怎么构建、部署、发布 | §12 |

### 1.2 最终裁定值优先：设计稿旧值对照

> 下表是**实现时必须避开的坑**。设计稿正文的旧值与最终裁定值冲突时，一律用右列。

| 事项 | 设计稿正文旧值 | 本文采用（最终裁定） |
|---|---|---|
| 语句分类 | 只读 / 写 / DDL 三类 | **READ / WRITE 两类**；READ = SELECT、SHOW、DESCRIBE、EXPLAIN、SET、USE；其余为 WRITE，DDL 归入 WRITE |
| 全局写并发 | 写节点等锁 60 秒 | 写任务等锁 **300 秒**，读 60 秒，累计上限 600 秒 |
| 并发出厂默认 | 3（待确认） | **1**；范围 1–3；本机建议值：批准 Hive 内存调整则 3，否则 2 |
| 每团队 / 每代码库 / 每 DAG 上限 | 2 | **均为 3** |
| 单团队队列 | 10 | 10（不变）；集群队列 50，满则 429 |
| 取消 / 超时提示 | “作业可能仍在运行” | **“写入可能不完整，请校验目标表”**；超时与取消后 HS2 作业几秒内停止，平台不清理 Hive 侧数据 |
| 驱动层超时能否中断 MR | 待验证 | **已验证可以**；30 秒强制断连只是兜底 |
| 调度 | cron 列入二期 | **不设计、不实现、不保留表与接口**；只做执行前依赖 DAG |
| 首个管理员密码变量 | 待定 | `DWM_BOOTSTRAP_ADMIN_PASSWORD`，仅创建 admin 的那次启动需要 |
| 密钥轮换 | 待补充 | `POST /admin/crypto/reencrypt` 显式触发，期间禁止创建/修改连接（409 `REENCRYPT_IN_PROGRESS`） |
| 测试表前缀 | `it_` | 统一 `it_`（库名 `tst_<用途>`） |

### 1.3 范围边界

- **本期实现**：M1–M8 的 MVP 能力（§7）。
- **本期不实现**：内网 SSO 真正对接（只留 `IdentityProvider` 扩展点）、cron 调度、CSV 导出、附件、全文检索、强隔离（拆分 HS2）、深度监控、Kerberos/Ranger。
- **不修改现有 Hive compose**，除非用户明确批准；未批准的改进项见 §14.2。

---

## 2. 技术栈与部署拓扑

### 2.1 技术栈

| 层 | 技术 | 约束 |
|---|---|---|
| 后端 | Spring Boot 3 / JDK 17 | Java 17 语法；Maven 多模块或单模块均可（本文按单模块给包路径） |
| 前端 | Vue 3 + Vite + TypeScript + Pinia + Vue Router | 静态资源由 Nginx 托管 |
| 数据库 | PostgreSQL 16 | schema `dwm`；Flyway 管理；不发布端口 |
| 连接池 | HikariCP，大小 **4** | 3 个供执行任务，1 个供探活/元数据；**已取消“每任务建连”退化方案** |
| 认证 | 普通 HttpOnly Session + CSRF | `SameSite=Lax`；空闲 60 分钟；不用 JWT、不用 Spring Session JDBC |
| 密码 / 凭据 | BCrypt（用户密码）；AES-256-GCM（连接凭据） | 凭据密钥按团队派生，带 `key_version` |
| 文档 / API | Springdoc OpenAPI 2.x | 仅 local/dev profile 暴露 Swagger UI |
| 测试 | JUnit 5 + Mockito + AssertJ + Testcontainers + Failsafe + Playwright | 详见 §11 |

### 2.2 部署拓扑

```text
宿主机 Windows（端口仅绑 127.0.0.1）
├─ compose 项目 mini-cluster（现有，不改动）
│   └─ hive-minicluster  127.0.0.1:10000 (JDBC/Thrift) / 10002 (Web UI)
│        └─ 命名卷 mini-cluster_hive-data → /opt/hive/data（Derby + warehouse）
└─ compose 项目 dwm（新建）
     ├─ dwm-postgres  postgres:16，卷 dwm-pgdata，不发布端口
     ├─ dwm-server    Spring Boot 3，127.0.0.1:8081，/api/v1，卷 dwm-data:/data/dwm
     └─ dwm-web       Nginx + Vue 3 静态资源，127.0.0.1:8080，反代 /api
```

| 容器 | CPU 上限 | 说明 |
|---|---|---|
| dwm-server | 1.5 核 | 平台与 Hive 共用宿主机 CPU，必须设上限 |
| dwm-postgres | 0.5 核 | |
| dwm-web | 0.25 核 | |
| 合计 | 约 2.25 核 | 这是引入平台后对 Hive 的固有代价；调高会挤占 Hive |

- dwm **不加入 Hive 网络**，只经团队登记的 `jdbc:hive2://host.docker.internal:10000/...` 访问 HS2；该路径已实测可达。
- Hive 不可用时 dwm 必须仍能启动：readiness 只检查 PostgreSQL 与目录，不要求 Hive 可达；Hive 探活单独分组。

---

## 3. 仓库与包目录结构

### 3.1 仓库顶层

```text
dwm/
├── README.md
├── CHANGELOG.md
├── CONTRIBUTING.md
├── docker-compose.yaml          # dwm-postgres / dwm-server / dwm-web
├── .env.example                 # 所有环境变量样例；不含真实密钥
├── pom.xml                      # 后端
├── src/
│   ├── main/java/com/dwm/...    # 后端包结构见 3.2
│   ├── main/resources/
│   │   ├── application.yml
│   │   ├── application-local.yml
│   │   └── db/migration/V1__init.sql ...
│   └── test/java/com/dwm/...
├── web/                         # 前端
│   ├── src/{api,views,components,stores,router,utils,types}/
│   └── vite.config.ts
├── docs/                        # 用户手册 / 运维 / 开发 / 架构 / ADR
└── deliverables/engineering-assurance/   # 本工程保障交付物
```

### 3.2 后端包结构（`com.dwm` 为根包，命名待人类复核）

| 包 | 职责 | 关键类（建议） |
|---|---|---|
| `com.dwm.config` | 配置属性与校验 | `DwmProperties`、`ExecutionProperties`、`ConnectionProperties`、`AuthProperties`、`CryptoProperties` |
| `com.dwm.common` | 统一响应、错误码、异常、工具 | `ApiResponse`、`ErrorCode`、`DwmException`、`GlobalExceptionHandler`、`ClockProvider` |
| `com.dwm.auth` | M1 认证与会话 | `IdentityProvider`、`LocalIdentityProvider`、`DwmPrincipal`、`AuthController`、`AuthService`、`BootstrapAdminInitializer` |
| `com.dwm.user` | 用户与全局角色 | `SysUser`、`UserController`、`UserService`、`UserRepository` |
| `com.dwm.team` | M2 团队与成员、角色解析 | `TeamController`、`TeamService`、`TeamRoleResolver`、`TeamMemberRepository` |
| `com.dwm.connection` | M2 集群连接、URL 校验、加解密 | `ClusterConnectionController`、`ClusterConnectionService`、`JdbcUrlValidator`、`ConnectionCryptoService` |
| `com.dwm.project` | M3 项目 / 需求 / 设计文档 | `ProjectController`、`RequirementService`、`DesignDocService`、`DesignDocVersionRepository` |
| `com.dwm.repository` | M4 代码库、脚本、元数据、样例 | `RepositoryController`、`HqlScriptService`、`RepoTableMetaService`、`RepoSampleService` |
| `com.dwm.execution` | M5 执行、语句分类、锁、队列 | `ExecutionController`、`ExecutionService`、`SqlStatementClassifier`、`HiveSqlParser`、`LockManager`、`DispatchScheduler`、`ResultLimiter` |
| `com.dwm.dag` | M6 DAG 定义、状态机、重跑 | `DagController`、`DagRunController`、`DagService`、`DagGraphValidator`、`DagStateAggregator`、`DagDispatcher` |
| `com.dwm.query` | M7 集群数据查询 | `CatalogController`、`MetadataQueryService`、`SampleQueryService` |
| `com.dwm.monitor` | M8 探活、统计、队列看板 | `ProbeService`、`MonitorController`、`QueueViewController`、`MetricsConfig` |
| `com.dwm.security` | 鉴权注解、团队校验、审计 | `RequireTeamRole`、`TeamAccessGuard`、`AuditService`、`CryptoKeyRotationService` |

**分层约定**：`Controller → Service → Repository`，跨模块只通过 Service 接口调用，不直接访问其他模块的 Repository。`security` 中的 `TeamAccessGuard` 由所有带团队作用域的接口统一调用。

---

## 4. 本地开发环境搭建

### 4.1 前置条件

| 项 | 要求 | 备注 |
|---|---|---|
| Docker Desktop | Windows + WSL2 后端 | 端口仅绑 127.0.0.1 |
| JDK | 17 | 编译 Spring Boot 3；**与 minicluster 测试客户端的 JDK 8 无关** |
| Maven | 3.9+ | |
| Node.js | 20+ / pnpm | 前端构建 |
| IDE | IntelliJ IDEA / VS Code | 安装 Lombok、Checkstyle、Prettier 插件（可选） |
| Hive minicluster | 已启动且 healthy | 见 §4.2 |

### 4.2 启动顺序

```bash
# 1. 启动并等待现有 Hive minicluster（不要修改它的 compose）
cd g:/opencode/mini-cluster
docker compose up -d
docker compose ps                      # hive-minicluster 状态 healthy，首次约 1–2 分钟

# 2. 冒烟：确认 HS2 可用
docker compose exec hive beeline -u 'jdbc:hive2://localhost:10000/default' -e 'select 1'

# 3. 准备 dwm 环境
cd <dwm-repo>
cp .env.example .env
# 编辑 .env：填 DWM_SECRETS_MASTER_KEY、DWM_BOOTSTRAP_ADMIN_PASSWORD、数据库口令

# 4. 启动 dwm
docker compose up -d
docker compose ps                      # dwm-postgres healthy → dwm-server → dwm-web

# 5. 验证
curl http://127.0.0.1:8081/actuator/health/liveness
curl http://127.0.0.1:8081/actuator/health/readiness
# 浏览器打开 http://127.0.0.1:8080，首次用 admin 登录并强制改密
```

### 4.3 本机直连开发（不跑容器）

```bash
# 后端：local profile 直连本机 PostgreSQL 与 minicluster
mvn spring-boot:run -Dspring-boot.run.profiles=local

# 前端
cd web && pnpm install && pnpm dev       # Vite 默认 5173，代理 /api 到 127.0.0.1:8081
```

`application-local.yml` 中的 Hive JDBC URL 写 `jdbc:hive2://127.0.0.1:10000/default`；**容器内的 dwm-server 才用 `host.docker.internal:10000`**。两者不要写反。

### 4.4 首次改密后的必做动作

管理员首次登录修改密码后，**从 `.env` 中删除 `DWM_BOOTSTRAP_ADMIN_PASSWORD`**，备份也不要长期保留。管理员已存在而变量仍在时，平台每次启动会打警告日志提醒删除。

---

## 5. 配置清单

### 5.1 环境变量（`.env`，不入 Git）

| 变量 | 必填 | 说明 |
|---|---|---|
| `DWM_SECRETS_MASTER_KEY` | 是 | 32 字节 Base64；缺失或格式不对时**启动失败**，不降级为明文 |
| `DWM_SECRETS_MASTER_KEY_PREVIOUS` | 否 | 主密钥轮换期间同时配置旧密钥；轮换完成并确认后移除 |
| `DWM_BOOTSTRAP_ADMIN_PASSWORD` | 仅首次 | 首个管理员初始密码；创建 admin 的那次启动必填，之后必须删除 |
| `POSTGRES_DB` / `POSTGRES_USER` / `POSTGRES_PASSWORD` | 是 | dwm-postgres 初始化 |
| `TZ` | 建议 | `Asia/Shanghai`；与 JVM、PostgreSQL 保持一致 |

### 5.2 `dwm.*` 配置项（最终值）

| 配置键 | 默认值 | 约束 / 说明 |
|---|---|---|
| `dwm.execution.max-concurrent` | **1** | 范围 1–3；本机建议：批准 Hive 内存调整为 3，否则 2；管理员经 `PUT /admin/settings/execution` 调整并写审计 |
| `dwm.execution.write-concurrency` | 1 | 固定值，不提供调整 |
| `dwm.execution.connection-pool-size` | 4 | 3 执行 + 1 探活；含 SET/USE/ADD JAR 的任务用完即关连接，这是正常现象 |
| `dwm.execution.per-cluster-limit` | 3 | |
| `dwm.execution.per-team-limit` | 3 | 管理员可对单团队调低 |
| `dwm.execution.per-repository-limit` | 3 | |
| `dwm.execution.per-dag-parallel` | 3 | 单个 DAG 内同时运行的节点数 |
| `dwm.execution.per-cluster-queue-max` | 50 | 满则 429 |
| `dwm.execution.per-team-queue-max` | 10 | |
| `dwm.execution.query-timeout-sec` | 600 | 超时置 TIMEOUT，不自动重试 |
| `dwm.execution.lock-wait-sec` | 60 | **只读任务**等锁超时 |
| `dwm.execution.lock-wait-write-sec` | 300 | **写任务**等锁超时；手动提交与 DAG 节点都适用 |
| `dwm.execution.lock-wait-total-sec` | 600 | 单任务累计等锁上限，不含重试退避；达到后任务失败且不再重试 |
| `dwm.execution.lock-heartbeat-sec` | 10 | 锁持有者续期间隔 |
| `dwm.execution.max-retries` | 1 | 仅瞬时故障；查询超时不重试 |
| `dwm.execution.retry-backoff-sec` | 30 | 重试新建任务尝试并重新取锁 |
| `dwm.execution.result.preview.max-rows` | 500 | 预览上限 |
| `dwm.execution.result.preview.max-bytes` | 1048576 | 预览上限 1 MB |
| `dwm.execution.result.max-rows` | 5000 | 完整结果硬上限 |
| `dwm.execution.result.max-bytes` | 5242880 | 完整结果硬上限 5 MB |
| `dwm.dag.max-nodes` | 50 | 保存与运行前校验 |
| `dwm.dag.max-depth` | 20 | 最长依赖链节点数（定义待复核） |
| `dwm.connections.allowed-hosts` | `host.docker.internal:10000,localhost:10000,127.0.0.1:10000` | JDBC URL 主机端口必须在此白名单 |
| `dwm.auth.register-enabled` | true | 关闭后只能管理员建号 |
| `dwm.auth.sso-enabled` | false | 启用后强制关闭本地注册 |
| `dwm.auth.local-login-enabled` | true | 关闭本地登录与启用 SSO 同时发生会导致启动失败（保留本地管理员应急入口） |
| `dwm.auth.login-max-failures` | 0 | 0 = 关闭；不锁定账号，仅预留限流 |
| `server.servlet.session.timeout` | 60m | HttpOnly Cookie + SameSite=Lax |
| `spring.servlet.multipart.*` | — | 附件二期，本期不启用 |

**启动校验**：用 `@ConfigurationProperties(prefix = "dwm")` + `@Validated`，在启动时校验范围（并发 1–3、配额 1–3、超时正数、主密钥 Base64 长度）。校验失败直接启动失败并打印具体配置键。

**动态配置**：`dwm.execution.max-concurrent` 与团队执行策略支持运行时调整。下调时不杀运行中任务，只暂停派发新任务，直到运行中任务数低于新上限。

---

## 6. 数据库 Schema 与 Flyway 约定

### 6.1 Flyway 规则

| 项 | 约定 |
|---|---|
| 位置 | `src/main/resources/db/migration` |
| 命名 | `V{版本}__{snake_case_描述}.sql`，如 `V1__init.sql`、`V2__dag_runtime.sql` |
| 不可变 | 已应用的迁移文件禁止修改或删除；改结构一律新增迁移 |
| 开发环境 | `application-local.yml` 可用独立空库重跑；禁止对生产库使用 `clean` |
| schema | `dwm`；所有表显式带 schema 或用 Flyway 设置默认 schema |
| 时区 | `TIMESTAMPTZ`，统一 Asia/Shanghai 展示 |

### 6.2 核心表（字段为最小实现集，表名/类型待人类复核）

```sql
-- 用户与团队
sys_user(id, username UQ, password_hash, display_name, enabled,
         global_role CHECK IN ('ADMIN','USER'), auth_source, created_at)
team(id, code UQ CHECK code ~ '^[a-z][a-z0-9_]{1,20}$', name, description,
     created_by, created_at)                    -- code 即库名前缀，创建后不可改
team_member(team_id, user_id, team_role CHECK IN ('ADMIN','DEVELOPER','TESTER','VIEWER'),
            UQ(team_id, user_id))
cluster_connection(id, team_id, name, jdbc_url, cluster_ref, username,
                   password_enc, key_version, extra_params jsonb, enabled,
                   max_concurrency, created_by, UQ(team_id, name))
  -- cluster_ref 从 jdbcUrl 提取 host:port，作为锁命名空间；同一集群的不同团队连接共用锁

-- 项目与代码库
project(id, team_id, code, name, description, owner_id, UQ(team_id, code))
requirement / design_doc / design_doc_version        -- 沿用设计稿 v1 定义
repository(id, project_id, name, description, default_connection_id,
           layout jsonb, deleted_at, UQ(project_id, name))
hql_script(id, repository_id, name, default_db, timeout_sec, current_version, ...)
hql_script_version(id, script_id, version_no, content, created_by, ...)
repo_table_meta(id, repository_id, connection_id, db_name, table_name,
                columns jsonb, ddl, partitions jsonb, refreshed_at)
repo_sample(id, repository_id, connection_id, db_name, table_name,
            sample jsonb, row_count, truncated)

-- 执行
execution_task(id, team_id, repository_id, connection_id, submitter_id,
               sql_text, task_type, status, queue_seq, attempt,
               next_attempt_at, wait_reason, wait_since,
               lock_keys jsonb, dag_run_id, dag_node_id,
               started_at, finished_at, error_code, error_message, ...)
  -- UQ(dag_run_id, dag_node_id, attempt)
  -- wait_reason IN ('GLOBAL_SLOT','TEAM_QUOTA','TEAM_PAUSED','LOCK')
execution_result(task_id UQ, columns jsonb, rows jsonb,
                 truncated, row_limit, byte_limit)
exec_lock(lock_key PK, mode, task_id, acquired_at, expires_at, heartbeat_at)
  -- 写锁唯一约束兜底；key 统一小写；锁记录由过期清理 + 启动对账回收

-- DAG
dag_definition(id, repository_id, team_id, name, version, enabled DEFAULT true,
               failure_policy, timeout_sec, max_parallel, deleted_at)
dag_node(id, dag_id, name, node_type, script_id, script_version_id, sql_text,
         params jsonb, priority, topo_seq, order_index)
dag_edge(id, dag_id, from_node_id, to_node_id, UQ(dag_id, from_node_id, to_node_id))
dag_run(id, dag_id, dag_version, team_id, repository_id, graph_snapshot jsonb,
        status, params jsonb, triggered_by, rerun_of)
  -- 部分唯一索引：同一 dag_id 只允许一个处于 QUEUED 的运行（防双击）
dag_run_node(id, dag_run_id, node_id, status, attempt, task_id,
             started_at, finished_at, error, skip_reason)

-- 运维
probe_log / audit_log / app_config
  -- audit_log 含 team_id、repository_id、severity；凭据相关保留 180 天
```

**已移除，不得再建表**：`sys_role`、`sys_user_role`、`project_member`、`schedule`、`schedule_instance`。

### 6.3 关键索引与约束

| 对象 | 用途 |
|---|---|
| `execution_task(queue_seq)` | 派发器按序扫描 |
| `execution_task(status, team_id)` | 队列统计与轮询派发 |
| `execution_task(dag_run_id, dag_node_id, attempt)` 唯一 | 重试尝试去重 |
| `dag_run(dag_id) WHERE status='QUEUED'` 部分唯一 | 并发双击只产生一个运行 |
| `exec_lock(lock_key)` 主键 + 写锁唯一约束 | 互斥兜底 |
| `cluster_connection(team_id, name)` 唯一 | 团队内连接名唯一 |

---

## 7. 后端模块职责与实现入口

| 模块 | 职责 | 最小实现范围（MVP） | 非目标 |
|---|---|---|---|
| M1 用户与认证 | 注册/登录/退出/改密、Session、CSRF、首个管理员、`IdentityProvider` 抽象 | 本地账号；注册开关；强制改密；失败审计与简单限流 | 真正 SSO 对接 |
| M2 团队与集群连接 | 多团队归属、团队角色、连接 CRUD/测试、URL 白名单、凭据加密 | ADMIN（管理员）/ DEVELOPER（开发人员）/ TESTER（测试人员）/ VIEWER（只读人员）；按用户昵称添加成员；唯一管理员不可降级或移除；连接脱敏返回；密钥按团队派生 | 强隔离、多 HS2 |
| M3 项目 / 需求 / 设计文档 | 项目隶属团队；需求与 Markdown 文档版本 | CRUD + 版本/回滚 | 附件、全文检索 |
| M4 代码库与 HQL | 代码库通用容器；脚本版本化；元数据与样例 | 建库/复制/软删除；脚本版本 diff/回滚；样例上传预览 | 跨团队移动（禁止） |
| M5 HQL 执行 | 分类、解析校验、锁、队列、派发、结果截断、取消、重试 | 完整链路，见 §8.1 | CSV 导出 |
| M6 作业 DAG | 定义校验、运行状态机、失败策略、取消、重跑、重启对账 | 完整状态机，见 §8.5 | cron、外部调度器 |
| M7 集群数据查询 | 库/表/列/分区浏览、SHOW CREATE TABLE、采样 | 与执行共用队列；元数据缓存 60 秒 | 导出 |
| M8 监控与运维 | 探活、统计、队列看板、堆压力、运维指引留痕 | JDBC 探活 30 秒；Actuator；运维动作只留痕 | 挂 docker.sock、重启容器 |

**模块间依赖方向**：`execution` 与 `dag` 依赖 `connection`、`team`、`repository`；`monitor` 只读依赖 `execution`/`dag`；不得反向依赖。

---

## 8. 核心机制实现要点

### 8.1 执行链路（手动任务与 DAG 节点共用）

| 步骤 | 实现要点 |
|---|---|
| 1 提交校验 | `TeamAccessGuard` 校验成员与角色；连接必须属于该团队；非成员 404、角色不足 403；队列满返回 429 + 当前深度 |
| 2 语句分类 | 见 §8.2；解析失败或越库引用 fail-closed，记 `CROSS_TEAM_ACCESS_DENIED` 审计 |
| 3 入队 | 写 `execution_task(QUEUED)` 并分配 `queue_seq`，立即返回 `taskId`；**先落库再派发** |
| 4 派发 | 每秒扫描最早一批；跨团队轮询、团队内按 `queue_seq` FIFO；跳过配额满或等锁任务；等锁任务不占执行槽位 |
| 5 加锁 | 写任务：先全局写锁，再对象锁；只读：只取对象锁；详见 §8.3 |
| 6 JDBC 执行 | HikariCP 大小 4；设置 queryTimeout；流式读结果并累计字节；含 SET/USE/ADD JAR 的任务用完即关连接，不归还池 |
| 7 结果 | 预览写 `execution_result`（JSONB），前端分页；达到上限即截断并标记 |
| 8 完成 | 写 SUCCEEDED / FAILED / TIMEOUT 与行数、字节数、错误码、日志摘要；释放锁与连接（finally 中保证） |
| 9 自动重试 | 仅瞬时故障（连接被拒绝、HS2 不可用、通信异常、锁等待超时）；1 次、退避 30 秒；新建 attempt 并重新取锁；**查询超时不重试**，累计等锁到顶后不再重试 |
| 10 取消 | 排队/等锁中直接 CANCELLED；运行中 `Statement.cancel()`，30 秒未结束强制断连；写任务提示“写入可能不完整，请校验目标表” |
| 11 重启对账 | 启动时遗留 RUNNING → INTERRUPTED；回收锁；不自动续跑；PAUSED 的 DAG 运行保持 PAUSED |

**幂等**：`execution_task` 的状态流转用带条件 UPDATE（`WHERE status = ?`），防止并发取消/完成互相覆盖。

### 8.2 语句分类与 SQL 解析校验

```java
public enum StatementType { READ, WRITE }

public final class SqlStatementClassifier {
    // READ: SELECT、SHOW、DESCRIBE、EXPLAIN、SET、USE
    // WRITE: 其余全部，含 CREATE(TEMPORARY)、ALTER、DROP、TRUNCATE、INSERT、
    //        LOAD、EXPORT、IMPORT、ANALYZE TABLE、ADD JAR、DFS、MSCK、COMPACTION
    public StatementType classify(List<String> statements) { /* 任一 WRITE → 整任务 WRITE */ }
}
```

| 规则 | 实现要求 |
|---|---|
| 只分两类 | 不设 DDL 类；`DROP DATABASE ... CASCADE` 额外要求平台 ADMIN + 显式确认参数 |
| 多语句脚本 | 一个任务、同一连接同一会话、按 `;` 顺序执行；任一语句为 WRITE 则整任务 WRITE；首个失败处停止，已执行语句不回滚 |
| 团队库前缀 | 引用非本团队 `{team.code}_` 前缀的库一律拒绝；CTE 别名不算真实表；覆盖子查询、UNION、JOIN、`INSERT INTO ... SELECT` 两侧、多语句、`USE` |
| 未限定库名 | 按脚本内 `USE` 或脚本默认库解析；都没有则提交阶段 400 |
| 解析器 | 优先用 hive-jdbc standalone 的 Hive ParseDriver 取语法树，**只解析不访问元数据**；无法覆盖的语法拒绝执行（fail-closed）。解析器覆盖率待验证 |
| 不得误拦 | 别名、字符串字面量、注释、反引号中的库名不得误判；要有正反样例测试 |
| 视图 | 只按视图名加锁，不解析底层表（已知局限） |

### 8.3 锁与心跳（PostgreSQL 普通表，不用 advisory lock，不用进程内锁）

```text
申请锁：
  BEGIN;
  SELECT * FROM exec_lock WHERE lock_key = :key FOR UPDATE;
  -- 不存在则插入锁头行；存在则检查模式兼容性
  -- 兼容则写持有记录并更新 expires_at = now() + TTL
  COMMIT;
  -- 不兼容则保持 QUEUED，记 wait_reason = 'LOCK'、wait_since = now()
```

| 项 | 规则 |
|---|---|
| 锁 key | 统一小写；`TABLE:{clusterRef}:{db}.{table}`；分区可细化到分区；`clusterRef` 取自 jdbcUrl 的 `host:port`，同一集群的不同团队连接共用锁 |
| 临时表 | `TEMP:{taskId}:{table}`，任务内有效 |
| 模式 | 全局写锁（WRITE 任务互斥，同一时刻最多 1 个）；对象锁读共享、写排他 |
| 心跳 | 持有者每 10 秒续期 `expires_at`；异常退出后由后台清理任务回收；启动时对账回收残留锁 |
| 等待状态 | 等锁任务保持 QUEUED，带 `wait_reason` 与 `wait_since`；不计入并发槽位 |
| 超时 | 读 60 秒、写 300 秒、单任务累计 600 秒；读/写超时置 FAILED + `LOCK_WAIT_TIMEOUT`；累计到顶后不再重试 |
| 兜底 | 排他锁加唯一约束，防止并发申请双双成功 |
| 测试 | 正常释放、任务异常后过期回收、进程 kill 后重启对账释放，三类都要覆盖 |

**为什么不用 advisory lock**：它绑定数据库连接，连接归还池即失效；普通表锁可以带过期时间并被后台清理。

### 8.4 队列与派发

```text
就绪任务 = status=QUEUED AND next_attempt_at <= now()
         AND 该任务未因锁不兼容被阻塞（被阻塞的保持 QUEUED，不占槽）
派发循环（1s）：
  1. 收集有待执行任务的团队（未被管理员暂停）
  2. 跨团队轮询：每轮每个团队取一个候选
  3. 团队内按 queue_seq 升序取
  4. 逐层检查：全局 max-concurrent → 团队 per-team-limit → 代码库 → DAG 并行
  5. 通过则派发；配额满的团队本轮跳过，等下一轮
```

| 规则 | 值 / 说明 |
|---|---|
| 全局并发 | 1–3，出厂 1，本机建议 3（批准内存调整）或 2 |
| 写并发 | 恒为 1，由全局写锁保证；并发 3 对写任务没有帮助 |
| 每团队 / 每代码库 / 每 DAG | 默认 3，管理员可按团队调低 |
| 队列 | 集群 50、团队 10，满则 429；响应带当前队列深度 |
| 顺序保证 | 只断言跨团队轮询公平与团队内 FIFO，**不做全局严格先后断言** |
| 管理员策略 | `PUT /admin/teams/{id}/execution-policy`（`paused`、`maxConcurrent`）；暂停只停止派发，不杀运行中任务；写审计 |
| 堆压力保护 | 堆压力比 > 0.75 持续 5 分钟告警，> 0.9 停止派发只读任务（指标见 §12.4） |

### 8.5 DAG 状态机

**运行状态**：QUEUED / RUNNING / PAUSED / SUCCESS / FAILED / PARTIAL_SUCCESS / CANCELLED / INTERRUPTED。
**节点状态**：PENDING / BLOCKED / QUEUED / RUNNING / SUCCESS / FAILED / SKIPPED / CANCELLED / INTERRUPTED。

```text
终态聚合优先级：FAILED > CANCELLED > INTERRUPTED > PARTIAL_SUCCESS > SUCCESS
PAUSED 不是终态
```

| 环节 | 实现要点 |
|---|---|
| 定义校验 | 保存时与运行前都做拓扑排序 + 环检测（返回环路径）；节点 ≤ 50、深度 ≤ 20；不允许重复边；脚本与连接必须同团队 |
| 触发 | 一个事务内写 `dag_run` 与全部 `dag_run_node(PENDING)` 并冻结 `graph_snapshot`，之后才创建执行任务 |
| 就绪判定 | 所有上游 SUCCESS；按 `(priority ASC, topo_seq ASC, node_id ASC)` 入队；与手动任务共用执行队列 |
| 重复触发 | 同一 DAG 已有 QUEUED/RUNNING/PAUSED 运行时返回 409 `DAG_RUN_ACTIVE`，带 `existingRunId`；数据库部分唯一索引兜底并发双击 |
| STOP_ON_FAILURE（默认） | 未开始的节点 SKIPPED；已入队未开始的取消；已在运行的跑完；运行为 FAILED |
| CONTINUE_ON_FAILURE | 失败节点下游 SKIPPED，其他分支继续；有成功有失败为 PARTIAL_SUCCESS |
| PAUSE_ON_FAILURE | 失败节点下游 BLOCKED，其他分支继续；同级运行中的节点跑完；无可运行节点时 PAUSED |
| PAUSED 恢复 | 无单独恢复接口：对失败节点 `retry` 或 `skip` 后自动重新派发；也可取消整图 |
| 取消 | 整图取消：运行中节点走取消流程，已入队 CANCELLED，未开始 SKIPPED；单节点取消：其下游 SKIPPED，同级继续 |
| 重跑 | 永远新建运行并指向原运行，原运行不变；模式：FAILED_AND_DOWNSTREAM（默认）/ FULL / MANUAL；对 SUCCESS 运行只允许 FULL，其他返回 400；原运行未结束返回 409；MANUAL 的 nodeIds 必须属于该 DAG，否则 400；不在范围内的节点置 SKIPPED（`NOT_IN_RERUN_SCOPE`） |
| 启用与删除 | `enabled=false` 禁止新建运行（409），运行中按快照继续；有历史运行只允许软删除 |
| 重启 | 运行中的节点任务置 INTERRUPTED；不自动续跑；PAUSED 保持 |
| 图接口 | `GET /dag-runs/{id}/graph` 返回节点状态、尝试次数、taskId、起止时间、错误、边与布局 |

**幂等要求**：节点间无事务，SQL 必须幂等（优先 `INSERT OVERWRITE`）；编辑器对 `INSERT INTO` 给出提示。

### 8.6 认证与凭据加解密

**认证**

| 项 | 实现 |
|---|---|
| 会话 | 普通 Servlet HttpOnly Session，`SameSite=Lax`，空闲 60 分钟；CSRF 开启，前端带 `X-XSRF-TOKEN` |
| 首个管理员 | 首次启动自动创建 `admin`；初始密码取 `DWM_BOOTSTRAP_ADMIN_PASSWORD`；首次登录强制改密；改密后从 `.env` 删除该变量 |
| 注册 | `dwm.auth.register-enabled`（默认 true）；新注册用户固定 USER，不属于任何团队；**不提供默认角色配置项** |
| 登录保护 | 不锁定账号、不限制会话数；保留失败审计，按用户名简单限流（`dwm.auth.login-max-failures=0` 表示关闭） |
| 扩展点 | `IdentityProvider.authenticate/findByUsername/linkAccount` 返回 `DwmPrincipal(userId, username, globalRole, authSource)`；`LocalIdentityProvider` 为本期实现 |
| 团队角色 | 由低到高 `VIEWER`（只读人员，rank 1）< `TESTER`（测试人员，rank 2）< `DEVELOPER`（开发人员，rank 3）< `ADMIN`（管理员，rank 4）；创建团队者自动为 `ADMIN`；`TeamRoleResolver` 每次请求从 PostgreSQL 解析，按 userId 缓存 60 秒；成员/角色变更主动清缓存 |
| 权限口径 | `VIEWER` 只读；`TESTER` 追加提交 / 取消 HQL 执行、catalog 采样、触发 / 重跑 / 取消 DAG 运行与节点操作；`DEVELOPER` 追加项目 / 需求 / 设计文档 / 代码库 / 脚本 / 表元数据 / DAG 定义 / 运维动作；`ADMIN` 追加团队设置与管理、成员管理、连接管理、代码库强制删除 |
| 成员添加 | `POST /teams/{teamId}/members` 请求体 `{nickname, teamRole}`，按 `sys_user.display_name` 匹配（忽略首尾空白与大小写）；未设置昵称的历史用户回退按用户名（不区分大小写）匹配；未找到 404 `NOT_FOUND`、重名昵称 400、已停用或已是成员 400、非法角色值 400；成员列表返回 `userId`、`username`、`nickname`、`teamRole` |
| 唯一管理员保护 | 团队至少保留一名 `ADMIN`；仅一名管理员时将其降级或移除返回 409 `LAST_TEAM_ADMIN`；成员增删改在事务内对团队行 `SELECT ... FOR UPDATE` 加锁 |
| SSO 规则 | `dwm.auth.sso-enabled=true` 时强制关闭本地注册；必须保留至少一个本地管理员；禁用或降级最后一个本地管理员被拒绝；同时关闭本地登录导致启动失败 |
| 鉴权口径 | 非成员访问团队资源统一 404（响应不含资源字段）；成员角色不足 403；平台 ADMIN 在任意团队视同全部团队角色 |

**凭据加密**

```text
主密钥：DWM_SECRETS_MASTER_KEY（32 字节 Base64，缺失即启动失败）
数据密钥：HKDF-SHA256(主密钥,
                   salt = teamId,
                   info = "dwm:cluster_connection:v" + key_version)
密文：AES-256-GCM(password_enc)，每团队每版本一把密钥
```

| 项 | 规则 |
|---|---|
| 可见性 | 接口只返回脱敏字段：`username`、去除敏感参数的 `jdbcUrl`、`passwordSet: true`；不返回密码明文或密文 |
| 内存 / 日志 | 解密结果只在单次连接的短生命周期对象中存在；不进日志、指标标签、异常信息、前端 |
| 审计 | 连接创建/修改/轮换/删除、解密使用、跨团队访问尝试保留 180 天；HQL 执行 90 天 |
| URL 校验 | 只允许 `jdbc:hive2://`；主机和端口须在 `dwm.connections.allowed-hosts` 白名单；URL 内嵌 `用户名:密码@` 或敏感参数一律 400 |
| `clusterRef` | 保存连接时从 jdbcUrl 提取 `host:port`，作为锁命名空间；提取规则（省略端口时是否补 10000）待确认 |

### 8.7 密钥轮换

**密钥版本轮换（主密钥不变）**

1. 备份数据库。
2. 管理员在安全设置中把生效 `key_version` 加 1；此后新保存的连接用新版本加密。
3. 调用 `POST /admin/crypto/reencrypt` 全量重加密。后台任务，可重复执行，已转换记录跳过。**执行期间禁止创建/修改连接，返回 409 `REENCRYPT_IN_PROGRESS`；查询不受影响。**
4. 调用 `GET /admin/crypto/status` 确认各版本密文数量，旧版本必须为 0。
5. 确认后停用旧版本（停用操作方式待确认）。

**主密钥轮换（另一件事）**

1. 备份数据库，确认备份可用。
2. 同时配置 `DWM_SECRETS_MASTER_KEY`（新）与 `DWM_SECRETS_MASTER_KEY_PREVIOUS`（旧）。
3. 按上述流程全量重加密并确认旧版本密文数为 0。
4. 移除 `DWM_SECRETS_MASTER_KEY_PREVIOUS`。

**保存要求**：主密钥与数据库备份分开保存；数据库备份离开主密钥无法恢复。

### 8.8 取消、超时与结果上限

| 项 | 实现 |
|---|---|
| 查询超时 | `Statement.cancel()`；SRE 实测可让 HS2 在几秒内停止本地 MR 作业；30 秒后强制断连只是取消语句无效时的兜底 |
| 状态显示 | 被取消或超时的写任务显示“写入可能不完整，请校验目标表”；**不得出现“作业可能仍在运行”** |
| 数据清理 | 平台不清理 Hive 侧数据；提交者自行检查目标表（行数/分区/抽样），重写类语句重跑覆盖，追加类语句先查重复数据 |
| 结果上限 | 预览 500 行 / 1 MB；完整结果 5000 行 / 5 MB，超过截断并标记；SHOW/DESCRIBE 不加 LIMIT，由流式读取和硬上限保护内存 |

---

## 9. API 统一约定与错误码表

### 9.1 约定

| 项 | 规则 |
|---|---|
| 前缀 | `/api/v1`；除注册登录外全部需要认证 |
| 分组 | auth / users / teams / connections / projects / repositories / scripts / metadata-sample / execution / dags / dag-runs / monitor / admin / ops |
| 作用域 | 资源路径带团队或项目作用域，如 `/teams/{teamId}/connections`；服务端由资源 id 反查团队校验，不信任请求体中的 teamId |
| 响应 | `{ code, message, data, traceId }`；分页统一 `page`、`size`、`sort`，响应含 `total` |
| 时间 | ISO 8601 带时区；`TIMESTAMPTZ` |
| OpenAPI | `springdoc-openapi-starter-webmvc-ui` 2.x；仅 local/dev profile 暴露 Swagger UI；CI 导出 `openapi.json` 并 lint |
| 禁止 | 任何 `/schedules*` 接口、cron 字段；CI 检查定义中不得出现 cron/schedule |

### 9.2 错误码表（实现时按此映射）

| HTTP | 错误码 | 触发场景 |
|---|---|---|
| 400 | `INVALID_SQL` | SQL 解析失败、语句分类无法确定、引用其他团队库前缀（同时记审计） |
| 400 | `UNQUALIFIED_TABLE` | 表名未限定库且脚本内无 `USE`、无默认库 |
| 400 | `INVALID_JDBC_URL` | 协议非 `jdbc:hive2://`、URL 内嵌凭据/敏感参数、主机端口不在白名单 |
| 400 | `NOT_DAG_NODE` | MANUAL 重跑的 nodeIds 不属于该 DAG |
| 400 | `RERUN_MODE_NOT_ALLOWED` | 对 SUCCESS 运行使用非 FULL 重跑模式 |
| 400 | `BAD_REQUEST` | 非法团队角色值、添加成员时昵称存在多个同名用户、用户已停用或已是成员 |
| 403 | `TEAM_ROLE_INSUFFICIENT` | 团队成员但角色不足；CSRF 令牌缺失也返回 403 |
| 404 | `TEAM_RESOURCE_NOT_FOUND` | 非成员访问团队资源；响应不得包含资源字段 |
| 409 | `DAG_RUN_ACTIVE` | 重复触发活跃运行、原运行未结束时重跑；响应带 `existingRunId` |
| 409 | `REENCRYPT_IN_PROGRESS` | 重加密期间创建/修改连接 |
| 409 | `RESOURCE_NOT_EMPTY` | 删除非空代码库；响应列出脚本数、样例数、DAG 数 |
| 409 | `DAG_DISABLED` | 对 `enabled=false` 的 DAG 新建运行 |
| 409 | `LAST_LOCAL_ADMIN` | 启用 SSO 后禁用或降级最后一个本地管理员 |
| 409 | `LAST_TEAM_ADMIN` | 将团队唯一的管理员改为其他角色或将其移除（需先添加另一名管理员） |
| 429 | `QUEUE_FULL` | 集群或团队队列满；响应带当前队列深度 |
| 500 / 任务失败 | `LOCK_WAIT_TIMEOUT` | 等锁超时（读 60s / 写 300s / 累计 600s）；任务 FAILED |
| 任务失败 | `TIMEOUT` | 查询超时；任务 TIMEOUT，不重试 |
| 任务失败 | `CROSS_TEAM_ACCESS_DENIED` | 跨团队库引用被拦；同时写审计并在监控页告警 |
| 任务失败 | `INTERRUPTED` | 平台重启后遗留的 RUNNING 任务 |

> `LOCK_WAIT_TIMEOUT` 与 `TIMEOUT` 是两个独立结果：前者说明有其他写任务在执行，后者说明查询本身过重。

---

## 10. 前端开发指南

### 10.1 目录与职责

```text
web/src/
├── api/          # 按分组的 API 客户端；类型由 openapi.json 生成
├── views/        # 9 个用户手册对应的页面：team/connection/project/repository/script/execution/dag/catalog/monitor
├── components/   # SqlEditor、DagGraph、Timeline、QueueBoard、ResultTable
├── stores/       # Pinia：user、team（当前团队）、execution、dag
├── router/       # 带团队作用域的路由
├── utils/        # 请求封装、CSRF、格式化
└── types/        # API 类型
```

### 10.2 关键约定

| 项 | 规则 |
|---|---|
| CSRF | 登录后从 Cookie 读 `XSRF-TOKEN`，写请求带 `X-XSRF-TOKEN` 头 |
| 当前团队 | 用户可属多团队；服务端不设默认团队；前端在 Pinia 保存当前团队，所有团队资源请求显式带 teamId 或资源 id |
| 排队状态 | `QUEUED` 任务展示等待原因：全局槽位 / 团队配额 / 团队被暂停 / 锁；展示 `wait_since` 起算的等待时长 |
| DAG 视图 | 拓扑图按节点状态着色；时间线展示各节点起止与排队时长；`PARTIAL_SUCCESS` 与 SUCCESS 明显区分 |
| 结果表 | 预览 500 行 / 1 MB；超过时显示截断标记；不内置 CSV 导出（二期） |
| 写任务提示 | 取消/超时后显示“写入可能不完整，请校验目标表”，**不显示“作业可能仍在运行”** |
| 危险动作 | 强制删除代码库、重加密、团队执行策略调整需要二次确认；成功后提示审计已记录 |
| 术语 | 不出现“调度周期 / Cron / 定时触发”；统一用“作业 DAG / DAG 运行 / 节点运行 / 依赖” |

---

## 11. 测试指南

### 11.1 分层与目标

| 层级 | 范围 | 工具 | 占比 |
|---|---|---|---|
| L1 单元 | 语句分类器、锁管理、状态聚合、拓扑序、截断、权限判定 | JUnit 5 + Mockito + AssertJ | ~62% |
| L2 Spring 切片 | Controller、404/403 口径、异常映射、Repository、Service 事务 | `@WebMvcTest`、`@DataJpaTest`、`@SpringBootTest` | ~20% |
| L3 真实依赖 | PostgreSQL（Flyway）、Hive（真实 HS2） | Testcontainers PostgreSQL、独立 `hive-it` 容器、Failsafe `*IT` | ~13% |
| L4 E2E | 注册登录 → 团队切换 → 建连接 → 建代码库 → DAG → 重跑 | Playwright | ~5% |
| L5 手工 | 权限矩阵、监控可读性、危险操作、部署文档 | 用例清单 | — |

**覆盖率（行）目标**：`…execution`（含分类器、锁、队列）≥ 85%；`…dag` ≥ 80%；`…team`/`…repository`/`…connection` ≥ 70%；`…auth` ≥ 75%；`…security`/`…user` ≥ 60%；整体 ≥ 60%。

### 11.2 测试约定

| 项 | 规则 |
|---|---|
| 数据命名 | 库名 `tst_<用途>`；表名统一 **`it_` 前缀**；跨进程用 PostgreSQL advisory lock 协调 |
| 可替换时钟 | 实现初期提供 `ClockProvider`；锁过期、心跳、重试退避、会话超时、角色缓存测试统一注入，不用墙上时钟精确断言 |
| 时序断言 | 断言任务记录中的起止时间 + 屏障控制，不直接比较墙上时钟 |
| Hive 集成 | 独立 `hive-it` 容器（127.0.0.1:10001，独立 Derby 与 warehouse），复用现有黄金数据集 JDBC 封装与比对器 |
| 取消 / 超时 | 放在测试最后执行，避免影响其他用例 |
| CLI | `mvn test`（快速）、`mvn verify -Pit`（集成）、`pnpm test` / `pnpm e2e`（前端） |

### 11.3 必测清单（按最终值改写）

| 组 | 场景 | 断言要点 |
|---|---|---|
| C | 四层配额与队列 | 全局默认 1、团队/代码库/DAG 各 3 生效；集群 50 / 团队 10 满时 429 并带队列深度；**不要沿用设计稿中的“每团队 2”** |
| C | 并发写与锁 | 3 个写恰好 1 个运行、2 个排队且不占槽；key 含库名且小写；读 60s / 写 300s / 累计 600s 后 FAILED `LOCK_WAIT_TIMEOUT`；重启对账释放锁 |
| C | 重试与取消 | 瞬时故障重试 1 次、退避 30 秒、重新取锁；查询超时不重试；累计等锁到顶不重试；取消不触发重试 |
| C | 连接池 | 连续执行多个含 SET/USE/ADD JAR 的任务后连接池不耗尽；**不实现“每任务建连”退化方案** |
| T | 团队隔离 | 非成员 404 且不含资源字段、角色不足 403、被移出后立即失效；跨团队连接被拒绝 |
| T | 团队成员与角色 | 按昵称添加成员（忽略大小写与首尾空白），未设昵称回退用户名；重名昵称 400、未知昵称 404、非法角色 400；唯一 ADMIN 降级或移除 409 `LAST_TEAM_ADMIN`，添加第二管理员后可调整；TESTER 可提交执行 / 采样 / DAG 运行但不可编辑资产，VIEWER 只读 |
| T | 解析校验 | CTE 别名、子查询、UNION、`INSERT INTO ... SELECT` 两侧、多语句、`USE`、字面量/注释不误拦；解析失败 fail-closed |
| T | 连接安全 | 协议、白名单、`clusterRef` 提取、`用户名:密码@` 内嵌拒绝；同一密码在不同团队密文不同；主密钥缺失启动失败 |
| R | 代码库 | 3 个库互不可见；删除非空 409；强制删除只删平台记录；复制时数据样例不复制、连接重新绑定 |
| D | DAG | 节点 50/深度 20 边界、环检测；入队顺序 `(priority, topo_seq, node_id)`；三种失败策略；终态聚合优先级；PAUSED 后 retry/skip 自动恢复；重跑三模式与 409 `DAG_RUN_ACTIVE` |
| A | 认证 | 新注册 USER 且无团队；无默认角色配置项；首次强制改密；Cookie HttpOnly + Lax；空闲 60 分钟失效；不锁定账号；SSO 启用后注册关闭且保留本地管理员 |
| K | 密钥轮换 | 重加密幂等；期间创建/修改连接 409 `REENCRYPT_IN_PROGRESS`；状态接口确认旧版本密文为 0 |
| — | 结果上限 | 600 行 → 预览 500；6000 行 → 完整结果 5000 截断 |

**CI 门禁**：后端快速测试必过；前端检查必过；Hive 集成夜间必过；E2E 发版必过；覆盖率汇总；OpenAPI lint（不得含 cron/schedule）。

---

## 12. 构建与部署

### 12.1 构建

```bash
# 后端
mvn -B clean verify                         # 单元测试 + 打包
mvn -B verify -Pit                          # 含 Hive 集成测试

# 前端
cd web && pnpm install --frozen-lockfile && pnpm build

# 镜像
docker compose build
```

### 12.2 compose 约束

| 项 | 值 |
|---|---|
| 服务 | `dwm-postgres`（postgres:16，`pg_isready` 健康检查）→ `dwm-server`（`depends_on: service_healthy`）→ `dwm-web`（Nginx） |
| 端口 | 全部 `127.0.0.1:` 前缀；server 8081、web 8080；PostgreSQL 不发布端口 |
| 卷 | `dwm-pgdata`、`dwm-data:/data/dwm` |
| CPU | server 1.5 核、postgres 0.5 核、web 0.25 核 |
| 安全 | 不挂 `docker.sock`，不挂宿主机根目录；容器以非 root 运行 |
| Actuator | 仅暴露 `health,info,prometheus`，仅 127.0.0.1；Swagger 仅 local profile |

### 12.3 升级与回滚

1. 备份 PostgreSQL（`pg_dump -Fc`）与主密钥副本。
2. 拉取新镜像，Flyway 自动执行新增迁移（禁止修改已应用迁移）。
3. 启动后验证 readiness、登录、探活、队列统计。
4. 回滚：退回上一版镜像；Flyway **不自动回滚**，数据库用前滚补偿迁移修复；不要直接 `DROP` 已应用迁移。

### 12.4 可观测性接入

| 项 | 说明 |
|---|---|
| 日志 | stdout + `/data/dwm/logs/dwm-server.log`（按天与大小滚动，30 天）；上下文带 userId、execId、sqlId、teamId；HQL 截断 2KB；**结果和凭据不入日志** |
| 指标 | `dwm_hql_active`、`dwm_hql_active_by_type{type=read|write}`（write 恒 ≤ 1）、`dwm_hql_queue_depth`、`dwm_hql_retry_total`、`dwm_hive_write_mutex_wait_seconds`、`dwm_lock_expired_total`、`dwm_dag_stuck_seconds` |
| 健康 | `/actuator/health/liveness`（JVM）、`readiness`（PostgreSQL + 目录，**不要求 Hive 可达**）、`hive` 单独分组 |
| 告警 | 单团队活跃 > 2（按最终值应为 > 3，见 §14.1）需复核；堆压力 > 0.75 持续 5 分钟告警、> 0.9 停止派发只读；DAG 卡住 > 900 秒 |

---

## 13. 编码约定

| 项 | 约定 |
|---|---|
| 语言 | Java 17；类型 / TypeScript 严格模式；SQL 文件统一 LF |
| 命名 | 类大驼峰、方法小驼峰、常量大写下划线；数据库表名小写下划线；API 路径 kebab-case |
| 分层 | Controller 不写业务逻辑；Service 不直接依赖 HttpServletRequest；跨模块只走 Service 接口 |
| 异常 | 业务异常统一 `DwmException(ErrorCode, args)`；禁止在异常消息中放入 SQL 全文、结果或凭据 |
| 事务 | 先落库再派发；状态流转用条件 UPDATE；DAG 触发在单事务内完成 |
| 安全 | 所有带团队作用域的接口必须调用 `TeamAccessGuard`；连接凭据只在 `ConnectionCryptoService` 内解密 |
| 日志 | 结构化；不含密码、密文、完整结果；HQL 截断 2KB |
| 提交 | Conventional Commits；PR 必填“文档是否同步”“是否新增配置项”“是否影响错误码” |
| 文档 | README/CHANGELOG 随版本更新；API 变更随 PR 更新 OpenAPI 注解；术语统一用“作业 DAG”，不写“调度” |

---

## 14. 待验证项与已知局限

### 14.1 实现前需要复核

| # | 项 | 说明 |
|---|---|---|
| 1 | 包根名 `com.dwm` 与表名/类名 | 本文给的是建议命名，需团队确认后全项目统一 |
| 2 | Hive ParseDriver 覆盖率 | 只解析不访问元数据；特殊语法需 fail-closed；要准备误拦/漏拦样例 |
| 3 | HikariCP 大小 4 在应用内是否稳定 | 驱动层已验证 4 连接可用，应用内未验证；含 SET/USE/ADD JAR 任务用完即关，连接创建频繁属正常 |
| 4 | `clusterRef` 提取规则 | jdbcUrl 省略端口时是否补 10000，未定 |
| 5 | DAG 深度定义 | 本文按“最长依赖链节点数”写，需架构师确认 |
| 6 | 无前缀库的归属 | 默认提案为“公共只读库，所有团队可 SELECT、禁止写”，待产品确认 |
| 7 | 监控告警阈值中的旧值 | 设计稿 §4.4 写“每团队活跃 > 2 告警”，按最终裁定应为 > 3 |
| 8 | 停用旧密钥版本的操作方式 | 轮换第 5 步没有给出接口或设置项 |
| 9 | 测试专家列出的个别断言 | 分区锁与读锁兼容关系、`INTERRUPTED` 在聚合中的优先级（本文已按裁定写，需测试复核） |
| 10 | 错误码命名与响应包络 | 本文按裁定值与常见实践拟定 `ApiResponse{code,message,data,traceId}` 及错误码名（如 `LOCK_WAIT_TIMEOUT`、`DAG_RUN_ACTIVE`、`REENCRYPT_IN_PROGRESS`、`CROSS_TEAM_ACCESS_DENIED`），需架构师确认后冻结 |

以上 10 项即 Docu 交付时列出的"需人类复核"清单，此处集中列出；编码前须逐项确认，其中涉及命名与接口契约的项一旦冻结，后续变更成本高。

### 14.2 未经用户批准不得修改 Hive compose

| 改动 | 用途 | 状态 |
|---|---|---|
| `SERVICE_OPTS: "-Xmx2G"` | 并发 3 的内存前提 | 建议，**未批准** |
| `mem_limit: 3G` | 防止 Hive OOM 拖垮 Docker VM | 建议，**未批准** |
| `restart: unless-stopped` | 重启后自动拉起 | 建议，**未批准** |
| 日志轮转 `max-size: 10m, max-file: 5` | 防止 stdout 无限增长 | 建议，**未批准** |
| Docker Desktop 内存 7–8 GB | 并发 3 的宿主机前提 | 建议，**未批准** |

未批准时按并发 1 运行；本机建议值 2 或 3 仅在批准且压测通过后由管理员显式调整。

### 14.3 已知局限

- 团队隔离是**逻辑隔离**（库名前缀 + SQL 解析 fail-closed），不是安全边界；强隔离需按团队拆分 HS2 与 warehouse。
- HS2 为 `doAs=false`、单一 OS 身份，平台层校验挡不住绕过平台的直连 HQL。
- 视图只按视图名加锁，不解析底层表。
- 单实例、无 HA；会话存 JVM，容器重建后全员重新登录。
- 节点间无事务，SQL 必须幂等；写任务取消/超时后 Hive 侧数据可能不完整，平台不清理。
- 结果完整导出、附件、全文检索、深度监控均为二期。
- 现有 minicluster `README.md` 仍是早期 Tez 方案稿，与实际 MR 实现不一致；引用以《开发文档.md》为准。

---

## 15. 收口区

### 📌 TL;DR（3–5 行）

1. dwm 是 Hive minicluster 的外围配置平台，独立 compose 部署，只经团队登记的 `jdbc:hive2://host.docker.internal:10000` 访问 HS2；不改 Hive compose。
2. 实现顺序：compose + Flyway schema → 认证与团队 → 连接与凭据 → 执行链路（分类/解析/锁/队列）→ DAG → 查询与监控。
3. 并发出厂默认 **1**，范围 1–3；团队/代码库/DAG 上限各 **3**；写任务恒串行，由 PostgreSQL 表锁 + 10 秒心跳保证，Hive 侧没有锁。
4. 语句只分 READ / WRITE；解析失败或跨团队库引用一律拒绝；取消/超时后写任务提示校验目标表，绝不显示“作业可能仍在运行”。
5. cron 不做、不建表、不留接口；只做执行前依赖 DAG，重跑默认 FAILED_AND_DOWNSTREAM。

### 🎯 核心结论卡片

| 项目 | 内容 |
|---|---|
| 文档类型 | 实现型开发文档（可直接指导编码） |
| 唯一准绳 | 任务下发【最终裁定值】；与设计稿正文冲突以本文为准（§1.2） |
| 最大实现风险 | SQL 解析器覆盖率、PostgreSQL 表锁正确性、DAG 状态一致性 |
| 硬约束 | 并发 1–3 出厂 1；写并发 1；等锁 60/300/600；结果 500/1MB 与 5000/5MB；测试表 `it_` |
| 上线闸门 | 30 分钟并发压测、备份恢复演练、权限矩阵验收、OpenAPI lint、覆盖率门禁 |

### ✅ 行动清单（≥3 条）

| # | 行动 | 负责 | 时点 |
|---|---|---|---|
| 1 | 确认包根名、表名与本文建议一致，冻结 `DwmProperties` 配置键清单 | 开发 + 架构师 | 编码前 |
| 2 | 搭建 compose 骨架与 Flyway `V1__init.sql`，打通团队连接、探活与登录 | 开发 | 第 1 周 |
| 3 | 实现初期提供 `ClockProvider` 可替换时钟，否则锁与退避测试无法稳定 | 开发 + 测试 | 执行链路开发前 |
| 4 | 实现 `SqlStatementClassifier` 与 `HiveSqlParser` 的正反样例集，验证 fail-closed | 开发 + 测试 | 执行链路开发前 |
| 5 | 实现 PostgreSQL 表锁、心跳与启动对账，完成三类释放测试 | 开发 + 测试 | 开启并发前 |
| 6 | 确认 Hive 内存调整是否获批；未获批前维持并发 1，禁止改 Hive compose | 用户 / SRE | 开启并发 3 前 |
| 7 | 按本文错误码表实现 `GlobalExceptionHandler`，并用契约测试固定 404/403 口径 | 开发 + 测试 | MVP 验收前 |
| 8 | 更新 minicluster `README.md` 的 Tez / MR 不一致说明 | Docu + 维护方 | 随迭代 |

### ⚠️ 待完善 / 已知局限

- 配置默认值、错误码、包/表名均为实现基线，需架构师与团队复核后冻结。**完整的 10 项待复核清单见 §14.1（实现前需要复核）**，编码前须逐项确认。
- SSO 只有扩展点与开关，真正对接、账号映射与迁移不在本期。
- 团队逻辑隔离不是安全边界；无前缀库归属待产品确认。
- 解析器覆盖率、HikariCP 应用内稳定性、scratch 目录覆盖写隔离仍待验证。
- Hive compose 四项改进均未获批准；并发 3 只做过小数据量预演，30 分钟压测未做。
- 密钥轮换第 5 步“停用旧版本”的具体操作方式未给出。
- 本文不替代用户手册与运维手册；操作类内容见 `docs/manual/` 与 `docs/ops/`。

### 📚 数据来源 & 成员产出索引

| 来源 | 用途 |
|---|---|
| `system-design-dwm-2026-12-18.md`（Archi / Rex / Tessa / Docu） | 数据模型、API 清单、模块清单、并发实测、测试策略、文档结构的上游依据 |
| 任务下发【最终裁定值】1–15 | 与正文冲突时的唯一准绳，见 §1.2 |
| 架构师后续裁决（并发默认 1、配额 3、SSO 应急入口、密钥轮换、等锁三项、取消/超时实测、容器 CPU 上限） | §5、§8、§12 的具体取值 |
| 工作区 `g:\opencode\mini-cluster\开发文档.md` 与 `compose.yaml` | Hive 3.1.3 minicluster 已验证事实（MR 本地模式、命名卷、端口、 Derby 限制） |
| Docu 此前交付的文档结构设计与多轮口径更新清单 | 术语、手册章节、并发与凭据的统一措辞 |

---

> 本报告由工程保障团队 AI 协作生成，关键决策请由人类工程负责人复核。
