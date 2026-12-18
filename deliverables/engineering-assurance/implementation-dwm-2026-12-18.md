# dwm 平台实施收口报告（阶段 6–8 续作 + 独立验证）

**日期**：2026-12-18
**工作流**：工作流 2 - 系统设计（实施落地与收口）
**参与成员**：甄宇航（团队主理人 / 工程督导）、backend-dev（后端开发）、frontend-dev（前端开发）、Docu（技术文档师，`dwm/README.md` 更新）
**承接**：会话 `fac7ec84-a3e8-45f1-ae10-895b203ae263` 已完成阶段 1–5（骨架与 Schema、认证与团队、连接与加密、项目与代码库、HQL 执行链路）；本报告覆盖阶段 6（作业 DAG）、阶段 7（集群查询与监控运维）、阶段 8（Vue 3 前端）及最终独立验证。

---

## 📌 TL;DR（执行摘要，3-5 行）

- **整体结论**：dwm 平台 M1–M8 后端与 Vue 3 前端全部落地，阶段 6/7/8 交付完成；主理人独立复跑 `mvn -B test` 为 **130/130 通过、BUILD SUCCESS**，独立复跑 `npm run build` 零错误产出 `dwm/web/dist`（54 个文件、约 1.8 MB）。
- **复核发现并已修复**：阶段 7 交付声称 130/130 通过，但主理人独立重跑时 `MonitorIntegrationTest` 偶发失败（隔离运行 3 次失败 2 次）；根因是测试自建单线程零队列 `ThreadPoolTaskExecutor` 在第二次派发时拒绝异步 mock 任务，已消除竞态，修复后 5 次单测 + 2 次全量 + 主理人 1 次全量全部通过。
- **严重度分布**：🔴严重 0 项 / 🟠高 1 项（已修复：测试竞态）/ 🟡中 6 项 / 🟢低 4 项。
- **阻塞 / 非阻塞**：无阻塞项。平台代码与构建已闭环；仍待真实 PostgreSQL 16 + Docker compose 冒烟、浏览器端到端联调，以及架构师冻结若干契约口径（详见正文）。
- **范围守纪**：未改动工作区根目录的黄金 HQL 测试工程与 Hive minicluster（`pom.xml`、`compose.yaml`、`src/`、`conf/`、`开发文档.md`、`README.md` 时间戳仍为 12-17），未改 Hive compose，未实现 cron 调度。

---

## 🎯 核心结论卡片

| 项目 | 内容 |
|------|------|
| 整体评级 | 🟡 有条件通过（代码与自动化验证通过；真实 PostgreSQL 迁移、Docker compose 运行期冒烟、浏览器 E2E 未执行） |
| 阻塞项数量 | 0 |
| 关键行动项 | 7 条（P0 2 / P1 4 / P2 1） |
| 建议下一步 | 起真实 PostgreSQL 16 执行 Flyway V1–V6 → compose 冒烟（登录→建团队→连接→代码库→执行→DAG→监控）→ Playwright E2E → 架构师冻结契约项 |

---

## 1. 实施进度总览

| 阶段 | 范围 | 状态 | 验证 |
|------|------|------|------|
| 阶段 1 | 平台骨架、配置属性、Flyway V1、compose | 已完成（前序会话） | 通过 |
| 阶段 2 | 认证、用户、团队、权限（M1/M2） | 已完成（前序会话） | 通过 |
| 阶段 3 | 集群连接、凭据加密、密钥轮换（M2） | 已完成（前序会话） | 通过 |
| 阶段 4 | 项目/需求/设计文档与代码库（M3/M4） | 已完成（前序会话） | 通过 |
| 阶段 5 | HQL 执行链路（M5） | 已完成（前序会话） | 通过（97 项基线） |
| 阶段 6 | 作业 DAG（M6） | **本次完成** | 通过 |
| 阶段 7 | 集群数据查询（M7）+ 监控运维（M8） | **本次完成**（含 1 处测试竞态修复） | 通过 |
| 阶段 8 | Vue 3 前端（`dwm/web`） | **本次完成** | 通过（类型检查 + 生产构建） |
| 收口 | README 更新、独立验证、交付报告 | **本次完成** | — |

交付规模：后端主代码 `src/main/java` 175 个 Java 文件（14 个包）、测试 28 个 Java 文件；Flyway 迁移 `V1`、`V2`、`V4`、`V5`、`V6`（沿用前序编号，无 V3）；前端 `dwm/web/src` 54 个源码文件（17 个页面视图、11 个 API 模块、4 个 Pinia store）。

---

## 2. 阶段 6：作业 DAG（M6）交付摘要

- **包结构**：`com.dwm.dag`（27 个 Java 文件）。
- **定义与校验**：节点 ≤ 50、最长依赖链 ≤ 20、重复边/环检测（返回环路径）、脚本与连接必须同团队；保存计算 `topo_seq`；更新采用整图替换 + `version` 递增；有历史运行只允许软删除；`enabled=false` 新建运行返回 409 `DAG_DISABLED`。
- **触发与推进**：单事务写 `dag_run(QUEUED)` + 全部 `dag_run_node(PENDING)` + 冻结 `graph_snapshot`，`afterCommit` 才创建执行任务（先落库再派发）。节点任务复用现有 `execution_task` 队列/锁/解析/结果/取消链路（`source_key = dag:{runId}:{nodeId}`，`attempt` 递增）。
- **失败策略与状态机**：`STOP_ON_FAILURE`（默认，旧值 `STOP` 在 V5 归一）/ `CONTINUE_ON_FAILURE` / `PAUSE_ON_FAILURE`；就绪排序 `(priority ASC, topo_seq ASC, node_id ASC)`；终态聚合优先级 `FAILED > CANCELLED > INTERRUPTED > PARTIAL_SUCCESS > SUCCESS`，`PAUSED` 非终态；`PAUSED` 通过失败节点 retry/skip 自动恢复；整图/单节点取消；重跑 `FAILED_AND_DOWNSTREAM`（默认）/ `FULL` / `MANUAL`，新建运行并 `rerun_of` 指向原运行；重复触发/原运行未结束 409 `DAG_RUN_ACTIVE` 带 `existingRunId`；MANUAL 非法 nodeIds 400 `NOT_DAG_NODE`；SUCCESS 运行仅允许 FULL（否则 400 `RERUN_MODE_NOT_ALLOWED`）；范围外节点 `SKIPPED`（`NOT_IN_RERUN_SCOPE`）。
- **重启对账**：启动时运行中节点任务置 `INTERRUPTED`、下游 `SKIPPED(UPSTREAM_INTERRUPTED)`，不自动续跑；`PAUSED` 保持。
- **接口**：DAG 定义 CRUD、触发、运行列表/详情、`/graph`、`/timeline`、重跑、取消、节点 `retry|skip|cancel`；团队作用域接口统一 `@RequireTeamRole` + `TeamAccessGuard`（非成员 404、角色不足 403）。
- **迁移**：`V5__dag_runtime.sql`（`dag` 默认策略改 `STOP_ON_FAILURE`；`dag_node` 增 `connection_id`、`script_version`；`dag_run` 增 `started_at`/`finished_at`/`rerun_mode` 并重建 CHECK 加入 `PARTIAL_SUCCESS`；`dag_run_node` 增 `topo_seq`/`priority`/`queued_at`、默认改 `PENDING`、对齐状态 CHECK、移除 `node_id` 外键以保证历史运行不随定义变更丢失）。
- **测试**：新增单测 18 项（图校验 5、聚合 3、计划器 5、重跑范围 5）+ 集成 11 项（触发/推进/三策略/取消/重跑/权限/重启对账）。

## 3. 阶段 7：集群数据查询（M7）与监控运维（M8）交付摘要

- **包结构**：`com.dwm.catalog`（9）、`com.dwm.monitor`（17）、`com.dwm.ops`（6），并小幅增补 `common`/`execution`/`connection`/`security`/`config`。
- **M7 集群查询**：库/表/列/分区/DDL 浏览（凭据仅经 `ConnectionCryptoService`/`HiveConnectionTester` 解密，错误摘要经 `SensitiveTextSanitizer` 脱敏），元数据缓存 60 秒（连接 update/delete 事件立即失效）；库名须属于团队前缀 `{teamCode}_`，否则 403 `CROSS_TEAM_ACCESS_DENIED` 并记审计；采样 `SELECT * FROM db.table LIMIT n`（默认 100、上限 `min(500, preview.maxRows)`）经 `ExecutionService.submitInternal` 进入共享执行队列，不直连 HS2；Hive 不可达返回 503 `HIVE_UNAVAILABLE`。
- **M8 监控运维**：
  - 探活：`dwm.scheduler.enabled=true` 时每 30 秒对启用连接探活并写 `probe_log`；Actuator 健康分组 `hive` 单独暴露（只读最新探活记录，不发起网络请求），`readiness` 仍只含 `readinessState,db`，不依赖 Hive。
  - 指标：`dwm_hql_active`、`dwm_hql_active_by_type{type}`、`dwm_hql_queue_depth`、`dwm_hql_retry_total`、`dwm_hive_write_mutex_wait_seconds`、`dwm_lock_expired_total`、`dwm_dag_stuck_seconds`。
  - 统计与告警：按状态/类型/团队/等待原因聚合，跨团队拒绝计数取审计 `CROSS_TEAM_ACCESS_DENIED`；每团队活跃 > 3 告警（按最终裁定）、`DAG_STUCK`、`HEAP_PRESSURE`。
  - HS2 堆压力：通过 HS2 Web UI JMX HTTP（默认由 clusterRef 主机推导 10002，短超时 2s）采样，不可达为 `UNKNOWN` 不阻塞；> 0.75 持续 5 分钟 `WARN`；> 0.90 立即 `CRITICAL`，经 `ReadDispatchGuard` 接入 `DispatchScheduler` 停止派发只读任务（被拦任务保留 `QUEUED`、`wait_reason=HEAP_PRESSURE`，写任务不受影响，恢复后自动解除）。
  - 运维：Runbook 指引查询；危险运维动作（`CLEAN_WAREHOUSE`/`RESTART_HIVE`/`BACKUP_DATABASE`）必须 `confirm=true` + `note`（缺失 400 `OPS_CONFIRM_REQUIRED`），确认后**仅写 WARN 审计 `OPS_ACTION_REQUESTED` 并返回 `executed=false`**，不接 docker.sock、不执行任何命令。
- **迁移**：`V6__monitor_catalog.sql`（新建 `probe_log`；`execution_task.wait_reason` CHECK 增加 `HEAP_PRESSURE`），同步 `test-schema.sql`。
- **配置新增**：`dwm.monitor.*`（`probe-interval-sec=30`、`dag-stuck-sec=900`、`team-active-warn-threshold=3`）、`dwm.monitor.heap.*`（`enabled`、`jmx-port=10002`、`probe-timeout-ms=2000`、`warn-threshold=0.75`、`block-threshold=0.90`、`warn-duration-sec=300`）、`dwm.catalog.*`（`metadata-cache-ttl-sec=60`、`sample-default-limit=100`、`sample-max-limit=500`、`query-timeout-sec=5`）；`SecurityConfig` 放行 `/actuator/health/hive`。
- **新增错误码**：`HIVE_UNAVAILABLE(503)`、`OPS_CONFIRM_REQUIRED(400)`（不在 dev-guide §9.2 表内，待架构师确认）。
- **测试**：新增单测 24 项 + 集成 9 项。
- **交付后修复**：`MetadataQueryService` 去掉 `@Transactional(readOnly=true)`，避免跨团队拒绝写审计后随异常回滚丢失审计（已由集成测试验证）。

## 4. 阶段 8：Vue 3 前端交付摘要

- **目录**：`dwm/web`，Vue 3.5 + Vite 6.4 + TypeScript 5.7（strict）+ Pinia 2.3 + Vue Router 4.6 + Element Plus 2.14；用 **npm** 构建（本机无 pnpm，registry 为 npmmirror），`npm run build = vue-tsc --noEmit && vite build`。
- **API 与安全对接**：`API_BASE=/api/v1`；统一解包 `{code,message,data,traceId}`（成功 `code="OK"`）；HttpOnly Session Cookie + `credentials:'include'`；CSRF 按后端真实实现走 `GET /auth/csrf` 取 `{headerName,token}` 并注入写请求头，登录/登出后清空缓存，403 时刷新令牌仅重试一次；401 清状态并跳 `/login`。
- **路由与页面**（17 个视图）：`/login`、`/change-password`（`mustChangePassword` 强制拦截）、`/teams`、`/team`（成员/角色/暂停）、`/connections`（CRUD+测试，密码只写不回显）、`/projects`、`/projects/:id`（需求、设计文档版本/回滚/预览、代码库面板）、`/repositories`（软删/强制删/恢复/复制）、`/repositories/:id`（脚本版本/diff/回滚、元数据、样例、DAG 列表）、`/sql`（HQL 编辑器、执行提交、写操作确认与幂等提示）、`/executions`（历史+QueueBoard）、`/executions/:id`（结果表、截断标记、取消、写任务提示）、`/dags`、`/dag-runs`、`/dag-runs/:id`（DagGraph 拓扑图、DagTimeline 时间线、重跑/取消/节点 retry|skip|cancel）、`/catalog`（库表列分区 DDL + 采样）、`/monitor`（概览、探活、Runbook、运维动作二次确认申请）。
- **约定核对**：`src/` 与 `dist/` 无 `cron/调度周期/定时触发/仍在运行` 字样；`写入可能不完整，请校验目标表` 出现在执行与 DAG 取消/超时提示中；`PARTIAL_SUCCESS` 独立配色与警示横幅；危险动作二次确认；无外部 CDN/远程字体。
- **构建产物**：主理人独立执行 `npm run build` 成功（`vue-tsc --noEmit && vite build`，约 20s 增量构建），`dist/` 含 `index.html` + `assets/` 共 54 个文件、约 1.8 MB；与 `dwm/nginx.conf` 的 `try_files` 及 `docker-compose.yaml` 挂载 `./web/dist:/usr/share/nginx/html:ro` 一致。

---

## 5. 独立验证结果（主理人亲自执行）

| 验证项 | 命令 / 方法 | 结果 |
|--------|------------|------|
| 后端全量测试（复核阶段 7 交付） | `cd dwm && mvn -B test` | ❌ 曾失败：`MonitorIntegrationTest...:427 expected: 1 but was: 0`（130 中 1 失败） |
| 目标用例稳定性复现 | `mvn -B -Dtest=MonitorIntegrationTest#heapPressure... test` × 3 | 2 次失败、1 次通过（确认竞态） |
| 修复后目标用例稳定性（成员） | 同上 × 5 | 5/5 通过 |
| 修复后全量测试（成员） | `mvn -B test` × 2 | 2 次均 `Tests run: 130, Failures: 0, Errors: 0, Skipped: 0` / `BUILD SUCCESS` |
| **修复后全量测试（主理人独立复跑）** | `cd dwm && mvn -B test` | ✅ `Tests run: 130, Failures: 0, Errors: 0, Skipped: 0`、`BUILD SUCCESS`、1:54 min |
| **前端生产构建（主理人独立复跑）** | `cd dwm/web && npm run build` | ✅ `vue-tsc --noEmit && vite build` 零错误；`dist/` 54 个资源、1.8M |
| 前端禁用词扫描 | `grep -rniE "cron|调度周期|定时触发|仍在运行|周期调度" web/src web/index.html` | ✅ 0 命中；`写入可能不完整` 文案存在 |
| 根目录受保护资产 | 时间戳核对（`pom.xml`、`compose.yaml`、`README.md`、`开发文档.md`、`conf/*`、`src/test/...GoldenHqlTest.java`） | ✅ 仍为 2026-12-17，未被改动 |
| 迁移文件 | `ls dwm/src/main/resources/db/migration` | `V1`、`V2`、`V4`、`V5`、`V6`，既有迁移未被改（mtime 与阶段一致） |
| cron 禁用检查 | 主代码检索 `cron`/`schedule`（排除调度器类名等） | 仅 `DagRunService.scheduleAdvanceAfterCommit`（事务提交后触发推进，非定时调度），无 cron 表/接口/字段 |

---

## 6. 缺陷与修复记录

| # | 严重度 | 问题 | 根因 | 修复 | 状态 |
|---|--------|------|------|------|------|
| 1 | 🟠高 | `MonitorIntegrationTest.heapPressureWarnsAfterFiveMinutesAndBlocksOnlyReadDispatchUntilRecovered` 偶发失败（`expected: 1 but was: 0`），此前“130/130 通过”不可复现 | 测试 `newExecutor()` 自建 `ThreadPoolTaskExecutor`（core=max=1、queueCapacity=0、AbortPolicy）；`DispatchScheduler.dispatchOnce()` 将 `() -> worker.run(taskId)` 交给该池，第二次派发时若上一 mock 调用尚未返回即触发 `RejectedExecutionException`，调度器捕获后回滚状态并 `dispatched--`，返回 0 | `MonitorIntegrationTest.newExecutor()` 改为 `SyncTaskExecutor`（同步执行空 mock，消除线程竞态）；`ExecutionDispatchIntegrationTest` 队列容量 0→16，`awaitStatus` 额外等待锁记录释放，`roundRobin...` 补充等待终态；未改生产代码、未削弱断言、未加 sleep | ✅ 已修复并复验 |
| 2 | 🟡中 | 阶段 7 交付报告称 130/130，但主理人独立复跑不稳定 | 成员仅跑了单次全量，未做稳定性复验 | 已要求并完成 5 次单测 + 2 次全量 + 主理人 1 次全量的复验；后续阶段验收要求重复运行 | ✅ 已闭环 |
| 3 | 🟢低 | 阶段 7 自查修复：`MetadataQueryService` 跨团队拒绝写审计后因 `@Transactional(readOnly=true)` 回滚丢失 | 审计写入与异常在同一只读事务 | 移除该事务注解，集成测试验证审计持久化 | ✅ 已闭环 |

---

## 7. 契约偏差与待确认清单

| # | 类型 | 事项 | 现状 | 建议 |
|---|------|------|------|------|
| 1 | 契约待冻结 | 新增错误码 `HIVE_UNAVAILABLE(503)`、`OPS_CONFIRM_REQUIRED(400)` 不在 dev-guide §9.2 表内 | 已实现并在测试中断言 | 架构师确认后回写 dev-guide §9.2 与 OpenAPI |
| 2 | 语义待确认 | MANUAL 重跑范围按“选中节点 + 其传递下游”计算（而非仅选中节点） | 已实现 | 架构师确认；若需精确执行选中节点则调整 `DagRerunScope` |
| 3 | 语义待确认 | `FAILED_AND_DOWNSTREAM` 种子含 FAILED/INTERRUPTED/CANCELLED（TIMEOUT 归一为 FAILED）；取消含既有 FAILED 的运行聚合为 FAILED；节点 retry/skip 仅限 PAUSE_ON_FAILURE 活跃运行的 FAILED/INTERRUPTED 节点 | 已实现 | 架构师确认聚合边界用例 |
| 4 | 实现受限 | `dag.max_parallel` 仅存储/返回，实际 DAG 并行由 `dwm.execution.per-dag-parallel` 在 `DispatchScheduler` 控制；`dag.timeout_sec` 未实现整图超时 | 已记录 | 二期或架构师确认是否纳入 MVP |
| 5 | 后端能力缺口 | 无团队级执行策略编辑接口；无按用户名搜索用户接口；脚本无删除接口；代码库列表不支持 includeDeleted；设计文档无版本列表/更新/删除接口 | 前端已降级处理并提示 | 后续迭代补齐或确认不在本期 |
| 6 | 说明性差异 | 前端使用 npm 而非 dev-guide 的 pnpm；成功包络 `code` 为字符串 `"OK"`；CSRF 走 `GET /auth/csrf` 的 session 令牌而非 XSRF-TOKEN Cookie | 与后端真实实现一致 | 更新 dev-guide §10/§11 以对齐实现 |
| 7 | 占位能力 | 表元数据/样例 `refresh` 为占位（返回 `supported=false`），后端无对应刷新逻辑 | 前端展示后端 message，不伪装成功 | 确认是否后续接 Hive 元数据刷新 |

---

## 8. 风险与权衡

| # | 严重度 | 风险 | 影响 | 缓解 / 建议 |
|---|--------|------|------|------------|
| 1 | 🟡中 | Flyway V1–V6 仅在 H2（PostgreSQL 模式）测试 schema 同步验证，未在真实 PostgreSQL 16 执行 | 约束名/DDL 方言差异可能导致启动迁移失败 | P0：起 compose 或本机 PG16 执行一次 `flyway migrate` 并验证 `probe_log`、CHECK 约束、部分唯一索引 |
| 2 | 🟡中 | 未做浏览器 E2E 联调（前端仅类型检查 + 构建 + 静态扫描） | 真实交互缺陷（CSRF、路由、权限渲染、轮询）可能未暴露 | P0：按 dev-guide §11 用 Playwright 跑“注册登录→团队切换→建连接→建代码库→DAG→重跑”主链路 |
| 3 | 🟡中 | 生产 `executionTaskExecutor` 仍为 `core=max=maxConcurrent、queueCapacity=0、AbortPolicy`；worker 写终态后极短窗口内可能拒绝下一次派发 | 任务被回滚为 QUEUED 等下一 tick，自愈但延迟 1s | 可接受；如压测发现频繁拒绝可改有界队列，需回归 |
| 4 | 🟡中 | H2 测试库无 `uq_dag_run_active_one` 部分唯一索引（PG 才有），并发双击的数据库兜底未在真实 PG 压测 | 并发触发依赖唯一索引冲突转 409 的路径未在 PG 实测 | 随 P0 冒烟补一条真实 PG 并发触发用例 |
| 5 | 🟡中 | Hive compose 四项改进未获批，并发维持出厂 1 | 并发 3 能力未做 30 分钟压测 | 维持并发 1，管理员显式调整前不启用；需用户批准后按 dev-guide §14.2 执行 |
| 6 | 🟢低 | HS2 堆压力依赖 HS2 Web UI JMX HTTP（10002）；未在真实 HS2 上验证采样字段 | 探针可能恒为 UNKNOWN（不阻塞派发但失去保护） | 冒烟时核对 `/jmx?qry=...` 返回结构与 `HttpHs2HeapProbe` 解析；失败时按 UNKNOWN 降级已有测试兜底 |
| 7 | 🟢低 | Element Plus 全量引入（vendor-element 949 kB / gzip 306 kB） | 首屏体积偏大 | 可接受；后续按需引入 |

---

## ✅ 行动清单（按优先级排序）

| # | 行动 | 负责角色 | 紧急度 | 预期完成 |
|---|------|---------|--------|---------|
| 1 | 起真实 PostgreSQL 16（compose 或本机）执行 Flyway V1–V6 迁移冒烟，核对约束、索引（含 `uq_dag_run_active_one`）与 `probe_log`；`docker compose up -d --build` 验证 dwm-server/dwm-web 可达 | SRE（Rex）/ backend-dev | P0 | 下次部署前 |
| 2 | Playwright E2E 主链路：登录/改密 → 团队切换 → 建连接/测试 → 项目/代码库 → 脚本执行（READ 与 WRITE 取消提示）→ DAG 触发/暂停恢复/重跑 → catalog 浏览/采样 → monitor/运维申请审计 | testing-expert（Tessa）/ frontend-dev | P0 | 下一次迭代 |
| 3 | 架构师冻结契约：确认 `HIVE_UNAVAILABLE(503)`、`OPS_CONFIRM_REQUIRED(400)`、MANUAL 重跑范围、取消/失败聚合边界、`dag.max_parallel`/`timeout_sec` 口径，并回写 dev-guide §9/§14.1 | architect（Archi） | P1 | 1 周内 |
| 4 | 在真实 HS2（127.0.0.1:10002 JMX）验证 `HttpHs2HeapProbe` 字段解析；若协议不符修复解析并用现有状态机测试回归 | backend-dev / SRE | P1 | 1 周内 |
| 5 | 补齐契约偏差项：团队级执行策略接口、用户搜索（至少 OWNER 可用）、脚本删除、代码库 `includeDeleted`、表元数据/样例刷新真实实现（或确认二期） | backend-dev + architect | P1 | 下个迭代 |
| 6 | 针对真实 PG 补一条“并发双击触发 DAG → 409 `DAG_RUN_ACTIVE` 且仅 1 个运行”的集成测试，并评估生产 `executionTaskExecutor` 是否需要界队列 | testing-expert / backend-dev | P1 | 下次回归 |
| 7 | 构建部署优化：Element Plus 按需引入、`web/dist` 产物纳入 CI 构建、导出 OpenAPI 并 lint（不得含 cron/schedule） | frontend-dev / SRE | P2 | 发布前 |

---

## ⚠️ 待完善 / 已知局限

- **未在真实 PostgreSQL 跑 Flyway V1–V6**：本地测试用 H2 + `test-schema.sql`，Flyway 在测试 profile 禁用；V5 假定默认约束名并用 `DROP CONSTRAINT IF EXISTS` 防御，需真实 PG 冒烟确认。
- **未做浏览器 E2E**：前端仅完成 `vue-tsc --noEmit`、`vite build` 与静态关键词扫描，未在浏览器中与后端联调。
- **无独立代码审查报告**：本次由主理人做独立构建/测试/静态核对与验收，未启动 code-reviewer 全量审查流程。
- **既有范围局限**（继承 dev-guide §14.3）：团队隔离是逻辑隔离（库名前缀 + 解析 fail-closed），非安全边界；HS2 `doAs=false`；视图只按视图名加锁；单实例无 HA；节点间无事务，SQL 需幂等；写任务取消/超时后平台不清理 Hive 侧数据；SSO 仅扩展点；无 CSV 导出/附件/全文检索/深度监控；节点仅支持 HQL。
- **已知实现取舍**：`dag.max_parallel`/`dag.timeout_sec` 未真正生效（并行由 `dwm.execution.per-dag-parallel` 控制）；元数据/样例 refresh 为占位；生产执行线程池 `queueCapacity=0` 的拒绝回滚属自愈设计但可能造成 1s 延迟；前端用 npm 代替 pnpm。
- **Hive compose 四项建议改动（Xmx2G、mem_limit 3G、restart、日志轮转）及 Docker Desktop 内存调整仍未获用户批准**，未实施；未批准前并发维持出厂 1。

---

## 📚 数据来源 & 成员产出索引

| 成员 / 来源 | 产出 |
|-------------|------|
| backend-dev（后端开发） | 阶段 6：`com.dwm.dag` 27 文件、`V5__dag_runtime.sql`、单测 18 + 集成 11；阶段 7：`catalog`(9)/`monitor`(17)/`ops`(6) + 修改 execution/connection/security/common/config、`V6__monitor_catalog.sql`、单测 24 + 集成 9；竞态修复：`MonitorIntegrationTest`、`ExecutionDispatchIntegrationTest` |
| frontend-dev（前端开发） | `dwm/web/` 全部源码（54 文件、17 视图、11 API 模块、4 store、`http.ts` CSRF/包络封装、DagGraph/DagTimeline/QueueBoard/SqlEditor/ResultTable 等组件）、`dist/` 构建产物 |
| Docu（技术文档师） | 更新 `dwm/README.md` 至阶段 1–8 完成状态（模块、API、配置、构建运行、已知局限） |
| 主理人 甄宇航 | 进度核对（历史会话 `fac7ec84` 计划与任务板）、阶段 6/7/8 任务下发、独立复跑后端 130 项测试与前端构建、受保护资产与禁用词核对、竞态缺陷定位与复验、本报告汇编 |
| 前序会话已完成基线 | 阶段 1–5 代码与测试（97 项）；`deliverables/engineering-assurance/system-design-dwm-2026-12-18.md`、`dev-guide-dwm-2026-12-18.md` |

---

> 本报告由工程保障团队 AI 协作生成，关键决策请由人类工程负责人复核。
