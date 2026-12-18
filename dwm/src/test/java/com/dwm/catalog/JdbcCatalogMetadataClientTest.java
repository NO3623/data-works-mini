package com.dwm.catalog;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import com.dwm.connection.ClusterConnection;
import com.dwm.connection.ConnectionCryptoService;
import com.dwm.connection.HiveDriverLoader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.sql.Connection;
import java.sql.Driver;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JdbcCatalogMetadataClientTest {

    @Mock private HiveDriverLoader driverLoader;
    @Mock private ConnectionCryptoService cryptoService;
    @Mock private Driver driver;
    @Mock private Connection jdbc;
    @Mock private Statement statement;

    private JdbcCatalogMetadataClient client;
    private ClusterConnection connection;

    @BeforeEach
    void setUp() throws Exception {
        client = new JdbcCatalogMetadataClient(driverLoader, cryptoService, new DwmProperties());
        connection = new ClusterConnection();
        connection.setId(1L);
        connection.setTeamId(3L);
        connection.setJdbcUrl("jdbc:hive2://127.0.0.1:10000/default");
        connection.setUsername("hive");
        connection.setPasswordEnc("enc");
        connection.setKeyVersion(1);
        lenient().when(driverLoader.newDriver()).thenReturn(driver);
        lenient().when(driver.connect(anyString(), any(Properties.class))).thenReturn(jdbc);
        lenient().when(jdbc.createStatement()).thenReturn(statement);
        lenient().when(cryptoService.decrypt(3L, 1, "enc")).thenReturn("PlainPw@1");
    }

    @Test
    void listDatabasesDecryptsInsideAndBindsCredentialsOnlyToDriver() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(statement.executeQuery("SHOW DATABASES")).thenReturn(rs);
        when(rs.next()).thenReturn(true, true, false);
        when(rs.getString(1)).thenReturn("tst_a", "tst_b");

        List<String> databases = client.listDatabases(connection);
        assertThat(databases).containsExactly("tst_a", "tst_b");
        verify(cryptoService).decrypt(3L, 1, "enc");
        verify(statement).setQueryTimeout(5);
        ArgumentCaptor<Properties> propsCaptor = ArgumentCaptor.forClass(Properties.class);
        verify(driver).connect(eq("jdbc:hive2://127.0.0.1:10000/default"), propsCaptor.capture());
        assertThat(propsCaptor.getValue().getProperty("user")).isEqualTo("hive");
        assertThat(propsCaptor.getValue().getProperty("password")).isEqualTo("PlainPw@1");
    }

    @Test
    void connectionFailureDegradesToHiveUnavailableWithoutLeakingSecrets() throws Exception {
        when(driver.connect(anyString(), any(Properties.class))).thenThrow(
                new RuntimeException("jdbc:hive2://127.0.0.1:10000/default;password=PlainPw@1 refused"));

        assertThatThrownBy(() -> client.listDatabases(connection))
                .isInstanceOf(DwmException.class)
                .satisfies(ex -> {
                    DwmException dwm = (DwmException) ex;
                    assertThat(dwm.getErrorCode()).isEqualTo(ErrorCode.HIVE_UNAVAILABLE);
                    assertThat(dwm.getErrorCode().getHttpStatus()).isEqualTo(503);
                    assertThat(dwm.getMessage()).isEqualTo("Hive 不可达或元数据查询失败")
                            .doesNotContain("PlainPw@1")
                            .doesNotContain("127.0.0.1");
                });
    }

    @Test
    void describeParsesColumnsAndStopsAtPartitionInformation() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        java.sql.ResultSetMetaData metaData = mock(java.sql.ResultSetMetaData.class);
        when(statement.executeQuery("DESCRIBE `team_a`.`t1`")).thenReturn(rs);
        when(rs.getMetaData()).thenReturn(metaData);
        when(metaData.getColumnCount()).thenReturn(3);
        when(rs.next()).thenReturn(true, true, true, true, false);
        when(rs.getString(1)).thenReturn("# col_name", "id", "name", "# Partition Information");
        when(rs.getString(2)).thenReturn("bigint", "string");
        when(rs.getString(3)).thenReturn("主键", "名称");

        List<CatalogViews.ColumnInfo> columns = client.listColumns(connection, "team_a", "t1");
        assertThat(columns).hasSize(2);
        assertThat(columns.get(0)).isEqualTo(new CatalogViews.ColumnInfo("id", "bigint", "主键"));
        assertThat(columns.get(1)).isEqualTo(new CatalogViews.ColumnInfo("name", "string", "名称"));
    }

    @Test
    void nonPartitionedTableReturnsEmptyPartitionsAndDdlJoinsRows() throws Exception {
        when(statement.executeQuery("SHOW PARTITIONS `team_a`.`t1`"))
                .thenThrow(new SQLException("Table t1 is not a partitioned table"));
        assertThat(client.listPartitions(connection, "team_a", "t1")).isEmpty();

        ResultSet rs = mock(ResultSet.class);
        when(statement.executeQuery("SHOW CREATE TABLE `team_a`.`t1`")).thenReturn(rs);
        when(rs.next()).thenReturn(true, true, false);
        when(rs.getString(1)).thenReturn("CREATE TABLE t1 (id bigint)", "COMMENT 'x'");
        assertThat(client.showCreateTable(connection, "team_a", "t1"))
                .isEqualTo("CREATE TABLE t1 (id bigint)\nCOMMENT 'x'");
    }
}
