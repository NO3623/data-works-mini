# dwm（data-works-mini）— Hive minicluster 外围配置平台

dwm 是现有 Hive minicluster（`g:/opencode/mini-cluster`）的外围配置平台（“短尾猫”）：提供用户与团队、集群连接与凭据、项目/需求/设计文档、代码库与 HQL 脚本、HQL 执行队列与锁、执行前依赖 DAG、集群数据查询（catalog）、监控与运维留痕。

> **当前状态（阶段 1–8 已实现）**：M1–M8 的 MVP 后端能力（Spring Boot 3.2.5 / JDK 17）与 Vue 3 前端已落地；`mvn -B test` 当前 28 个测试类、137 项测试通过（H2 内存库，PostgreSQL 模式）。**不实现 cron 定时调度**（无相关表、无 `/schedules*` 接口、无 cron 字段），只做执行前依赖 DAG。
>
> 真实环境验证已补齐（2026-12-21）：真实 PostgreSQL 16 上 Flyway `V1/V2/V4/V5/V6/V7` 全部成功；dwm compose 栈（postgres/server/web）冒烟通过；真实 Hive 3.1.3 上的执行/DAG/catalog/探活/HS2 堆探针（JMX 10002 实测 used/max 与平台返回一致）/运维留痕验证通过；Playwright 浏览器 E2E 位于 `web/e2e/`（16/16 通过）。验证中发现并修复了 6 个仅在真实 PG/Hive/Java 17 路径暴露的缺陷（JDBC JSONB、驱动加载器、事务与审计等）。团队角色已改为 管理员 `ADMIN` / 开发人员 `DEVELOPER` / 测试人员 `TESTER` / 只读人员 `VIEWER`，添加成员改为按用户昵称匹配，且唯一管理员不可降级或移除（`V7__team_roles.sql` 已将既有 `OWNER` 迁移为 `ADMIN`）。
>
> 仍未闭环的事项见 [§10 已知局限、待复核项与未批准改动](#10-已知局限待复核项与未批准改动)（例如：Docker Desktop 内存已由用户调整为 4 CPU / 7.76 GiB，但 2026-12-21 的 30 分钟并发 3 压测未通过——Hive 容器两次触及 3 GiB 内存上限并重启，执行并发已恢复为出厂 1，详见 `../deliverables/engineering-assurance/load-test-dwm-2026-12-21.md`；浏览器 E2E 有 3 项 Low 级文案/错误码待改进、SSO 仅扩展点）。

## 目录

1. [项目简介与当前状态](#1-项目简介与当前状态)
2. [技术栈](#2-技术栈)
3. [目录结构](#3-目录结构)
4. [已实现模块（M1–M8）](#4-已实现模块m1m8)
5. [API 约定与错误码](#5-api-约定与错误码)
6. [前端](#6-前端)
7. [本地开发、构建与容器运行](#7-本地开发构建与容器运行)
8. [配置项摘要](#8-配置项摘要)
9. [测试说明](#9-测试说明)
10. [已知局限、待复核项与未批准改动](#10-已知局限待复核项与未批准改动)

> 设计依据与详细约定见 `../deliverables/engineering-assurance/dev-guide-dwm-2026-12-18.md`（《dwm 开发文档》）；本文是实现状态说明，与设计稿冲突处以源码实现为准，差异会明确标注。

---

## 1. 项目简介与当前状态

- **定位**：单团队/多团队共用的 Hive 数据开发与作业编排平台，独立 compose 部署，**不修改**现有 Hive minicluster 的 compose/源码/配置。
- **隔离方式**：团队隔离为**逻辑隔离**（团队库前缀 `{team.code}_` + SQL 解析 fail-closed），不是安全边界；强隔离需后续按团队拆分 HS2 与 warehouse。
- **本期已实现**（M1–M8 MVP）：
  - 认证与用户（本地注册开关、HttpOnly Session + CSRF、首个管理员与首次强制改密、全局角色 ADMIN/USER、IdentityProvider 扩展点与 SSO 规则）；
  - 团队、成员与角色（管理员 `ADMIN` / 开发人员 `DEVELOPER` / 测试人员 `TESTER` / 只读人员 `VIEWER`；添加成员按用户昵称匹配、唯一管理员不可降级或移除）、团队暂停；
  - 集群连接与凭据（jdbc:hive2 白名单、AES-256-GCM、密钥版本与全量重加密）；
  - 项目、需求、设计文档（版本/回滚）；代码库（软删除/恢复/复制）与 HQL 脚本（版本/diff/回滚）；
  - HQL 执行（READ/WRITE 分类、解析 fail-closed、PostgreSQL 表锁 + 心跳、四层配额队列、重试、取消/超时、结果上限）；
  - 作业 DAG（定义校验、三种失败策略、单节点 retry/skip/cancel、整图取消、三种重跑模式、终态聚合、图与时间线）；
  - 集群数据查询 catalog（库/表/列/分区/DDL、采样）；
  - 监控与运维留痕（30s 探活、Actuator 健康分组、Micrometer 指标、HS2 堆压力保护、Runbook 与二次确认审计）。
- **本期不实现**：cron 定时调度、内网 SSO 真正对接、CSV 导出、附件、全文检索、强隔离（拆分 HS2）、深度监控、Kerberos/Ranger。

---

## 2. 技术栈

| 层 | 技术 | 说明 |
|---|---|---|
| 后端 | Spring Boot 3.2.5 / JDK 17 / Maven | 单模块；`com.dwm` 为根包 |
| 持久层 | MyBatis（`mybatis-spring-boot-starter` 3.0.3） | `map-underscore-to-camel-case: true` |
| 数据库 | PostgreSQL 16（schema `dwm`）+ Flyway | 已应用迁移不可修改，变更结构一律新增迁移 |
| 连接池 | HikariCP，大小 4 | 3 个供执行任务、1 个供探活/元数据 |
| 认证 | Spring Security：普通 HttpOnly Session + CSRF | `SameSite=Lax`、空闲 60 分钟；不使用 JWT / Spring Session JDBC |
| 密码/凭据 | BCrypt（用户密码）；AES-256-GCM（连接凭据） | 凭据密钥按团队 + 版本派生（HKDF-SHA256） |
| 可观测性 | Spring Boot Actuator + Micrometer Prometheus | 暴露 `health,info,prometheus`；健康分组 `liveness` / `readiness` / `hive` |
| API 文档 | springdoc-openapi 2.5.0 | **仅 `local` profile 开启** Swagger UI |
| 调度 | Spring `@Scheduled` | `dwm.scheduler.enabled` 控制；派发循环 1 秒 |
| 测试 | JUnit 5 + Spring Boot Test + Spring Security Test + H2 | H2 使用 PostgreSQL 模式；测试禁用 Flyway，由 `test-schema.sql` 建结构 |
| 前端 | Vue 3.5 + Vite 6 + TypeScript 5.7（strict）+ Pinia 2 + Vue Router 4 + Element Plus 2.9 | 构建 `vue-tsc --noEmit && vite build` → `web/dist` |
| 部署 | Docker 多阶段构建（`maven:3.9-eclipse-temurin-17` → `eclipse-temurin:17-jre-alpine`）+ docker compose（`postgres:16` / dwm-server / `nginx:alpine`） | 容器非 root 运行（`dwm` 用户） |

---

## 3. 目录结构

```text
dwm/
├── pom.xml                          # Spring Boot 3.2.5 / JDK 17 / MyBatis / Flyway / springdoc
├── Dockerfile                       # 后端镜像（多阶段，含 Hive JDBC standalone 驱动）
├── .dockerignore                    # 排除 target/、.env、web/node_modules、web/dist
├── docker-compose.yaml              # dwm-postgres / dwm-server / dwm-web
├── nginx.conf                       # 静态托管 + /api 反代 dwm-server:8081（读写超时 610s）
├── .env.example                     # 环境变量样例，不含真实密钥
├── README.md
├── src/main/java/com/dwm/
│   ├── DwmApplication.java
│   ├── common/                      # ApiResponse / ErrorCode / DwmException / GlobalExceptionHandler
│   │                                # DwmMetrics / SensitiveTextSanitizer / ClockProvider
│   ├── config/                      # DwmProperties / SecurityConfig / ExecutionConfig / AuthStartupValidator
│   ├── auth/                        # AuthController / AuthService / BootstrapAdminInitializer
│   │                                # IdentityProvider / LocalIdentityProvider / DwmPrincipal / LoginAttemptLimiter
│   ├── user/                        # SysUser / UserController / UserService / SysUserMapper
│   ├── team/                        # TeamController / TeamService / TeamRole / TeamRoleResolver / MemberMapper
│   ├── security/                    # TeamAccessGuard / TeamRoleInterceptor / RequireTeamRole / AuditService
│   ├── connection/                  # ClusterConnectionController / AdminCryptoController
│   │                                # ConnectionCryptoService / Hkdf / JdbcUrlValidator / HiveConnectionTester
│   │                                # HiveDriverLoader / ReencryptService
│   ├── project/                     # Project / Requirement / DesignDoc 控制器、服务与版本表
│   ├── repository/                  # Repository / HqlScript（含版本）/ RepoTableMeta / RepoSample
│   ├── execution/                   # ExecutionController / ExecutionService / DispatchScheduler / ExecutionWorker
│   │                                # HiveExecutionRunner / LockManager / ResultCollector / ActiveStatementRegistry
│   │                                # SqlStatementClassifier / HiveSqlParser / HiveParseDriverValidator
│   ├── dag/                         # DagController / DagRunController / DagDefinitionService / DagRunService
│   │                                # DagRunScheduler / DagRunCoordinator / DagGraphValidator / DagStateAggregator / DagRunPlanner
│   ├── catalog/                     # CatalogController / MetadataQueryService / SampleQueryService
│   │                                # JdbcCatalogMetadataClient / MetadataCache / CatalogIdentifiers
│   ├── monitor/                     # MonitorController / MonitorService / ProbeService / MonitorScheduler
│   │                                # HeapPressureService / HeapPressureTracker / Hs2HeapProbe / HttpHs2HeapProbe
│   │                                # HiveHealthIndicator / MonitorMetrics / DagStuckCalculator / ProbeLogMapper
│   └── ops/                         # OpsController / OpsService / RunbookCatalog / OpsActionType
├── src/main/resources/
│   ├── application.yml              # 主配置（所有 dwm.* 与 env 占位）
│   ├── application-local.yml        # local profile：本机 PostgreSQL + 127.0.0.1:10000 Hive + 开启 springdoc
│   └── db/migration/
│       ├── V1__init.sql             # 初始 Schema
│       ├── V2__auth_first_login.sql # 首次登录强制改密字段
│       ├── V4__execution_retry_key.sql # 执行重试/幂等键、团队暂停、锁门表 execution_lock_gate
│       ├── V5__dag_runtime.sql      # DAG 运行状态机、失败策略、节点/运行字段
│       └── V6__monitor_catalog.sql  # probe_log、wait_reason=HEAP_PRESSURE
├── src/test/java/com/dwm/...        # 27 个测试类（auth/connection/dag/execution/catalog/monitor/ops/repository/security）
├── src/test/resources/
│   ├── application-test.yml         # H2(PostgreSQL 模式)、Flyway 关闭、scheduler 关闭、固定测试密钥
│   └── test-schema.sql              # 与迁移同步的测试结构
└── web/                             # Vue 3 前端
    ├── package.json / package-lock.json / tsconfig.json / vite.config.ts / index.html
    ├── src/{api,views,components,stores,router,utils,types,styles}/
    └── dist/                        # `npm run build` 产物，由 nginx 容器只读挂载
```

> 说明：`db/migration` 下**没有 `V3`**（编号不连续，属既有事实，不要重排或“修正”）。当前仓库未创建 `docs/`、`CHANGELOG.md`、`CONTRIBUTING.md`（见 §10）。

---

## 4. 已实现模块（M1–M8）

### 4.1 认证与用户（M1）

- **会话**：普通 Servlet HttpOnly Session，Cookie `SameSite=Lax`，空闲超时 60 分钟；容器重建/重启后会话失效，需重新登录。
- **CSRF**：开启（`HttpSessionCsrfTokenRepository`）。前端先 `GET /auth/csrf` 取 `{headerName, parameterName, token}`，非安全方法请求按返回的 `headerName` 携带令牌；缺失返回 403。
  > 与开发文档 §10.2“从 Cookie 读 `XSRF-TOKEN`”的写法不同，以实现为准。
- **注册**：`dwm.auth.register-enabled`（默认 `true`）；新注册用户 `global_role=USER`，不属于任何团队；无默认角色配置项。
- **首个管理员**：首次启动自动创建 `admin`，初始密码取 `DWM_BOOTSTRAP_ADMIN_PASSWORD`，首次登录强制改密（`must_change_password`）；改密后应从 `.env` 删除该变量。
- **登录保护**：按用户名简单限流（`dwm.auth.login-max-failures`，`0` 表示关闭）；不锁定账号。
- **全局角色**：`ADMIN` / `USER`；平台 `ADMIN` 在任意团队视同全部团队角色。用户管理接口（`/users`）仅全局 `ADMIN`。
- **扩展点**：`IdentityProvider`（`authenticate` / `findByUsername` / `linkAccount`，返回 `DwmPrincipal`），本期仅 `LocalIdentityProvider`。
- **SSO 规则**：`dwm.auth.sso-enabled=true` 时强制关闭本地注册；必须保留至少一个本地管理员（禁用/降级最后一个本地管理员返回 409 `LAST_LOCAL_ADMIN`）；不能同时关闭本地登录（启动校验失败）。

### 4.2 团队与权限（M2）

- 团队角色（由低到高）：`VIEWER`（只读人员，rank 1）< `TESTER`（测试人员，rank 2）< `DEVELOPER`（开发人员，rank 3）< `ADMIN`（管理员，rank 4）；`TeamRoleResolver` 每次请求从 PostgreSQL 解析，按用户缓存 60 秒（`dwm.auth.team-role-cache-ttl-sec`），成员/角色变更主动失效。创建团队者自动成为该团队的 `ADMIN`。
- 权限矩阵：
  - `VIEWER`：只读查询全部团队资源；
  - `TESTER`：只读 + 提交/取消 HQL 执行、catalog 采样、触发/重跑/取消 DAG 运行与节点操作（retry/skip/cancel）；
  - `DEVELOPER`：以上 + 创建/编辑项目、需求、设计文档、代码库、HQL 脚本、表元数据/样例、DAG 定义、运维动作；
  - `ADMIN`：以上 + 修改/删除团队、团队暂停、成员管理、连接管理、代码库强制删除。
  - 平台全局 `ADMIN` 在任意团队视同 `ADMIN`（全角色）。
- 成员添加：`POST /teams/{teamId}/members` 请求体 `{ "nickname": "张三", "teamRole": "TESTER" }`，按已注册用户的**昵称**（`sys_user.display_name`，忽略首尾空白与大小写）匹配；未设置昵称的历史用户回退按用户名（不区分大小写）匹配。昵称为空 400；未找到 404 `NOT_FOUND`（“未找到昵称为「X」的用户”）；存在多个同名昵称 400；用户已停用或已是成员 400；非法角色值 400。成员列表返回 `userId`、`username`、`nickname`、`teamRole`。
- 唯一管理员保护：团队至少保留一名 `ADMIN`。当团队只有一个管理员时，将其改为其他角色返回 409 `LAST_TEAM_ADMIN`，移除该管理员同样返回 409 `LAST_TEAM_ADMIN`；成员增删改在事务内对团队行 `SELECT ... FOR UPDATE` 加锁避免并发绕过。需先添加另一名管理员后再调整。
- 鉴权口径：非成员访问团队资源统一 **404 `TEAM_RESOURCE_NOT_FOUND`**（响应不含资源字段）；成员角色不足 **403 `TEAM_ROLE_INSUFFICIENT`**；平台 `ADMIN` 视同全角色。
- 团队暂停：`PATCH /teams/{teamId}/pause`（ADMIN）；暂停只停止该团队排队任务的派发（`wait_reason=TEAM_PAUSED`），不终止运行中任务。

### 4.3 集群连接与凭据（M3）

- **URL 校验**：仅允许 `jdbc:hive2://`；主机:端口须在 `dwm.connections.allowed-hosts` 白名单；内嵌 `用户名:密码@` 或敏感参数拒绝（400 `INVALID_JDBC_URL` / `HOST_NOT_ALLOWED`）。
- **加密**：连接密码 AES-256-GCM 加密存储；数据密钥由主密钥 + `salt=teamId` + `info="dwm:cluster_connection:v{key_version}"` 经 HKDF-SHA256 派生；每团队每版本一把密钥。
- **不回显**：接口只返回 `username`、去除敏感参数后的 `jdbcUrl`、`passwordSet: true`；不返回密码明文或密文。
- **clusterRef**：保存连接时从 `jdbcUrl` 提取 `host:port` 作为锁命名空间（省略端口时是否补 10000 见 §10.3）。
- **密钥轮换**：`POST /admin/crypto/reencrypt`（ADMIN，显式触发、可重复执行、已转换记录跳过）；重加密期间创建/修改连接返回 409 `REENCRYPT_IN_PROGRESS`（查询不受影响）；`GET /admin/crypto/status` 查看各版本密文数量。
- **启动约束**：`dwm.crypto.master-key` 缺失或不是 32 字节 Base64 时启动失败，不做明文降级。
- 连接测试：`POST /teams/{teamId}/connections/{connectionId}/test`（VIEWER 即可）返回 Hive 探活结果。

### 4.4 项目、需求与设计文档（M4）

- 项目 CRUD（团队作用域）；需求（requirement）CRUD；设计文档（design_doc）CRUD。
- 设计文档带版本快照：`POST .../design-docs/{docId}/versions`、`GET .../versions/{versionNo}`、`POST .../rollback`。
- 查询最低 `VIEWER`，写操作最低 `DEVELOPER`。

### 4.5 代码库与 HQL 脚本（M4–M5）

- 代码库：创建/查询/更新/软删除（`deleted_at`）；非空删除返回 409 `RESOURCE_NOT_EMPTY`；强制删除 `DELETE .../force`（ADMIN，只删平台记录）；恢复 `POST .../restore`。
- 复制：`POST .../copy`（仅同团队内目标项目，跨团队返回 403 `CROSS_TEAM_COPY_DENIED`）；复制脚本（含版本）、表元数据与 DAG 定义；目标代码库 `defaultConnectionId` 置空需重新绑定连接；不复制执行样例与执行历史。
- HQL 脚本：创建/查询/更新；版本 `POST .../versions`、`GET .../versions/{versionNo}`；`GET .../diff` 版本差异；`POST .../rollback` 回滚；**当前没有脚本删除接口**（见 §10）。
- 表元数据 `repo_table_meta` 与样例 `repo_sample`：保存/列表接口已提供；`/{id}/refresh` 目前为**占位**（返回 `supported=false`，未实现真实刷新，见 §10）。

### 4.6 HQL 执行（M5）

- **语句分类**：仅 READ / WRITE 两类。READ = `SELECT`、`SHOW`、`DESCRIBE`、`EXPLAIN`、`SET`、`USE`；其余均为 WRITE（含 DDL）。多语句脚本按 `;` 顺序执行，任一语句为 WRITE 则整任务按 WRITE 处理；首个失败处停止，已执行语句不回滚。
- **SQL 解析**：优先通过隔离加载的 Hive ParseDriver（`hive-jdbc-3.1.3-standalone.jar`）做语法校验（只解析、不访问元数据）；库/表引用仍由保守词法提取；ParseDriver 不可用时回退 `LEXICAL_FALLBACK`，未识别语句 fail-closed。
  - 团队库前缀：引用非本团队 `{team.code}_` 前缀的库一律拒绝（`INVALID_SQL`，并记审计）；表名未限定且脚本内无 `USE`、无默认库返回 400 `UNQUALIFIED_TABLE`。
  - 危险 DDL：`DROP DATABASE ... CASCADE` 需 `confirm=true`（否则 400 `DDL_CONFIRM_REQUIRED`）且仅全局 ADMIN（否则 403）。
- **入队与派发**：先落库 `execution_task(QUEUED)` 并分配 `queue_seq` 立即返回 `taskId`，再派发；派发循环每 1 秒扫描，跨团队轮询、团队内按 `queue_seq` FIFO；四层配额：全局 `max-concurrent`（出厂 1，范围 1–3）、每团队/每代码库/每 DAG 并行默认 3；集群队列 50、团队队列 10，满则 429 `QUEUE_FULL`（响应带当前队列深度）；等锁任务保持 `QUEUED` 且不占执行槽位。
- **锁与心跳**：PostgreSQL 普通表 `execution_lock` + `execution_lock_gate`（不用 advisory lock、不用进程内锁）。写任务先取全局写锁（同一时刻最多 1 个 WRITE 运行）再取对象锁；读任务只取对象锁（读共享、写排他）。锁 key 统一小写：`TABLE:{clusterRef}:{db}.{table}`。持有者每 10 秒心跳续期，过期由后台清理、启动时对账回收。
- **等锁超时**：读 60s / 写 300s / 单任务累计 600s → 任务 FAILED `LOCK_WAIT_TIMEOUT`。
- **重试**：仅瞬时故障（连接被拒绝、HS2 不可用、通信异常、锁等待超时）重试 1 次、退避 30 秒，新建 attempt 重新取锁；查询超时不重试；取消不触发重试。
- **超时与取消**：`Statement.cancel()`，30 秒未结束强制断连兜底；写任务取消/超时提示 **“写入可能不完整，请校验目标表”**，平台不清理 Hive 侧数据。
- **结果上限**：预览 500 行 / 1 MB，硬上限 5000 行 / 5 MB，超出截断并标记。
- **重启对账**：遗留 `RUNNING` 任务置 `INTERRUPTED`，回收锁，不自动续跑；`PAUSED` 的 DAG 运行保持 `PAUSED`。

### 4.7 作业 DAG（M6）

- **定义校验**：节点 ≤ 50、依赖深度 ≤ 20（按最长依赖链节点数，待复核）、禁止重复边、环检测返回环路径；节点引用的脚本与连接必须属于本团队。
- **触发**：单事务内写 `dag_run` 与全部 `dag_run_node(PENDING)` 并冻结 `graph_snapshot`，之后才创建执行任务；就绪判定为上游全部 `SUCCESS`，入队顺序 `(priority ASC, topo_seq ASC, node_id ASC)`，与手动任务共用执行队列。
- **并发保护**：同一 DAG 已有 `QUEUED/RUNNING/PAUSED` 运行时返回 409 `DAG_RUN_ACTIVE`（带 `existingRunId`），数据库部分唯一索引兜底并发双击。
- **失败策略**：`STOP_ON_FAILURE`（默认）/ `CONTINUE_ON_FAILURE` / `PAUSE_ON_FAILURE`。
- **节点与整图操作**：单节点 `retry` / `skip` / `cancel`；整图 `cancel`；`PAUSED` 无单独恢复接口，对失败节点 `retry` 或 `skip` 后自动重新派发。
- **重跑**：永远新建运行并指向原运行；模式 `FAILED_AND_DOWNSTREAM`（默认）/ `FULL` / `MANUAL`；对 `SUCCESS` 运行只允许 `FULL`（否则 400 `RERUN_MODE_NOT_ALLOWED`）；原运行未结束返回 409 `DAG_RUN_ACTIVE`；`MANUAL` 的 `nodeIds` 必须属于该 DAG（否则 400 `NOT_DAG_NODE`），范围外节点置 `SKIPPED`。
- **终态聚合优先级**：`FAILED > CANCELLED > INTERRUPTED > PARTIAL_SUCCESS > SUCCESS`。
- **其他**：`enabled=false` 禁止新建运行（409 `DAG_DISABLED`）；有历史运行只允许软删除；重启将运行中节点置 `INTERRUPTED` 不续跑；`GET .../graph` 返回节点状态、尝试次数、taskId、起止时间、错误与边，`GET .../timeline` 返回时间线。

### 4.8 集群数据查询 catalog（M7）

- 元数据：库（只返回本团队前缀库）、表、列、分区、DDL；结果缓存 60 秒（`dwm.catalog.metadata-cache-ttl-sec`），连接变更时失效。
- 显式访问非本团队前缀的库/表按 403 `CROSS_TEAM_ACCESS_DENIED` 拒绝并记审计。
- 采样：默认 100 行、最大 500 行；**不直连 HS2**，而是以只读任务提交到共享执行队列（`ExecutionService.submitInternal`），走锁/配额/结果上限同一套机制。
- Hive 不可达或查询失败返回 503 `HIVE_UNAVAILABLE`。

### 4.9 监控与运维 monitor / ops（M7–M8）

- **探活**：`MonitorScheduler` 默认每 30 秒对启用连接做 JDBC 探活，写 `probe_log`（`UP`/`DOWN`、`latency_ms`、经 `SensitiveTextSanitizer` 脱敏的 `error_summary`）。
- **健康分组**：`/actuator/health/liveness`（JVM）、`/actuator/health/readiness`（`readinessState,db`，**不要求 Hive 可达**）、`/actuator/health/hive`（独立分组，只读 `probe_log` 最新记录，不发网络请求）。
- **指标**（Micrometer）：`dwm_hql_active`、`dwm_hql_active_by_type{type=read|write}`、`dwm_hql_queue_depth`、`dwm_hql_retry_total`、`dwm_hive_write_mutex_wait_seconds`、`dwm_lock_expired_total`、`dwm_dag_stuck_seconds`。
- **HS2 堆压力保护**：通过 JMX（默认端口 10002）采样 HS2 堆使用率；`> 0.75` 持续 5 分钟进入 WARN 告警；`> 0.90` 进入 CRITICAL，停止派发只读任务并置 `wait_reason=HEAP_PRESSURE`（写任务不受影响）；回落到阈值以下自动恢复；探针不可达/关闭为 UNKNOWN，不阻塞派发。
- **告警阈值**：DAG 卡住阈值 900 秒（`dwm.monitor.dag-stuck-sec`）；单团队活跃任务告警阈值 3（`dwm.monitor.team-active-warn-threshold`）。
- **Runbook**：`GET /teams/{teamId}/ops/runbooks` 返回静态故障指引目录（命令仅展示，平台不执行）。
- **危险运维动作**：`POST /teams/{teamId}/ops/actions` 必须 `confirm=true`（否则 400 `OPS_CONFIRM_REQUIRED`）；**只写审计留痕、不执行任何操作**（平台不挂 `docker.sock`）。

---

## 5. API 约定与错误码

### 5.1 约定

| 项 | 规则 |
|---|---|
| 前缀 | `/api/v1`（`server.servlet.context-path`），Actuator 同样带该前缀 |
| 作用域 | 资源路径按团队/项目/代码库带作用域；服务端由资源 id 反查团队校验，不信任请求体中的 `teamId` |
| 认证 | 除 `GET /auth/csrf`、`POST /auth/register`、`POST /auth/login` 与 Actuator health 探针外均需认证 |
| CSRF | 写请求（非 GET/HEAD/OPTIONS）需携带 `GET /auth/csrf` 返回的 `headerName` + `token`，缺失返回 403 |
| 响应包络 | `{ "code": "...", "message": "...", "data": ..., "traceId": "..." }`；成功 `code="OK"`、`message="OK"`；失败 `code` 为 `ErrorCode` 枚举名，HTTP 状态取该枚举定义 |
| 时间 | ISO 8601 带时区；数据库 `TIMESTAMPTZ`，Jackson 时区 `Asia/Shanghai` |
| 分页 | 列表接口目前多返回完整列表/按查询参数过滤，未统一分页参数（见 §10） |
| OpenAPI | 仅 `local` profile 暴露：`http://127.0.0.1:8081/api/v1/swagger-ui/index.html` |
| 禁止 | 无 `/schedules*` 接口、无 cron/schedule 字段 |

### 5.2 错误码（以 `com.dwm.common.ErrorCode` 为准）

| HTTP | 错误码 | 触发场景 |
|---|---|---|
| 400 | `BAD_REQUEST` | 参数不合法 |
| 400 | `INVALID_SQL` | SQL 解析失败、语句分类失败、引用非本团队库前缀 |
| 400 | `UNQUALIFIED_TABLE` | 表名未限定库且脚本内无 `USE`、无默认库 |
| 400 | `DDL_CONFIRM_REQUIRED` | `DROP DATABASE ... CASCADE` 缺少 `confirm=true` |
| 400 | `INVALID_JDBC_URL` / `HOST_NOT_ALLOWED` | 非 `jdbc:hive2://`、内嵌凭据/敏感参数、主机端口不在白名单 |
| 400 | `NOT_DAG_NODE` | MANUAL 重跑的 `nodeIds` 不属于该 DAG |
| 400 | `RERUN_MODE_NOT_ALLOWED` | 对 SUCCESS 运行使用非 FULL 重跑模式 |
| 400 | `OPS_CONFIRM_REQUIRED` | 危险运维动作缺少 `confirm=true`（**新增错误码，待架构师确认**） |
| 401 | `UNAUTHORIZED` / `INVALID_CREDENTIALS` | 未认证 / 用户名或密码错误 |
| 403 | `FORBIDDEN` | 全局角色不足或危险 DDL 非 ADMIN |
| 403 | `TEAM_ROLE_INSUFFICIENT` | 团队成员但角色不足；CSRF 令牌缺失也返回 403 |
| 403 | `CROSS_TEAM_ACCESS_DENIED` | 跨团队库引用/采样访问题 |
| 403 | `CROSS_TEAM_COPY_DENIED` | 代码库跨团队复制 |
| 403 | `USER_DISABLED` | 用户已禁用 |
| 404 | `NOT_FOUND` | 资源不存在 |
| 404 | `TEAM_RESOURCE_NOT_FOUND` | 非成员访问团队资源（响应不含资源字段） |
| 409 | `DAG_RUN_ACTIVE` | 同一 DAG 已有活跃运行；响应带 `existingRunId` |
| 409 | `DAG_DISABLED` | 对 `enabled=false` 的 DAG 新建运行 |
| 409 | `REENCRYPT_IN_PROGRESS` | 重加密进行中创建/修改连接 |
| 409 | `RESOURCE_NOT_EMPTY` / `REPOSITORY_NOT_EMPTY` | 删除非空资源/代码库 |
| 409 | `USERNAME_TAKEN` | 用户名已存在 |
| 409 | `LAST_LOCAL_ADMIN` | 禁用或降级最后一个本地管理员 |
| 409 | `LAST_TEAM_ADMIN` | 将团队唯一的管理员改为其他角色或将其移除 |
| 410 | `REPOSITORY_DELETED` | 代码库已软删除 |
| 429 | `QUEUE_FULL` | 集群队列 50 / 团队队列 10 已满，响应带当前深度 |
| 429 | `RATE_LIMITED` | 登录失败频率超限 |
| 500 | `LOCK_WAIT_TIMEOUT` | 等锁超时（读 60s / 写 300s / 累计 600s），任务 FAILED |
| 500 | `TIMEOUT` / `INTERRUPTED` | 查询超时；任务被中断（不重试） |
| 500 | `INTERNAL_ERROR` | 内部错误 |
| 503 | `HIVE_UNAVAILABLE` | Hive 不可达或查询失败（**新增错误码，待架构师确认**） |

### 5.3 端点分组概览

| 模块 | 端点前缀 / 关键路径 | 最低角色 |
|---|---|---|
| 认证 `auth` | `POST /auth/register`(201，公开)、`POST /auth/login`、`POST /auth/logout`、`GET /auth/me`、`POST /auth/password`、`GET /auth/csrf`（公开） | 公开 / 登录用户 |
| 用户 `users` | `GET/POST /users`、`GET /users/{id}`、`PATCH /users/{id}/enabled`、`PATCH /users/{id}/role` | 全局 `ADMIN` |
| 团队 `teams` | `POST/GET /teams`；`GET/PUT /teams/{teamId}`；`PATCH /teams/{teamId}/pause`；`DELETE /teams/{teamId}`；`/teams/{teamId}/members`（GET/POST，POST 请求体 `{nickname, teamRole}` 按用户昵称添加、DELETE `/{userId}`、PATCH `/{userId}/role`；唯一管理员不可降级/移除） | 查询 `VIEWER`；管理 `ADMIN` |
| 连接 `connections` | `GET/POST /teams/{teamId}/connections`；`GET/PUT/DELETE .../{connectionId}`；`POST .../{connectionId}/test` | 查询/测试 `VIEWER`；增改删 `ADMIN` |
| 密钥管理 `admin` | `GET /admin/crypto/status`、`POST /admin/crypto/reencrypt` | 全局 `ADMIN` |
| 项目 | `/teams/{teamId}/projects`、`/teams/{teamId}/projects/{projectId}` | 查询 `VIEWER`；写 `DEVELOPER` |
| 需求 | `/teams/{teamId}/projects/{projectId}/requirements`、`.../{requirementId}` | 查询 `VIEWER`；写 `DEVELOPER` |
| 设计文档 | `/teams/{teamId}/projects/{projectId}/design-docs`、`/{docId}`、`/{docId}/versions`、`/{docId}/versions/{versionNo}`、`/{docId}/rollback` | 查询 `VIEWER`；写 `DEVELOPER` |
| 代码库 | `/teams/{teamId}/projects/{projectId}/repositories`、`/{repositoryId}`、`/{repositoryId}/force`（`ADMIN`）、`/restore`、`/copy` | 查询 `VIEWER`；写 `DEVELOPER` |
| HQL 脚本 | `/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/scripts`、`/{scriptId}`、`/versions`、`/versions/{versionNo}`、`/diff`、`/rollback` | 查询 `VIEWER`；写 `DEVELOPER` |
| 表元数据 / 样例 | `.../repositories/{repositoryId}/table-meta`、`/{metaId}/refresh`；`.../samples`、`/{sampleId}/refresh` | 查询 `VIEWER`；写 `DEVELOPER` |
| HQL 执行 | `POST /teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/executions`（等价路径：去掉 `projectId` 或仅 `repositoryId`）；`GET /teams/{teamId}/executions`、`/executions/{taskId}`、`/executions/{taskId}/result`、`POST .../cancel`；`GET /teams/{teamId}/monitor/queue`（另有去掉 `teamId` 的等价短路径） | 查询 `VIEWER`；提交/取消 `TESTER`；`GET /monitor/queue` 全局 `ADMIN` |
| DAG 定义 | `/teams/{teamId}/projects/{projectId}/repositories/{repositoryId}/dags`、`/{dagId}`（另有去掉 `projectId` 的等价路径） | 查询 `VIEWER`；写 `DEVELOPER` |
| DAG 运行 `dag-runs` | `POST /teams/{teamId}/dags/{dagId}/runs`、`POST /teams/{teamId}/dag-runs`；`GET /teams/{teamId}/dag-runs`、`/{runId}`、`/{runId}/graph`、`/{runId}/timeline`；`POST .../{runId}/rerun`、`/cancel`、`/nodes/{nodeId}/retry|cancel|skip` | 查询 `VIEWER`；触发/操作 `TESTER` |
| 集群查询 `catalog` | `/teams/{teamId}/connections/{connectionId}/catalog/databases`、`/databases/{database}/tables`、`/tables/{table}/columns`、`/partitions`、`/ddl`；`POST /tables/{table}/sample` | 查询 `VIEWER`；采样 `TESTER` |
| 监控 `monitor` | `GET /teams/{teamId}/monitor/overview`、`/probes`、`/probes/{connectionId}`；`GET /monitor/overview`、`/monitor/probes` | 团队 `VIEWER`；全局视图全局 `ADMIN` |
| 运维 `ops` | `GET /teams/{teamId}/ops/runbooks`；`POST /teams/{teamId}/ops/actions` | 指引 `VIEWER`；动作 `DEVELOPER` |

---

## 6. 前端

- 技术：Vue 3.5 + Vite 6 + TypeScript 5.7（`strict`）+ Pinia + Vue Router 4 + Element Plus。
- 目录职责：`src/api`（按模块的 API 客户端，统一处理包络与 CSRF 重试）、`src/views`（17 个页面）、`src/components`（`AppLayout`、`SqlEditor`、`DagGraph`、`DagTimeline`、`QueueBoard`、`ResultTable`、`MarkdownPreview`、`StatusTag` 及项目下的需求/设计文档/代码库面板）、`src/stores`（`user`、`team`、`execution`、`dag`）、`src/router`、`src/utils`（`http`、`markdown`、`format`、`labels`）、`src/types`、`src/styles`。
- 页面路由（`src/router/index.ts`）：

| 路由 | 页面 | 说明 |
|---|---|---|
| `/login` | 登录 | 公开；已登录自动跳转 |
| `/change-password` | 修改密码 | 首次登录强制改密时除本页外全部拦截 |
| `/teams` | 我的团队 | 选择/切换当前团队（Pinia 保存） |
| `/team` | 团队成员与设置 | 按用户昵称添加成员、四档角色（管理员/开发人员/测试人员/只读人员）、唯一管理员不可降级或移除、暂停团队等 |
| `/connections` | 连接管理 | 连接 CRUD、测试、密钥状态 |
| `/projects`、`/projects/:projectId` | 项目 / 项目详情 | 需求、设计文档（版本/回滚） |
| `/repositories`、`/repositories/:repositoryId` | 代码库 / 详情 | 脚本版本/diff/回滚、表元数据与样例、执行 |
| `/sql` | HQL 执行 | 编辑器、提交、排队与等待原因 |
| `/executions`、`/executions/:taskId` | 执行历史 / 详情 | 状态、结果预览、取消 |
| `/dags`、`/dag-runs`、`/dag-runs/:runId` | DAG 定义 / 运行 / 运行详情 | 图视图、时间线、重跑与节点操作 |
| `/catalog` | 集群数据查询 | 库表列、分区、DDL、采样 |
| `/monitor` | 监控与运维 | 概览、探活、Runbook、危险动作确认 |

- 构建与运行（本机无 `pnpm`，统一使用 `npm`，与开发文档 §12.1 的 `pnpm` 命令等价）：

```bash
cd g:/opencode/mini-cluster/dwm/web
npm install
npm run build        # vue-tsc --noEmit && vite build → web/dist
npm run dev          # 可选：http://127.0.0.1:5173，/api 代理到 http://127.0.0.1:8081
```

> 偏差记录：开发文档写 `pnpm install --frozen-lockfile && pnpm build`；实际仓库只包含 `package-lock.json`，本机以 `npm install` / `npm run build` 执行，未生成 `pnpm-lock.yaml`。

---

## 7. 本地开发、构建与容器运行

### 7.1 前置条件

- JDK 17、Maven 3.9+、Node.js（npm）
- Docker Desktop / Compose v2（容器方式需要）
- 可选的现有 Hive minicluster：在 `g:/opencode/mini-cluster` 执行 `docker compose up -d`，HS2 监听 `127.0.0.1:10000`

### 7.2 后端（本机直连）

```bash
cd g:/opencode/mini-cluster/dwm
mvn -B test                       # 运行 137 项测试（H2）
mvn -B clean package

# 需要本机 PostgreSQL（schema dwm）与已运行的 Hive minicluster
export DWM_SECRETS_MASTER_KEY='<32 字节 Base64>'
export DWM_BOOTSTRAP_ADMIN_PASSWORD='<首个 admin 初始密码，仅首次启动需要>'
mvn spring-boot:run -Dspring-boot.run.profiles=local
```

`local` profile（`application-local.yml`）：

- PostgreSQL：`jdbc:postgresql://127.0.0.1:5432/dwm`（可用 `LOCAL_DATASOURCE_URL` 覆盖），Flyway 开启；
- Hive：`jdbc:hive2://127.0.0.1:10000/default`（**本机不要写 `host.docker.internal`**，那是容器内写法）；
- springdoc 开启：Swagger UI `http://127.0.0.1:8081/api/v1/swagger-ui/index.html`。

### 7.3 前端构建

```bash
cd g:/opencode/mini-cluster/dwm/web
npm install
npm run build
```

### 7.4 容器方式

```bash
cd g:/opencode/mini-cluster/dwm
cp .env.example .env
# 编辑 .env：填入 POSTGRES_PASSWORD、DWM_SECRETS_MASTER_KEY、DWM_BOOTSTRAP_ADMIN_PASSWORD
cd web && npm install && npm run build && cd ..   # dwm-web 直接挂载 ./web/dist
docker compose up -d --build
docker compose ps
```

> 注意：`dwm-web` 以只读卷挂载 `./web/dist`，因此**必须先构建前端**再 `docker compose up`；`.dockerignore` 排除了 `web/dist`（仅影响后端镜像构建上下文）。

访问地址（全部绑定 `127.0.0.1`）：

- Web：`http://127.0.0.1:8080`
- API：`http://127.0.0.1:8081/api/v1`
- Liveness：`http://127.0.0.1:8081/api/v1/actuator/health/liveness`
- Readiness：`http://127.0.0.1:8081/api/v1/actuator/health/readiness`
- Hive 健康分组：`http://127.0.0.1:8081/api/v1/actuator/health/hive`
- Prometheus：`http://127.0.0.1:8081/api/v1/actuator/prometheus`

> 说明：由于设置了 `server.servlet.context-path=/api/v1`，Actuator 路径也带该前缀（开发文档 §4.2 的 curl 示例未带前缀）。若未来调整 context-path 策略，需同步更新本文档与 `nginx.conf`。

### 7.5 与现有 Hive minicluster 的关系

- **不修改** `g:/opencode/mini-cluster` 根目录任何文件（`README.md`、`开发文档.md`、`pom.xml`、`compose.yaml`、`conf/`、`src/`）。
- dwm **不加入** Hive compose 网络；容器内通过 `jdbc:hive2://host.docker.internal:10000/default` 访问 HS2（compose 已配置 `extra_hosts: host.docker.internal:host-gateway`）；`local` profile 直接连 `127.0.0.1:10000`。
- dwm readiness **只检查 PostgreSQL 与目录**，不要求 Hive 可达；Hive 探活通过独立的 `hive` 健康分组与 `probe_log` 暴露。
- 容器安全：不挂 `docker.sock`、不挂宿主机根目录、以非 root 运行；CPU 上限 `dwm-server` 1.5 核、`dwm-postgres` 0.5 核、`dwm-web` 0.25 核；卷 `dwm-pgdata`、`dwm-data:/data/dwm`。

---

## 8. 配置项摘要

完整清单与最终裁定值见 `src/main/resources/application.yml`、`.env.example` 与开发文档 §5。以下为关键键摘要（默认值以 `application.yml` 为准）：

### 8.1 数据源与密钥

| 环境变量 | 配置键 | 默认 / 说明 |
|---|---|---|
| `SPRING_DATASOURCE_URL` / `USERNAME` / `PASSWORD` | `spring.datasource.*` | PostgreSQL；compose 指向 `dwm-postgres`，`local` 指向 `127.0.0.1` |
| `DWM_EXECUTION_CONNECTION_POOL_SIZE` | `dwm.execution.connection-pool-size` / `spring.datasource.hikari.maximum-pool-size` | `4` |
| `DWM_SECRETS_MASTER_KEY` | `dwm.crypto.master-key` | 必填；32 字节 Base64，缺失或非法则启动失败 |
| `DWM_SECRETS_MASTER_KEY_PREVIOUS` | `dwm.crypto.previous-key` | 仅主密钥轮换期间配置 |
| `DWM_SECRETS_KEY_VERSION` | `dwm.crypto.key-version` | `1` |
| `DWM_BOOTSTRAP_ADMIN_PASSWORD` | —（`BootstrapAdminInitializer` 读取） | 仅首次创建 admin 的启动需要，改密后应删除 |
| — | `flyway.schemas` / `default-schema` | `dwm`；`clean-disabled: true` |

### 8.2 认证（`dwm.auth.*`）

| 环境变量 | 配置键 | 默认 |
|---|---|---|
| `DWM_AUTH_REGISTER_ENABLED` | `register-enabled` | `true` |
| `DWM_AUTH_LOGIN_MAX_FAILURES` | `login-max-failures` | `0`（关闭限流） |
| `DWM_AUTH_LOGIN_FAILURE_WINDOW_SEC` | `login-failure-window-sec` | `60` |
| `DWM_AUTH_SESSION_IDLE_MINUTES` | `session-idle-minutes` | `60` |
| `DWM_AUTH_TEAM_ROLE_CACHE_TTL_SEC` | `team-role-cache-ttl-sec` | `60` |
| `DWM_AUTH_SSO_ENABLED` | `sso-enabled` | `false`（未列入 `.env.example`，可经环境变量覆盖） |
| `DWM_AUTH_LOCAL_LOGIN_ENABLED` | `local-login-enabled` | `true`（同上） |

### 8.3 Hive 与连接白名单

| 环境变量 | 配置键 | 默认 / 说明 |
|---|---|---|
| `DWM_HIVE_JDBC_URL` | `dwm.hive.jdbc-url` | 容器 `jdbc:hive2://host.docker.internal:10000/default`；`local` 覆盖为 `127.0.0.1` |
| `DWM_HIVE_DRIVER_JAR_PATH` | `dwm.hive.driver-jar-path` | `target/hive-driver/hive-jdbc-3.1.3-standalone.jar`；镜像内 `/app/hive-driver/...` |
| `DWM_CONNECTIONS_ALLOWED_HOSTS` | `dwm.connections.allowed-hosts` | `host.docker.internal:10000,localhost:10000,127.0.0.1:10000` |

### 8.4 执行、锁与结果上限（`dwm.execution.*`）

| 环境变量 | 配置键 | 默认 |
|---|---|---|
| `DWM_EXECUTION_MAX_CONCURRENT` | `max-concurrent` | `1`（范围 1–3） |
| `DWM_EXECUTION_WRITE_CONCURRENCY` | `write-concurrency` | `1`（固定为 1） |
| `DWM_EXECUTION_PER_CLUSTER_LIMIT` | `per-cluster-limit` | `3` |
| `DWM_EXECUTION_PER_TEAM_LIMIT` | `per-team-limit` | `3` |
| `DWM_EXECUTION_PER_REPOSITORY_LIMIT` | `per-repository-limit` | `3` |
| `DWM_EXECUTION_PER_DAG_PARALLEL` | `per-dag-parallel` | `3` |
| `DWM_EXECUTION_PER_CLUSTER_QUEUE_MAX` | `per-cluster-queue-max` | `50` |
| `DWM_EXECUTION_PER_TEAM_QUEUE_MAX` | `per-team-queue-max` | `10` |
| `DWM_EXECUTION_QUERY_TIMEOUT_SEC` | `query-timeout-sec` | `600` |
| `DWM_EXECUTION_LOCK_WAIT_SEC` | `lock-wait-sec` | `60` |
| `DWM_EXECUTION_LOCK_WAIT_WRITE_SEC` | `lock-wait-write-sec` | `300` |
| `DWM_EXECUTION_LOCK_WAIT_TOTAL_SEC` | `lock-wait-total-sec` | `600` |
| `DWM_EXECUTION_LOCK_HEARTBEAT_SEC` | `lock-heartbeat-sec` | `10`（未列入 `.env.example`） |
| `DWM_EXECUTION_MAX_RETRIES` | `max-retries` | `1` |
| `DWM_EXECUTION_RETRY_BACKOFF_SEC` | `retry-backoff-sec` | `30` |
| `DWM_EXECUTION_RESULT_PREVIEW_MAX_ROWS` | `result.preview.max-rows` | `500` |
| `DWM_EXECUTION_RESULT_PREVIEW_MAX_BYTES` | `result.preview.max-bytes` | `1048576`（1 MB） |
| `DWM_EXECUTION_RESULT_MAX_ROWS` | `result.max-rows` | `5000` |
| `DWM_EXECUTION_RESULT_MAX_BYTES` | `result.max-bytes` | `5242880`（5 MB） |

### 8.5 DAG、监控与 Catalog

| 环境变量 | 配置键 | 默认 |
|---|---|---|
| `DWM_DAG_MAX_DEPTH` | `dwm.dag.max-depth` | `20` |
| `DWM_DAG_MAX_NODES` | `dwm.dag.max-nodes` | `50` |
| `DWM_SCHEDULER_ENABLED` | `dwm.scheduler.enabled` | `true`（测试关闭；关闭后派发/探活定时任务不运行） |
| `DWM_MONITOR_PROBE_INTERVAL_SEC` | `dwm.monitor.probe-interval-sec` | `30` |
| `DWM_MONITOR_DAG_STUCK_SEC` | `dwm.monitor.dag-stuck-sec` | `900` |
| `DWM_MONITOR_TEAM_ACTIVE_WARN_THRESHOLD` | `dwm.monitor.team-active-warn-threshold` | `3` |
| `DWM_MONITOR_HEAP_ENABLED` | `dwm.monitor.heap.enabled` | `true` |
| `DWM_MONITOR_HEAP_JMX_PORT` | `dwm.monitor.heap.jmx-port` | `10002` |
| `DWM_MONITOR_HEAP_PROBE_TIMEOUT_MS` | `dwm.monitor.heap.probe-timeout-ms` | `2000` |
| `DWM_MONITOR_HEAP_WARN_THRESHOLD` | `dwm.monitor.heap.warn-threshold` | `0.75` |
| `DWM_MONITOR_HEAP_BLOCK_THRESHOLD` | `dwm.monitor.heap.block-threshold` | `0.90` |
| `DWM_MONITOR_HEAP_WARN_DURATION_SEC` | `dwm.monitor.heap.warn-duration-sec` | `300` |
| `DWM_CATALOG_METADATA_CACHE_TTL_SEC` | `dwm.catalog.metadata-cache-ttl-sec` | `60` |
| `DWM_CATALOG_SAMPLE_DEFAULT_LIMIT` | `dwm.catalog.sample-default-limit` | `100` |
| `DWM_CATALOG_SAMPLE_MAX_LIMIT` | `dwm.catalog.sample-max-limit` | `500` |
| `DWM_CATALOG_QUERY_TIMEOUT_SEC` | `dwm.catalog.query-timeout-sec` | `5` |

---

## 9. 测试说明

- 命令：`cd g:/opencode/mini-cluster/dwm && mvn -B test`
- 现状：28 个测试类、**137 项测试通过**（`target/surefire-reports`）。覆盖：
  - 认证与安全：`AuthServiceTest`、`BootstrapAdminInitializerTest`、`RegistrationDisabledTest`、`SecurityIntegrationTest`、`SsoRulesTest`、`TeamAccessGuardTest`；
  - 团队：`TeamIntegrationTest`（按昵称/用户名回退添加成员、重名昵称与未知昵称、唯一管理员降级/移除 409、`TESTER`/`VIEWER` 权限边界）；
  - 连接与凭据：`ConnectionCryptoServiceTest`、`ConnectionIntegrationTest`、`JdbcUrlValidatorTest`；
  - 代码库/脚本：`Stage4IntegrationTest`；
  - 执行：`ExecutionIntegrationTest`、`ExecutionDispatchIntegrationTest`、`ExecutionSqlParserTest`、`LockManagerTest`；
  - DAG：`DagGraphValidatorTest`、`DagRunPlannerTest`、`DagStateAggregatorTest`、`DagRerunScopeTest`、`DagIntegrationTest`；
  - Catalog / Monitor / Ops：`CatalogIntegrationTest`、`JdbcCatalogMetadataClientTest`、`DagStuckCalculatorTest`、`HeapPressureTrackerTest`、`MonitorAggregationTest`、`MonitorIntegrationTest`、`ProbeServiceTest`、`OpsServiceTest`。
- 测试环境（`src/test/resources/application-test.yml`）：
  - 数据源为 H2 内存库，`MODE=PostgreSQL`、`DATABASE_TO_LOWER=TRUE`；
  - **Flyway 关闭**，由 `test-schema.sql` 通过 `spring.sql.init` 建结构；
  - `dwm.scheduler.enabled=false` 关闭后台派发/探活调度（测试内手动触发）；
  - Hive 驱动路径指向不存在的 `parser-not-installed.jar`，故意走 `LEXICAL_FALLBACK` 词法解析；主密钥为固定测试值。
- **真实环境验证（2026-12-21 已执行）**：
  - 真实 PostgreSQL 16 + Flyway `V1/V2/V4/V5/V6/V7` 已在 compose 栈验证通过（`flyway_schema_history` 全部 success，关键 CHECK 约束与部分唯一索引 `uq_dag_run_active_one` 等存在；V7 已将 `team_member.team_role` 的 `OWNER` 迁移为 `ADMIN` 并更新 CHECK 为 `ADMIN/DEVELOPER/TESTER/VIEWER`）；
  - 浏览器 E2E 位于 `web/e2e/`（Playwright，独立工程，`cd web/e2e && npm install && npx playwright install chromium && npx playwright test`；本机默认 CDN 不可达时用 `PLAYWRIGHT_DOWNLOAD_HOST=https://cdn.npmmirror.com/binaries/playwright`；测试对象为已运行的 `http://127.0.0.1:8080`，不 mock API）。2026-12-21 在真实栈上 16/16 通过（含按昵称添加成员、切换角色、移除成员与唯一管理员 409 用例）；
  - 真实 Hive 3.1.3（`hive-minicluster`，HS2 10000 / Web UI JMX 10002）上的 `SELECT`/`CREATE DATABASE`/`CREATE TABLE`/`INSERT OVERWRITE`、DAG 两节点运行、catalog 元数据与采样、JDBC 探活、HS2 堆压力采集均已通过 API 冒烟验证；
  - 真实 HS2 上的 Hive 集成测试尚未纳入 `mvn verify -Pit` 自动化（当前以 compose 冒烟 + E2E 覆盖，列为后续）；
  - 30 分钟并发压测（2026-12-21，Docker 4 CPU / 7.76 GiB，`DWM_EXECUTION_MAX_CONCURRENT=3`）：写互斥验证通过（并发 3 下同时 1 个写任务持锁、3 个写全部串行成功）；只读浸泡 78 批 / 234 条查询中 228 成功、6 失败，原因为 `hive-minicluster` 两次触及 3 GiB 内存上限并重启（DWM server/postgres/web 零重启、零 OOM、日志零 ERROR/WARN），稳态单查询约 19.3s（并发 1 基线 10.0s），每批 3 条约 19.6s（串行约 30.0s）。结论：并发 3 未通过稳定性门禁，已恢复并保持并发 1；报告见 `../deliverables/engineering-assurance/load-test-dwm-2026-12-21.md`；
  - 未计算/校验开发文档 §11 的覆盖率目标。

---

## 10. 已知局限、待复核项与未批准改动

### 10.1 原“待确认假设”仍有效项

1. 包根名 `com.dwm`；表名按实现（如 `dag`、`execution_lock`、`execution_lock_gate`、`dag_edge`、`hql_script_version`）与开发文档 §6 示例（如 `dag_definition`、`exec_lock`）不完全一致，需人类复核后冻结。
2. 为满足 compose 可构建，额外新增 `Dockerfile`、`.dockerignore`、`nginx.conf`；前端产物 `web/dist/` 由 `npm run build` 生成并由 nginx 容器托管。
3. 额外新增 `dwm.hive.jdbc-url`（默认容器内 `host.docker.internal`，`local` 覆盖为 `127.0.0.1`）与 `dwm.hive.driver-jar-path`。
4. 错误码命名与 `ApiResponse{code,message,data,traceId}` 包络按开发文档 §9 实现，仍属待架构师冻结项。
5. `dwm.crypto.master-key` 缺失或不是 32 字节 Base64 时启动失败，不做明文降级。
6. 开发文档 §12.1 的 `pnpm` 在本机不可用，实际使用 `npm`（`web/package-lock.json`）。

### 10.2 已知局限

- 团队隔离是**逻辑隔离**（库名前缀 + SQL 解析 fail-closed），不是安全边界；强隔离需按团队拆分 HS2 与 warehouse。
- HS2 为 `doAs=false`、单一 OS 身份，平台校验挡不住绕过平台的直连 HQL。
- 视图只按视图名加锁，不解析底层表。
- **单实例、无 HA**；会话存 JVM 内存，重启/容器重建后全员需重新登录。
- SSO 仅为 `IdentityProvider` 扩展点（本期只实现本地登录），未对接内网 SSO。
- 无 CSV 导出、附件、全文检索、深度监控、Kerberos/Ranger。
- DAG 节点间无事务，SQL 必须幂等（优先 `INSERT OVERWRITE`）；写任务取消/超时后 Hive 侧数据可能不完整，平台不清理。
- DAG 的 `maxParallel` 定义字段不直接决定实际并发，整图并行度实际由 `dwm.execution.per-dag-parallel`（默认 3）控制；**未实现整图超时**。
- DAG 节点目前**仅支持 HQL 节点**（无其它节点类型）。
- `MANUAL` 重跑范围当前为“选中节点 + 其传递下游”（待确认）；范围外节点置 `SKIPPED`。
- 无团队级执行策略编辑接口：开发文档 §8.4 的 `PUT /admin/teams/{id}/execution-policy` 未实现（仅提供 `PATCH /teams/{teamId}/pause` 暂停/恢复团队）。
- 无用户搜索接口：`GET /users` 仅全量列表，不支持按用户名/状态过滤。
- 无脚本删除接口：HQL 脚本仅支持创建/更新/版本/diff/回滚。
- 表元数据与样例的 `refresh` 接口为**占位**（返回 `supported=false`，提示“将在阶段7接入 Hive 后实现”），未做真实刷新；实际元数据/样例能力请使用 catalog 查询与保存接口。
- 列表接口未统一分页参数（开发文档 §9.1 的分页约定尚未全面落地）。
- 未创建 `docs/`、`CHANGELOG.md`、`CONTRIBUTING.md`（开发文档 §3.1 为规划目录）。
- 现有 minicluster 的根 `README.md` 仍是早期 Tez 方案稿，与实际 MR 实现不一致；行为以《开发文档.md》为准。

### 10.3 待复核项

- 新增错误码 `HIVE_UNAVAILABLE(503)`、`OPS_CONFIRM_REQUIRED(400)` 待架构师确认。
- DAG 深度按“最长依赖链节点数”定义，待确认。
- `clusterRef` 提取规则（`jdbcUrl` 省略端口时是否补 `10000`）待确认。
- 无前缀库的归属（提案：公共只读库，所有团队可 `SELECT`、禁止写）待产品确认。
- HS2 堆压力 JMX 探针（默认端口 10002）已在真实 HS2 上验证（`heapUsed/heapMax/ratio` 与 `http://<host>:10002/jmx?qry=java.lang:type=Memory` 一致，level 随阈值变化）；阈值 0.75/0.90 与 5 分钟持续时间的时间推进由单测覆盖。2026-12-21 的 30 分钟 3 并发压测中 HS2 堆比最高 0.6108，未触发告警/阻塞阈值；但该 JMX 指标只覆盖 HS2 主 JVM 堆，**不覆盖 MapJoin 本地任务子 JVM 与容器级 RSS**——同轮压测中 Hive 容器两次触及 3 GiB `mem_limit` 并重启，后续若考虑提高并发需补充容器内存监控（详见压测报告）。
- 当前网络环境下容器内 `docker compose build`（Maven 下载依赖）很慢；冒烟时采用“宿主机 `mvn -B -DskipTests package` 预构建 jar + 本地镜像”方式（未改 `Dockerfile`）。标准 `docker compose up -d --build` 需保证容器内可访问 Maven 仓库。
- 浏览器 E2E 发现的 3 项 Low 级问题待改进：登录失败与运维成功提示文案重复；Hive SQL 语义/编译错误被记为 `INTERNAL_ERROR`（原始报错保留）。
- CSRF 实现为 `GET /auth/csrf` 返回 `headerName` + `token`（`HttpSessionCsrfTokenRepository`），与开发文档 §10.2 “Cookie `XSRF-TOKEN`”写法不同，以实现为准，文档待同步。
- SSO 开关相关规则（强制关闭注册、保留本地管理员）在启用 `sso-enabled` 后需补集成验证。
- 开发文档 §14.1 其余复核项（Hive ParseDriver 覆盖率、Hikari 池大小 4 的应用内稳定性、测试断言口径等）仍未闭环。

### 10.4 Hive compose 四项改进（已批准并已执行）

开发文档 §14.2 针对现有 Hive compose 的四项改进已获用户批准，并于 2026-12-18 在根 `compose.yaml` 落地并重建验证（命名卷 `hive-data` 保留，Data 基线一致）：

- `SERVICE_OPTS: "-Xmx2G"`（JMX HeapMax 由约 0.97 GiB 升至约 1.78 GiB，JDK8 ParallelGC 预留后的 2G 堆）
- `mem_limit: 3G`（`docker inspect` HostConfig.Memory = 3221225472）
- `restart: unless-stopped`
- 日志轮转 `json-file`，`max-size: 10m`、`max-file: 5`

**Docker Desktop 资源（2026-12-21 用户已调整）**：实测 Docker VM 为 **4 CPU / 7.76 GiB**（`MemTotal=8328421376`，调整前约 5.7 GiB）。

**30 分钟并发 3 压测（2026-12-21，已执行）**：在并发 3 下执行 3 并发写互斥验证 + 30 分钟只读浸泡（真实 Hive，MapJoin 自连接查询）。写互斥通过；只读浸泡 234 条中 228 成功、6 失败，`hive-minicluster` 两次触及 3 GiB `mem_limit` 后重启（MapJoin 本地任务子 JVM 与 HS2 主 JVM 内存叠加，JMX 堆比最高仅 0.61 未触发保护），DWM server/postgres/web 稳定。**结论：并发 3 未通过“无 OOM、无重启”门禁**，`.env` 已恢复 `DWM_EXECUTION_MAX_CONCURRENT=1` 并复核生效；执行并发仍保持出厂默认 1。并发 2/3 需先解决 Hive 容器/子 JVM 内存问题（任何 Hive compose/conf 变更仍需批准）并重新完成 30 分钟压测后再由管理员显式调整。完整数据与复现方式见 `../deliverables/engineering-assurance/load-test-dwm-2026-12-21.md`。
