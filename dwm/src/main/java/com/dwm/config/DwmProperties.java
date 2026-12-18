package com.dwm.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.List;

@Validated
@ConfigurationProperties(prefix = "dwm")
public class DwmProperties {

    @Valid
    private ExecutionProperties execution = new ExecutionProperties();

    @Valid
    private AuthProperties auth = new AuthProperties();

    @Valid
    private CryptoProperties crypto = new CryptoProperties();

    @Valid
    private ConnectionProperties connections = new ConnectionProperties();

    @Valid
    private DagProperties dag = new DagProperties();

    @Valid
    private HiveProperties hive = new HiveProperties();

    @Valid
    private MonitorProperties monitor = new MonitorProperties();

    @Valid
    private CatalogProperties catalog = new CatalogProperties();

    public ExecutionProperties getExecution() {
        return execution;
    }

    public void setExecution(ExecutionProperties execution) {
        this.execution = execution;
    }

    public AuthProperties getAuth() {
        return auth;
    }

    public void setAuth(AuthProperties auth) {
        this.auth = auth;
    }

    public CryptoProperties getCrypto() {
        return crypto;
    }

    public void setCrypto(CryptoProperties crypto) {
        this.crypto = crypto;
    }

    public ConnectionProperties getConnections() {
        return connections;
    }

    public void setConnections(ConnectionProperties connections) {
        this.connections = connections;
    }

    public DagProperties getDag() {
        return dag;
    }

    public void setDag(DagProperties dag) {
        this.dag = dag;
    }

    public HiveProperties getHive() {
        return hive;
    }

    public void setHive(HiveProperties hive) {
        this.hive = hive;
    }

    public MonitorProperties getMonitor() {
        return monitor;
    }

    public void setMonitor(MonitorProperties monitor) {
        this.monitor = monitor;
    }

    public CatalogProperties getCatalog() {
        return catalog;
    }

    public void setCatalog(CatalogProperties catalog) {
        this.catalog = catalog;
    }

    public static class ExecutionProperties {

        @Min(value = 1, message = "dwm.execution.max-concurrent 最小为 1")
        @Max(value = 3, message = "dwm.execution.max-concurrent 最大为 3")
        private int maxConcurrent = 1;

        @Min(value = 1, message = "dwm.execution.write-concurrency 固定为 1")
        @Max(value = 1, message = "dwm.execution.write-concurrency 固定为 1")
        private int writeConcurrency = 1;

        @Min(value = 1, message = "dwm.execution.connection-pool-size 必须为正数")
        private int connectionPoolSize = 4;

        @Min(value = 1, message = "dwm.execution.per-cluster-limit 必须为正数")
        private int perClusterLimit = 3;

        @Min(value = 1, message = "dwm.execution.per-team-limit 必须为正数")
        private int perTeamLimit = 3;

        @Min(value = 1, message = "dwm.execution.per-repository-limit 必须为正数")
        private int perRepositoryLimit = 3;

        @Min(value = 1, message = "dwm.execution.per-dag-parallel 必须为正数")
        private int perDagParallel = 3;

        @Min(value = 1, message = "dwm.execution.per-cluster-queue-max 必须为正数")
        private int perClusterQueueMax = 50;

        @Min(value = 1, message = "dwm.execution.per-team-queue-max 必须为正数")
        private int perTeamQueueMax = 10;

        @Min(value = 1, message = "dwm.execution.query-timeout-sec 必须为正数")
        private long queryTimeoutSec = 600;

        @Min(value = 1, message = "dwm.execution.lock-wait-sec 必须为正数")
        private long lockWaitSec = 60;

        @Min(value = 1, message = "dwm.execution.lock-wait-write-sec 必须为正数")
        private long lockWaitWriteSec = 300;

        @Min(value = 1, message = "dwm.execution.lock-wait-total-sec 必须为正数")
        private long lockWaitTotalSec = 600;

        @Min(value = 1, message = "dwm.execution.lock-heartbeat-sec 必须为正数")
        private long lockHeartbeatSec = 10;

        @Min(value = 0, message = "dwm.execution.max-retries 不能为负数")
        private int maxRetries = 1;

        @Min(value = 0, message = "dwm.execution.retry-backoff-sec 不能为负数")
        private long retryBackoffSec = 30;

        @Valid
        private ResultProperties result = new ResultProperties();

        public int getMaxConcurrent() {
            return maxConcurrent;
        }

        public void setMaxConcurrent(int maxConcurrent) {
            this.maxConcurrent = maxConcurrent;
        }

        public int getWriteConcurrency() {
            return writeConcurrency;
        }

        public void setWriteConcurrency(int writeConcurrency) {
            this.writeConcurrency = writeConcurrency;
        }

        public int getConnectionPoolSize() {
            return connectionPoolSize;
        }

        public void setConnectionPoolSize(int connectionPoolSize) {
            this.connectionPoolSize = connectionPoolSize;
        }

        public int getPerClusterLimit() {
            return perClusterLimit;
        }

        public void setPerClusterLimit(int perClusterLimit) {
            this.perClusterLimit = perClusterLimit;
        }

        public int getPerTeamLimit() {
            return perTeamLimit;
        }

        public void setPerTeamLimit(int perTeamLimit) {
            this.perTeamLimit = perTeamLimit;
        }

        public int getPerRepositoryLimit() {
            return perRepositoryLimit;
        }

        public void setPerRepositoryLimit(int perRepositoryLimit) {
            this.perRepositoryLimit = perRepositoryLimit;
        }

        public int getPerDagParallel() {
            return perDagParallel;
        }

        public void setPerDagParallel(int perDagParallel) {
            this.perDagParallel = perDagParallel;
        }

        public int getPerClusterQueueMax() {
            return perClusterQueueMax;
        }

        public void setPerClusterQueueMax(int perClusterQueueMax) {
            this.perClusterQueueMax = perClusterQueueMax;
        }

        public int getPerTeamQueueMax() {
            return perTeamQueueMax;
        }

        public void setPerTeamQueueMax(int perTeamQueueMax) {
            this.perTeamQueueMax = perTeamQueueMax;
        }

        public long getQueryTimeoutSec() {
            return queryTimeoutSec;
        }

        public void setQueryTimeoutSec(long queryTimeoutSec) {
            this.queryTimeoutSec = queryTimeoutSec;
        }

        public long getLockWaitSec() {
            return lockWaitSec;
        }

        public void setLockWaitSec(long lockWaitSec) {
            this.lockWaitSec = lockWaitSec;
        }

        public long getLockWaitWriteSec() {
            return lockWaitWriteSec;
        }

        public void setLockWaitWriteSec(long lockWaitWriteSec) {
            this.lockWaitWriteSec = lockWaitWriteSec;
        }

        public long getLockWaitTotalSec() {
            return lockWaitTotalSec;
        }

        public void setLockWaitTotalSec(long lockWaitTotalSec) {
            this.lockWaitTotalSec = lockWaitTotalSec;
        }

        public long getLockHeartbeatSec() {
            return lockHeartbeatSec;
        }

        public void setLockHeartbeatSec(long lockHeartbeatSec) {
            this.lockHeartbeatSec = lockHeartbeatSec;
        }

        public int getMaxRetries() {
            return maxRetries;
        }

        public void setMaxRetries(int maxRetries) {
            this.maxRetries = maxRetries;
        }

        public long getRetryBackoffSec() {
            return retryBackoffSec;
        }

        public void setRetryBackoffSec(long retryBackoffSec) {
            this.retryBackoffSec = retryBackoffSec;
        }

        public ResultProperties getResult() {
            return result;
        }

        public void setResult(ResultProperties result) {
            this.result = result;
        }
    }

    public static class ResultProperties {

        @Min(value = 1, message = "dwm.execution.result.max-rows 必须为正数")
        private int maxRows = 5000;

        @Min(value = 1, message = "dwm.execution.result.max-bytes 必须为正数")
        private long maxBytes = 5242880L;

        @Valid
        private PreviewProperties preview = new PreviewProperties();

        public int getMaxRows() {
            return maxRows;
        }

        public void setMaxRows(int maxRows) {
            this.maxRows = maxRows;
        }

        public long getMaxBytes() {
            return maxBytes;
        }

        public void setMaxBytes(long maxBytes) {
            this.maxBytes = maxBytes;
        }

        public PreviewProperties getPreview() {
            return preview;
        }

        public void setPreview(PreviewProperties preview) {
            this.preview = preview;
        }
    }

    public static class PreviewProperties {

        @Min(value = 1, message = "dwm.execution.result.preview.max-rows 必须为正数")
        private int maxRows = 500;

        @Min(value = 1, message = "dwm.execution.result.preview.max-bytes 必须为正数")
        private long maxBytes = 1048576L;

        public int getMaxRows() {
            return maxRows;
        }

        public void setMaxRows(int maxRows) {
            this.maxRows = maxRows;
        }

        public long getMaxBytes() {
            return maxBytes;
        }

        public void setMaxBytes(long maxBytes) {
            this.maxBytes = maxBytes;
        }
    }

    public static class AuthProperties {

        private boolean registerEnabled = true;

        private boolean ssoEnabled = false;

        private boolean localLoginEnabled = true;

        @Min(value = 0, message = "dwm.auth.login-max-failures 不能为负数")
        private int loginMaxFailures = 0;

        @Min(value = 1, message = "dwm.auth.session-idle-minutes 必须为正数")
        private int sessionIdleMinutes = 60;

        @Min(value = 1, message = "dwm.auth.team-role-cache-ttl-sec 必须为正数")
        private long teamRoleCacheTtlSec = 60;

        @Min(value = 1, message = "dwm.auth.login-failure-window-sec 必须为正数")
        private long loginFailureWindowSec = 60;

        public boolean isRegisterEnabled() {
            return registerEnabled;
        }

        public void setRegisterEnabled(boolean registerEnabled) {
            this.registerEnabled = registerEnabled;
        }

        public boolean isSsoEnabled() {
            return ssoEnabled;
        }

        public void setSsoEnabled(boolean ssoEnabled) {
            this.ssoEnabled = ssoEnabled;
        }

        public boolean isLocalLoginEnabled() {
            return localLoginEnabled;
        }

        public void setLocalLoginEnabled(boolean localLoginEnabled) {
            this.localLoginEnabled = localLoginEnabled;
        }

        public int getLoginMaxFailures() {
            return loginMaxFailures;
        }

        public void setLoginMaxFailures(int loginMaxFailures) {
            this.loginMaxFailures = loginMaxFailures;
        }

        public int getSessionIdleMinutes() {
            return sessionIdleMinutes;
        }

        public void setSessionIdleMinutes(int sessionIdleMinutes) {
            this.sessionIdleMinutes = sessionIdleMinutes;
        }

        public long getTeamRoleCacheTtlSec() {
            return teamRoleCacheTtlSec;
        }

        public void setTeamRoleCacheTtlSec(long teamRoleCacheTtlSec) {
            this.teamRoleCacheTtlSec = teamRoleCacheTtlSec;
        }

        public long getLoginFailureWindowSec() {
            return loginFailureWindowSec;
        }

        public void setLoginFailureWindowSec(long loginFailureWindowSec) {
            this.loginFailureWindowSec = loginFailureWindowSec;
        }
    }

    public static class CryptoProperties {

        @NotBlank(message = "dwm.crypto.master-key 必须配置 DWM_SECRETS_MASTER_KEY")
        @Pattern(regexp = "^[A-Za-z0-9+/]{43}=?$",
                message = "dwm.crypto.master-key 必须是 32 字节密钥的 Base64 编码")
        private String masterKey;

        @Pattern(regexp = "^$|^[A-Za-z0-9+/]{43}=?$",
                message = "dwm.crypto.previous-key 必须是空值或 32 字节密钥的 Base64 编码")
        private String previousKey = "";

        @Min(value = 1, message = "dwm.crypto.key-version 必须为正数")
        private int keyVersion = 1;

        public String getMasterKey() {
            return masterKey;
        }

        public void setMasterKey(String masterKey) {
            this.masterKey = masterKey;
        }

        public String getPreviousKey() {
            return previousKey;
        }

        public void setPreviousKey(String previousKey) {
            this.previousKey = previousKey;
        }

        public int getKeyVersion() {
            return keyVersion;
        }

        public void setKeyVersion(int keyVersion) {
            this.keyVersion = keyVersion;
        }
    }

    public static class ConnectionProperties {

        @NotEmpty(message = "dwm.connections.allowed-hosts 不能为空")
        private List<String> allowedHosts = new ArrayList<>(List.of(
                "host.docker.internal:10000",
                "localhost:10000",
                "127.0.0.1:10000"
        ));

        public List<String> getAllowedHosts() {
            return allowedHosts;
        }

        public void setAllowedHosts(List<String> allowedHosts) {
            this.allowedHosts = allowedHosts;
        }
    }

    public static class DagProperties {

        @Min(value = 1, message = "dwm.dag.max-depth 必须为正数")
        private int maxDepth = 20;

        @Min(value = 1, message = "dwm.dag.max-nodes 必须为正数")
        private int maxNodes = 50;

        public int getMaxDepth() {
            return maxDepth;
        }

        public void setMaxDepth(int maxDepth) {
            this.maxDepth = maxDepth;
        }

        public int getMaxNodes() {
            return maxNodes;
        }

        public void setMaxNodes(int maxNodes) {
            this.maxNodes = maxNodes;
        }
    }

    public static class HiveProperties {

        @NotBlank(message = "dwm.hive.jdbc-url 不能为空")
        private String jdbcUrl = "jdbc:hive2://127.0.0.1:10000/default";

        @NotBlank(message = "dwm.hive.driver-jar-path 不能为空")
        private String driverJarPath = "target/hive-driver/hive-jdbc-3.1.3-standalone.jar";

        public String getJdbcUrl() {
            return jdbcUrl;
        }

        public void setJdbcUrl(String jdbcUrl) {
            this.jdbcUrl = jdbcUrl;
        }

        public String getDriverJarPath() {
            return driverJarPath;
        }

        public void setDriverJarPath(String driverJarPath) {
            this.driverJarPath = driverJarPath;
        }
    }

    /** M8 监控：JDBC 探活、DAG 卡住阈值、每团队活跃告警阈值与 HS2 堆压力保护。 */
    public static class MonitorProperties {

        @Min(value = 1, message = "dwm.monitor.probe-interval-sec 必须为正数")
        private int probeIntervalSec = 30;

        @Min(value = 1, message = "dwm.monitor.dag-stuck-sec 必须为正数")
        private long dagStuckSec = 900;

        /** 最终裁定：每团队活跃任务 > 3 才告警（不再使用旧值 > 2）。 */
        @Min(value = 1, message = "dwm.monitor.team-active-warn-threshold 必须为正数")
        private int teamActiveWarnThreshold = 3;

        @Valid
        private HeapProperties heap = new HeapProperties();

        public int getProbeIntervalSec() {
            return probeIntervalSec;
        }

        public void setProbeIntervalSec(int probeIntervalSec) {
            this.probeIntervalSec = probeIntervalSec;
        }

        public long getDagStuckSec() {
            return dagStuckSec;
        }

        public void setDagStuckSec(long dagStuckSec) {
            this.dagStuckSec = dagStuckSec;
        }

        public int getTeamActiveWarnThreshold() {
            return teamActiveWarnThreshold;
        }

        public void setTeamActiveWarnThreshold(int teamActiveWarnThreshold) {
            this.teamActiveWarnThreshold = teamActiveWarnThreshold;
        }

        public HeapProperties getHeap() {
            return heap;
        }

        public void setHeap(HeapProperties heap) {
            this.heap = heap;
        }
    }

    public static class HeapProperties {

        private boolean enabled = true;

        @Min(value = 1, message = "dwm.monitor.heap.jmx-port 必须为合法端口")
        @Max(value = 65535, message = "dwm.monitor.heap.jmx-port 必须为合法端口")
        private int jmxPort = 10002;

        @Min(value = 100, message = "dwm.monitor.heap.probe-timeout-ms 最小为 100")
        private int probeTimeoutMs = 2000;

        @DecimalMin(value = "0.0", message = "dwm.monitor.heap.warn-threshold 必须在 0-1 之间")
        @DecimalMax(value = "1.0", message = "dwm.monitor.heap.warn-threshold 必须在 0-1 之间")
        private double warnThreshold = 0.75;

        @DecimalMin(value = "0.0", message = "dwm.monitor.heap.block-threshold 必须在 0-1 之间")
        @DecimalMax(value = "1.0", message = "dwm.monitor.heap.block-threshold 必须在 0-1 之间")
        private double blockThreshold = 0.90;

        @Min(value = 0, message = "dwm.monitor.heap.warn-duration-sec 不能为负数")
        private long warnDurationSec = 300;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getJmxPort() {
            return jmxPort;
        }

        public void setJmxPort(int jmxPort) {
            this.jmxPort = jmxPort;
        }

        public int getProbeTimeoutMs() {
            return probeTimeoutMs;
        }

        public void setProbeTimeoutMs(int probeTimeoutMs) {
            this.probeTimeoutMs = probeTimeoutMs;
        }

        public double getWarnThreshold() {
            return warnThreshold;
        }

        public void setWarnThreshold(double warnThreshold) {
            this.warnThreshold = warnThreshold;
        }

        public double getBlockThreshold() {
            return blockThreshold;
        }

        public void setBlockThreshold(double blockThreshold) {
            this.blockThreshold = blockThreshold;
        }

        public long getWarnDurationSec() {
            return warnDurationSec;
        }

        public void setWarnDurationSec(long warnDurationSec) {
            this.warnDurationSec = warnDurationSec;
        }
    }

    /** M7 元数据缓存与采样上限。 */
    public static class CatalogProperties {

        @Min(value = 1, message = "dwm.catalog.metadata-cache-ttl-sec 必须为正数")
        private long metadataCacheTtlSec = 60;

        @Min(value = 1, message = "dwm.catalog.sample-default-limit 必须为正数")
        private int sampleDefaultLimit = 100;

        @Min(value = 1, message = "dwm.catalog.sample-max-limit 必须为正数")
        private int sampleMaxLimit = 500;

        @Min(value = 1, message = "dwm.catalog.query-timeout-sec 必须为正数")
        private int queryTimeoutSec = 5;

        public long getMetadataCacheTtlSec() {
            return metadataCacheTtlSec;
        }

        public void setMetadataCacheTtlSec(long metadataCacheTtlSec) {
            this.metadataCacheTtlSec = metadataCacheTtlSec;
        }

        public int getSampleDefaultLimit() {
            return sampleDefaultLimit;
        }

        public void setSampleDefaultLimit(int sampleDefaultLimit) {
            this.sampleDefaultLimit = sampleDefaultLimit;
        }

        public int getSampleMaxLimit() {
            return sampleMaxLimit;
        }

        public void setSampleMaxLimit(int sampleMaxLimit) {
            this.sampleMaxLimit = sampleMaxLimit;
        }

        public int getQueryTimeoutSec() {
            return queryTimeoutSec;
        }

        public void setQueryTimeoutSec(int queryTimeoutSec) {
            this.queryTimeoutSec = queryTimeoutSec;
        }
    }
}
