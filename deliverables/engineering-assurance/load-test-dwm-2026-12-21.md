# dwm 30 分钟并发压测报告

**日期**：2026-12-21  
**环境**：`g:\opencode\mini-cluster` 本地真实栈（Hive 3.1.3 minicluster + PostgreSQL 16 + dwm-server + dwm-web）  
**依据**：`dev-guide-dwm-2026-12-18.md` §8.4、§8.5、§11.3、§14.2；`system-design-dwm-2026-12-18.md` §2 并发实测基线  
**状态**：压测已执行；**并发 3 未通过稳定性门禁**，已恢复出厂并发 `1`

---

## 📌 TL;DR

1. **结论：不建议开启并发 3。** 30 分钟、3 并发只读浸泡（78 批 / 234 条查询）中，228 条成功、**6 条失败（2.6%）**；失败全部发生在 **`hive-minicluster` 容器两次触及 3 GiB 内存上限并重启**期间，DWM 平台层（server/postgres/web）零重启、零 OOM、日志零 ERROR/WARN。
2. **根因定位**：Hive 的 MapJoin 本地任务会额外拉起子 JVM（`hive.log` 在 `Starting to launch local task to process map join; maximum memory = 1908932608` 处截断）；3 并发下「HS2 常驻堆 + 子 JVM」使容器 RSS 两次达到 **2.993 GiB / 3 GiB**（`memory.peak=3221225472`，`memory.events max=1215`），随后 HS2 进程退出，由 `restart: unless-stopped` 拉起（两次重启，单次恢复约 60 秒）。
3. **监控盲区**：HS2 JMX 堆压力比全程最高仅 **0.6108**（均值 0.338），未达到 0.75 告警 / 0.90 阻塞阈值，**DWM 堆压力保护没有触发**，也无法提前预警——现有 JMX 指标只覆盖 HS2 主 JVM 堆，不覆盖 MapJoin 本地任务子 JVM 与容器级 RSS。
4. **性能**：并发 3 稳态下（剔除 2 次重启/恢复的 4 个批次）单查询耗时中位数 **19.31s**（均值 20.97s，p95 32.73s），相对并发 1 基线均值 **10.01s** 慢约 **2.1 倍**；每批 3 条并发总耗时中位数 **19.57s**（均值 21.32s），相对 3 条串行约 30.03s 减少约 **29%–35%**。与设计阶段预演结论（慢 1.6–2.1 倍、总耗时减少 13%–24%）方向一致，本次加速比略高但受重启尖峰拉低。
5. **写互斥通过**：全局并发 3 下同时提交 3 个写任务，`dwm.execution_lock` 的 `global:write` 锁在 40 次采样中**同一时刻最多 1 个持有者**，3 个任务实际执行严格串行、全部 SUCCESS；但观察到等锁任务每秒被重新派发而短暂显示 `RUNNING` → `WAITING(LOCK)` 的状态抖动（详见 §5.3）。
6. **当前处置**：`.env` 已恢复 `DWM_EXECUTION_MAX_CONCURRENT=1` 并重建 `dwm-server`，运行中确认 `MAX_CONCURRENT=1 / WRITE_CONCURRENCY=1`，readiness 与 hive 健康检查均为 UP。

---

## 1. 测试目标与判定标准

| 项 | 要求（来源） | 本次结果 |
|---|---|---|
| 30 分钟 3 并发只读浸泡 | 全部成功、无 OOM、无重启；记录单查询变慢与整组总耗时（dev-guide §14.2 闸门、§8.4） | ❌ **Hive 容器重启 2 次，6 条失败**；DWM 容器无 OOM/无重启 |
| 3 并发只读性能对比 | 与并发 1 基线比较单条耗时与组总耗时 | ✅ 已记录（§6.3） |
| 写互斥恒为 1 | 并发 3 下 3 个写恰好 1 个运行、2 个排队且不占槽（§8.4、§11.3） | ✅ 锁表证据通过；存在状态抖动观察项（§5.3） |
| 堆压力保护与监控 | >0.75 持续 5 分钟 WARN、>0.90 CRITICAL 阻塞只读；探活、指标、队列可观测（§8.4、§12.4） | ⚠️ 阈值未触发（HS2 堆峰值 0.61）；但未覆盖容器/子 JVM 内存，见 §6.4 |

---

## 2. 环境与配置

### 2.1 资源（用户调整 Docker 资源后实测）

| 项 | 值 |
|---|---|
| Docker VM | `NCPU=4`、`MemTotal=8328421376`（**7.76 GiB**，较调整前的约 5.7 GiB 提升） |
| Windows 宿主机（采样时） | 物理内存 11.82 GB，空闲约 1.31 GB（仅作上调内存容量的风险参考） |
| `hive-minicluster` | 镜像 `dockerproxy.net/apache/hive:3.1.3`；`SERVICE_OPTS="-Xmx2G"`；`mem_limit: 3G`（3221225472）；`restart: unless-stopped`；健康检查 healthy；JMX 10002；HS2 10000 |
| `dwm-server` | `dwm-server:local`；cpus 1.5；压测前重建后 `DWM_EXECUTION_MAX_CONCURRENT=3`、`DWM_EXECUTION_WRITE_CONCURRENCY=1` |
| `dwm-postgres` | postgres:16；cpus 0.5；healthy |
| `dwm-web` | nginx:alpine；cpus 0.25 |

> Hive compose 仍为用户已批准的四项改进现状（`-Xmx2G`、`mem_limit 3G`、`restart: unless-stopped`、日志轮转），本次压测**未修改** Hive compose。DWM `.env` 仅在压测期间把 `DWM_EXECUTION_MAX_CONCURRENT` 从 1 调为 3，其余配额（per-cluster / per-team / per-repository / per-dag = 3）、连接池 4、查询超时 600s、重试 1 次 / 退避 30s 保持出厂默认。

### 2.2 压测数据与查询

- 在真实 Hive 团队库 `smoke_tst_smoke` 下新建测试表（`it_` 前缀）：
  - `it_soak_load`：20,000 行（`posexplode(split(space(19999),' '))`，列 `id BIGINT, pad STRING`）；
  - `it_mutex`：写互斥目标表（`id BIGINT, pad STRING`）。
- 只读压测 SQL（每次经过 DWM 解析 → 分类 READ → 派发 → 真实 HS2 执行）：

```sql
SELECT count(*) AS cnt, sum(a.id) AS s
FROM smoke_tst_smoke.it_soak_load a
JOIN smoke_tst_smoke.it_soak_load b ON a.id = b.id
WHERE a.id % 5 = 0
```

- 写互斥 SQL：

```sql
INSERT OVERWRITE TABLE smoke_tst_smoke.it_mutex
SELECT a.id, a.pad
FROM smoke_tst_smoke.it_soak_load a
JOIN smoke_tst_smoke.it_soak_load b ON a.id = b.id
WHERE a.id % 5 = 0
```

---

## 3. 测试方法

- **客户端**：Python（`urllib` + `CookieJar`）直连 `http://127.0.0.1:8081/api/v1`，完整走真实登录与 CSRF：`GET /auth/csrf` → `POST /auth/login`（admin，密码由本地环境变量提供，不写入文件）→ 重新获取 CSRF → 业务接口。
- **基线（并发 1）**：`DWM_EXECUTION_MAX_CONCURRENT=1` 时顺序提交 5 条上述只读 SQL，记录提交→终态耗时。
- **写互斥（并发 3）**：3 个独立会话在 `threading.Barrier` 同步后同时提交 3 个写任务；主线程每 0.25s 轮询 API 状态、每 0.5s 通过 `psql` 采样 `dwm.execution_task` 与 `dwm.execution_lock`，共 40 次快照。
- **30 分钟浸泡（并发 3）**：3 个独立会话以“3 条为一批”同步提交（Barrier 同刻发起），每条等待至终态后立即发起下一批，持续 1800s 计划窗口；按批落盘每条提交/终态耗时、状态、attempt、错误码。
- **监控线程**（整个压测期间并行采样）：
  - 每 10s：HS2 JMX `http://127.0.0.1:10002/jmx?qry=java.lang:type=Memory` 堆 used/max/ratio；
  - 每 15s：`docker stats`（CPU/内存）、`docker inspect`（RestartCount / OOMKilled / Health / Status）、readiness 与 hive health、`GET /monitor/queue`；
  - 每 30s：`/actuator/prometheus` 中 `dwm_*` 指标；
  - 每 60s：`dwm.probe_log` 行数与最新状态。
- 数据落盘于 `work/soak_results/`（`work/` 已被根 `.gitignore` 忽略）：`baseline_c1.json`、`write_mutex_c3.json`、`soak_c3.jsonl`、`monitor_c3.jsonl`、`summary_c3.json`、`soak_c3.log`。

---

## 4. 并发 1 基线（05:48:46–05:49:35 UTC）

| # | task_id | 状态 | 耗时 (s) |
|---|---|---|---|
| 1 | 43 | SUCCESS | 8.270 |
| 2 | 44 | SUCCESS | 9.843 |
| 3 | 45 | SUCCESS | 10.006 |
| 4 | 46 | SUCCESS | 10.880 |
| 5 | 47 | SUCCESS | 11.049 |

- 均值 **10.01s**，中位数 10.01s，范围 8.27–11.05s；**3 条串行估算组总耗时 ≈ 30.03s**。
- 压测前 `SELECT count(*) FROM smoke_tst_smoke.it_smoke` 仅 1.09s，说明本 SQL 的耗时主要来自 20k×20k 自连接 + MapReduce 本地作业，足以形成并发重叠窗口。

---

## 5. 写互斥验证（并发 3，05:51:33–05:52:14 UTC）

### 5.1 结果

| task_id | 类型 | 终态 | 提交→终态 (s) | startedAt (UTC) | finishedAt (UTC) |
|---|---|---|---|---|---|
| 48 | WRITE | SUCCESS | 16.327 | 05:51:33.748 | 05:51:49.372 |
| 49 | WRITE | SUCCESS | 27.875 | 05:51:50.206 | 05:52:01.850 |
| 50 | WRITE | SUCCESS | 41.178 | 05:52:01.887 | 05:52:14.949 |

- 三个任务在屏障同步后约 9ms 内全部提交成功（submit 0.26–0.28s）。
- **实际执行严格串行**：48 结束 → 49 开始 → 50 开始，时间区间无重叠；3 条 SQL 幂等（同一 `INSERT OVERWRITE`），最终 `it_mutex` 写入一致。
- **锁表证据**：40 次快照中（38 次持锁、2 次锁已释放），`dwm.execution_lock` 的 key 为 `global:write`、`table:host.docker.internal:10000:smoke_tst_smoke.it_mutex`、`table:host.docker.internal:10000:smoke_tst_smoke.it_soak_load` 三行，**每个持锁快照中同一时刻不同持有者最多 1 个**（3 个 key 的锁行始终同属一个任务），持有者随执行权由 48 → 49 → 50 转移；`wait_reason=LOCK` 的等待任务最多 2 个。
- 耗时随排队递增（16.3s / 27.9s / 41.2s），与“写互斥恒为 1、串行执行”一致。

### 5.2 与规格对照

| 规格 | 实测 |
|---|---|
| 3 个写恰好 1 个运行、2 个排队且不占槽 | 实际持锁并执行 Hive SQL 的始终 1 个；另 2 个在等待时状态为 `WAITING` + `wait_reason=LOCK`（不占并发槽） |
| 锁 key 含库名且小写、全局写锁互斥 | ✅ `global:write` + `table:host.docker.internal:10000:smoke_tst_smoke.*` 均为小写 |
| 等待超时 60/300/600s | 本次未触发（等待最长约 24s） |

### 5.3 观察项（非阻断，但建议后续优化）

- **等锁任务状态抖动**：等待中的写任务被 `DispatchScheduler` 每秒按 `QUEUED/WAITING` 重新派发（`markRunning` → worker 取锁失败 → `onLockUnavailable` 置 `WAITING` + `LOCK`）。0.5s 快照中因此出现 `RUNNING=2/3` 的瞬时组合（最多 3 次快照），以及 `WAITING` 但 `wait_reason` 尚为空的两条 UPDATE 间隙；但**锁表始终只有 1 个持有者，Hive 侧实际执行无重叠**。
- 影响：监控/页面在那一秒可能误显示多个写任务“运行中”；调度器每秒对等锁任务做一次无效派发。可考虑在派发前预检锁或让等锁任务留在 `WAITING` 不重复 markRunning，同时用单条原子 SQL 同时写 `status` 与 `wait_reason`。
- 指标 `dwm_hive_write_mutex_wait_seconds`：压测前写互斥测试累计 count=2、sum≈44.34s、max≈28.01s（与 3 个写中后两个的等待一致；首个写无等待不计）。

---

## 6. 30 分钟 3 并发只读浸泡（05:53:35–06:23:55 UTC / 13:53:35–14:23:55 +08:00）

### 6.1 总览

| 指标 | 值 |
|---|---|
| 计划窗口 / 实际墙钟 | 1800s / **1819.9s**（30m19.9s，含最后一批完成） |
| 批次数 / 总查询数 | 78 批 / **234** 条 READ |
| 成功 / 失败 | **228 / 6**（成功率 97.4%，失败率 2.6%） |
| 触发重试 | 12 次 `HQL_RETRY_SCHEDULED`（4 个批次 × 3 任务；重试上限 1 次、退避 30s） |
| 重试成功 / 耗尽失败 | 批次 18、61（6 条）重试成功；批次 17、60（6 条）耗尽上限后 FAILED |
| 失败错误码/文案 | 全部 `INTERNAL_ERROR`：`Could not open client transport with JDBC Uri: jdbc:hive2://host.docker.internal:10000/default: null` |
| DWM 执行任务表 | id 54–287：`SUCCESS` 228、`FAILED` 6；无残留 `QUEUED/WAITING/RUNNING`，`execution_lock` 结束为空 |

**32 分钟时间线关键事件（UTC）**

| 时间 | 事件 |
|---|---|
| 05:53:35 | 压测开始（第 1 批 warmup 35.1s，3 条成功） |
| 06:00:28 | 第 17 批（任务 102–104）提交，开始出现内存高压 |
| ~06:00:55 | Hive 日志最后一行：`Starting to launch local task to process map join; maximum memory = 1908932608`，随后无日志 |
| ~06:01:15 | 探活 `DOWN`（连接失败）；第 17 批 attempt 0 失败 |
| 06:01:19 | `hive-minicluster` 被重启策略拉起（RestartCount 1） |
| 06:01:45 | 第 17 批重试（间隔 30s）仍失败 → 3 条 FAILED；探活 `DOWN` |
| 06:01:46 / 06:02:18 / 06:02:45 | 第 18 批提交 / 重试成功（attempt=1）/ 3 条 SUCCESS |
| 06:02:18 | 探活恢复 `UP`（本次停机约 63s） |
| 06:16:43 | 第 60 批（任务 231–233）提交 |
| 06:16:57 | Hive 日志再次截断于 map join 本地任务启动行 |
| 06:17:03–06:17:05 | `hive-minicluster` 第二次被拉起（RestartCount 2） |
| 06:17:09 / 06:17:39 | 探活 `DOWN`；第 60 批重试（06:17:32）仍失败 → 3 条 FAILED |
| 06:17:33 / 06:18:04 / 06:18:27 | 第 61 批提交 / 重试成功（attempt=1）/ 3 条 SUCCESS |
| 06:18:10 | 探活恢复 `UP`（本次停机约 61s） |
| 06:23:35–06:23:55 | 第 78 批完成（3 条 SUCCESS，21.6s），压测结束 |

### 6.2 失败根因分析（Hive 容器内存触顶）

| 证据 | 观测值 |
|---|---|
| `hive-minicluster` RestartCount | 0 → 1（06:01:19Z）→ **2**（06:17:03Z），最终状态 running/healthy |
| Docker State | `OOMKilled=false`、`ExitCode=0`、`Error=""`（Docker 未标记 cgroup OOM 杀死，退出原因未写入容器日志） |
| 容器 cgroup v2 | `memory.max = 3221225472`（3 GiB）；**`memory.peak = 3221225472`**（恰好顶满）；`memory.events: max=1215, oom=0, oom_kill=0`（反复触顶回收/节流，非 cgroup oom_kill） |
| `docker stats` 内存 | 压测均值 2119.6 MiB / 上限 3072 MiB；**峰值 3065 MiB（2.993 GiB / 3 GiB，451.9s）** 与 **2.965 GiB / 3 GiB（1401.3s）**，两次重启后立即降至 23.7 MiB / 55.2 MiB；每 5 分钟窗口均值 1740–2410 MiB、最高 2782–3065 MiB |
| 容器日志 / `hive.log` | 两次均截断于 `Starting to launch local task to process map join; maximum memory = 1908932608`（约 1.78 GiB 的子 JVM 内存）；无 `OutOfMemoryError`/`GC overhead`/`Killed` 记录；`pid 1` 为 HS2 Java 进程，另观察到多个 `[java] <defunct>` 子进程 |
| JMX 堆 | `heapUsed/heapMax` 最高 **0.6108**（1.166 GiB / 1.909 GiB），均值 0.338；探针仅在两次重启窗口失败 11 次（超时/断连），重启后自动恢复 |
| 机制判断 | `mem_limit 3G` 内同时容纳 HS2 主 JVM（`-Xmx2G`，RSS 约 1.9 GiB）与 MapJoin 本地任务子 JVM（`maximum memory = 1908932608`）；3 并发下子 JVM 并发拉起使容器 RSS 顶满 3 GiB，HS2 进程退出后被 `restart: unless-stopped` 拉起。两轮均在内存高压后、子 JVM 启动时点发生，相关性明确 |

**下游影响与平台行为（符合设计）**

- `dwm-server` / `dwm-postgres` / `dwm-web`：RestartCount 始终 0、OOMKilled=false；`dwm-server` 内存峰值 256.9 MiB、CPU 峰值 63.3%（短时），日志 0 条 ERROR/WARN。
- readiness 全程 200（仅依赖 db/readinessState）；hive 健康检查在两次停机窗口返回 503（监控样本 4 个：467.4–514.1s、1416.9–1463.1s），恢复后自动 UP。
- `probe_log` 窗口内 56 UP / 4 DOWN：DOWN 时间为 06:01:15、06:01:45、06:17:09、06:17:39（UTC），恢复 UP 为 06:02:18、06:18:10。
- 重试：Hive 不可达被判定为可重试故障，每次失败后 30s 重试 1 次；Hive 停机约 60s，早于/恰好落在重试窗口的批次（17、60）耗尽重试失败，稍晚提交的批次（18、61）重试成功。说明重试机制按设计工作，但停机时长超过 1 次退避窗口时仍会有落败批次。
- 无锁泄漏：压测结束 `execution_lock` 0 行；`dwm_lock_expired_total=0`；`dwm_hql_queue_depth` 除停机窗口出现 3 外其余为 0；`dwm_hql_active` 最大 3；`waitReasons` 全程为空（未触发 `HEAP_PRESSURE` 等）。
- Hive 数据卷 `hive-data` 为命名卷，重启后元数据/表保留；后续查询正常。

### 6.3 性能对比（并发 1 vs 并发 3）

| 指标 | 并发 1 基线（5 条串行） | 并发 3 稳态（剔除批次 17/18/60/61） | 并发 3 全部（含故障/恢复） |
|---|---|---|---|
| 样本数 | 5 | 222 条 / 74 批 | 234 条 / 78 批 |
| 单条均值 | **10.01s** | **20.97s**（中位 19.31s） | 21.93s（中位 19.51s） |
| 单条 p95 / 最大 | — / 11.05s | 32.73s / 36.36s | 35.33s / 60.29s |
| 相对基线单条变慢 | 1.0x | **约 2.09x**（中位 1.93x） | 2.19x |
| 每批（3 条）墙钟均值 / 中位 | 串行约 30.03s | **21.32s / 19.57s** | 23.33s / 19.63s |
| 组总耗时相对串行减少 | — | **约 29.0%（中位约 34.8%）** | 22.3%（中位 34.6%） |
| 吞吐（约） | 0.10 条/s | 0.14–0.15 条/s（约 1.4–1.5x） | 0.128 条/s |

**每 5 分钟窗口（全部批次，含故障窗口）**

| 窗口（相对开始） | 批数 | 查询数 | 成功 | 单条均值 (s) | 批墙钟均值 (s) | 最大批 (s) | 备注 |
|---|---|---|---|---|---|---|---|
| 00–05 min | 11 | 33 | 33 | 24.19 | 24.57 | 35.13 | 含第 1 批 warmup 35.1s |
| 05–10 min | 9 | 27 | 24 | 30.12 | 35.61 | 77.27 | **Hive 第 1 次重启，批次 17/18** |
| 10–15 min | 15 | 45 | 45 | 19.00 | 19.41 | 21.64 | 稳定 |
| 15–20 min | 15 | 45 | 45 | 19.85 | 20.25 | 36.37 | 含内存高压批次 59 |
| 20–25 min | 11 | 33 | 30 | 25.52 | 27.83 | 55.00 | **Hive 第 2 次重启，批次 60/61** |
| 25–30 min | 16 | 48 | 48 | 18.77 | 19.13 | 22.19 | 稳定 |

> 稳态下延迟分布稳定（约 19s/条，批约 19.5s），未随浸泡时长持续劣化；异常峰值与 Hive 容器内存触顶/重启时间点吻合。

### 6.4 监控指标与可观测性

| 指标/端点 | 压测期间观测 |
|---|---|
| HS2 JMX 堆比 | 164 个有效样本：均值 0.338，最高 **0.6108**，最低 0.0665；未达 0.75/0.90 阈值，`HEAP_PRESSURE` 未出现 |
| `dwm_hql_active` | 最大 **3.0**，结束时回落 0 |
| `dwm_hql_active_by_type{type="read"}` | 最大 **3.0** |
| `dwm_hql_queue_depth` | 最大 **3.0**（仅在 Hive 停机、任务进入重试排队时），其余稳态为 0 |
| `dwm_hql_retry_total` | 从 0 增至 **12.0**（与 4 个失败批次 × 3 任务的重试调度一致） |
| `dwm_lock_expired_total` | 0 |
| `dwm_dag_stuck_seconds` | 0（无运行中 DAG） |
| 探活 `probe_log` | 56 UP / 4 DOWN；DOWN 与 Hive 停机窗口精确对应，UP 恢复滞后约 60s 内 |
| DWM 日志 | `docker logs dwm-server` 压测窗口内 ERROR/WARN 行数 **0** |
| readiness / hive health | readiness 全部 200；hive health 200 除两次停机窗口的 503 |
| `dwm-server` 资源 | 容器内存峰值 256.9 MiB（均值约 238 MiB）；无重启/无 OOM |

**关键盲区**：HS2 主 JVM 堆比最高 0.61，但容器 RSS 已两次达到 3 GiB 上限——MapJoin 本地任务子 JVM 的内存（以及容器内进程总 RSS）不在 JMX 堆指标中。若未来考虑提高并发，需要把「Hive 容器内存使用率」纳入监控告警，而不能只依赖 `dwm_hive_heap_*`。

---

## 7. 结论与建议

### 7.1 判定

- **并发 3 未通过 30 分钟压测门禁**（dev-guide §14.2 要求“无 OOM、无重启”）：Hive 容器 3 GiB 内存上限被触顶两次、HS2 重启两次、6/234 查询失败。按“本机建议值 2 或 3 仅在批准且压测通过后由管理员显式调整”，**保持 `DWM_EXECUTION_MAX_CONCURRENT=1`**。
- **DWM 平台层行为验证通过**：并发调度（active=3、队列/配额正常）、写互斥（1 持有者 + 串行执行）、失败重试（12 次调度、30s 退避、上限 1 次）、健康检查降级/恢复、探活留痕、指标上报、锁释放均符合设计；故障期间 readiness 未被 Hive 拖垮，审计与任务状态一致。
- **性能数据**：并发 3 对总耗时有一定改善（稳态约 -29%~-35%），但代价是单条延迟约翻倍（约 2.1x）且当前 Hive 内存配置无法支撑，收益不足以抵消稳定性风险。

### 7.2 后续可选路径（均需单独决策/批准，勿直接改）

1. **保持并发 1（当前已恢复）**：最稳妥，符合出厂默认与压测未通过的事实。
2. **若需并发 ≥2**，先解决 Hive 本地任务子 JVM 内存叠加问题，再复测：
   - 方向 A：评估将 `hive-minicluster` 的 `mem_limit` 提高（如 4G），但宿主机总物理内存仅 11.82 GB、采样时空闲约 1.31 GB，需先确认宿主余量；且 3 个 MapJoin 子 JVM 最坏叠加可能仍超 4G；
   - 方向 B：调整 Hive MapJoin 本地任务相关配置（限制/关闭本地任务子 JVM），对查询计划有性能影响，需评审；
   - 任何 Hive compose/conf 变更均需用户批准后重新执行 30 分钟 3 并发压测（要求 0 失败、0 重启），通过后才考虑把 `.env` 调到 2 或 3。
3. **建议改进项（平台侧，非本次阻断）**：
   - 增加“Hive 容器内存使用率/RSS”监控与告警（现有 HS2 堆指标无法覆盖本地任务子 JVM）；考虑把 `docker stats` 或 cAdvisor 类指标接入，或至少在运维手册标注该盲区；
   - 优化等锁写任务的调度：避免每秒重复 `markRunning` 造成的 `RUNNING ↔ WAITING(LOCK)` 抖动与 `wait_reason` 短暂为空；
   - 评估 Hive 重启这类约 60s 停机场景是否需要在文档中明确“重试 1 次/30s 退避”的失败预期（当前行为符合设计，无需改代码）。

---

## 8. 复现方式与产物

- 临时脚本与原始数据位于 `g:\opencode\mini-cluster\work\`（已被根 `.gitignore` 忽略，不随仓库提交）：
  - `soak_lib.py`（API/CSRF 客户端）、`baseline.py`（并发 1 基线）、`write_mutex.py`（3 写互斥 + 0.5s DB 快照）、`soak.py`（30 分钟 3 并发 + 监控线程）；
  - `soak_results/`：`baseline_c1.json`、`write_mutex_c3.json`、`soak_c3.jsonl`（78 批逐条结果）、`monitor_c3.jsonl`（500 条监控采样）、`summary_c3.json`、`soak_c3.log`、`pre_soak_meta.json`。
- 复现命令（管理员口令通过环境变量提供，不写入仓库）：

```bash
cd /g/opencode/mini-cluster/work
# 基线（并发 1）
SOAK_ADMIN_PASSWORD='<admin 口令>' python baseline.py 5
# 写互斥（需 DWM_EXECUTION_MAX_CONCURRENT=3）
SOAK_ADMIN_PASSWORD='<admin 口令>' python write_mutex.py 3
# 30 分钟并发 3 浸泡
SOAK_ADMIN_PASSWORD='<admin 口令>' python -u soak.py 1800 c3
```

- 本次为压测创建的环境数据（未清理，便于复核）：
  - Hive：`smoke_tst_smoke.it_soak_load`（20,000 行）、`smoke_tst_smoke.it_mutex`（4,000 行）；
  - DWM 数据库：写互斥任务 `id=48,49,50` 与浸泡任务 `id=54..287`（228 SUCCESS + 6 FAILED）及其审计/结果记录；`probe_log` 新增 60 条（56 UP / 4 DOWN）。
  - 如需清理 Hive 测试表（需通过 DWM 写任务或直接 HS2 执行，注意团队库前缀）：

```sql
DROP TABLE IF EXISTS smoke_tst_smoke.it_mutex;
DROP TABLE IF EXISTS smoke_tst_smoke.it_soak_load;
```

---

## 9. 回滚与当前环境状态

压测结束后已执行回滚并复核：

1. `dwm/.env`：`DWM_EXECUTION_MAX_CONCURRENT` 由 `3` 改回 `1`（`DWM_EXECUTION_WRITE_CONCURRENCY=1` 未变）。
2. `cd /g/opencode/mini-cluster/dwm && docker compose up -d --no-build dwm-server`：重建 `dwm-server`（复用本地镜像 `dwm-server:local`，未重新构建；`dwm-postgres` 随 env_file 变更一并重建，数据卷保留）。
3. 复核结果：
   - `docker exec dwm-server printenv DWM_EXECUTION_MAX_CONCURRENT DWM_EXECUTION_WRITE_CONCURRENCY` → `1`、`1`；
   - `GET /api/v1/actuator/health/readiness` → `{"status":"UP"}`；
   - `GET /api/v1/actuator/health/hive` → `{"status":"UP","components":{"hive":{"status":"UP"}}}`；
   - 四容器状态：`dwm-server` Up、`dwm-web` Up、`dwm-postgres` healthy、`hive-minicluster` healthy（`RestartCount=2` 为本次压测触发，重启策略保证已恢复；无残留执行锁/排队任务）。
4. 回滚范围说明：仅 `.env`（本地忽略文件）与容器重建；工作区代码与 Hive compose 未改动。

---

## 10. 原始结论卡片

| 项目 | 结论 |
|---|---|
| 压测类型 | 30 分钟真实 Hive 并发只读浸泡（3 并发） + 3 并发写互斥验证 + 并发 1 基线 |
| 环境 | Docker 4 vCPU / 7.76 GiB；Hive `-Xmx2G` + `mem_limit 3G`；DWM 并发 3（压测期间） |
| 结果 | ❌ 并发 3 稳定性未通过：Hive 容器 2 次触及内存上限重启；6/234 查询 FAILED（2.6%） |
| 性能 | 单条 10.01s → 中位 19.31s（约 1.9–2.1x）；3 条组总耗时约 30.03s → 中位 19.57s（约 -35%） |
| 写互斥 | ✅ 同时最多 1 个锁持有者，串行执行，全部成功 |
| 当前配置 | 已恢复并发 1（读写均正常），建议维持并发 1；启用 2/3 需先解决 Hive 内存并复测 |
| 报告人 | 主理人（依据本地实测数据整理） |
| 相关文件 | `deliverables/engineering-assurance/load-test-dwm-2026-12-21.md`、`work/soak_results/*` |
