package com.dwm.catalog;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import com.dwm.connection.ClusterConnection;
import com.dwm.connection.ConnectionCryptoService;
import com.dwm.connection.HiveDriverLoader;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.Driver;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * 直接通过团队登记的 JDBC 连接浏览 Hive 元数据（SHOW/DESCRIBE）。
 * 凭据只在 {@link ConnectionCryptoService#decrypt} 内短生命周期使用，
 * 失败统一转为 HIVE_UNAVAILABLE，不把 URL、密码或原始异常带入响应/日志/异常消息。
 */
@Component
public class JdbcCatalogMetadataClient implements CatalogMetadataClient {

    private static final Pattern IDENTIFIER = Pattern.compile("^[A-Za-z0-9_]+$");
    private static final String HIVE_ERROR_MESSAGE = "Hive 不可达或元数据查询失败";

    private final HiveDriverLoader driverLoader;
    private final ConnectionCryptoService cryptoService;
    private final DwmProperties properties;

    public JdbcCatalogMetadataClient(HiveDriverLoader driverLoader,
                                     ConnectionCryptoService cryptoService,
                                     DwmProperties properties) {
        this.driverLoader = driverLoader;
        this.cryptoService = cryptoService;
        this.properties = properties;
    }

    @Override
    public List<String> listDatabases(ClusterConnection connection) {
        return execute(connection, jdbc -> queryStrings(jdbc, "SHOW DATABASES"));
    }

    @Override
    public List<String> listTables(ClusterConnection connection, String database) {
        return execute(connection, jdbc ->
                queryStrings(jdbc, "SHOW TABLES IN " + quote(database)));
    }

    @Override
    public List<CatalogViews.ColumnInfo> listColumns(ClusterConnection connection, String database, String table) {
        return execute(connection, jdbc -> {
            String sql = "DESCRIBE " + quote(database) + "." + quote(table);
            List<CatalogViews.ColumnInfo> columns = new ArrayList<>();
            try (Statement statement = jdbc.createStatement()) {
                statement.setQueryTimeout(queryTimeoutSeconds());
                try (ResultSet rs = statement.executeQuery(sql)) {
                    ResultSetMetaData meta = rs.getMetaData();
                    int columnCount = meta.getColumnCount();
                    while (rs.next()) {
                        String name = rs.getString(1);
                        if (name == null) {
                            continue;
                        }
                        String trimmed = name.trim();
                        if (trimmed.startsWith("#")) {
                            // Hive DESCRIBE 在分区字段前输出 "# Partition Information" 等注释行。
                            if (trimmed.toLowerCase(Locale.ROOT).contains("partition")) {
                                break;
                            }
                            continue;
                        }
                        if (trimmed.isEmpty()) {
                            continue;
                        }
                        String type = columnCount >= 2 ? rs.getString(2) : null;
                        String comment = columnCount >= 3 ? rs.getString(3) : null;
                        columns.add(new CatalogViews.ColumnInfo(trimmed, type, comment));
                    }
                }
            }
            return columns;
        });
    }

    @Override
    public List<String> listPartitions(ClusterConnection connection, String database, String table) {
        return execute(connection, jdbc -> {
            String sql = "SHOW PARTITIONS " + quote(database) + "." + quote(table);
            try (Statement statement = jdbc.createStatement()) {
                statement.setQueryTimeout(queryTimeoutSeconds());
                try (ResultSet rs = statement.executeQuery(sql)) {
                    List<String> partitions = new ArrayList<>();
                    while (rs.next()) {
                        String value = rs.getString(1);
                        if (value != null && !value.isBlank()) {
                            partitions.add(value.trim());
                        }
                    }
                    return partitions;
                }
            } catch (SQLException ex) {
                if (ex.getMessage() != null
                        && ex.getMessage().toLowerCase(Locale.ROOT).contains("not a partitioned")) {
                    return List.of();
                }
                throw ex;
            }
        });
    }

    @Override
    public String showCreateTable(ClusterConnection connection, String database, String table) {
        return execute(connection, jdbc -> {
            List<String> lines = queryStrings(jdbc,
                    "SHOW CREATE TABLE " + quote(database) + "." + quote(table));
            return String.join("\n", lines);
        });
    }

    private <T> T execute(ClusterConnection connection, SqlWork<T> work) {
        if (connection == null) {
            throw new DwmException(ErrorCode.HIVE_UNAVAILABLE, HIVE_ERROR_MESSAGE);
        }
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try {
            Driver driver = driverLoader.newDriver();
            ClassLoader isolated = driver.getClass().getClassLoader();
            if (isolated != null) {
                Thread.currentThread().setContextClassLoader(isolated);
            }
            Properties connectionProperties = new Properties();
            if (connection.getUsername() != null && !connection.getUsername().isBlank()) {
                connectionProperties.setProperty("user", connection.getUsername());
            }
            String password = cryptoService.decrypt(connection.getTeamId(), connection.getKeyVersion(),
                    connection.getPasswordEnc());
            if (password != null && !password.isBlank()) {
                connectionProperties.setProperty("password", password);
            }
            ClassLoader contextBeforeConnect = Thread.currentThread().getContextClassLoader();
            Connection jdbcConnection = driver.connect(connection.getJdbcUrl(), connectionProperties);
            if (jdbcConnection == null) {
                throw new DwmException(ErrorCode.HIVE_UNAVAILABLE, HIVE_ERROR_MESSAGE);
            }
            try (Connection ignored = jdbcConnection) {
                Thread.currentThread().setContextClassLoader(contextBeforeConnect);
                return work.apply(jdbcConnection);
            }
        } catch (DwmException ex) {
            throw ex;
        } catch (Exception ex) {
            // 原始异常可能包含 JDBC URL/凭据，这里只返回稳定的降级错误。
            throw new DwmException(ErrorCode.HIVE_UNAVAILABLE, HIVE_ERROR_MESSAGE);
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    private List<String> queryStrings(Connection jdbc, String sql) throws SQLException {
        try (Statement statement = jdbc.createStatement()) {
            statement.setQueryTimeout(queryTimeoutSeconds());
            try (ResultSet rs = statement.executeQuery(sql)) {
                List<String> values = new ArrayList<>();
                while (rs.next()) {
                    String value = rs.getString(1);
                    if (value != null && !value.isBlank()) {
                        values.add(value.trim());
                    }
                }
                return values;
            }
        }
    }

    private int queryTimeoutSeconds() {
        return Math.max(1, properties.getCatalog().getQueryTimeoutSec());
    }

    private static String quote(String identifier) {
        if (identifier == null || !IDENTIFIER.matcher(identifier).matches()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "非法标识符");
        }
        return "`" + identifier + "`";
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T apply(Connection jdbc) throws Exception;
    }
}
