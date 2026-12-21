# dwm（data-works-mini，短尾猫）外围配置平台 系统设计报告 v2

**日期**：2026-12-18
**工作流**：工作流 2 - 系统设计
**参与成员**：Archi（架构师）、Rex（SRE 工程师）、Tessa（测试专家）、Docu（技术文档师）
**版本**：v2（取代同日 v1）。v1 中的 cron 调度、全局三角色（ADMIN/DEVELOPER/VIEWER）、执行并发恒为 1、Spring Session JDBC、登录失败锁定字段、`/schedules*` 接口均已作废，以本版为准。
**修订（2026-12-21）**：团队角色由 `OWNER/DEVELOPER/VIEWER` 调整为 `ADMIN`（管理员）/ `DEVELOPER`（开发人员）/ `TESTER`（测试人员）/ `VIEWER`（只读人员），权限矩阵见 §2.3；添加团队成员改为按用户昵称匹配；团队仅有一名管理员时不可将其降级或移除（409 `LAST_TEAM_ADMIN`）。既有 `OWNER` 数据由迁移 `V7__team_roles.sql` 转为 `ADMIN`。
**事实基线**：工作区 `g:\opencode\mini-cluster` 的 Hive 3.1.3 minicluster 已实际跑通（单容器 `hive-minicluster`、HiveServer2 127.0.0.1:10000、内嵌 Derby、MapReduce 本地模式、黄金数据集 JDBC 测试 9 项通过）。

**本版依据的需求变更（用户原话）**

1. dwm 中需要有团队概念，团队内的用户可以提供 cluster 连接信息，供团队使用，用户可以属于多个团队。团队下有项目概念，项目下有代码库，可以有多个，用来管理 hql 代码、元数据和数据样例信息。
2. hql 语句执行的并发可以到 3 个吗？
3. 用户登录和注册可以做的简单些，后面要拿到内网对接的。
4. cron 调度先不做，但是执行前的作业依赖 dag 需要先有。

---

## 📌 TL;DR（执行摘要）

- **整体结论**：v2 把「团队」设为权限与集群连接的边界，资源层级调整为 用户 ∈ 多个团队 → 团队（集群连接、项目）→ 项目 → 多个代码库（HQL 脚本、元数据快照、数据样例、DAG 定义）；cron 调度整体移除，由自研轻量作业 DAG 进入 MVP；认证简化为本地账号加普通 Session，并保留 `IdentityProvider` 扩展点供内网 SSO 对接。设计可落地。
- **并发能否到 3**：**有条件可以**，架构师与 SRE 结论一致，并已在当前环境实测。3 条只读查询并发时全部成功，无 OOM、无重启；但每条查询慢 1.6–2.1 倍，整组总耗时只减少约 13%–24%。原因是宿主机 CPU（2 核 4 线程）已被占满，把 HS2 堆提到 2G 只能增加内存余量，不会让查询更快。写操作不能并发：实测 3 条并发写同一张表全部静默生效（Hive 自身不加锁），必须由平台做写互斥。设计上并发可配 1–3，出厂默认 1；本机部署后的建议值是：批准调整 Hive 内存则为 3，否则为 2（见 §2.10）。
- **严重度分布**：🔴严重 1 项 / 🟠高 5 项 / 🟡中 12 项 / 🟢低 4 项（合并四方风险，共 22 项）。
- **阻塞 / 非阻塞**：无设计阻塞项。设计口径已由架构师收口，测试与文档两侧已按最终决策对齐。需用户决策 2 项：是否调整 Hive 内存以开启并发；无前缀库的归属与是否要求团队间强隔离。

---

## 🎯 核心结论卡片

| 项目 | 内容 |
|------|------|
| 整体评级 | 🟡 有条件通过（设计可实施；并发 3 需先满足前置条件并通过压测，Hive compose 改动需用户批准） |
| 阻塞项数量 | 0 |
| 关键行动项 | 13 条（P0 7 / P1 5 / P2 1） |
| 建议下一步 | 批准 Hive compose 改动 → 搭 dwm 独立 compose 骨架与 v2 schema → 按认证、团队、执行链路、DAG 的顺序实现 |

---

## v1 → v2 变更摘要（设计层）

| # | v1 | v2 |
|---|---|---|
| 1 | 项目直接挂用户，`project_member` 管成员 | 新增 `team` / `team_member`，项目属于团队；删除 `project_member` |
| 2 | 脚本属于项目 | 新增代码库 `repository`，脚本、元数据快照、数据样例、DAG 都属于代码库 |
| 3 | `datasource` 全局一条 | `cluster_connection` 属于团队、可有多条，凭据按团队派生密钥加密 |
| 4 | 全局角色 ADMIN/DEVELOPER/VIEWER | 全局只留 ADMIN/USER，细粒度权限由团队角色 ADMIN（管理员）/ DEVELOPER（开发人员）/ TESTER（测试人员）/ VIEWER（只读人员）承担（2026-12-21 修订，原 `OWNER/DEVELOPER/VIEWER` 已作废） |
| 5 | Spring Session JDBC | 普通 HttpOnly Session + `IdentityProvider` 抽象；新增注册开关 |
| 6 | 执行严格串行（并发 1） | 并发 3（有条件），写并发恒为 1，新增锁表与并发配置 |
| 7 | cron 调度（`schedule` / `schedule_instance`） | 移除，替换为 DAG（5 张表） |
| 8 | 重启后遗留任务置 FAILED | 新增 `INTERRUPTED` 状态，DAG 不自动续跑 |
| 9 | 只在应用层校验 teamId | 新增团队库名前缀 + 执行前 SQL 解析 fail-closed |
| 10 | API 前缀 `/api` | `/api/v1`，资源路径带团队/项目作用域 |
| 11 | ADR-2/3/4 | 修订 ADR-2、ADR-3，ADR-4 替换为 DAG；新增 ADR-9 ~ ADR-11 |

---

## 1. 需求与目标

### 1.1 功能需求（8 个模块）

| 模块 | 核心能力 | 分期 |
|---|---|---|
| M1 用户与认证（简化） | 自助注册（开关默认开）、登录/退出/改密、BCrypt、普通 HttpOnly Session、全局角色 ADMIN/USER；`IdentityProvider` 抽象为内网 SSO 预留；管理员建号、禁用用户、审计 | MVP；SSO 实际对接后续 |
| M2 团队与集群连接（新增） | 团队创建与成员管理、团队角色 ADMIN/DEVELOPER/TESTER/VIEWER（管理员/开发人员/测试人员/只读人员）；按用户昵称添加成员，唯一管理员不可降级或移除；用户可属多个团队；团队登记集群连接（可多条），凭据“成员可用、不可见”，AES-256-GCM 加密 | MVP |
| M3 项目 / 需求 / 设计文档 | 项目隶属团队；需求、Markdown 设计文档与版本/回滚沿用 v1 | MVP（附件、全文检索二期） |
| M4 代码库与 HQL 代码管理（调整） | 项目下可建多个代码库；HQL 脚本、元数据快照、数据样例、DAG 定义归属代码库；脚本版本化/diff/回滚、在线编辑器 | MVP |
| M5 HQL 执行 | 手动执行、持久化队列（并发 1–3 可配，写并发恒为 1）、读写分类与锁、结果预览、历史看板、取消、瞬时故障自动重试 | MVP |
| M6 作业 DAG（新增，替代 cron） | 定义与校验、手动触发、三种失败策略、取消、重跑、重启对账、拓扑/时间线视图 | MVP；**cron 定时调度不做** |
| M7 集群数据查询 | 库/表/列/分区、`SHOW CREATE TABLE`、采样；按团队连接选择 | MVP（导出二期） |
| M8 监控与运维 | JDBC 探活、任务与队列统计、HS2 堆压力、运维指引 + 确认留痕 | 探活/统计/指引=MVP；深度监控二期 |

### 1.2 非功能需求

- **性能**：平台页面 < 1s；结果预览默认 500 行 / 1MB，硬上限 5000 行 / 5MB；单查询超时默认 600 秒；队列上限按集群计，默认 50。
- **安全**：BCrypt 密码；HttpOnly + SameSite=Lax Cookie + CSRF；团队凭据 AES-256-GCM，密钥按团队派生；JDBC URL 只允许白名单内的主机端口；端口仅绑定 127.0.0.1；审计记录带团队与代码库。
- **可用性**：单实例、无 HA；全局最多 3 个 HQL 同时执行（只读可并行），写操作同一时刻最多 1 个；Hive 不可用时平台仍可启动并进入降级模式。
- **可维护性**：Flyway 管理 schema；配置外置；结构化日志；关键链路有集成测试。
- **资源基线（SRE 实测）**：Docker Desktop VM 为 4 CPU / 约 5.7 GiB 内存；Hive 容器常驻约 855 MiB（并发测试期间峰值 1.71 GiB）、HS2 `-Xmx1G`、无容器内存上限；宿主机物理内存 11.8 GB、空闲约 2.7 GB。

### 1.3 MVP 与迭代边界

- **MVP**：M1–M8 的 MVP 部分（见 1.1）。
- **后续 / 二期**：内网 SSO 实际对接；容器/磁盘/日志深度监控；附件、CSV 导出、全文检索；按团队拆分 HS2 的强隔离（需单独决策）。
- **不做**：cron 定时调度（用户决定）；Kerberos/Ranger；多集群编排；公网暴露；分布式执行；跨节点事务与回滚。

> ⚠️ **需用户 / 产品确认**
> 1. 现有不带团队前缀的库，默认按“公共只读库”处理（所有团队可 SELECT、禁止写）。这是架构师的默认提案。
> 2. 团队隔离是逻辑隔离（库名前缀 + 执行前解析），用于防误操作和常规越权，不是安全边界。若要求强隔离，需要按团队拆分 HS2 与 warehouse，不在本期范围。
> 3. 并发策略已由架构师收口：出厂默认值为 1，范围 1–3；单团队 / 单代码库 / 单 DAG 并发上限均为 3。是否调整 Hive 内存以启用并发 3 仍需用户批准（见 §2.10）。

---

## 2. 高层设计

### 2.1 组件与部署拓扑

```text
宿主机（Windows，仅 127.0.0.1 暴露）
├─ compose 项目 mini-cluster（现有；开启并发 3 需改 4 处，见 §4.9）
│    └─ hive-minicluster  127.0.0.1:10000 (JDBC/Thrift) / 127.0.0.1:10002 (Web UI)
│         └─ 命名卷 mini-cluster_hive-data → /opt/hive/data（Derby + warehouse + scratch）
│
└─ compose 项目 dwm（新建，独立目录）
     ├─ dwm-postgres   postgres:16，不发布端口；卷 dwm-pgdata
     ├─ dwm-server     Spring Boot 3 / JDK 17，127.0.0.1:8081，API 前缀 /api/v1
     │                   → 团队登记的集群连接（默认 host.docker.internal:10000，SRE 已实测可达）
     │                   → dwm-postgres:5432；卷 dwm-data:/data/dwm
     └─ dwm-web        Nginx 托管 Vue 3 静态资源，127.0.0.1:8080，反代 /api
```

要点：

- 两个 compose 项目物理隔离、互不依赖启动；dwm 不加入 Hive 网络，只经团队登记的 JDBC URL 访问 HS2。
- Hive 不可用时 dwm 仍须启动并进入降级模式（页面提示、任务排队或失败），探活失败不阻塞 readiness。
- 默认不修改现有 mini-cluster compose；开启并发 3 所需的改动需单独批准（见 §4.9）。

### 2.2 核心数据模型（PostgreSQL，schema `dwm`）

| 领域 | 表 | 关键字段 | 说明 |
|---|---|---|---|
| 用户 | `sys_user` | id, username(UQ), password_hash, display_name, enabled, global_role(ADMIN/USER), auth_source(LOCAL/SSO) | 无登录失败锁定字段 |
| 团队 | `team` | id, code(UQ, `^[a-z][a-z0-9_]{1,20}$`), name, description, created_by | code 同时作为库名前缀，创建后不可修改 |
| 团队 | `team_member` | team_id, user_id, team_role(ADMIN/DEVELOPER/TESTER/VIEWER), UQ(team_id, user_id) | 用户可属多个团队 |
| 连接 | `cluster_connection` | id, team_id, name, jdbc_url, cluster_ref, username, password_enc, key_version, extra_params, enabled, max_concurrency, created_by | 属团队、可多条；`cluster_ref` 为从 URL 提取的 host:port，用作锁命名空间 |
| 项目 | `project` | id, team_id, code, name, description, owner_id, UQ(team_id, code) | 删除 `project_member` |
| 项目 | `requirement` / `design_doc` / `design_doc_version` | 同 v1 | 仍属于项目 |
| 代码库 | `repository` | id, project_id, name, description, default_connection_id（必须同团队）, layout(jsonb), deleted_at, UQ(project_id, name) | 代码库是通用容器，不分类型 |
| 代码库 | `hql_script` / `hql_script_version` | repository_id, name, default_db, timeout_sec, current_version / version_no, content | 脚本归属由项目改为代码库 |
| 代码库 | `repo_table_meta` | repository_id, connection_id, db_name, table_name, columns(jsonb), ddl, partitions(jsonb), refreshed_at | 元数据快照 |
| 代码库 | `repo_sample` | repository_id, connection_id, db_name, table_name, sample(jsonb), row_count, truncated | 数据样例 |
| 执行 | `execution_task` | 新增 queue_seq, attempt, next_attempt_at, lock_keys(jsonb), dag_run_id, dag_node_id；状态新增 INTERRUPTED | 队列主体；UQ(dag_run_id, dag_node_id, attempt) |
| 执行 | `execution_result` | task_id(UQ), columns(jsonb), rows(jsonb), truncated, row_limit, byte_limit | 预览结果 |
| 执行 | `exec_lock` | lock_key, mode, task_id, acquired_at, expires_at | 锁表（见 2.5） |
| DAG | `dag_definition` | id, repository_id, team_id, name, version, enabled, failure_policy, timeout_sec, max_parallel | `enabled` 默认 true |
| DAG | `dag_node` | id, dag_id, name, node_type(SCRIPT/ADHOC), script_id, script_version_id, sql_text, params(jsonb), priority, topo_seq, order_index | |
| DAG | `dag_edge` | id, dag_id, from_node_id, to_node_id, UQ(dag_id, from_node_id, to_node_id) | |
| DAG | `dag_run` | id, dag_id, dag_version, team_id, repository_id, graph_snapshot(jsonb), status, params(jsonb), triggered_by, rerun_of | 运行时冻结图快照 |
| DAG | `dag_run_node` | id, dag_run_id, node_id, status, attempt, task_id, started_at, finished_at, error, skip_reason | |
| 运维 | `probe_log` / `audit_log` / `app_config` | `audit_log` 新增 team_id, repository_id, severity | 审计新增越权告警事件 |
| 已移除 | `sys_role` / `sys_user_role` / `project_member` / `schedule` / `schedule_instance` | — | v2 不再使用 |

关系：user N:N team；team 1—N cluster_connection / project；project 1—N repository；repository 1—N hql_script / repo_table_meta / repo_sample / dag_definition；dag_run 1—N dag_run_node；dag_run_node 1—1 execution_task（按 attempt）。

### 2.3 权限矩阵

鉴权依据是全局角色加上用户在目标团队中的团队角色。团队角色由低到高为 `VIEWER`（只读人员，rank 1）< `TESTER`（测试人员，rank 2）< `DEVELOPER`（开发人员，rank 3）< `ADMIN`（管理员，rank 4）；创建团队者自动成为该团队的 `ADMIN`。非成员访问团队资源统一返回 404；是成员但角色不足返回 403。平台 ADMIN 在任意团队内视同拥有全部团队角色。

| 操作 | 非成员 | VIEWER | TESTER | DEVELOPER | ADMIN | 平台 ADMIN |
|---|---|---|---|---|---|---|
| 查看团队、项目、代码库、脚本、DAG 定义、执行历史 | 404 | ✓ | ✓ | ✓ | ✓ | ✓ |
| 浏览元数据与 catalog、查看脱敏连接信息、连接测试 | 404 | ✓ | ✓ | ✓ | ✓ | ✓ |
| 提交 / 取消 HQL 执行、catalog 采样 | 404 | 403 | ✓ | ✓ | ✓ | ✓ |
| 触发 DAG 运行、取消、重跑、节点 retry / skip / cancel | 404 | 403 | ✓ | ✓ | ✓ | ✓ |
| 新建 / 编辑项目、需求、设计文档、代码库 | 404 | 403 | 403 | ✓ | ✓ | ✓ |
| 编辑脚本、保存版本、定义 DAG、维护表元数据 / 样例 | 404 | 403 | 403 | ✓ | ✓ | ✓ |
| 运维动作（仅留痕） | 404 | 403 | 403 | ✓ | ✓ | ✓ |
| 新增 / 修改 / 删除连接 | 404 | 403 | 403 | 403 | ✓ | ✓ |
| 成员增删、角色调整、团队设置、暂停团队 | 404 | 403 | 403 | 403 | ✓ | ✓ |
| 代码库强制删除 | 404 | 403 | 403 | 403 | ✓ | ✓ |
| 删除团队 | 404 | 403 | 403 | 403 | ✓ | ✓ |
| 全局用户管理、系统设置 | 403 | 403 | 403 | 403 | 403 | ✓ |

要点：

- 服务端不设默认团队；资源端点必须经资源 id 反查团队并校验成员关系。无团队上下文的列表（如执行历史）按用户所属团队的并集过滤。
- 添加成员按用户昵称匹配：`POST /teams/{teamId}/members` 请求体 `{ nickname, teamRole }`，以 `sys_user.display_name` 为准（忽略首尾空白与大小写）；未设置昵称的历史用户回退按用户名（不区分大小写）匹配。昵称为空 400；未找到返回 404 `NOT_FOUND`（“未找到昵称为「X」的用户”）；存在多个同名昵称返回 400；用户已停用或已是成员返回 400；非法角色值返回 400。成员列表返回 `userId`、`username`、`nickname`、`teamRole`。
- 唯一管理员保护：团队至少保留一名 `ADMIN`。团队仅有一名管理员时，将其改为其他角色或将其移除均返回 409 `LAST_TEAM_ADMIN`（“团队至少需要保留一名管理员”），需先添加另一名管理员后再调整；成员增删改在事务内对团队行 `SELECT ... FOR UPDATE` 加锁，避免并发绕过。
- 平台 ADMIN 可跨团队建项目，走 `POST /teams/{teamId}/projects`，连接必须属于该团队，并写审计。
- `DROP DATABASE ... CASCADE` 另需平台 ADMIN 并显式确认。
- 连接凭据“成员可用、不可见”：接口不返回密码明文或密文，只返回 `username`、去除敏感参数的 `jdbcUrl`、`passwordSet: true`。

### 2.4 REST API（前缀 `/api/v1`，除注册登录外均需认证）

| 分组 | 主要端点（最低角色） |
|---|---|
| auth | `POST /auth/register`（注册开关开启时）、`POST /auth/login`、`POST /auth/logout`、`GET /auth/me`、`PUT /auth/password` |
| users | `GET/POST /users`（ADMIN）、`PUT /users/{id}`、`PUT /users/{id}/enabled`、`POST /users/{id}/reset-password` |
| teams | `GET /teams`、`POST /teams`（登录用户可建，建者自动为 ADMIN）、`GET/PUT/DELETE /teams/{id}`、`GET/POST /teams/{id}/members`（POST 请求体 `{nickname, teamRole}`，按用户昵称添加；唯一管理员不可降级/移除）、`PATCH /teams/{id}/members/{userId}/role`、`DELETE /teams/{id}/members/{userId}`（成员管理需 ADMIN） |
| connections | `GET /teams/{id}/connections`（VIEWER+）、`POST /teams/{id}/connections`、`GET/PUT/DELETE /teams/{id}/connections/{cid}`、`POST .../{cid}/test`（VIEWER+）、`POST .../{cid}/reencrypt`（除查询/测试外均需 ADMIN） |
| projects | `GET/POST /teams/{id}/projects`、`GET/PUT/DELETE /projects/{id}`；需求 CRUD、文档 CRUD、`POST /docs/{id}/versions`、`POST /docs/{id}/rollback/{v}` 沿用 v1 |
| repositories | `GET/POST /projects/{id}/repositories`、`GET/PUT/DELETE /repositories/{id}?force=`（强制删除需 ADMIN）、`POST /repositories/{id}/restore`、`POST /repositories/{id}/copy`（写操作需 DEVELOPER+） |
| scripts | `GET/POST /repositories/{id}/scripts`，其余脚本与版本端点同 v1 |
| metadata / sample | `GET /repositories/{id}/tables`、`POST /repositories/{id}/metadata/refresh`、`GET /repositories/{id}/tables/{db}/{table}/meta`、`GET/POST /repositories/{id}/samples`、`GET /repositories/{id}/samples/{sid}` |
| execution | `POST /repositories/{id}/executions`（提交 / 取消需 TESTER+；查询 VIEWER+）、`GET /executions`、`GET /executions/{id}`、`GET /executions/{id}/result`、`POST /executions/{id}/cancel` |
| dags | `GET/POST /repositories/{id}/dags`、`GET/PUT/DELETE /dags/{id}`、`POST /dags/{id}/validate`、`GET /dags/{id}/graph`、`POST /dags/{id}/runs`（写定义需 DEVELOPER+，查询 VIEWER+） |
| dag-runs | `GET /dag-runs`、`GET /dag-runs/{id}`、`GET /dag-runs/{id}/nodes`、`GET /dag-runs/{id}/graph`、`POST /dag-runs/{id}/cancel`、`POST /dag-runs/{id}/rerun`、`POST /dag-runs/{id}/nodes/{nodeId}/cancel`、`.../retry`、`.../skip`（触发 / 重跑 / 取消 / 节点操作需 TESTER+，查询 VIEWER+） |
| monitor / admin | `GET /monitor/probe/latest`、`GET /monitor/cluster-info`、`GET /monitor/stats`、`GET /monitor/queue`、`GET/PUT /admin/settings/execution`（ADMIN，写审计）、`PUT /admin/teams/{id}/execution-policy`、`POST /ops/actions/{action}/ack`（仅留痕） |

v1 的 `/schedules*` 端点全部删除。

### 2.5 HQL 执行链路

1. **提交校验**：校验团队成员与角色（非成员 404、角色不足 403）；校验连接属于该团队；解析 SQL，得到引用的库表和读写分类。解析失败或引用了其他团队前缀的库时拒绝执行，并记 `CROSS_TEAM_ACCESS_DENIED` 审计。队列达到上限时返回 429，并带当前队列深度。
2. **读写分类**：只分两类。READ 为 SELECT、SHOW、DESCRIBE、EXPLAIN、SET、USE；其余为 WRITE，包括 CREATE（含 TEMPORARY）、ALTER、DROP、TRUNCATE、INSERT、LOAD、EXPORT、IMPORT、ANALYZE TABLE、ADD JAR、DFS 命令、MSCK、COMPACTION。多语句脚本是一个任务，在同一连接、同一会话内按 `;` 顺序执行；任一语句是 WRITE 则整个任务是 WRITE；在首个失败的语句处停止，已执行的语句不回滚。
3. **入队**：写入 `execution_task(status=QUEUED)` 并分配 `queue_seq`，立即返回 taskId。
4. **派发**：派发器每秒扫描一批最早的任务。在有待执行任务的团队之间轮询，团队内部按 `queue_seq` 先进先出；跳过配额已满或锁被占用的任务。全局运行中的任务不超过 `max-concurrent`（1–3），等锁的任务不占槽位。
5. **加锁**：写任务先取全局写锁，再取对象锁；只读任务只取对象锁。对象锁按库、表、分区划分，只读取共享锁，写取排他锁；锁 key 统一小写，格式为 `TABLE:{clusterRef}:{db}.{table}`，同一集群的不同团队连接共用锁。锁用 PostgreSQL 普通表实现，持有者每 10 秒续期，过期后由后台清理。等锁超时按读写区分：读任务 60 秒（`dwm.execution.lock-wait-sec`）、写任务 300 秒（`lock-wait-write-sec`），累计 600 秒（`lock-wait-total-sec`）后不再重试；超时置 FAILED，错误码 `LOCK_WAIT_TIMEOUT`。等锁期间任务保持 QUEUED，并记录 `wait_reason` 与 `wait_since`。
6. **JDBC 执行**：连接池大小 4，其中 3 个供执行任务使用，1 个独立给探活与元数据刷新。设置查询超时，流式读取结果，按行累计字节数，达到上限即停止并标记截断。执行过 SET、USE、ADD JAR 的任务，用完后直接关闭连接，不归还连接池。
7. **结果**：预览以 JSONB 存入 `execution_result`，前端分页；完整导出二期。
8. **完成**：写入 SUCCEEDED / FAILED / TIMEOUT、行数、字节数、错误信息、日志摘要，释放锁与连接。
9. **自动重试**：手动任务和 DAG 节点都只对瞬时故障自动重试，包括连接被拒绝、HS2 不可用、通信异常、锁等待超时。默认重试 1 次，退避 30 秒，重试会新建任务尝试并重新取锁。查询超时不自动重试。
10. **取消**：排队中或等锁中的任务直接置 CANCELLED；运行中的任务调用 `Statement.cancel()`，30 秒未结束则强制断开连接。取消或超时只终止平台侧执行，不清理 Hive 侧数据；若被取消 / 超时的任务是 WRITE，界面必须明示"写入可能不完整，请校验目标表"（原"作业可能仍在运行"的提示已作废）。
11. **重启对账**：应用启动时把遗留的 RUNNING 任务置 INTERRUPTED，锁由过期清理和启动对账回收，不自动续跑；处于 PAUSED 的 DAG 运行保持 PAUSED。

### 2.6 作业 DAG（替代 cron）

**定义与校验**

- 节点是一个脚本（固定版本或最新版）或一段内联 SQL；边表示“上游全部成功后才能运行下游”。
- 保存时和每次运行前都做拓扑排序与环检测，发现环时返回环路径并拒绝。单 DAG 节点数上限 50，最大深度 20，不允许重复边，引用的脚本和连接必须同团队。
- `topo_seq` 在保存时按确定顺序生成；`priority` 可手工设置。
- DAG 有历史运行后只允许软删除；`enabled=false` 后禁止新建运行（409），已在运行的按快照继续到结束。

**运行规则**

- 先落库再派发：触发时在一个事务内写入 `dag_run` 和全部 `dag_run_node(PENDING)` 并冻结图快照，之后才创建执行任务。
- 节点满足“所有上游 SUCCESS”即为就绪，按 `(priority ASC, topo_seq ASC, node_id ASC)` 入队。节点任务与手动任务共用同一执行队列，受并发上限与配额约束；写节点因全局写锁实际上是串行的。
- 节点之间没有事务，节点 SQL 必须幂等（优先 INSERT OVERWRITE），编辑器对 INSERT INTO 给出提示。
- 运行状态：QUEUED / RUNNING / PAUSED / SUCCESS / FAILED / PARTIAL_SUCCESS / CANCELLED / INTERRUPTED。节点状态：PENDING / BLOCKED / QUEUED / RUNNING / SUCCESS / FAILED / SKIPPED / CANCELLED / INTERRUPTED。

**触发与重复触发的约定**

- 同一 DAG 已有 QUEUED / RUNNING / PAUSED 的运行时再次手动触发，返回 409，错误码 `DAG_RUN_ACTIVE`，响应体带 `existingRunId`。

**失败策略**

| 策略 | 失败后的行为 |
|---|---|
| STOP_ON_FAILURE（默认） | 尚未开始的节点全部 SKIPPED，已入队但未开始的任务也会被取消，已在运行的节点跑完；运行结束为 FAILED |
| CONTINUE_ON_FAILURE | 失败节点的下游全部 SKIPPED，其他分支继续；有成功也有失败则为 PARTIAL_SUCCESS |
| PAUSE_ON_FAILURE | 失败节点的下游置 BLOCKED，其他分支继续，已在运行的同级节点跑完；没有可运行节点时运行置 PAUSED |

PAUSED 状态下可以对失败节点执行 `retry`（尝试次数加 1，下游回到 PENDING）或 `skip`（节点置 SKIPPED，下游重新判定是否就绪），之后自动重新派发；也可以取消整图。

**取消与重跑**

- 整图取消：运行中的节点执行取消流程，已入队的置 CANCELLED，未开始的置 SKIPPED，运行置 CANCELLED。
- 单节点取消：只取消该节点，其下游置 SKIPPED，同级运行中的节点继续。
- 运行最终状态优先级：FAILED > CANCELLED > PARTIAL_SUCCESS > SUCCESS。PARTIAL_SUCCESS 单独统计，不算成功。
- 重跑总是创建新的运行并指向原运行，原运行历史不变，不在范围内的节点在新运行中置 SKIPPED（原因 `NOT_IN_RERUN_SCOPE`）。

| 模式 | 范围 | 限制 |
|---|---|---|
| FAILED_AND_DOWNSTREAM（默认） | 失败、中断、已取消的节点及其下游 | 原运行仍在进行中时返回 409 |
| FULL | 全部节点 | 对 SUCCESS 的运行只允许此模式 |
| MANUAL | 指定节点及其下游 | nodeIds 必须属于该 DAG，否则 400 |

并发双击重跑只产生一个运行，第二个请求返回 409（同一 DAG 同时只允许一个 QUEUED 状态的运行，由数据库唯一约束保证）。

**可视化**：`GET /dag-runs/{id}/graph` 返回节点状态、尝试次数、任务 id、起止时间、错误信息、边和布局；前端按节点状态着色并展示时间线。

### 2.7 团队数据隔离

现有 HS2 为 `doAs=false`、单一 OS 身份、没有 HDFS 权限控制。应用层的团队校验只能管住平台内的资源，挡不住 A 团队用户用临时 HQL 读写 B 团队的表。v2 的方案是逻辑隔离，尽力而为：

1. **库名前缀**：每个团队的数据库名必须以 `{team.code}_` 开头；平台建库时自动加前缀，团队 code 创建后不可修改。
2. **执行前 SQL 解析 fail-closed**：所有 HQL（脚本、临时 SQL、DAG 节点）入队前解析出引用的库表。只要引用了非本团队前缀的库，或解析失败，一律拒绝执行，并记审计、在监控页告警。覆盖范围包括 CTE（别名不算真实表）、子查询、UNION、JOIN、多语句、`INSERT INTO ... SELECT` 的读写两侧。
3. **解析器选型**：优先使用 hive-jdbc standalone 包内自带的 Hive ParseDriver 只做语法解析取语法树，不访问元数据；无法覆盖的语法拒绝执行。此项待验证。
4. **未限定库名的表**：按脚本内的 `USE` 或脚本默认库解析；两者都没有时在提交阶段拒绝（400）。
5. **边界声明**：以上用于防误操作和常规越权，不是安全边界。强隔离需要按团队拆分 HS2 与 warehouse，需产品决策。

### 2.8 认证与 IdentityProvider

- **MVP 实现**：本地账号 + BCrypt + 普通 Servlet HttpOnly Session（SameSite=Lax，空闲超时 60 分钟），不用 JWT，不用 Spring Session JDBC。Cookie 认证下 CSRF 防护开启，前端通过 `X-XSRF-TOKEN` 请求头携带。
- **注册开关**：`dwm.auth.register-enabled`，MVP 默认 true；关闭后只能由管理员建号。新注册用户的全局角色固定为 USER（不提供配置项，不能配置成 ADMIN），默认不属于任何团队，需自建团队或被邀请。
- **首个管理员**：应用首次启动时自动创建 `admin`，初始密码取自环境变量，首次登录强制修改。
- **登录保护**：按“做得简单些”的要求，不做登录失败锁定，也不限制会话数量；保留失败登录审计，并对同一用户名的失败登录做简单限流（`dwm.auth.login-max-failures`，默认 0 表示关闭）。
- **抽象接口**：
  - `IdentityProvider`：`authenticate(credentials)` 返回 `DwmPrincipal`，另有 `findByUsername`、`linkAccount`。本期实现 `LocalIdentityProvider`，后续可加 `OidcIdentityProvider` / `LdapIdentityProvider`。
  - `DwmPrincipal`：`userId, username, globalRole, authSource`，不含团队角色快照。
  - `TeamRoleResolver`：每次请求从 PostgreSQL 解析团队角色，按 userId 缓存 60 秒；成员或角色变更时主动清缓存。
  - 所有鉴权只依赖 `DwmPrincipal` 和 `TeamRoleResolver`，不感知登录来源。
- **SSO 迁移路径**（本期只留扩展点）：配置 `dwm.auth.sso-enabled=true`；按用户名或邮箱把 SSO 账号关联到已有用户，对不上的在首次登录时自动建号；确认无误后关闭本地注册，本地登录是否保留由 `dwm.auth.local-login-enabled` 控制。业务代码无需修改。

### 2.9 集群数据查询与监控

- 元数据浏览通过 JDBC 执行 SHOW / DESCRIBE，与执行任务共用队列，结果缓存 60 秒；采样生成 `SELECT * FROM db.table LIMIT n`，默认 100、上限 200。
- MVP 监控：JDBC 探活（每 30 秒 `SELECT 1`，使用独立连接）、任务统计、队列深度、HS2 堆用量与 GC（取自 10002 端口的 `/jmx`）。
- 运维边界不变：平台不直接重启容器或清理文件，只提供运维手册页（可复制命令）加确认留痕。

### 2.10 并发 3 评估（回答“hql 语句执行的并发可以到 3 个吗”）

**结论：有条件可以。** 架构师与 SRE 的判断一致，SRE 已在当前环境完成一次小数据量的实测预演。

- **只读查询**：3 条并行可以跑通，但在当前环境下余量不足；满足下面的前置条件并通过压测后才适合长期开启。
- **写操作**：不可以并行。所有写操作取全局写锁，同一时刻最多 1 个。
- **现状直接开 3 不合适**：HS2 堆固定 1G，MapReduce 本地模式在 HS2 进程内以线程运行，3 个任务共享同一个堆和同一个内嵌 Derby。
- **推荐的运行形态**：全局最多 3 个执行中任务（其中最多 1 个写任务），加上库表分区锁、团队配额和动态降级。前置条件无法满足时回退到并发 1。

**实测结果（SRE，当前环境：HS2 `-Xmx1G`、容器无内存上限、Docker VM 4 vCPU / 5.7 GiB）**

测试使用 `it_conc_a`（100.2 万行，27 MB）和维表 `it_conc_b`，三条典型查询分别是 JOIN + GROUP BY + ORDER BY + LIMIT、过滤聚合、窗口函数。客户端运行在独立容器中，经 `host.docker.internal:10000` 连接，与 dwm 将来的访问路径一致。测试表在测后已全部删除。

| 场景 | 结果 | 耗时 |
|---|---|---|
| 串行执行 3 条查询（预热后） | 全部成功 | 查询耗时合计 31.5 秒；含客户端启动共 59.4 秒 |
| 3 条只读查询并发 | 全部成功，无 OOM、无重启、无锁报错 | 最长一条 27.4 秒；含启动共 44.9 秒 |
| 1 个 DDL（CTAS）+ 2 条查询并发 | 全部成功，无锁等待 | DDL 9.2 秒；两条查询 36.7 秒和 29.6 秒（串行时为 17.1 秒和 9.8 秒） |
| 3 条 INSERT INTO 写同一张表（补充测试） | 3 条全部成功，全部静默生效 | 每条 6.6–7.7 秒 |
| 3 个 CTAS 建同名表（补充测试） | 1 条成功，另 2 条在计算完成后报 `AlreadyExistsException` | 约 8 秒 |

- **吞吐**：同一组 3 条查询，查询总耗时从 31.5 秒降到 27.4 秒（约少 13%）；含客户端启动的总时间从 59.4 秒降到 44.9 秒（约少 24%）。代价是每条查询慢 1.6–2.1 倍。
- **内存**：3 条只读并发期间堆用量约 476 MB；测试全程堆占用峰值 673 MB（约为上限的 68%，出现在 3 路并发写期间）。堆的已提交内存涨到上限 984 MB，容器常驻内存从 1.04 GiB 升到 1.71 GiB，测后没有回落。
- **GC**：全程 Full GC 从 4 次增加到 14 次；3 条只读并发期间约每 17 秒一次，串行时约每 35 秒一次。
- **CPU**：并发期间多次采到 460%–584%，4 个 vCPU 已打满。
- **Hive 配置**：`hive.exec.parallel=false`（生效）；`hive.support.concurrency=false`，Hive 层没有锁管理器；`hive.server2.idle.operation.timeout` 为 5 天，过长，超时必须由 dwm 主控。

**对设计的含义**

- 只读查询在当前环境“能跑但余量不足”。数据量更大或查询更重时，1G 堆没有缓冲，不能据此直接把并发长期开到 3。
- 写操作必须由平台做全局写互斥。实测还说明同名建表的冲突是在计算完成后才报错，会白白占用资源，平台应提前用锁拦住。
- 并发 3 的吞吐收益有限，总耗时只减少约 13%–24%。它的价值主要在于减少排队等待，不代表处理能力变成 3 倍。

**前置条件（SRE 的 P1–P9）**

| # | 条件 | 状态（实测后） |
|---|---|---|
| P1 | HS2 堆提到 2G（compose 中的 `SERVICE_OPTS: "-Xmx2G"`） | 实测 1G 可跑但无余量，仍建议调整；需用户批准 |
| P2 | 容器内存上限 3G | 需用户批准 |
| P3 | Docker Desktop 内存上调到 7–8 GB | 宿主机物理内存 11.8 GB、当前空闲 2.7 GB，上调后余量偏紧，待用户决策 |
| P4 | 读写分类与锁：READ / WRITE 两类；WRITE 全局互斥；库、表、分区对象锁 | 需实现；实测证明必须由平台加锁 |
| P5 | 连接池大小 4（3 个执行 + 1 个探活） | 驱动层已验证：4 个连接可同时打开，`isValid` 可用，4 条并发查询成功；HikariCP 连接池本身未验证 |
| P6 | 结果上限：预览 500 行 / 1MB，硬上限 5000 行 / 5MB，不强制带 LIMIT | 需实现 |
| P7 | 超时：默认 600 秒，超时后取消并关闭连接 | 需实现；`setQueryTimeout` 能否中断本地 MR 未验证 |
| P8 | 压测闸门：3 并发 × 典型 SQL 连续 30 分钟，并比较串行与并发的总耗时 | 已完成一次小数据量预演；30 分钟压测未做 |
| P9 | scratch 目录按任务隔离，并发任务互不覆盖 | 三路并发未出现冲突；覆盖写场景待验证 |

**并发配置**

| 配置 | 默认 | 范围 / 说明 |
|---|---|---|
| `dwm.execution.max-concurrent` | **1（出厂默认）** | 1–3；可在运行中下调，下调后不再派发新任务，直到运行中的任务数低于新上限。本机部署建议：批准 Hive 内存调整后取 3，否则取 2 |
| `dwm.execution.write-concurrency` | 1 | 固定 |
| `dwm.execution.connection-pool-size` | 4 | 4–6 |
| `dwm.execution.per-cluster-limit` | 3 | 1–3 |
| `dwm.execution.per-team-limit` | **3** | 1–3 |
| `dwm.execution.per-repository-limit` | **3** | 1–3 |
| `dwm.execution.per-dag-parallel` | **3** | 1–3 |
| `dwm.execution.per-cluster-queue-max` | 50 | 队列满返回 429 |
| `dwm.execution.per-team-queue-max` | 10 | 队列满返回 429 |
| `dwm.execution.query-timeout-sec` | 600 | 超时置 TIMEOUT |
| `dwm.execution.lock-wait-sec` | 60 | 读任务等锁超时，置 FAILED `LOCK_WAIT_TIMEOUT` |
| `dwm.execution.lock-wait-write-sec` | 300 | 写任务等锁超时 |
| `dwm.execution.lock-wait-total-sec` | 600 | 累计等锁上限，到顶后不再重试 |
| `dwm.execution.max-retries` / `retry-backoff-sec` | 1 / 30 | 仅瞬时故障 |
| `dwm.execution.result.preview.max-rows` / `max-bytes` | 500 / 1048576 | 预览上限 |
| `dwm.execution.result.max-rows` / `max-bytes` | 5000 / 5242880 | 硬上限 |

**并发取值（架构师已定稿，原"待确认"已收口）**

1. **出厂默认值为 1**：避免未满足前置条件的环境（例如现有 Hive compose 仍是 `-Xmx1G`）一启动就以 3 运行；是否调高由运维按环境决定，本机建议见上表。
2. **单团队 / 单代码库 / 单 DAG 并发上限均为 3**：单团队有任务时即可跑满 3 个槽位（原"上限 2"的旧值作废）。

---

## 3. 关键决策记录（ADR）

| # | 决策 | 结论与理由 | 影响 |
|---|---|---|---|
| ADR-1 | 独立部署与网络 | 平台独立 compose，经团队登记的 JDBC URL 访问 HS2（默认 `host.docker.internal:10000`，已实测可达） | JDBC URL 可配置；端口显式绑定 127.0.0.1 |
| ADR-2（修订） | 会话与认证 | 普通 HttpOnly Session，不用 JWT、不用 Spring Session JDBC；`IdentityProvider` 抽象；团队角色按请求解析并缓存 60 秒；CSRF 开启 | 单实例下实现最简单；SSO 接入不改业务代码 |
| ADR-3（修订） | 执行队列与并发 | 并发 3，读写分类，写并发恒为 1，库 / 表 / 分区锁，连接池 4，可动态降到 1 | 保护 Derby 与 HS2；吞吐受锁约束 |
| ADR-4（替换） | 作业编排 | 自研轻量 DAG 引擎：先落库再派发，节点即一次 HQL 执行，节点间无事务，重启不自动续跑；不引入 Airflow / Quartz，cron 暂不做 | 运维复杂度从定时任务转移到节点级状态机 |
| ADR-5 | 结果存储与分页 | 预览存 PostgreSQL JSONB，导出走文件 | 预览 500 行 / 1MB，硬上限 5000 行 / 5MB；导出二期 |
| ADR-6 | 文档 / 附件存储 | Markdown 正文存 PostgreSQL；附件存本地卷加数据库元数据；不引入 MinIO | 多实例需共享卷（不在目标内） |
| ADR-7 | schema 管理 | Flyway 版本化迁移，启动自动执行 | 迁移不可修改，改结构需新增迁移 |
| ADR-8 | 运维边界 | 监控只读；运维动作用“可复制命令 + 留痕”，不直接控制 Docker | 不挂 docker.sock；深度监控二期再评审 |
| ADR-9（新增） | 团队隔离 | 库名前缀 + 执行前 SQL 解析 fail-closed + 越权审计告警 | 逻辑隔离；强隔离需拆分 HS2 |
| ADR-10（新增） | 凭据加密 | AES-256-GCM；数据密钥由 HKDF 从主密钥按团队派生，带 key_version；主密钥放在 `.env` | 主密钥缺失时应用启动失败 |
| ADR-11（新增） | 代码库生命周期 | 通用容器、软删除 30 天、强制删除只删平台记录、不支持移动只支持复制 | 代码库通用，不分类型 |

**凭据加密细节**

- 存储字段：`password_enc`、`key_version`。
- 数据密钥：`HKDF-SHA256(主密钥, salt=teamId, info="dwm:cluster_connection:v" + key_version)`，每个团队、每个密钥版本一把。
- 主密钥：`.env` 中的 `DWM_SECRETS_MASTER_KEY`（32 字节 Base64），不入 Git；备份副本存密码管理器；缺失时应用启动失败，不降级为明文。
- 轮换（已定稿）：主密钥当前值 `DWM_SECRETS_MASTER_KEY`，上一版本 `DWM_SECRETS_MASTER_KEY_PREVIOUS`（用于解密旧 key_version 的数据）。步骤：① 先部署 PREVIOUS 并保留旧值；② 替换为新主密钥并重启，此后新写入使用新 key_version，旧密文用 PREVIOUS 解密；③ 由管理员调用 `POST /admin/crypto/reencrypt` 显式重加密全部旧密文；④ 重加密期间禁止创建或修改连接，返回 409 `REENCRYPT_IN_PROGRESS`；⑤ 确认无旧密文后移除 PREVIOUS。重加密前须先完成数据库备份。

**代码库规则**

- 同一项目可建多个代码库。代码库是通用容器，内容类型为 HQL 脚本、元数据快照、数据样例、DAG 定义。
- 删除非空代码库默认禁止（409，并列出脚本数、样例数、DAG 数）；`force=true` 需 ADMIN，只删除平台内的记录，不删除 Hive 侧任何表或数据；软删除保留 30 天，可恢复。
- 不支持跨项目、跨团队移动，只支持“复制到新代码库”：复制脚本（当前版本作为新库的版本 1）、DAG 定义、元数据快照；数据样例不复制，需在新库重新生成；连接必须重新绑定目标团队的连接。

**合并裁决（主理人）**

1. 架构师与 SRE 在 8 处口径上原有分歧，已由架构师在《v2 设计决策补充》及其后收口中逐条裁定，本报告全部按最终裁定值书写：主密钥变量名采用 `DWM_SECRETS_MASTER_KEY`；读等锁 60 秒、写等锁 300 秒、累计 600 秒；并发出厂默认 1、单团队 / 单代码库 / 单 DAG 上限均为 3、每团队队列上限 10、跨团队轮询派发；结果集分预览与硬上限两层；采纳瞬时故障自动重试；DAG 最大深度 20；新增 JDBC URL 白名单；会话空闲超时 60 分钟、不做登录失败锁定。
2. 语句分类由“只读 / 写 / DDL 三类”改为“READ / WRITE 两类”。DDL 归入 WRITE 后同样受全局写锁约束，效果与“DDL 单槽”一致。
3. v1 的 cron 调度不再作为“二期”保留，而是按用户决定整体移除；相关表、接口、文档、测试用例同步删除。
4. SRE 实测后提出的“DAG 写节点等锁上限放宽”已获架构师裁定采纳：写等锁 300 秒、累计 600 秒，已写入 §2.5 与 §2.10，不再是待确认项。

---

## 4. 可运维性（SRE 评估）

### 4.1 实测基线（已验证）

| 项 | 实测结果 |
|---|---|
| 容器 / 项目 / 卷 | `hive-minicluster` / compose 项目 `mini-cluster` / 卷 `mini-cluster_hive-data` |
| `host.docker.internal:10000` | 容器内可达（Hive 端口只绑宿主机 127.0.0.1） |
| Docker VM 资源 | 4 CPU / 约 5.7 GiB 内存（总预算）；宿主机物理内存 11.8 GB，空闲约 2.7 GB |
| Hive 容器 | healthy，常驻约 855 MiB，HS2 `-Xmx1G`（堆上限 984 MB），无容器内存上限，restart policy = no |
| 数据卷 | `/opt/hive/data` 约 8.6 MB；宿主机盘剩余约 927 GB |
| Derby 锁 | 运行期间存在 `metastore_db/db.lck`、`dbex.lck`（正常） |
| Hive 日志 | `/tmp/root/hive.log` 位于容器可写层（不在命名卷），重建即丢；`/tmp` 约 28 MB |
| 容器 stdout | json-file 驱动，未配置 max-size / max-file 轮转 |
| HS2 Web UI | 10002 的 `/jmx`、`/stacks`、`/conf` 返回 200；`/logs` 302 |
| HS2 `/jmx` | 只有 JVM 指标，没有 HiveServer2 / HiveMetaStore 指标 bean |
| Hive 并发配置 | `hive.support.concurrency=false`（没有锁管理器）；`hive.exec.parallel=false`；`hive.server2.idle.operation.timeout=5d` |
| hive-jdbc 驱动 | 4 个连接可同时打开；`Connection.isValid` 可用（2–39 ms）；`HiveStatement.getQueryId()` 可用；建连耗时 0.2–1.6 秒 |

### 4.2 部署与配置

- dwm 独立 compose：`dwm-postgres`（postgres:16，`pg_isready` 健康检查）→ `dwm-server`（`depends_on: service_healthy`）→ `dwm-web`（Nginx）。
- 配置通过 `.env`（不入 Git）加 `env_file` 注入，Spring `@ConfigurationProperties(prefix="dwm")` 在启动时校验必填项。
- 关键配置：数据库连接、`DWM_SECRETS_MASTER_KEY`（当前主密钥）、`DWM_SECRETS_MASTER_KEY_PREVIOUS`（密钥轮换过渡期使用，常态不设）、`DWM_BOOTSTRAP_ADMIN_PASSWORD`（仅创建 admin 的那次启动需要，创建后须从环境移除）、`dwm.connections.allowed-hosts`（默认 `host.docker.internal:10000,localhost:10000,127.0.0.1:10000`）、§2.10 的执行并发配置、`dwm.dag.max-depth=20`、`dwm.dag.max-nodes=50`、`dwm.auth.register-enabled`、会话超时、`TZ=Asia/Shanghai`。
- SSO 规则（已定稿）：启用 SSO 后强制关闭本地注册（`dwm.auth.register-enabled` 被忽略），且系统必须至少保留一个本地 ADMIN 作为兜底；已有本地账号的迁移方式为单独决策项。
- Hive 连接池：大小 4，`minimumIdle=1`，建连超时 10 秒。执行过 SET、USE、ADD JAR 的任务用完即关闭连接，连接池会持续新建连接；实测建连耗时 0.2–1.6 秒，成本可接受。
- 启动顺序：先 Hive（healthy）再 dwm；dwm 不依赖 Hive 可达即可启动。

### 4.3 团队凭据管理

| 项 | 方案 |
|---|---|
| 可见性 | 成员可用、不可见；接口只返回脱敏信息；每次查看与解密使用都写审计 |
| 内存 | 解密结果只在单次连接的短生命周期对象中存在；不进日志、指标标签、异常信息，不返回前端 |
| 审计保留 | 连接的创建 / 修改 / 轮换 / 删除、解密使用、跨团队访问尝试：180 天；HQL 执行：90 天 |
| 上线前必须确认 | 凭据存储方式、密钥来源与轮转、明文禁止出现的位置（页面、接口、日志、审计、导出、备份）、团队隔离验证、删除连接的级联展示、预置 minicluster 连接的归属、凭据泄露的处置流程 |

### 4.4 可观测性

- **日志**：dwm stdout 加 `/data/dwm/logs/dwm-server.log`（按天与大小滚动，30 天）；日志上下文带 userId、execId、sqlId、teamId；HQL 文本截断 2KB，结果集不入日志。
- **指标（Micrometer / Actuator）**：
  - 执行：`dwm_hql_active`（0–3）、`dwm_hql_active_by_type{type=read|write}`（write 恒不超过 1，超过即告警）、`dwm_hql_concurrency_limit`、`dwm_hql_queue_depth`、`dwm_hql_duration_seconds`、`dwm_hql_retry_total{reason}`（reason 含 `LOCK_WAIT_TIMEOUT`）。
  - 锁：`dwm_hive_write_mutex_wait_seconds`、`dwm_hive_object_lock_wait_seconds`、`dwm_lock_expired_total`。
  - 团队：`dwm_datasource_active{teamId}`（每团队活跃任务数，达到上限 3 且持续占用全部槽位即告警提示可能挤占其他团队）。
  - Hive：`dwm_hive_probe_up`、`dwm_hive_probe_seconds`、`dwm_hive_probe_starved_total`、`dwm_hive_heap_pressure_ratio`（高于 0.75 持续 5 分钟告警，高于 0.9 停止派发只读任务）。
  - 连接池：`hikaricp_connections_create_total{pool=hive}`、`hikaricp_connections_active{pool=hive}`（创建速率突增说明 SET / USE 类任务占比高）。
  - DAG：`dwm_dag_instance_state_total`、`dwm_dag_node_state_total`、`dwm_dag_ready_nodes`、`dwm_dag_stuck_seconds`（超过 900 秒告警）、`dwm_dag_orphan_running_total`、`dwm_dag_partial_success_total`。
- **健康检查**：`/actuator/health/liveness`（JVM）、`readiness`（PostgreSQL + 目录，不要求 Hive 可达）、`hive` 单独分组。Hive 不可用不得导致 readiness 失败或容器重启。
- **Prometheus / Grafana**：第一期不引入；Actuator 暴露 `/actuator/prometheus`（仅 127.0.0.1）加平台自建运维页。

### 4.5 容量与保留

| 组件 | 并发 1 | 并发 3 |
|---|---|---|
| Hive 容器内存上限 | 无（建议 2 GB） | 3 GB |
| HS2 `-Xmx` | 1 GB | 2 GB |
| dwm-server JVM / 容器 | -Xmx512m / 768 MB | -Xmx768m / 1 GB |
| dwm-postgres | 512 MB | 512 MB |
| dwm-web | 64 MB | 64 MB |
| Docker VM 合计 | 不超过 3.4 GiB | 约 4.8 GiB（现有 5.7 GiB 下余量偏紧，建议调到 7–8 GB） |
| 全局执行中任务 | 1 | 3（写任务最多 1 个） |

保留策略：结果 7 天、执行历史 30 天、DAG 运行记录 90 天、审计 90 天（凭据相关 180 天）、探活 30 天；用户、团队、项目、文档、脚本、代码库永久保留（软删除加 30 天回收站）；warehouse 仅做容量告警，不自动清理（软预算 5 GB，按团队展示用量）。

### 4.6 备份与恢复

| 对象 | 方式 | 频率 |
|---|---|---|
| PostgreSQL（dwm 业务数据） | `pg_dump -Fc` 在线逻辑备份 | 每日，保留 14 份 |
| 团队凭据主密钥 | 备份副本存密码管理器（异机） | 每次轮换后 |
| Hive 命名卷（Derby + warehouse） | 冷备份：停 Hive → 用临时容器打包卷 → 启动 | 每周 + 大改动前 |
| warehouse 文件（不含 Derby） | 热备份打包 `warehouse/` | 需要时 |
| 配置 / 镜像 | Git 加明确的镜像 tag | 每次变更 |

恢复边界：dwm 备份不含 Hive 数据，反之亦然，两边时间点可能不一致。dwm 应保存每张表的 `SHOW CREATE TABLE` 快照，作为元数据损坏后重建的依据。建议每月做一次恢复演练。数据库备份中的凭据是密文，恢复到新环境必须提供相同的主密钥；主密钥丢失时，所有团队凭据都无法解密，只能重新登记。

### 4.7 故障模式与 Runbook（摘要）

| 场景 | 关键处置 |
|---|---|
| Hive 容器未启动 / 不健康 | `docker compose -f <mini-cluster>/compose.yaml up -d`；等待 healthy（最长 5–6 分钟）；dwm 自动恢复 |
| 查询卡死 / 超时 | 先看是否为长时间运行的写任务（它持有全局写锁）；取 `/jmx` 的堆用量和 `/stacks` 判断线程状态；先把并发从 3 动态降到 1；取消任务并关闭会话；无效时在确认无其他运行中任务后重启 Hive 容器，恢复后先以并发 1 观察 30 分钟 |
| 队列堆积 | 按节点任务统计队列深度（超过 20 提示、达到 50 拒绝提交）；定位刷队列的团队并单独限流，而不是全局降速；堆压力高时先降并发 |
| 等锁超时连续出现 | 说明写锁已成为瓶颈；查看 `dwm_hive_write_mutex_wait_seconds`；暂停非必要的写任务；写等锁 300 秒 / 累计 600 秒已是定稿值，不应再放宽，应从错峰写任务或拆分表着手 |
| 并发写冲突 / 锁等待 | 现象包括 Lock timeout、`File already exists`、`_temporary` 目录冲突；立即把并发降到 1，取消同目标表的排队任务，校验受影响分区的数据 |
| DAG 部分失败 / 依赖阻塞 | 看节点状态与错误信息；确认失败节点是否已部分写入；修正后只重跑失败节点及其下游，禁止盲目整体重跑 |
| DAG 卡住 | 就绪节点持续上涨或节点运行超过 900 秒时，区分写锁等待、并发槽位占满、单团队超额三种原因后分别处理 |
| DAG 取消后仍有节点运行 | 强制关闭会话，必要时重启 Hive；节点标 INTERRUPTED 并留说明；数据需人工核对 |
| PostgreSQL 不可用 | `up -d dwm-postgres`，Hikari 自动重连；不可用期间所有写任务取不到锁，会以明确错误失败，DAG 停止派发；恢复后检查遗留的锁记录 |
| Derby 锁残留 / 元数据损坏 | 容器停止后删 `db.lck`；损坏走冷备份恢复，或移走 `metastore_db` 重建并重放 DDL、`MSCK REPAIR TABLE` |
| 磁盘占满 | 清理结果与日志 → 截断或重建容器日志 → `docker image/builder prune`（不要 `system prune --volumes`）→ 扩容 |
| 误删数据 | 托管表 DROP 走冷备份恢复；dwm 数据走回收站或 PostgreSQL 备份恢复 |

Hive 重启对所有团队同时生效，公告与操作窗口需覆盖全部团队。触发 DAG 时返回 409 `DAG_RUN_ACTIVE` 属于正常返回，不进入告警。

### 4.8 安全与运维边界

- 所有端口加 `127.0.0.1:` 前缀；PostgreSQL 不发布端口；Actuator 只暴露 `health,info,prometheus`；Swagger 仅 local profile。
- 不挂载 `docker.sock`，不挂载宿主机根目录；dwm 容器以非 root 运行。
- 危险动作（`down -v`、`volume prune`、重启 Hive、删除 warehouse 或 metastore_db、删 `db.lck`）必须二次确认并审计；`down -v` 会彻底清空 Hive 元数据与数据。
- Hive 侧只有一个会话用户，权限边界由 dwm 的 SQL 解析分类、角色和审计实现。
- 团队自填的 JDBC URL 只允许 `jdbc:hive2://`，且主机和端口必须在管理员配置的白名单内，否则拒绝保存；URL 中带敏感参数时拒绝保存，账号密码只能填在专用字段。

### 4.9 需用户批准的 mini-cluster 改动

| # | 改动 | 用途 | 不批准的后果 |
|---|---|---|---|
| 1 | `restart: unless-stopped` | 宿主机或 Docker Desktop 重启后自动拉起 Hive | 需手动启动；靠探活提示发现 |
| 2 | 日志轮转 `logging.options: {max-size: "10m", max-file: "5"}` | 防止容器 stdout 无限增长 | 靠人工清理 |
| 3 | `SERVICE_OPTS` 中 `-Xmx2G` | 并发 3 的内存前提 | 并发上限只能到 1 |
| 4 | `mem_limit: 3G` | 防止 Hive OOM 时拖垮整个 Docker VM | 并发上限只能到 1 |

四项都需要重建一次 Hive 容器：命名卷中的数据不受影响，但会中断正在运行的 HQL。第 3、4 项只与并发 3 有关；若暂不开启并发 3，可只批准第 1、2 项。开启并发 3 还需要把 Docker Desktop 内存从 5.7 GiB 上调到 7–8 GB；宿主机物理内存 11.8 GB、当前空闲 2.7 GB，上调后 Windows 与 IDE 的余量偏紧，需要结合日常负载决定。

---

## 5. 测试策略（Tessa）

### 5.1 分层与工具

| 层级 | 范围 | 工具 | 占比（按条数） |
|---|---|---|---|
| L1 单元 | 语句分类器、锁管理、状态聚合、拓扑序持久化、截断、类型转换、比对器、权限判定 | JUnit 5 + Mockito + AssertJ | 约 62% |
| L2 Spring 切片 | Controller、鉴权与 404/403 口径、异常映射、Repository、Service 事务 | `@WebMvcTest`、`@DataJpaTest`、`@SpringBootTest` | 约 20% |
| L3 真实依赖 | PostgreSQL（Flyway）、Hive（真实 HS2） | Testcontainers PostgreSQL、直连 minicluster、Failsafe `*IT` | 约 13% |
| L4 端到端 | 注册登录 → 两个团队切换 → 建连接 → 建代码库 → 跑含并行分支的 DAG → 重跑失败分支 | Playwright | 约 5% |
| L5 手工验收 | 权限矩阵、监控可读性、危险操作、部署文档 | 用例清单 | — |

Hive 集成测试只需要 1 个独立的 `hive-it` 容器（127.0.0.1:10001，独立的 Derby 与 warehouse）：并发写的断言验证的是“平台层串行化”，不要求 Hive 自身支持并发写。所有时间相关的断言（锁过期、锁心跳、重试退避、会话超时、团队角色缓存）依赖统一的可替换时钟，建议在实现初期就提供，否则这批用例只能真实等待或跳过。

### 5.2 并发、队列与锁测试（重心是“平台锁是否正确”）

| 编号 | 场景 | 断言要点 |
|---|---|---|
| C-01 ~ C-06 | 四层上限、队头阻塞、集群不可用、配置变更、线程异常 | 全局 3、每团队 3、每代码库 3、每 DAG 3 分别生效；同一团队提交 3 个只读时最多 3 个运行中；槽位不泄漏 |
| C-10 ~ C-18 | 并发写、同表读写、不同库同名表、异常 / 超时 / 取消后释放、等锁时取消、等锁超时、死锁、进程被杀后的锁 | 3 个写操作恰好 1 个运行中、另 2 个排队且不占槽位；锁 key 含库名且统一小写；读等锁 60 秒、写等锁 300 秒、累计 600 秒后置 FAILED（`LOCK_WAIT_TIMEOUT`）；重启对账释放锁 |
| C-20 ~ C-25 | 队列满、各自超时、取消隔离、重复取消、取消后新任务、终态区分 | 集群队列满返回 429 并带队列深度；查询超时不自动重试；取消不触发重试 |
| C-30 ~ C-36（新增） | 跨团队轮询、锁等待超时后的自动重试、瞬时故障重试、配额已满时等待、退避时间 | 只断言轮询公平，不断言全局先后；重试新建尝试并重新取锁；超时不重试 |
| C-37 ~ C-45（新增） | READ / WRITE 清单逐条、多语句脚本、连接不归还连接池、`DROP DATABASE ... CASCADE`、未限定库名、视图与临时表、跨团队连接共用锁 | 以纯单元测试为主；连续执行多个含 SET / USE 的任务后连接池不耗尽 |
| C-46 ~ C-49（新增） | 锁表的三类释放与并发申请 | 正常释放、过期回收、重启对账释放；唯一约束兜底 |
| C-40a ~ C-40d（新增） | 管理员执行策略 | 暂停某团队派发不影响其他团队；调低上限不杀运行中任务；非管理员 403 |
| C-60 ~ C-64（新增） | 两层结果上限 | 600 行时预览 500 行、完整结果 600 行；6000 行时在 5000 行截断 |

时序类断言不使用墙上时钟做精确比较，统一用任务记录的起止时间加屏障控制。

### 5.3 团队隔离与凭据测试

| 编号 | 场景 | 断言要点 |
|---|---|---|
| T-01 ~ T-10 | 多团队归属下的 8 类资源访问、角色不足、列表过滤、伪造 teamId、被移出团队、跨团队建项目、连接创建者退出、团队删除 | 非成员 404 且响应不含资源字段；成员角色不足 403；被移出后立即失去访问；连接是团队资产 |
| T-11 ~ T-14（新增） | 按用户昵称添加成员（昵称匹配、用户名回退、重名昵称、未知昵称、非法角色）、唯一管理员降级与移除、TESTER / VIEWER 权限边界 | 昵称匹配忽略首尾空白与大小写，未设昵称回退用户名；重名 400、未知 404 `NOT_FOUND`；仅一名 ADMIN 时降级或移除返回 409 `LAST_TEAM_ADMIN`，添加第二管理员后可调整；TESTER 可提交执行 / 采样 / DAG 运行但不可编辑资产，VIEWER 只读 |
| T-20 ~ T-25 | 连接接口响应、敏感 URL 参数、更新不传密码、连接测试失败、数据库密码列、审计日志 | 响应中没有密码类字段；日志与审计不含密码；库中不是明文 |
| T-30 ~ T-37（新增） | 团队库前缀校验：直接引用、CTE 别名、子查询、UNION、`INSERT INTO ... SELECT` 两侧、多语句、`USE`、误拦样本、解析失败、无前缀库 | 引用其他团队前缀的库或解析失败时拒绝，并记 `CROSS_TEAM_ACCESS_DENIED`；多语句中一条越界则整条任务不执行；别名、字面量、注释不误拦 |
| T-50 ~ T-55（新增） | 连接安全：URL 协议、主机端口白名单、`clusterRef` 提取、按团队派生密钥、重启后解密、主密钥缺失 | 不合规的 URL 返回 400；同一密码在不同团队的密文不同；主密钥缺失或格式不对时启动失败 |

### 5.4 代码库测试

同一项目建 3 个代码库互不可见；删除非空代码库返回 409；强制删除只删平台记录、Hive 侧表仍在；软删除 30 天内可恢复、超期物理清理；复制代码库时脚本（当前版本成为新库的版本 1）、DAG 定义、元数据快照复制而数据样例不复制；不支持移动。

### 5.5 DAG 测试

| 编号 | 场景 | 断言要点 |
|---|---|---|
| D-01 ~ D-06 | 链式、菱形、多根、宽扇出；重复保存；优先级；编辑成环；规模上限 | 断言对象是任务的入队顺序（priority → topo_seq → node_id），不是实际开始时间；节点数 50、深度 20 允许，51 或 21 拒绝 |
| D-10 ~ D-15 | 并行分支、快慢分支、多个就绪节点、两个 DAG 同时提交、外部任务占槽、写节点争锁 | 单个 DAG 内最多 3 个运行中；等锁时运行状态保持 RUNNING |
| D-20 ~ D-27 | 三种失败策略、暂停后取消、SKIPPED 原因 | 状态聚合优先级 FAILED > CANCELLED > INTERRUPTED > PARTIAL_SUCCESS > SUCCESS，PAUSED 不是终态，做成表驱动测试；PAUSE 时下游为 BLOCKED |
| D-30 ~ D-33 | 整图取消、单节点取消、重复取消、取消等锁节点 | 单节点取消不影响同级运行中的节点；取消幂等 |
| D-40 ~ D-48 | 三种重跑模式、原运行零变化、对 SUCCESS 运行重跑、运行中重跑、并发双击、看板统计 | 重跑生成新运行；不在范围内的节点不产生任务；双击只产生一个运行 |
| D-50 ~ D-52 | 重复触发、执行中平台重启、定义被删除或禁用 | 重复触发返回 409 `DAG_RUN_ACTIVE`；重启后置 INTERRUPTED 且不自动续跑；已运行的按快照继续 |
| D-53 ~ D-59（新增） | 并发触发、运行中修改定义、PAUSE 后 retry / skip、PAUSE 时同级节点、自动重试与失败策略的先后、对 INTERRUPTED 运行重跑 | 数据库唯一约束保证只有一个 QUEUED 运行；retry 或 skip 后自动恢复派发，无需恢复接口；瞬时故障先重试，重试用尽后才触发失败策略 |

### 5.6 认证抽象与会话测试

所有鉴权只读取 principal；同一 principal 标记为本地或 SSO 来源时，访问全部受保护端点的结果一致；本地模式与 SSO 模式的切换行为；注册开关默认开，新注册用户为 USER 且不属于任何团队；不存在“默认角色”配置项；首个管理员自动创建且首次登录强制改密；密码以 BCrypt 存储。会话方面：没有 CSRF 令牌的写请求返回 403；Cookie 为 `SameSite=Lax` 且 HttpOnly；空闲超过 60 分钟会话失效；连续登录失败有审计和按用户名的限流，但不锁定账号；允许多个会话并存。

### 5.7 Hive 集成测试、数据与门禁

- 复用现有黄金数据集的 JDBC 执行封装与比对器，抽到共享测试模块。
- 测试库命名 `tst_<用途>`、表前缀 `it_`；跨进程用 PostgreSQL advisory lock；取消与超时测试放最后。
- 覆盖率（行）：`…execution`（含语句分类器、锁管理、队列）≥ 85%，`…dag` ≥ 80%，`…team` / `…repository` / `…connection` ≥ 70%，`…auth` ≥ 75%，`…security` / `…user` ≥ 60%，整体 ≥ 60%。
- CI：后端快速测试（必过）、前端检查（必过）、Hive 集成测试（夜间必过）、端到端（发版必过）、覆盖率汇总。

### 5.8 测试小项裁定结果与主要测试风险（开放项见"待确认 / 待决策清单"）

已由架构师在《补充（二）》中裁定、测试断言据此更新的 10 个小项（不再列为待确认）：

1. INTERRUPTED 与 PAUSED：优先级纳入 FAILED > CANCELLED > INTERRUPTED > PARTIAL_SUCCESS > SUCCESS，PAUSED 不是终态。
2. 团队队列满时的响应码：429。
3. 等锁任务的界面状态：保持 QUEUED，带 `wait_reason` 与 `wait_since`。
4. 分区锁与读锁的兼容关系：读共享、写排他，写任务先取全局写锁。
5. `clusterRef` 的提取规则：由白名单主机端口规范化，省略端口按 10000 处理。
6. 密钥版本变更：旧密文通过 `POST /admin/crypto/reencrypt` 显式重加密，期间禁止改连接。
7. SSO 模式下注册开关：强制关闭本地注册。
8. SSO 模式下初始管理员：至少保留一个本地 ADMIN 作兜底。
9. 团队库前缀校验解析器：选型待验证（Hive ParseDriver 覆盖率未定），但 fail-closed 语义已定。
10. 无前缀库的公共只读规则：架构师默认提案为公共只读，最终由产品确认。

jdbcUrl 内嵌账号密码时返回 400（已定）；首个管理员初始密码环境变量为 `DWM_BOOTSTRAP_ADMIN_PASSWORD`（已定）。

剩余仍需跟进的实现/验证项（不阻塞设计）：累计等锁到顶后剩余等待额度的处理（C-85）；锁过期时长；单团队占满全部槽位的告警呈现方式；修改 `allowed-hosts` 是否需要重启；`wait_reason` 是否覆盖代码库与 DAG 上限；"停用旧版本"的具体操作；SSO 下已有本地账号的迁移方式；dwm 三个容器的内存上限。

主要测试风险：3 并发只读在 HS2 上的编译锁争用（SRE 预演中未出现，仍需压测确认）；团队库前缀校验漏拦或误拦（别名、CTE、字面量、注释、反引号）；连接池只有 4 个连接而部分任务用完即关；自动重试放大等待（锁等待超时后重试会再等一轮）；轮询公平性断言不稳定；时间相关用例依赖可替换时钟；hive-jdbc 的 ClassLoader 与 servlet / SLF4J 双绑定冲突；404/403 口径不一致导致信息泄露；凭据经异常信息或日志泄露。

---

## 6. 文档结构（Docu）

### 6.1 文档体系调整

| 位置 | 变化 |
|---|---|
| `docs/manual/` | 由 7 章调整为 9 章（见 6.2） |
| `docs/ops/team-credentials.md` | 新增：团队级凭据管理与隔离，含“上线前必须确认项”清单 |
| `docs/ops/authentication.md` | 新增：内网账号策略、团队级角色、SSO 对接的运维前提与切换步骤（设计位） |
| `docs/ops/accounts-roles.md`、`maintenance.md`、`backup-restore.md`、`troubleshooting.md`、`configuration.md` | 增加团队级角色、并发注意事项、团队与连接的备份对象、DAG 与排队类故障现象、已确定的配置默认值 |
| `docs/dev/sso-extension.md` | 新增：认证抽象层扩展点、身份映射、迁移要点、ADR 待办 |
| API 文档 | 新增 teams、cluster-connections、repositories、dags、dag-runs 分组；删除 schedules、runs 分组；CI 检查接口定义中不得出现 cron / schedule |

### 6.2 用户手册 9 章

```text
01-introduction.md      入门：用户 ∈ 多团队 → 团队下项目 → 多代码库 → HQL → DAG → 查询 / 监控
02-account.md           注册、登录、改密、加入团队（SSO 仅一句“规划中”）
03-team-cluster.md      团队与集群连接（新增）
04-project.md           项目 / 需求 / 设计文档（项目隶属团队）
05-repository.md        代码库：HQL 代码 / 元数据 / 数据样例（新增）
06-hql.md               HQL 代码管理与执行（脚本归属代码库）
07-dag.md               作业 DAG：定义、依赖、运行、失败处理、时间线与拓扑（替换原 cron 章节）
08-cluster-data.md      集群数据查询
09-monitor.md           监控
```

规则：用户手册只写“怎么做”；权限矩阵与凭据规则只在运维手册维护一份；READ / WRITE 语句清单只在 06 维护一份，其他位置链接；文档中不出现“调度周期 / Cron / 定时触发”，统一写“作业 DAG / DAG 运行 / 节点运行 / 依赖”。

### 6.3 术语与并发说明的统一措辞

- 术语表新增：团队、团队管理员、集群连接、代码库、元数据、数据样例、作业 DAG、节点、依赖、DAG 运行、节点运行、HQL 执行、并发上限；READ / WRITE 语句、全局写锁、等锁超时与执行超时、预览上限与硬上限、启用开关、定义快照、软删除、集群地址白名单；删除“调度”；“运行”拆分为 DAG 运行与节点运行。
- 并发说明在用户手册 06 / 07 与运维手册中使用同一段文字（已按架构师最终裁定统一）：

> 同一集群同时执行的 HQL 任务数上限出厂默认为 1，可配置为 1–3。只有在集群环境满足前置条件（HiveServer2 堆内存 2G、容器内存上限 3G）并通过压测后才会开启 3（本机建议：批准内存调整后取 3，否则取 2）；实际生效值以运维配置为准。超出的任务进入排队，状态显示为“排队中”。排队与派发规则：各团队之间轮流派发，团队内按提交顺序先执行；每个团队、每个代码库、每个 DAG 的同时运行任务数上限均为 3，集群最多排队 50 个、每个团队最多排队 10 个任务，队列满返回 429。管理员可以对单个团队暂停派发或调低并发。所有写操作取全局写锁，同一时刻最多 1 个写任务。

文档中仍需保留“待验证 / 待产品确认”的条目：注册开放范围与密码规则（产品规则）；团队库前缀校验的解析器选型与误拦样例；无前缀库的公共只读归属；SSO 下已有本地账号的迁移方式；主密钥与密钥版本轮换步骤已定稿（见 §3），不再列为待补。

---

## 7. 风险与权衡（合并）

| # | 严重度 | 风险 | 影响 | 缓解措施 | 来源 |
|---|---|---|---|---|---|
| 1 | 🔴严重 | Hive 元数据单点 + 不可逆删除（Derby 损坏、`down -v`、`volume prune`） | 全部团队的元数据与数据丢失 | 每周冷备份；dwm 保存表 DDL 快照；禁令与确认留痕；恢复演练 | Archi、Rex |
| 2 | 🟠高 | 单 HS2 且 `doAs=false`，应用层的团队校验挡不住跨团队 HQL 读写他人表 | 团队间数据越权或误删 | 库名前缀 + 执行前 SQL 解析 fail-closed + 越权审计告警；强隔离需拆分 HS2（产品决策） | Rex、Archi |
| 3 | 🟠高 | 并发 3 下 HS2 内存与 CPU 余量不足（本地 MR 在 HS2 进程内运行、堆 1G、无容器上限）。实测 3 并发只读可跑，但堆已提交内存触顶、每条查询慢 1.6–2.1 倍 | HS2 OOM 或长时间 Full GC，全平台不可用 | 前置条件 P1–P9；堆压力高于 0.9 停止派发；一键降级；压测不过回退到 1 | Rex、Archi |
| 4 | 🟠高 | 单条 HQL 卡死：并发 3 下占 1/3 槽位，并可能持有写锁或表锁 | 其他团队全部阻塞 | 超时 + 取消 + 30 秒强制断连；动态降并发；锁超时释放；按团队限流 | Rex、Archi、Tessa |
| 5 | 🟠高 | Hive 容器 `restart=no`，宿主机或 Docker 重启后不自动拉起 | 全部团队的执行与 DAG 失败 | `restart: unless-stopped`（待批准）+ 探活提示 | Rex |
| 6 | 🟠高（SRE 评级为中高） | 团队自填 JDBC URL 导致 SSRF 或连到非受控集群 | 内网探测、数据外送 | 只允许 `jdbc:hive2://`；主机端口白名单；仅 ADMIN 可操作；审计 | Rex、Archi |
| 7 | 🟡中 | 平台或 HS2 重启造成任务与 DAG 状态不一致 | 重复执行或孤儿执行 | 先落库再派发；重启对账置 INTERRUPTED，不自动续跑；唯一约束防重复 | Archi、Rex |
| 8 | 🟡中 | DAG 部分失败后盲目重跑造成重复写入 | 数据重复 | 节点 SQL 幂等（优先 INSERT OVERWRITE）；默认只重跑失败节点及下游；取消后提示可能部分写入 | Rex、Archi |
| 9 | 🟡中 | 安全暴露（无 Kerberos/Ranger，误绑 0.0.0.0） | 局域网暴露或越权 | 仅绑定 127.0.0.1；角色 + SQL 解析分类 + 审计；不挂 docker.sock | Archi、Rex |
| 10 | 🟡中 | SQL 解析或语句分类漏拦、误拦（注释、多语句、CTE、临时表、视图、别名、字面量） | 只读用户改数据、跨团队访问，或正常任务被误拒 | 解析器（非正则）fail-closed；漏拦与误拦样例测试；无法解析的语法拒绝执行；视图只按视图名加锁（已知局限） | Tessa、Archi |
| 11 | 🟡中 | 等锁任务饥饿或锁残留（异常、取消、进程被杀）；锁等待超时后自动重试会再等一轮 | 任务长时间等待或互斥失效 | 跨团队轮询、团队内先进先出；等锁超时即失败；锁心跳续期与过期清理；专项用例验证 | Archi、Tessa |
| 12 | 🟡中 | 团队凭据主密钥丢失或泄露 | 全部团队凭据不可用或泄露 | `.env` 不入库；异机备份；key_version 轮换；启动校验，缺失即失败 | Rex、Archi |
| 13 | 🟡中 | 单团队任务淹没队列 | 其他团队饥饿 | 每团队并发与队列配额；跨团队轮询派发；管理员可对单团队暂停或限流 | Rex、Archi |
| 14 | 🟡中 | 现有无前缀库的归属未定 | 误判为跨团队访问，或被写入 | 默认按“公共只读库”处理（待产品确认） | Archi |
| 15 | 🟡中 | 依赖 `host.docker.internal`（Docker Desktop 专有） | Linux / CI 环境不可用 | JDBC URL 可配置；Linux 用共享网络或 host-gateway | Rex |
| 16 | 🟡中 | HS2 日志与指标获取受限（`/jmx` 仅 JVM 指标、日志不在卷、无轮转） | 监控深度不足、磁盘增长 | `/jmx` 采集堆与 GC；外部脚本；可选 compose 改动（待批准） | Rex |
| 17 | 🟡中 | PostgreSQL 单实例故障 | 平台不可用；写任务取不到锁，DAG 停止派发 | 健康检查 + 自动重启 + 每日备份 + 演练；不可用时以明确错误失败 | Rex |
| 18 | 🟡中 | hive-jdbc 池化与 ClassLoader 行为不确定（连接池只有 4 个连接，部分任务用完即关） | 连接异常或泄漏 | 固定使用大小 4 的 HikariCP 池（已取消“每任务建连退化”方案）；监控连接创建速率；集成测试断言无冲突 | Archi、Tessa、Rex |
| 19 | 🟢低 | Windows 路径 / 权限 / CRLF | 本地运行失败 | 附件 UUID 命名；SQL 统一 LF；路径用正斜杠 | Archi、Tessa |
| 20 | 🟢低 | 时区不一致（容器 UTC、宿主 Asia/Shanghai） | 展示错误 | 容器、JVM、PostgreSQL 时区统一 | Tessa、Rex |
| 21 | 🟢低 | PARTIAL_SUCCESS 被当成成功 | 误判数据已就绪 | 单独统计并在界面区分 | Archi、Tessa |
| 22 | 🟢低 | 代码库强制删除误删 | 平台记录丢失 | 默认禁止；仅 ADMIN 可强制；只删平台记录；软删除可恢复 | Archi |

**关键权衡**

- 认证：选普通 Session 加 `IdentityProvider` 抽象，实现最简单，SSO 接入时不改业务代码；代价是容器重建后全员重新登录。
- 并发：选“并发 3 + 写互斥”而不是“严格串行”，只读任务可以减少排队等待；代价是需要锁、配额和更多压测，实测吞吐收益只有约 13%–24%，前置条件不满足时回退到 1。
- 团队隔离：选“库名前缀 + 解析 fail-closed”的逻辑隔离，成本低；代价是不能作为安全边界，强隔离要拆分 HS2。
- 编排：选自研轻量 DAG 而不是 Airflow / Quartz，避免引入重量级组件；代价是需要自己保证状态一致与幂等。
- 锁实现：选 PostgreSQL 普通表而不是 advisory lock，因为 advisory lock 绑定数据库连接，连接归还连接池就失效。
- 运维：不挂 docker.sock，深度监控留到二期。

---

## ❓ 待确认 / 待决策清单（集中汇总）

> 设计口径已由架构师收口，下列为仍须用户、产品或后续实现阶段拍板 / 验证的开放项，集中列在此处，避免散落各处。

### A. 需用户 / 产品决策（阻塞实现或影响方案）

| # | 待决策项 | 当前默认提案 | 决策方 |
|---|---|---|---|
| A1 | Hive 内存四项改动是否批准（`-Xmx2G`、`mem_limit: 3G`、`restart: unless-stopped`、日志轮转）及 Docker Desktop 内存是否上调 7–8 GB | 未批准；未批准前维持并发 1、不改 compose | 用户 |
| A2 | 不带团队前缀的现有库归属 | 公共只读库（所有团队可 SELECT、禁止写） | 产品 |
| A3 | 是否要求团队间强隔离 | 逻辑隔离（库名前缀 + SQL 解析 fail-closed）；强隔离需拆分 HS2，不在本期 | 用户 / 产品 |
| A4 | 注册开放范围与密码规则 | 注册开关默认开，具体规则待定 | 产品 |

### B. 需架构师确认后冻结的契约项

| # | 待确认项 | 当前基线 |
|---|---|---|
| B1 | 包根名、表名、类名命名 | `com.dwm` 等为建议值，冻结前变更成本低 |
| B2 | 错误码命名与响应包络 | `ApiResponse{code,message,data,traceId}` 及错误码名按裁定值与常见实践拟定，需冻结 |
| B3 | `clusterRef` 提取规则 | jdbcUrl 省略端口时是否补 10000，未定；影响锁 key |
| B4 | DAG 深度定义 | 按“最长依赖链节点数”写，需确认 |
| B5 | dwm 三个容器内存上限 | CPU 上限已定（server 1.5 / postgres 0.5 / web 0.25 核），内存上限未定 |

### C. 需进一步验证 / 细化的实现项（不阻塞设计）

| # | 待验证 / 细化项 |
|---|---|
| C1 | 团队库前缀校验的解析器选型（Hive ParseDriver 覆盖率）与至少 30 条误拦 / 漏拦样例 |
| C2 | 累计等锁到顶后剩余等待额度的处理（测试用例 C-85） |
| C3 | 锁过期时长；单团队占满全部槽位的告警呈现方式 |
| C4 | 修改 `allowed-hosts` 是否需要重启；`wait_reason` 是否覆盖代码库 / DAG 上限 |
| C5 | “停用旧密钥版本”的具体操作方式（轮换第 5 步缺接口 / 设置项） |
| C6 | SSO 下已有本地账号的迁移方式 |
| C7 | HikariCP 池大小 4 在应用内稳定性；`Statement.cancel()` / `setQueryTimeout` 是否真正中断本地 MR；取消多语句脚本中途、写任务在写文件阶段被取消；scratch 目录覆盖写隔离 |
| C8 | 30 分钟并发压测闸门（串行对照）；改 compose 后与堆内存上调后的表现 |
| C9 | 分区锁与读锁兼容关系、`INTERRUPTED` 在终态聚合中的位置（测试断言复核） |

---

## ✅ 行动清单（按优先级排序）

| # | 行动 | 负责角色 | 紧急度 | 预期完成 |
|---|---|---|---|---|
| 1 | 确认是否批准 mini-cluster 的 4 处改动（`restart: unless-stopped`、日志轮转、`-Xmx2G`、`mem_limit: 3G`），以及 Docker Desktop 内存是否上调到 7–8 GB；批准后统一重建一次 Hive 容器 | 用户 | P0 | 实现前 |
| 2 | 确认：无前缀库按“公共只读库”处理；是否要求团队间强隔离（需拆分 HS2，不在本期） | 用户 / 产品 | P0 | 实现前 |
| 3 | 并发策略已由架构师定稿（出厂默认 1、单团队 / 单代码库 / 单 DAG 上限均为 3），无需用户再确认；用户只需按本机环境决定是否批准 Hive 内存调整并启用并发 3 | 用户 | P0 | 实现前 |
| 4 | 《v2 设计决策补充（二）》已交付：10 处收尾语义、并发出厂默认值、单团队 / 单代码库 / 单 DAG 上限 3、密钥轮换步骤、DAG 写节点等锁 300 秒 / 累计 600 秒——均已并入本报告 | Archi | P0 | 已完成 |
| 5 | 搭建 dwm 独立 compose 骨架（postgres:16 + server + web），打通团队连接、Flyway v2 schema、健康检查 | 开发 | P0 | 第 1 周 |
| 6 | 实现认证（注册开关、Session、`IdentityProvider`）+ 团队 / 连接 / 代码库 + 执行链路（语句分类、SQL 解析校验、锁、队列、动态降级） | 开发 | P0 | MVP |
| 7 | 实现 DAG 引擎（定义与校验、运行、失败策略、取消、重跑、重启对账、图数据接口） | 开发 | P0 | MVP |
| 8 | 测试专家在架构师答复后固化剩余个别断言；实现初期提供统一的可替换时钟 | Tessa + 开发 | P1 | 开发启动前 |
| 9 | 改 compose 后执行 30 分钟并发压测闸门（含串行对照）；建独立 `hive-it` 容器（10001） | Tessa + 开发 | P1 | 开启并发 3 之前 |
| 10 | 补齐其余最终决策的手册口径；落地文档（用户手册 9 章、运维新增 2 篇、API 分组、术语表）；修正 minicluster `README.md` 与实际的 Tez / MR 不一致 | Docu | P1 | 随迭代 |
| 11 | 备份脚本与恢复演练（PostgreSQL 备份、Hive 卷冷备份、主密钥备份、DDL 快照） | Rex | P1 | 上线前 |
| 12 | SRE 按架构师《补充（二）》更新配置清单与 Runbook 的最终取值 | Rex | P1 | 架构师答复后 |
| 13 | 二期：内网 SSO 实际对接、容器 / 磁盘 / 日志深度监控、附件 / 导出 / 全文检索 | 待评审 | P2 | 二期 |

---

## ⚠️ 待完善 / 已知局限

- **并发 3 只做过小数据量预演**：实测证明当前环境 3 条只读并发可以跑通，但余量不足；30 分钟压测未做，堆内存上调后的表现未验证。出厂默认仍为 1；在压测通过之前，不应把并发长期开到 3。
- **Hive compose 改动待批准**：`-Xmx2G` 与 `mem_limit: 3G` 是开启并发 3 的前提；`restart: unless-stopped` 与日志轮转是可靠性改进。四项都需要重建 Hive 容器一次；Docker Desktop 内存上调后宿主机余量偏紧。用户未批准前不改 compose。
- **架构师裁定已全部收口**：并发出厂默认 1、单团队 / 单代码库 / 单 DAG 上限 3、写等锁 300 秒 / 累计 600 秒、密钥轮换步骤、jdbcUrl 内嵌账号密码返回 400、`DWM_BOOTSTRAP_ADMIN_PASSWORD`、SSO 规则均已定稿并并入本报告；测试断言已同步更新。
- **仍需跟进的实现 / 验证项**：累计等锁到顶后剩余等待额度的处理（C-85）；锁过期时长；单团队占满槽位的告警呈现；改 `allowed-hosts` 是否需重启；`wait_reason` 是否覆盖代码库 / DAG 上限；"停用旧版本"操作；SSO 下已有本地账号迁移；dwm 三容器内存上限。
- **技术待验证**：Hive ParseDriver 做 SQL 解析的覆盖率与误拦样例（至少 30 条）；HikariCP 连接池大小 4 在应用内是否稳定（驱动层已验证）；`Statement.cancel()` 与 `setQueryTimeout` 是否真正中断本地 MR；取消多语句脚本中途的行为；写任务在写文件阶段被取消；3 并发只读在更大压力下是否引起 HS2 编译锁争用；scratch 目录在覆盖写场景下的隔离。
- **团队隔离是逻辑隔离**：防误操作和常规越权，不是安全边界；视图只按视图名加锁，不解析底层表。
- **取消限制**：取消 / 超时只终止平台侧执行，平台不清理 Hive 侧数据；WRITE 任务被取消或超时后界面提示"写入可能不完整，请校验目标表"，需人工核对目标表（原"作业可能仍在运行"提示作废）。
- **可观测性限制**：HS2 `/jmx` 只有 JVM 指标；Hive 日志在容器可写层，重建即丢；容器 stdout 无轮转（需批准改动）。
- **测试环境风险**：Testcontainers 在 Windows 上的稳定性；hive-jdbc 与 Spring Boot 3 的 ClassLoader 与 servlet / SLF4J 双绑定冲突。
- **安全边界**：仅适用于本地单机或小团队内网；无 Kerberos/Ranger，不适合多租户或生产数据。
- **文档一致性**：minicluster `README.md` 仍是早期 Tez 方案稿，与实际 MR 实现不一致。

---

## 📚 数据来源 & 成员产出索引

- **Archi（架构师）**：v2 增量设计（团队体系与代码库、权限矩阵、团队数据隔离、凭据加密、认证与 `IdentityProvider`、并发 3、DAG、API 增量、ADR 修订）与《v2 设计决策补充》（A1–A12、B1–B8）；《补充（二）》已交付（10 处收尾语义、并发出厂默认 1、单团队 / 单代码库 / 单 DAG 上限 3、密钥轮换、写等锁 300 秒 / 累计 600 秒），已并入本报告。
- **Rex（SRE 工程师）**：v1 可运维性评估中的实测基线、备份恢复思路与安全边界（仍然有效）；v2 修订（团队凭据存储与隔离、并发 3 的正式结论与前置条件 P1–P9、容量规划、指标与 Runbook、认证简化的配置影响、DAG 运维）；并发 3 实测报告（结果表、内存与 GC、JDBC 与连接池检查、Hive 配置核实、清理结果）；对照最终决策的运维条目核对（10 项）。
- **Tessa（测试专家）**：v1 测试策略的分层与工具、集成测试方案（仍然有效）；v2 增量（并发与锁、团队隔离与凭据、代码库、DAG、认证抽象的编号用例，覆盖率目标上调，测试风险增补）；收口增量（修改的用例、新增的 9 组用例、删除的用例、待确认项处理结果、新增风险）。
- **Docu（技术文档师）**：v1 文档体系与工具链（仍然有效）；v2 修订（手册 9 章、运维与开发文档新增、API 分组、术语表）与补遗（SSO 文档拆分、凭据上线前确认清单、并发统一措辞、差异清单）；文档口径更新清单（改为确定值的 11 项、新增概念的落点、并发说明的统一措辞、仍需确认的事项）。

**合并裁决说明**

1. 架构师与 SRE 的 8 处口径分歧已由架构师裁定，报告按裁定值书写（见 §3 合并裁决）。
2. v1 中“cron 调度列入二期”的处理作废：按用户决定整体移除，相关表、接口、文档与测试同步删除。
3. SRE 实测的事实（`host.docker.internal` 可达、资源基线、日志与指标缺口、并发 3 预演结果）已并入 §2.10 与 §4，并区分“已验证”与“待验证”。
4. 实测后出现的新问题（并发出厂默认值、单团队上限、DAG 写节点等锁上限、10 个收尾语义）已由架构师在《补充（二）》中全部裁定，主理人按裁定值并入本报告，未代为决定；剩余少量实现 / 验证项见 §5.8 与"待完善"。

---

> 本报告由工程保障团队 AI 协作生成，关键决策请由人类工程负责人复核。
