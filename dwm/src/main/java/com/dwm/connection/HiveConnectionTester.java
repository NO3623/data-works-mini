package com.dwm.connection;

import com.dwm.common.SensitiveTextSanitizer;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.Driver;
import java.sql.Statement;
import java.util.Properties;

@Component
public class HiveConnectionTester {

    private static final int TIMEOUT_SECONDS = 5;

    private final HiveDriverLoader driverLoader;

    public HiveConnectionTester(HiveDriverLoader driverLoader) {
        this.driverLoader = driverLoader;
    }

    /** 连接测试入口（保持原有布尔语义不变）。 */
    public boolean test(String jdbcUrl, String username, String password) {
        return probe(jdbcUrl, username, password).up();
    }

    /** 探活：返回是否可达、实际耗时与脱敏后的错误摘要；不抛出异常、不泄露凭据。 */
    public HiveProbeResult probe(String jdbcUrl, String username, String password) {
        long started = System.nanoTime();
        try {
            Driver driver = driverLoader.newDriver();
            Properties connectionProperties = new Properties();
            if (username != null && !username.isBlank()) {
                connectionProperties.setProperty("user", username);
            }
            if (password != null && !password.isBlank()) {
                connectionProperties.setProperty("password", password);
            }
            Connection connection = driver.connect(jdbcUrl, connectionProperties);
            if (connection == null) {
                return new HiveProbeResult(false, elapsedMs(started), "Hive 驱动拒绝建立连接");
            }
            try (Connection ignored = connection;
                 Statement statement = connection.createStatement()) {
                statement.setQueryTimeout(TIMEOUT_SECONDS);
                statement.execute("SELECT 1");
                return new HiveProbeResult(true, elapsedMs(started), null);
            }
        } catch (Exception ex) {
            // Never log or return the URL / raw exception: they may carry credentials.
            String summary = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            return new HiveProbeResult(false, elapsedMs(started), SensitiveTextSanitizer.sanitize(summary));
        }
    }

    private static long elapsedMs(long startedNanos) {
        return Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
    }
}
