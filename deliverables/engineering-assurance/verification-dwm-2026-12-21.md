# dwm 真实环境验证与部署前检查报告（Go/No-Go）

**日期**：2026-12-21
**工作流**：工作流 4 - 部署前检查
**参与成员**：甄宇航（主理人 / 工程督导）、Rex（SRE 工程师，`sre-engineer`）、backend-dev（后端开发/集成验证）、Tessa（测试专家，`testing-expert`）
**验证对象**：`g:\opencode\mini-cluster`（Hive 3.1.3 minicluster + `dwm/` 平台：Spring Boot 3.2.5 后端、Vue 3 前端 `web/dist`、PostgreSQL 16、Nginx）
**承接**：`implementation-dwm-2026-12-18.md` 中列为 P0/P1 的真实环境验证项，以及用户批准的 Hive compose §14.2 四项改进

---

## 📌 TL;DR（执行摘要，3-5 行）

- **整体结论**：真实环境验证全部执行完毕——真实 PostgreSQL 16 上 Flyway `V1/V2/V4/V5/V6` 全部成功；dwm 三容器栈 compose 冒烟通过；真实 Hive 3.1.3 上的执行/DAG/catalog/探活/HS2 堆探针/运维留痕验证通过；Playwright 浏览器 E2E **15/15 通过且连续两轮无 flake**；用户批准的 Hive compose 四项改进已落地并验证（数据零丢失）。
- **验证发现并修复 6 个真实路径缺陷**：其中 2 个为 🔴严重（真实 PG 上 JSONB 写入失败导致改密等事务回滚；Java 17 下驱动加载器 `parent=null` 导致 Hive 驱动/连接不可用），3 个为 🟠高（驱动路径被 `.env` 覆盖、只读事务内写审计失败、拒绝类审计随事务回滚丢失），1 个为 🟡中（DAG 快速节点 `startedAt` 缺失）；修复后均复验通过。
- **严重度分布**：🔴严重 2 项（已修复）/ 🟠高 3 项（已修复）/ 🟡中 1 项（已修复）+ 1 项环境项（宿主机 Docker Desktop 内存未改）/ 🟢低 6 项（E2E 发现 3 项 + 文档/构建/可观测性 3 项）。
- **阻塞 / 非阻塞**：无阻塞项。**决策：🟢 Go**（限本地 minicluster 场景、执行并发保持出厂默认 1）；开启并发 2/3 需先扩容 Docker Desktop 内存并完成 30 分钟压测。
- **独立复核**：主理人独立重跑 `mvn -B test` 得 **130/130 通过、BUILD SUCCESS**；独立核对 `results.json`（expected=15/unexpected=0/flaky=0）、真实 PG `flyway_schema_history` 与约束索引、容器健康端点均一致。

---

## 🎯 核心结论卡片

| 项目 | 内容 |
|------|------|
| 整体评级 | 🟢 通过（本地 minicluster 部署就绪，并发保持 1；3 项 Low 级文案/错误码与 2 项可观测性问题为后续改进） |
| 阻塞项数量 | 0 |
| 关键行动项 | 8 条（P1 3 / P2 4 / P3 1） |
| 建议下一步 | 修复 3 项 Low 级问题 → Docker Desktop 内存调至 7–8 GB 并做 30 分钟并发压测 → 再决定是否将 `DWM_EXECUTION_MAX_CONCURRENT` 调为 2/3 |

---

## 1. 检查清单逐项打勾

| # | 检查项 | 结果 | 关键证据 |
|---|--------|------|---------|
| 1 | Hive compose ① `SERVICE_OPTS: "-Xmx2G"` | ✅ | 进程参数 `-Xmx1G -Xmx2G`（后者生效）；JMX `HeapMemoryUsage.max` 由 `1043333120`（0.97 GiB）升至 `1908932608`（1.78 GiB，JDK8 ParallelGC 预留后正常值） |
| 2 | Hive compose ② `mem_limit: 3G` | ✅ | `docker inspect` `HostConfig.Memory=3221225472`；`docker stats` 显示 `832.5MiB / 3GiB` |
| 3 | Hive compose ③ `restart: unless-stopped` | ✅ | `HostConfig.RestartPolicy.Name=unless-stopped` |
| 4 | Hive compose ④ 日志轮转 `10m × 5` | ✅ | `LogConfig=json-file`，`max-size=10m`、`max-file=5` |
| 5 | Hive 容器重建与数据保留 | ✅ | `docker compose up -d` 重建（约 12s，~52s 后 healthy）；命名卷 `mini-cluster_hive-data` 未动；`show databases`=default，`default` 库 5 张表、`actual_result`/`smoke_dst` 行数与改动前一致；无 `NUCLEUS_ASCII already exists` 报错 |
| 6 | 宿主机 Docker Desktop 内存 7–8 GB | ⚠️ 未执行 | 需人工在 Docker Desktop → Settings → Resources 调整；当前 VM `NCPU=4 / Mem=6118023168`（约 5.7 GiB） |
| 7 | dwm compose 栈启动（postgres/server/web） | ✅ | `dwm-postgres` healthy、`dwm-server` Up（127.0.0.1:8081）、`dwm-web` Up（127.0.0.1:8080）；`http://127.0.0.1:8080/` 200（index.html 675B） |
| 8 | 容器资源限制 | ✅ | CPU 限制 `docker inspect` NanoCpus = 1.5 / 0.5 / 0.25；未配置 memory limit 与 restart（符合当前 compose 现状） |
| 9 | 真实 PostgreSQL 16 Flyway V1/V2/V4/V5/V6 | ✅ | 日志 V1 init(5851ms)/V2(6ms)/V4(336ms)/V5(19ms)/V6(327ms) 全 success；`flyway_schema_history` 6 行（schema creation + 1,2,4,5,6）success 全 t；重启后 "Schema up to date" |
| 10 | 真实 PG 结构核对 | ✅ | 27 张表含 `probe_log`、`execution_lock_gate`、`flyway_schema_history`；`dag_run_status_check` 含 `PARTIAL_SUCCESS`；`execution_task_wait_reason_check` 含 `HEAP_PRESSURE`；`uq_dag_run_active_one`（部分唯一）、`uq_execution_lock_key_holder`、`uq_execution_task_source_attempt` 均存在（主理人 SQL 复核一致） |
| 11 | Actuator 分组 | ✅ | readiness=`{"status":"UP"}`（仅 `db,readinessState`，不含 hive）；liveness UP；`/actuator/health/hive` UP（组件 `hive` UP，`enabledConnections=1, up=1, down=0, unprobed=0`） |
| 12 | 认证链路（CSRF/首次强制改密） | ✅ | 未登录 `GET /teams` 401；admin 首次登录 `mustChangePassword=true` → `POST /auth/password` → 重新登录 `false`；真实 CSRF `GET /auth/csrf` → `headerName: token` |
| 13 | 团队/连接/项目/代码库/脚本 | ✅ | 建团队 `smoke`(id=1)、连接 `hive-it`(id=1) 且列表不回显密码、`POST .../test` 200 true (0.50s)；项目/代码库/脚本及版本保存成功 |
| 14 | 真实 Hive READ 执行 | ✅ | `SELECT 1` → task SUCCESS，结果 `columns=["_c0"]`、`rows=[{"_c0":1}]` |
| 15 | 真实 Hive WRITE 执行（MR 本地模式） | ✅ | `CREATE DATABASE smoke_tst_smoke`、`CREATE TABLE ...it_smoke`、`INSERT OVERWRITE ... SELECT 1,'a'`（12.1s）、`SELECT *` 返回 1 行；结束后 `execution_lock` 0 行（gate 闩锁行保留属设计） |
| 16 | 跨团队库前缀 fail-closed | ✅ | `SELECT * FROM otherteam_x.t` 403 `CROSS_TEAM_ACCESS_DENIED`；审计 WARN 已落库；catalog 访问 `default` 库同样 403 并记审计 |
| 17 | DAG 主链路 | ✅ | 创建 `it_smoke_dag`(id=1，2 节点+边)，触发 run 2/3：201 → 立即重复触发 409 `DAG_RUN_ACTIVE(existingRunId=…)` → 约 3.4s SUCCESS；graph/timeline 节点、边、`startedAt/finishedAt/taskId` 齐备 |
| 18 | Catalog（元数据+采样） | ✅ | databases 仅返回本团队前缀库 `smoke_tst_smoke`；tables=`it_smoke`；columns=`id int,name string`；ddl 完整 `CREATE TABLE`；采样走共享队列 task SUCCESS 返回 1 行；缓存命中 0.086–0.269s（首次冷启动 9.1s/0.78s） |
| 19 | 真实 HS2 堆探针 | ✅ | overview `heapPressure`：host `host.docker.internal`、`level=NORMAL`、`ratio=0.3266`、`heapUsed=623477608`、`heapMax=1908932608`，与同一时刻真实 JMX 完全一致；复验 used/max 误差 0；E2E 期间页面显示真实 13.5%–20.8% |
| 20 | 探活 | ✅ | `probe_log` 最近 12 条全 UP（延迟 153–5449ms，Hive 忙时偏高）；探活接口返回 `hive-it UP`、`errorSummary=null`；历史 9 条 DOWN 均为修复前启动阶段 |
| 21 | Prometheus 指标 | ✅ | `/actuator/prometheus`（需 `Accept: text/plain`）含 `dwm_hql_active`、`dwm_hql_queue_depth`、`dwm_hql_retry_total`、`dwm_hive_write_mutex_wait_seconds_{count,sum,max}`、`dwm_lock_expired_total`、`dwm_dag_stuck_seconds` |
| 22 | 运维指引与动作留痕 | ✅ | runbooks 6 条（`commandsDisplayOnly=true`）；缺 confirm → 400 `OPS_CONFIRM_REQUIRED`；带 confirm+note → 200 `executed=false`；PG `audit_log` 出现 `OPS_ACTION_REQUESTED/WARN` |
| 23 | 浏览器 E2E | ✅ | Playwright `web/e2e/`：15/15 PASS，连续两轮无 flake（2.7m / 4.1m），40 张截图，详见 §5 |
| 24 | 后端自动化测试（主理人独立复跑） | ✅ | `cd dwm && mvn -B test` → `Tests run: 130, Failures: 0, Errors: 0, Skipped: 0`、`BUILD SUCCESS`（1:46） |

---

## 2. 真实环境验证详情

### 2.1 Hive compose 四项改进（用户已批准，`compose.yaml`）

- 改动：`SERVICE_OPTS: "-Xmx2G"`、`mem_limit: 3G`、`restart: unless-stopped`、`logging(json-file, max-size 10m, max-file 5)`；其余配置（image/entrypoint/ports/volumes/healthcheck 等）原样保留。
- 重建：`docker compose up -d`，`StartedAt` 更新为新时间，~52s 后 healthy。
- 验证：见 §1 #1–#5。主理人复核 `docker compose config` 与 `docker inspect` 输出一致。
- 说明：第 5 项“Docker Desktop 内存 7–8 GB”不是 compose 配置项，未尝试修改 Docker Desktop 设置/注册表；需用户手动调整。

### 2.2 dwm 容器栈与构建说明

- `docker compose ps`：`dwm-postgres` healthy、`dwm-server` Up（8081）、`dwm-web` Up（8080）。
- **构建偏离（如实记录）**：首次 `docker compose up -d --build` 在容器内 Maven `dependency:go-offline` 卡 6m44s 未完成（容器内 Maven Central ~70KB/s）；改为宿主机 `mvn -B -DskipTests package`（22s，aliyun 镜像）+ 在 `dwm/target/docker-ctx/` 用临时 Dockerfile 基于预构建 jar 构建 `dwm-server:local`（约 60s），未修改仓库内 `Dockerfile`/`.dockerignore`；基础镜像 `eclipse-temurin:17-jre-alpine` 经 `docker.m.daocloud.io` 拉取后 tag、`nginx:alpine` 由本地 `nginx:1.27-alpine` tag 别名。标准 `docker compose up -d --build` 需容器构建网络可达 Maven 仓库。
- 本地 `.env`（含随机主密钥/DB 口令、admin 初始密码）由主理人生成，已被 `.gitignore` 忽略，未入库；admin 首次登录后已改密（凭据仅在本地，不写入仓库/报告）。

### 2.3 真实 PostgreSQL 16 与 Flyway

- 迁移历史：`installed_rank 0(schema creation),1:1:true,2:2:true,3:4:true,4:5:true,5:6:true`。
- Flyway 9.22.3 对 PostgreSQL 16.16 仅输出“支持到 15”的 WARN，无错误；重启后输出 `Schema up to date. No migration necessary.`。
- 结构核对：27 张表；`probe_log`、`execution_lock_gate`、`hql_script_version`、`dag_edge` 均存在；V5/V6 的关键 CHECK 与部分唯一索引全部生效；未修改/新增任何迁移脚本。

### 2.4 真实 Hive 集成（证据摘录）

| 环节 | 请求/对象 | 结果 |
|------|-----------|------|
| 连接测试 | `POST /teams/1/connections/1/test` | 200，200ms 级真实 HS2 JDBC 连通（首次 0.50s） |
| READ | `SELECT 1`（task 2/3） | SUCCESS；`columns=["_c0"]`、`rows=[{"_c0":1}]` |
| WRITE | 建库 `smoke_tst_smoke` → `it_smoke(id INT, name STRING)` → `INSERT OVERWRITE ... SELECT 1,'a'` | SUCCESS（MR 本地 12.1s）；`SELECT *` 返回 `it_smoke.id=1, it_smoke.name=a` |
| 跨团队拦截 | `SELECT * FROM otherteam_x.t` / catalog `default` | 403 `CROSS_TEAM_ACCESS_DENIED`，审计 WARN 落库；overview `crossTeamAccessDenied` 计数增长 |
| DAG | `it_smoke_dag` run 2/3（node1 SELECT 1 → node2 SELECT it_smoke） | 约 3.4s SUCCESS；重复触发 409；graph/timeline 字段完整 |
| Catalog | databases/tables/columns/partitions/ddl/sample(limit=10) | 仅本团队前缀库；采样 task SUCCESS 1 行；缓存命中 <0.3s |
| 堆探针 | overview `heapPressure` vs 真实 JMX | `used=623477608 / max=1908932608 / ratio=0.3266` 完全一致；复验误差 0；无需修改解析代码 |
| 监控/运维 | probes / overview / runbooks / ops actions / audit_log | 探活 UP；runbooks 6 条；缺 confirm 400；带 confirm 写 `OPS_ACTION_REQUESTED` WARN、`executed=false` |
| 指标 | `/actuator/prometheus` | 7 个约定指标名均存在（`Accept: text/plain`） |

---

## 3. 缺陷与修复记录

### 3.1 真实环境暴露并已修复（6 项）

| # | 严重度 | 缺陷 | 根因 | 修复 | 状态 |
|---|--------|------|------|------|------|
| 1 | 🔴严重 | 真实 PG 上 JSONB 列写入失败：`column "detail" is of type jsonb but expression is of type character varying`；`@Transactional` 的改密（`audit_log` 写入失败）整体回滚，接口返回 200 但密码未变、`must_change_password` 仍为 true；`lock_keys`、`graph_snapshot` 等同样风险 | MyBatis 以 String 绑定 JSONB 列，JDBC URL 无 `stringtype=unspecified` | `dwm/src/main/resources/application.yml`、`application-local.yml`、`dwm/docker-compose.yaml` 的 JDBC URL 追加 `?stringtype=unspecified` | ✅ 已修复并复验改密/审计成功 |
| 2 | 🔴严重 | Java 17 下 Hive 驱动/解析器加载失败：`NoClassDefFoundError: java/sql/Driver`、`ClassNotFoundException: java.sql.Driver`；连接测试 500、探活 ERROR（H2 单测因 mock 未暴露） | `HiveDriverLoader`、`HiveParseDriverValidator` 使用 `new URLClassLoader(urls, null)`，Java 9+ 模块化后 parent=null 看不到 `java.sql` 模块 | 父加载器改为 `ClassLoader.getPlatformClassLoader()`（仍隔离应用 classpath） | ✅ 已修复；连接测试 200 true，探活 UP |
| 3 | 🟠高 | 容器内 Hive 驱动路径被 `.env` 覆盖：`Hive JDBC driver jar not found: target/hive-driver/...`，探活全 DOWN | `env_file: .env` 中宿主机路径 `DWM_HIVE_DRIVER_JAR_PATH` 覆盖 Dockerfile ENV | `dwm/docker-compose.yaml` 的 `dwm-server.environment` 显式设置 `DWM_HIVE_DRIVER_JAR_PATH: /app/hive-driver/hive-jdbc-3.1.3-standalone.jar` | ✅ 已修复 |
| 4 | 🟠高 | 只读事务内写审计在 PG 报错 `cannot execute INSERT in a read-only transaction`，`CONNECTION_DECRYPT_USED`/`CONNECTION_TESTED` 审计丢失 | `ClusterConnectionService.test`、`RepoSampleService.refresh`、`RepoTableMetaService.refresh` 处于只读事务 | 三处补 `@Transactional`（可写） | ✅ 已修复 |
| 5 | 🟠高 | 拒绝类审计随业务事务回滚丢失：跨团队 SQL 403 后 `audit_log` 无记录，overview `crossTeamAccessDenied` 恒 0 | 审计写入与业务异常处于同一事务 | `AuditService` 新增 `recordIndependent`（`TransactionTemplate` `REQUIRES_NEW`），仅用于拒绝路径（`CROSS_TEAM_ACCESS_DENIED`、`DDL_CONFIRM_REQUIRED`、`DANGEROUS_DDL_DENIED`） | ✅ 已修复；审计与计数恢复。注：曾尝试全部审计 `REQUIRES_NEW`，在 pool=4 下 DAG afterCommit 与 1s tick 并发导致连接饥饿（node1 FAILED），已回退为仅拒绝路径 |
| 6 | 🟡中 | DAG 快速节点在两次 tick 之间完成后 `dag_run_node.started_at=NULL`，graph/timeline 的 `startedAt` 为空 | `DagRunCoordinator.syncTasks` 终态同步未回填开始时间 | 终态分支在 `node.startedAt` 为空时回填 `task.startedAt` | ✅ 已修复；run 3 两节点时间字段齐全 |

修复后回归：`mvn -B test` 130/130 通过（成员在最终代码上执行一次，主理人再独立复跑一次均通过）；重建镜像并重启 `dwm-server` 后完成上述全部真实环境复验。未修改任何已应用 Flyway 迁移，未新增 V7。

### 3.2 浏览器 E2E 发现（未修复，均 Low）

| # | 严重度 | 问题 | 证据 | 建议 |
|---|--------|------|------|------|
| 1 | 🟢低 | 登录失败提示拼接重复：「用户名或密码错误（用户名或密码错误。）」 | `web/e2e/artifacts/screenshots/01-login-wrong-password.png` | `web/src/utils/http.ts` 的 `describeError` 在 message 已含 hint 语义时不再追加 |
| 2 | 🟢低 | 运维申请成功提示重复：「已记录审计，需人工执行（已记录审计，需人工执行）」 | `08-ops-audit-result.png` | `MonitorView.vue` 仅在 message 不含该短语时追加 |
| 3 | 🟢低 | Hive SQL 语义/编译错误记为 `INTERNAL_ERROR`（原始 Hive 报错保留可排障，但易误导值班判断） | 任务 #16/#22/#28 DB 记录 | 对 SemanticException/编译类错误映射更贴切错误码（如 `INVALID_SQL`/`HIVE_SQL_ERROR`）并回写错误码表 |

---

## 4. 安全风险

| # | 风险 | 级别 | 现状与缓解 |
|---|------|------|-----------|
| 1 | 本地 `.env` 含主密钥/DB 口令/admin 初始口令 | 🟡中 | 已确认 `.gitignore` 忽略 `.env`，未纳入 git、未写入报告；admin 已改密；建议首启后从 `.env` 删除 `DWM_BOOTSTRAP_ADMIN_PASSWORD` |
| 2 | 端口暴露 | 🟢低 | dwm-server 8081 / dwm-web 8080 / Hive 10000、10002 均仅绑定 `127.0.0.1`；PostgreSQL 未发布端口；Hive 容器 `user: "0:0"` 仅本地测试用 |
| 3 | 团队隔离为逻辑隔离 | 🟡中 | 库名前缀 + 解析 fail-closed 已实测拦截跨团队引用并审计；非安全边界，HS2 `doAs=false`，绕过平台的直连 HQL 不受控（已知局限） |
| 4 | 运维动作仅留痕 | ✅ | 实测不执行任何命令、不挂 docker.sock；`confirm+note` 必填并写 WARN 审计 |
| 5 | 凭据不回显 | ✅ | 连接列表仅 `passwordSet=true`；E2E 确认编辑弹窗密码框为空 |

---

## 5. 测试覆盖 & CI 状态

- **后端自动化**：27 个测试类、130 项测试通过（H2 + `test-schema.sql`，测试 profile 关闭调度）；主理人独立复跑确认。覆盖率目标（dev-guide §11.1）尚未度量。
- **真实环境链路**：见 §1 #7–#23 与 §2；所有真实环境验证均为 API/浏览器实测，未使用 mock。
- **浏览器 E2E（`dwm/web/e2e/`，Playwright 1.66.1，headless Chromium）**：
  - 独立工程（独立 `package.json`/`playwright.config.ts`/`tsconfig.json`/`.gitignore`），不污染前端生产依赖；`baseURL=http://127.0.0.1:8080`，不 mock API，不启动 dev server。
  - 浏览器安装：默认 CDN 不可达，改用 `PLAYWRIGHT_DOWNLOAD_HOST=https://cdn.npmmirror.com/binaries/playwright npx playwright install chromium`（5m39s）。
  - 结果（`test-results/results.json`）：`expected=15, unexpected=0, skipped=0, flaky=0`，耗时 245.9s；前一轮同样 15/15（169.5s）；`retries=0`，`workers=1` 串行。
  - 凭据不入库：管理员口令通过环境变量 `E2E_ADMIN_USERNAME` / `E2E_ADMIN_PASSWORD` 提供（`tests/helpers.ts` 不再含默认口令）；改为环境变量后主理人复跑一次仍 **15 passed（3.4m）**。
  - 覆盖：未登录重定向 / 错误密码不锁定 / 正确登录；团队列表与切换、团队成员角色；连接不回显密码与真实探活 UP；既有资产 + 新建项目/代码库/脚本并保存 v2；提交 `SELECT 1` 至 SUCCESS 且结果表展示 1；写任务提示“写入可能不完整，请校验目标表”且无“作业可能仍在运行”（既有 WRITE + 新增失败 WRITE）；取消自身只读任务；DAG 定义/运行详情拓扑图与时间线、触发新运行至 SUCCESS、无 cron 文案；catalog 库表列分区 DDL 与采样结果表；监控概览/真实堆压力/探活/队列看板/Runbook；运维申请校验与审计留痕（`executed=false`）；退出登录拦截；界面注册普通用户后的 404/403 权限隔离。
  - 产物：`artifacts/screenshots/` 40 张、`playwright-report/index.html`、`test-results/results.json`，均被 `web/e2e/.gitignore` 忽略。
  - 除预期的登录页 `/auth/me` 401 与隔离用例 403/404 外，所有用例 `consoleErrors/pageErrors/failedRequests` 为空。
  - 未覆盖（列为后续）：写操作类 CRUD 流程（连接保存/删除、团队/成员/项目/代码库复制、软删/恢复、脚本 diff/回滚、DAG 定义编辑/停用/删除）；DAG 高级路径（重跑三模式、节点 retry/skip、PAUSE/CONTINUE 策略下的 PARTIAL_SUCCESS 展示）；需求/设计文档面板、改密流程、全局监控视角、异常注入（Hive 不可达、队列满 429）；跨浏览器/移动端/无障碍/性能。
- **CI**：仓库尚未配置 CI 流水线（本地执行 `mvn -B test` 与 `npx playwright test` 可复现）。

---

## 6. Go/No-Go 决策

**决策：🟢 Go（附条件）**

- 支持依据：真实 PostgreSQL 迁移、真实 Hive 读写/跨团队拦截/DAG/catalog/探活/堆探针/运维留痕、三容器 compose 栈与浏览器 E2E 全部实测通过；6 个真实路径阻塞性缺陷已修复并回归。
- 条件与边界：
  1. **限本地 minicluster 场景**（127.0.0.1 绑定、单实例无 HA）；执行并发保持出厂默认 `DWM_EXECUTION_MAX_CONCURRENT=1`。
  2. 开启并发 2/3 的前提未满足：Docker Desktop 内存仍为 4 CPU / 5.7 GiB（建议手动调至 7–8 GB），且未做 30 分钟并发压测。
  3. 3 项 Low 级文案/错误码问题不阻断当前使用，应在下一迭代修复并回归 E2E。

---

## 7. 回滚方案

| 对象 | 回滚步骤 | 注意 |
|------|---------|------|
| Hive compose 四项改进 | 恢复 `compose.yaml` 原配置（去掉 `mem_limit`/`restart`/`logging`，将 `SERVICE_OPTS` 改回注释）→ `docker compose up -d` | **不要 `docker compose down -v`**；命名卷 `hive-data` 保留，Derby/warehouse 数据不丢 |
| dwm 平台容器 | `cd dwm && docker compose down`（保留卷 `dwm-pgdata`/`dwm-data`），退回上一镜像或提交后重建 | Flyway 不回滚；如需回退数据库结构用前向补偿迁移（新增 V7），不要 DROP 已应用迁移，不要删 `dwm-pgdata` |
| 本次代码修复（6 项缺陷） | 回到提交 `262856f` 之前的镜像不可行时，用 git revert 对应提交并重新构建镜像 | 其中 PG JSONB、驱动加载器两项为必修项，不建议回滚 |
| E2E 测试资产 | 删除 `dwm/web/e2e/` 即可，不影响运行环境 | `node_modules`/报告/截图均已忽略 |

---

## ✅ 行动清单（按优先级排序）

| # | 行动 | 负责角色 | 紧急度 | 预期完成 |
|---|------|---------|--------|---------|
| 1 | 修复 3 项 Low 级问题：`web/src/utils/http.ts` 登录错误文案去重、`MonitorView.vue` 运维成功提示去重、Hive 语义/编译错误映射到 `INVALID_SQL`/`HIVE_SQL_ERROR`（同步错误码表与测试）；重建前端 dist 并复跑 `dwm/web/e2e` | frontend-dev / backend-dev | P1 | 下一迭代 |
| 2 | 在 Docker Desktop → Settings → Resources 手动将内存调至 7–8 GB（当前 4 CPU / 5.7 GiB）；授权后执行 30 分钟并发压测（3 并发 READ 无 OOM、总耗时/单查询对比），再决定是否将 `DWM_EXECUTION_MAX_CONCURRENT` 由 1 调为 2/3 | 用户 / SRE（Rex） | P1 | 开启并发前 |
| 3 | 首启后从 `dwm/.env` 移除 `DWM_BOOTSTRAP_ADMIN_PASSWORD`，并保存主密钥与数据库备份分离；生产/共享环境不要沿用 `user: "0:0"` 与测试口令 | 用户 / 运维 | P1 | 立即 |
| 4 | 改进可观测性：`GlobalExceptionHandler` 对未知路径返回 404、对不可接受媒体类型返回 406 而非 500，并记录未预期异常日志；改密后同步刷新当前会话 principal 的 `mustChangePassword` | backend-dev | P2 | 下个迭代 |
| 5 | DAG 并发余留风险：pool=4 下 trigger afterCommit 与 1s tick 并发可能占满连接（曾致节点失败，回退后未复现）；建议 afterCommit 异步化/按 run 串行化或评估连接池大小，并在真实 PG 补“并发双击触发 DAG → 唯一活跃运行”测试 | backend-dev / testing-expert | P2 | 下个迭代 |
| 6 | 标准化容器构建：为 `Dockerfile` 的 Maven 阶段提供可配置仓库/镜像源（或接受 build 网络前提），使 `docker compose up -d --build` 可在当前网络稳定完成；补充 Hive 真实集成 Failsafe IT（独立 `hive-it` 容器 10001 或标记 `-Pit`） | backend-dev / SRE | P2 | 下个迭代 |
| 7 | 扩展 E2E 覆盖：DAG 重跑三模式与 PAUSE_ON_FAILURE 恢复、代码库复制/软删/强制删除与二次确认、脚本 diff/回滚、设计文档版本/回滚、异常注入（Hive 不可达 503、队列满 429） | testing-expert（Tessa） | P2 | 发布前 |
| 8 | 配置 CI 流水线与覆盖率度量：后端 `mvn -B test`、前端 `npm run build`、E2E（按需）与 OpenAPI lint（不得含 cron/schedule），并度量 dev-guide §11.1 覆盖率目标 | SRE / testing-expert | P3 | 后续 |

---

## ⚠️ 待完善 / 已知局限

- **未执行项**：Docker Desktop 内存 7–8 GB 调整（宿主机设置，已如实标注）与 30 分钟并发压测未做；并发保持 1。
- **构建偏离**：本次容器镜像通过宿主机预构建 jar + `target/docker-ctx` 临时 Dockerfile 构建（网络原因），仓库 `Dockerfile` 未改；标准 `docker compose build` 在容器内下载 Maven 依赖可能很慢。
- **观察项（未修复，未升级为缺陷）**：`GlobalExceptionHandler` 兜底所有异常为 500 且不打日志（未知路径、prometheus 以 JSON 请求的 406 等）；改密后同一会话 `AuthInfo` 外层 `mustChangePassword=false` 但 principal 仍显示旧值（重新登录恢复）；dwm compose 未配置容器 `memory limit` 与 `restart` 策略（仅 CPU 限制）；Flyway 9.22.3 对 PostgreSQL 16 有版本支持 WARN（无功能影响）；`probe_log` 历史 9 条 DOWN 为修复前启动阶段，最近 12 次均 UP。
- **E2E 数据残留**：E2E 为可重复运行保留了自身创建的演练数据（4 个 `e2e_*` 项目、3 个普通用户、若干失败/取消的演练任务、3 次新增 DAG 运行、4 条 ops 审计），未做不可逆清理。
- **既有范围局限**（继承 dev-guide §14.3 与 README §10）：团队隔离为逻辑隔离非安全边界；单实例无 HA；SSO 仅扩展点；无 CSV 导出/附件/全文检索/深度监控；DAG `maxParallel`/整图超时未生效；节点仅 HQL；MANUAL 重跑范围待确认；新增错误码待架构师确认；脚本删除/用户搜索/团队执行策略接口缺失；表元数据与样例 refresh 仍为占位。

---

## 📚 数据来源 & 成员产出索引

| 成员 / 来源 | 产出 |
|-------------|------|
| Rex（SRE 工程师，`sre-engineer`） | 执行用户批准的 Hive compose 四项改进（`compose.yaml`）并重建验证：内存限额/重启策略/日志轮转/JVM 堆、HS2 可用性、改动前后数据基线对比、回滚方式；提示 Docker VM 内存为 4 CPU / 5.7 GiB |
| backend-dev（后端开发/集成验证） | dwm 容器栈启动、真实 PostgreSQL 16 Flyway V1–V6 与结构核对、真实 Hive 全链路 API 冒烟、HS2 堆探针与 JMX 比对、Prometheus 指标核对、发现并修复 6 项真实路径缺陷、最终代码 130 项测试回归 |
| Tessa（测试专家，`testing-expert`） | `dwm/web/e2e/` Playwright 工程（12 个源文件）、真实浏览器两轮 15/15 通过、40 张截图与诊断报告、3 项 Low 级问题证据与 5 项测试脚本修复记录 |
| 主理人 甄宇航 | 团队编排与任务下发、Hive compose 改动复核（`docker compose config`/`docker inspect`）、`dwm/.env` 生成、独立复跑 `mvn -B test`（130/130）、独立复核 `flyway_schema_history`/约束索引/探活记录/`results.json`、README 验证状态更新、本报告汇编 |

---

> 本报告由工程保障团队 AI 协作生成，关键决策请由人类工程负责人复核。
