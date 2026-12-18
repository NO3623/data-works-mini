package com.dwm.execution;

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
import java.sql.SQLRecoverableException;
import java.sql.SQLTimeoutException;
import java.sql.SQLTransientException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/** Executes one task's statements through the isolated Hive driver. */
@Component
public class HiveExecutionRunner {

    private final HiveDriverLoader driverLoader;
    private final ConnectionCryptoService cryptoService;
    private final ResultCollector resultCollector;
    private final ActiveStatementRegistry activeStatements;
    private final DwmProperties properties;

    public HiveExecutionRunner(HiveDriverLoader driverLoader,
                               ConnectionCryptoService cryptoService,
                               ResultCollector resultCollector,
                               ActiveStatementRegistry activeStatements,
                               DwmProperties properties) {
        this.driverLoader = driverLoader;
        this.cryptoService = cryptoService;
        this.resultCollector = resultCollector;
        this.activeStatements = activeStatements;
        this.properties = properties;
    }

    public ExecutionResult execute(ExecutionTask task, ClusterConnection connection, List<String> statements) {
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
                throw new HiveExecutionException(ErrorCode.INTERNAL_ERROR, "Hive 驱动拒绝建立连接", false, false);
            }
            try (Connection ignored = jdbcConnection) {
                Thread.currentThread().setContextClassLoader(contextBeforeConnect);
                return runStatements(task, jdbcConnection, statements);
            }
        } catch (HiveExecutionException ex) {
            throw ex;
        } catch (SQLTimeoutException ex) {
            throw new HiveExecutionException(ErrorCode.TIMEOUT, shorten(ex.getMessage()), false, true, ex);
        } catch (SQLException ex) {
            boolean retryable = isRetryable(ex);
            throw new HiveExecutionException(ErrorCode.INTERNAL_ERROR, shorten(ex.getMessage()), retryable, false, ex);
        } catch (Exception ex) {
            throw new HiveExecutionException(ErrorCode.INTERNAL_ERROR, shorten(ex.getMessage()), false, false, ex);
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    private ExecutionResult runStatements(ExecutionTask task, Connection connection, List<String> statements)
            throws SQLException {
        ResultCollector.Collector collector = resultCollector.newCollector();
        int queryTimeout = (int) properties.getExecution().getQueryTimeoutSec();
        for (String statementText : statements) {
            if (collector.isFull()) {
                break;
            }
            Statement statement = connection.createStatement();
            try {
                statement.setQueryTimeout(queryTimeout);
                activeStatements.register(task.getId(), statement);
                boolean hasResultSet = statement.execute(statementText);
                boolean first = true;
                while ((first && hasResultSet) || (!first && statement.getMoreResults())) {
                    first = false;
                    collectResultSet(statement.getResultSet(), collector);
                    if (collector.isFull()) {
                        break;
                    }
                }
            } finally {
                activeStatements.remove(task.getId(), statement);
                statement.close();
            }
        }
        return collector.build(task.getId());
    }

    private void collectResultSet(ResultSet resultSet, ResultCollector.Collector collector) throws SQLException {
        if (resultSet == null) {
            return;
        }
        try (ResultSet ignored = resultSet) {
            ResultSetMetaData metaData = resultSet.getMetaData();
            int columnCount = metaData.getColumnCount();
            List<String> labels = new ArrayList<>(columnCount);
            for (int i = 1; i <= columnCount; i++) {
                String label = metaData.getColumnLabel(i);
                labels.add(label == null || label.isBlank() ? "column" + i : label);
            }
            while (resultSet.next() && !collector.isFull()) {
                Object[] values = new Object[columnCount];
                for (int i = 1; i <= columnCount; i++) {
                    values[i - 1] = resultSet.getObject(i);
                }
                collector.addRow(labels, values);
            }
        }
    }

    private static boolean isRetryable(SQLException ex) {
        if (ex instanceof SQLTimeoutException) {
            return false;
        }
        if (ex instanceof SQLTransientException || ex instanceof SQLRecoverableException) {
            return true;
        }
        String message = ex.getMessage() == null ? "" : ex.getMessage().toLowerCase(Locale.ROOT);
        return message.contains("connection refused")
                || message.contains("broken pipe")
                || message.contains("connection reset")
                || message.contains("ttransportexception")
                || message.contains("could not open client transport");
    }

    private static String shorten(String message) {
        if (message == null || message.isBlank()) {
            return "Hive 执行失败";
        }
        return message.length() <= 1000 ? message : message.substring(0, 1000);
    }
}
