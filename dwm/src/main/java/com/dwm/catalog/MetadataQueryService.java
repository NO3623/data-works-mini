package com.dwm.catalog;

import com.dwm.common.ClockProvider;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.connection.ClusterConnection;
import com.dwm.connection.ClusterConnectionMapper;
import com.dwm.connection.ConnectionChangedEvent;
import com.dwm.security.AuditService;
import com.dwm.security.TeamAccessGuard;
import com.dwm.team.Team;
import com.dwm.team.TeamMapper;
import com.dwm.team.TeamRole;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * M7 元数据浏览：团队作用域校验、团队库前缀过滤、60 秒缓存与连接变更失效。
 * 注意：本类不开启事务——跨团队访问拒绝时需要先写入审计再抛出异常，若处于事务中审计会被回滚。
 */
@Service
public class MetadataQueryService {

    private final ClusterConnectionMapper connectionMapper;
    private final TeamMapper teamMapper;
    private final CatalogMetadataClient metadataClient;
    private final MetadataCache cache;
    private final TeamAccessGuard accessGuard;
    private final AuditService auditService;
    private final ClockProvider clockProvider;

    public MetadataQueryService(ClusterConnectionMapper connectionMapper,
                                TeamMapper teamMapper,
                                CatalogMetadataClient metadataClient,
                                MetadataCache cache,
                                TeamAccessGuard accessGuard,
                                AuditService auditService,
                                ClockProvider clockProvider) {
        this.connectionMapper = connectionMapper;
        this.teamMapper = teamMapper;
        this.metadataClient = metadataClient;
        this.cache = cache;
        this.accessGuard = accessGuard;
        this.auditService = auditService;
        this.clockProvider = clockProvider;
    }

    /** 连接修改/删除后立即失效该连接的元数据缓存。 */
    @EventListener
    public void onConnectionChanged(ConnectionChangedEvent event) {
        cache.invalidateConnection(event.connectionId());
    }

    public List<String> listDatabases(Long teamId, Long connectionId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        ClusterConnection connection = requireConnection(teamId, connectionId);
        Team team = requireTeam(teamId);
        String prefix = team.getCode().toLowerCase(Locale.ROOT) + "_";
        List<String> raw = cache.get(MetadataCache.key(connectionId, "databases"),
                () -> metadataClient.listDatabases(connection));
        return raw.stream()
                .filter(name -> name != null && name.toLowerCase(Locale.ROOT).startsWith(prefix))
                .sorted()
                .toList();
    }

    public List<String> listTables(Long teamId, Long connectionId, String database) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        ClusterConnection connection = requireConnection(teamId, connectionId);
        String db = CatalogIdentifiers.requireTeamPrefix(requireTeam(teamId), teamId, database,
                auditService, "METADATA_TABLES");
        List<String> tables = cache.get(MetadataCache.key(connectionId, "tables:" + db),
                () -> metadataClient.listTables(connection, db));
        return tables.stream().filter(name -> name != null && !name.isBlank()).sorted().toList();
    }

    public List<CatalogViews.ColumnInfo> listColumns(Long teamId, Long connectionId,
                                                     String database, String table) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        ClusterConnection connection = requireConnection(teamId, connectionId);
        String db = CatalogIdentifiers.requireTeamPrefix(requireTeam(teamId), teamId, database,
                auditService, "METADATA_COLUMNS");
        String tbl = CatalogIdentifiers.normalizeTable(table);
        return cache.get(MetadataCache.key(connectionId, "columns:" + db + "." + tbl),
                () -> metadataClient.listColumns(connection, db, tbl));
    }

    public List<String> listPartitions(Long teamId, Long connectionId, String database, String table) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        ClusterConnection connection = requireConnection(teamId, connectionId);
        String db = CatalogIdentifiers.requireTeamPrefix(requireTeam(teamId), teamId, database,
                auditService, "METADATA_PARTITIONS");
        String tbl = CatalogIdentifiers.normalizeTable(table);
        return cache.get(MetadataCache.key(connectionId, "partitions:" + db + "." + tbl),
                () -> metadataClient.listPartitions(connection, db, tbl));
    }

    public CatalogViews.DdlView showCreateTable(Long teamId, Long connectionId, String database, String table) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        ClusterConnection connection = requireConnection(teamId, connectionId);
        String db = CatalogIdentifiers.requireTeamPrefix(requireTeam(teamId), teamId, database,
                auditService, "METADATA_DDL");
        String tbl = CatalogIdentifiers.normalizeTable(table);
        String ddl = cache.get(MetadataCache.key(connectionId, "ddl:" + db + "." + tbl),
                () -> metadataClient.showCreateTable(connection, db, tbl));
        return new CatalogViews.DdlView(db, tbl, ddl);
    }

    private ClusterConnection requireConnection(Long teamId, Long connectionId) {
        ClusterConnection connection = connectionMapper.findById(connectionId);
        if (connection == null || !teamId.equals(connection.getTeamId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "连接不存在");
        }
        if (!connection.isEnabled()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "连接已停用");
        }
        return connection;
    }

    private Team requireTeam(Long teamId) {
        Team team = teamMapper.findById(teamId);
        if (team == null) {
            throw new DwmException(ErrorCode.NOT_FOUND, "团队不存在");
        }
        return team;
    }
}
