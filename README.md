# HQL 加工结果准确性验证方案

> 主题：同版本 Hive 本地模式 + 小型黄金数据集 + 自动全量比对
> 状态：方案设计，待确认生产使用的 Hive/Hadoop/Tez/JDK 版本后落地为可运行测试工程。

## 1. 目标与范围

### 要解决的问题

验证一段 HQL 加工逻辑对给定输入数据产生的**最终结果**是否正确，包括：

- 表结构和字段类型是否正确；
- 行数、完整行内容是否与业务规则一致；
- NULL、空字符串、重复行、数值精度、日期时间等边界是否正确；
- 修改 HQL 后，能自动回归全部既有场景，而不是依赖人工抽查。

### 不在本方案范围内

本方案只验证加工结果准确性，不用于：

- YARN 资源调度、队列、权限、HA、滚动升级验证；
- HDFS 多副本、跨机网络、生产吞吐量和性能压测；
- 容器隔离、Kerberos、Ranger 等生产安全机制验证。

这些内容应保留少量真实集群冒烟测试覆盖。若仅验证 Mapper/Reducer 业务逻辑，也不必引入完整 Hadoop MiniCluster。

## 2. 为什么选择这个方案

Hadoop MiniCluster 只提供 HDFS/YARN 等 Hadoop 组件的测试环境，**本身不包含 Hive，不能直接执行 HQL**。要让用户提交 HQL 并返回结果，需要 HiveServer2、Hive Metastore、存储、资源调度和执行引擎共同参与。

如果目标只是结果准确性，采用「同版本 Hive 本地模式」比维护 HDFS + YARN 的完整 MiniCluster 更合适：

- 保留真实 Hive 的 SQL 解析、优化、类型转换、NULL 语义、UDF 和执行行为；
- 去掉 HDFS/YARN 集群依赖，准备成本和故障面更小；
- 适合把输入、HQL、预期结果文件化，形成自动化回归测试；
- 仍能通过 JDBC 使用与用户提交一致的入口，但不是生产级服务部署方案。

### 可选方案对比

| 方案 | 优点 | 局限 | 适用场景 |
|---|---|---|---|
| 同版本 Hive 本地模式 | 保留 Hive 语义，资源较少 | Hive 依赖和初始化仍较重 | HQL 结果准确性验证首选 |
| HiveServer2 容器 + JDBC | 接近用户实际提交方式，环境易复制 | 比纯本地测试重 | 集成测试、持续集成 |
| Hive qfile / QTest | 官方 SQL 与预期输出比对能力 | 需要构建和熟悉 Hive 测试工程 | Hive 内核、UDF、平台研发 |
| DuckDB 等嵌入式引擎 | 极快、零集群 | 不等于 Hive，语义可能不同 | 只验证通用 SQL 思路 |
| Spark SQL local | 本地启动方便 | 与 Hive 并非完全等价 | 生产引擎本身是 Spark SQL |

如果 HQL 使用 `LATERAL VIEW`、Hive UDF、特殊 SerDe、动态分区、Hive 事务表或 Iceberg 等特性，不要改用其他 SQL 引擎代替验证。

## 3. 总体架构

推荐链路：

```text
JUnit 测试 / JDBC 客户端
        │
        ▼
HiveServer2（Docker，本地监听 127.0.0.1:10000）
        ├── 内嵌 Hive Metastore（Derby，单用户）
        ├── 执行引擎：Tez Local Mode
        └── 本地数据目录：file:///opt/hive/data/...
                    ▲
                    │
黄金数据集目录（schema.sql / input.csv / transform.hql / expected.csv / options.json）
                    │
                    ▼
自动全量比对（Schema + 行数 + 完整行 + 重复行 + 类型/精度/顺序）
```

## 4. 环境与版本要求

### 建议资源

| 项目 | 推荐配置 |
|---|---|
| CPU | 4 核 |
| 内存 | 8 GB |
| 磁盘 | 10 GB 以上可用空间 |
| 测试数据 | 单条用例通常几千行、几十 MB 以内 |
| 并发 | 初期限定单容器、串行执行 |

### 软件

- Docker Desktop（Windows）或 Linux Docker；
- Maven 3.9+；
- Java 测试工程 JDK 与 Hive 版本匹配；
- 与生产一致的 Hive 主版本、次版本及兼容的 Hadoop/Tez/JDK。

### 版本原则

**必须优先匹配生产环境版本。**

下文示例使用社区当前官方兼容组合之一：

- Hive 4.2.1
- Hadoop 3.4.1
- Tez 0.10.5
- JDK 21

如果生产环境是 Hive 3.1.3、2.3.x 等版本，应换用生产同版本及其兼容 JDK/Tez，不能直接套用 JDK 21 或 Hive 4 配置。旧版本可能已 EOL，仅建议作为既有环境复现使用。

> 注意：`apache/hive:4.2.1` 镜像标签和示例配置需在实际机器上启动验证；若镜像标签不可用，改用官方仓库实际提供的同版本镜像，不要改成不匹配版本。

## 5. 工程目录

```text
hql-golden-tests/
├── README.md
├── compose.yaml
├── conf/
│   ├── hive-site.xml
│   └── tez-site.xml
├── work/                         # 本地 warehouse、scratch、日志
├── pom.xml
└── src/test/
    ├── java/
    │   └── GoldenHqlTest.java
    └── resources/
        └── cases/
            └── daily_sales/
                ├── schema.sql
                ├── input.csv
                ├── transform.hql
                ├── expected.csv
                └── options.json
```

`work/` 属于运行产物目录，建议加入 `.gitignore`。黄金数据集和 HQL 必须纳入版本管理。

## 6. 第一步：启动 HiveServer2

### 6.1 Docker Compose 模板

```yaml
services:
  hive:
    image: apache/hive:4.2.1
    environment:
      SERVICE_NAME: hiveserver2
      HIVE_CUSTOM_CONF_DIR: /hive_custom_conf
    ports:
      - "127.0.0.1:10000:10000"
    volumes:
      - ./conf:/hive_custom_conf:ro
      - ./work:/opt/hive/data
      - ./src/test/resources/cases:/cases:ro
```

说明：

- 使用官方镜像自带的**内嵌 Metastore + Derby**，不需要 PostgreSQL/MySQL。
- Derby 嵌入模式只适合单用户测试，不能用于多人并发或长期共享服务。
- 只监听本机 `127.0.0.1:10000`，避免把无认证的测试服务暴露到局域网。
- `/cases` 是 HiveServer2 容器内读取测试输入文件的路径。
- `work/` 保存 warehouse、scratch 和日志，便于清理和排查。

### 6.2 `conf/hive-site.xml`

```xml
<?xml version="1.0"?>
<?xml-stylesheet type="text/xsl" href="configuration.xsl"?>
<configuration>
  <property>
    <name>hive.execution.engine</name>
    <value>tez</value>
  </property>
  <property>
    <name>fs.defaultFS</name>
    <value>file:///</value>
  </property>
  <property>
    <name>hive.metastore.warehouse.dir</name>
    <value>file:///opt/hive/data/warehouse</value>
  </property>
  <property>
    <name>hive.exec.scratchdir</name>
    <value>/opt/hive/data/scratch</value>
  </property>
  <property>
    <name>hive.server2.enable.doAs</name>
    <value>false</value>
  </property>
</configuration>
```

说明：

- `hive.execution.engine=tez` 明确使用 Tez；Hive 4 已移除 Hive on Spark 并弃用 Hive on MapReduce。
- `fs.defaultFS=file:///` 把默认文件系统切到本地文件系统，不使用 HDFS。
- `hive.server2.enable.doAs=false` 仅用于单用户本地测试，以运行 HS2 的用户执行查询。
- 仅当测试场景需要动态分区时，再按被测逻辑额外设置 `hive.exec.dynamic.partition.mode` 等参数。

### 6.3 `conf/tez-site.xml`

```xml
<?xml version="1.0"?>
<?xml-stylesheet type="text/xsl" href="configuration.xsl"?>
<configuration>
  <property>
    <name>fs.default.name</name>
    <value>file:///</value>
  </property>
  <property>
    <name>tez.local.mode</name>
    <value>true</value>
  </property>
  <property>
    <name>tez.runtime.optimize.local.fetch</name>
    <value>true</value>
  </property>
  <property>
    <name>tez.staging.dir</name>
    <value>file:///opt/hive/data/tez</value>
  </property>
</configuration>
```

Tez Local Mode 的官方要求是：

- `tez.local.mode=true`；
- 默认文件系统必须是 `file:///`；
- `tez.runtime.optimize.local.fetch=true`；
- 所有参与构造 DAG 的 Configuration 都要指向本地文件系统，避免 classpath 中生产 Hadoop 配置覆盖。

Tez Local Mode 在单 JVM 内运行 Tez AppMaster、TaskRunner 等组件，输入量不能大，否则容易 OOM。不要尝试用它评估资源调度或性能。

### 6.4 启动与冒烟验证

```bash
docker compose up -d
docker compose logs -f hive
```

就绪后运行：

```bash
docker compose exec hive beeline \
  -u 'jdbc:hive2://localhost:10000/default' \
  -e 'select 1;'
```

只验证 `select 1` 不够，至少再运行一个带 `GROUP BY`、写入结果表的 HQL，确认查询真正经过 Tez Local Mode 执行，而不是只完成 DDL 或单行常量查询。

## 7. 第二步：建立黄金数据集

黄金数据集是一组**小而精、预期结果已由业务确认**的输入与输出 fixture。每条加工逻辑对应一个用例目录。

### 7.1 示例：按用户汇总订单金额

`schema.sql`：

```sql
CREATE TABLE input_orders (
  order_id STRING,
  user_id STRING,
  amount DECIMAL(12,2),
  order_date STRING
)
ROW FORMAT DELIMITED
FIELDS TERMINATED BY ',';
```

`input.csv`：

```text
o1,u1,10.00,2026-01-01
o2,u1,20.00,2026-01-02
o3,u2,5.00,2026-01-01
o4,u2,\N,2026-01-02
```

其中 `\N` 在 Hive 文本表中表示 NULL。

`transform.hql`：

```sql
CREATE TABLE actual_result AS
SELECT user_id, SUM(amount) AS total_amount
FROM input_orders
GROUP BY user_id;
```

`expected.csv`：

```text
u1,30.00
u2,5.00
```

`options.json`：

```json
{
  "ordered": false,
  "floatingPointTolerance": 0.000001
}
```

### 7.2 核心原则

1. **预期结果来自业务规则和人工确认**，不能直接拿当前 HQL 输出自动生成为 expected，否则会把已有错误固化成“正确答案”。
2. 输入要小，但必须覆盖业务边界和异常值，而不是几条“永远正确”的普通数据。
3. 表结构、字段类型和文件格式尽量与生产一致，避免测试通过但生产因类型/SerDe 不一致失败。
4. 每条用例应能在独立测试库/表命名空间中运行，测试结束清理，避免互相污染。
5. 涉及 `CURRENT_DATE`、`CURRENT_TIMESTAMP`、随机数等不确定逻辑时，注入固定时间或对不稳定字段做明确、受控的规范化；不要随意屏蔽核心结果列。

## 8. 第三步：编写 JDBC 自动执行器

### 8.1 依赖

测试工程建议包含：

- JUnit 5；
- 与 HiveServer2 同版本的 `org.apache.hive:hive-jdbc`；
- Apache Commons CSV 或自研可靠 CSV 解析器；
- AssertJ/JUnit 断言。

如 Maven 依赖发生冲突，可使用 Hive 发行包中的 `hive-jdbc-<version>-standalone.jar`，但版本必须与服务端一致。

### 8.2 连接信息

```text
JDBC URL: jdbc:hive2://localhost:10000/default
用户名:   hive
密码:     空（仅本机测试默认配置）
```

若修改了 HiveServer2 认证方式，同步修改 JDBC URL 和凭据管理方式，不要把生产密码写入仓库。

### 8.3 单条用例执行流程

```java
// 伪代码，展示执行顺序与断言位置
try (Connection conn = DriverManager.getConnection(url, "hive", "");
     Statement st = conn.createStatement()) {

    st.execute("DROP TABLE IF EXISTS input_orders");
    st.execute("DROP TABLE IF EXISTS actual_result");

    executeScript(st, "schema.sql");
    st.execute("LOAD DATA LOCAL INPATH '/cases/daily_sales/input.csv' INTO TABLE input_orders");
    executeScript(st, "transform.hql");

    try (ResultSet rs = st.executeQuery("SELECT * FROM actual_result")) {
        compareSchemaAndAllRows(rs, "expected.csv", "options.json");
    }
}
```

注意事项：

- `LOAD DATA LOCAL INPATH` 中的路径是 **HiveServer2 容器内路径**，依赖前面的 `/cases` 挂载。
- 不要让 HQL 自己决定最终输出列顺序再按列位置盲比；结果表列顺序要由测试显式读取元数据并与预期 Schema 比对。
- 不要用简单的 `sql.split(";")` 切分任意复杂 HQL；字符串常量、UDF 或过程化脚本都可能包含分号。初版可规定一个 `.hql` 文件放一条完整语句，或使用可靠的脚本解析方式。
- 查询可能包含多条语句，逐条检查执行状态并获取 `SQLException`；失败时保留实际执行的 SQL 和 HiveServer2 日志。

## 9. 第四步：实现自动全量比对

### 9.1 必备断言

1. **Schema**：字段数量、字段名、字段顺序、类型。
2. **行数**：实际结果与预期完全相等。
3. **完整行内容**：逐列比较所有字段，不能只比较主键、聚合值或抽样几行。
4. **重复行**：按多重集合比较；预期有两条相同行、实际只有一条必须失败。
5. **排序**：没有 `ORDER BY` 时按无序多重集合比较；有排序要求时先对实际结果显式排序，再按顺序比较。
6. **NULL/空值**：严格区分 NULL、空字符串、文本 `\N`。
7. **数值类型与精度**：`DECIMAL` 用 `BigDecimal.compareTo` 比较；浮点数按配置误差比较；不要把 DECIMAL 转成 double。
8. **日期时间**：固定时区、格式和会话时间，避免环境差异。

### 9.2 推荐的预期文件结构

除 `expected.csv` 外，推荐为每条用例提供明确的类型描述，例如：

```json
{
  "columns": [
    {"name": "user_id", "type": "STRING"},
    {"name": "total_amount", "type": "DECIMAL(22,2)"}
  ],
  "ordered": false,
  "floatingPointTolerance": 0.000001
}
```

CSV 中的内容全部按文本读入，再依据预期类型解析；不要把所有列都当字符串比较，否则 `5` 与 `5.00` 会被误判。具体 DECIMAL 精度以实际 Hive 表和查询推导结果为准，在落地时核实。

### 9.3 失败输出

比对失败时至少输出：

- 用例名称和被执行的 HQL；
- 字段数量、列名、类型差异；
- 行数差异；
- 缺失行（预期有、实际没有）；
- 多余行（实际有、预期没有）；
- 重复行频次差异；
- 实际结果与预期结果的有序 diff；
- HiveServer2 日志定位入口。

CI 中禁止自动覆盖 expected 文件；更新黄金结果必须是显式的人工评审操作。

### 9.4 测试场景清单

每条加工 HQL 至少评估：

- 正常数据；
- 重复行、重复主键；
- NULL、空字符串、零值、负数、超大数值；
- Join 左表匹配、未匹配、一对多、多对多；
- 空输入表、单行输入；
- 跨天、跨月、时区与夏令时；
- 动态分区；
- 窗口函数排序、同值排序稳定性；
- 去重口径；
- 自定义 UDF 和特殊 SerDe；
- DECIMAL 舍入与溢出边界。

## 10. 第五步：执行与持续集成

### 10.1 本地运行

```bash
docker compose up -d
# 等待 HiveServer2 就绪
mvn test
docker compose down
```

若需要彻底清理本地元数据和仓库数据：

```bash
docker compose down -v
# 再按需清理 work/ 目录
```

Windows 下建议在 WSL2 中运行 Docker Compose 和 Maven，减少路径、脚本和文件权限问题。

### 10.2 CI 流程

1. 启动新的 Hive 容器和独立工作目录；
2. 轮询或自动重试等待 HiveServer2 就绪，不使用固定 `sleep`；
3. 执行冒烟查询；
4. 运行全部黄金数据集用例；
5. 失败时保存实际结果、预期结果 diff 和容器日志；
6. 结束后清理容器和临时数据。

初期限定单线程执行。内嵌 Derby 和 HiveServer2 共享同一容器，不适合直接并行执行多个写测试；需要并行时，每个并行任务使用独立容器、独立端口和独立工作目录。

## 11. 实施顺序

1. 确认生产 Hive、Hadoop、Tez、JDK 版本以及 HQL 使用的特性。
2. 启动同版本 HiveServer2 本地模式，跑通冒烟查询。
3. 选定一条核心加工 HQL，编写输入、建表、预期输出和选项文件。
4. 实现 JDBC 执行器、类型解析和无序多重集合比对。
5. 人工复核预期结果，确认测试能发现故意引入的错误 HQL。
6. 补齐边界场景，冻结黄金数据集。
7. 接入持续集成，并保留少量真实集群冒烟验证。

## 12. 风险与待确认事项

- [ ] 生产 Hive/Hadoop/Tez/JDK 的准确版本尚未确认；
- [ ] 实际生产是否使用 Tez、MapReduce 或其他执行引擎尚未确认；
- [ ] 输入数据格式、分区方式、UDF/SerDe、Hive 事务表或 Iceberg 依赖尚未确认；
- [ ] 示例使用 `DECIMAL(22,2)` 作为 SUM 预期类型，需按实际 Hive 版本和查询计划核实；
- [ ] Docker 镜像标签、挂载配置和 Tez Local Mode 需在目标机器实际启动验证；
- [ ] 当前只保存方案文档，尚未生成可运行的 Maven/JUnit 工程。

## 13. 参考资料

- [Apache Hive：Setting Up Hive with Docker](https://hive.apache.org/docs/latest/admin/setting-up-hive-with-docker/)
- [Apache Tez：Local Mode](https://tez.apache.org/localmode.html)
- [Apache Hive：HiveServer2 Overview](https://hive.apache.org/docs/latest/user/hiveserver2-overview/)
- [Apache Hive：Downloads](https://hive.apache.org/downloads.html)
- [Apache Hive：Query File Test（qtest）](https://hive.apache.org/development/qtest)
