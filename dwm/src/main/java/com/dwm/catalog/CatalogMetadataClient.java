package com.dwm.catalog;

import com.dwm.connection.ClusterConnection;

import java.util.List;

/**
 * 元数据查询客户端抽象：真实实现经团队登记连接与隔离 Hive 驱动读取 HS2；
 * 测试可替换为 stub，不依赖外部 Hive。
 */
public interface CatalogMetadataClient {

    List<String> listDatabases(ClusterConnection connection);

    List<String> listTables(ClusterConnection connection, String database);

    List<CatalogViews.ColumnInfo> listColumns(ClusterConnection connection, String database, String table);

    List<String> listPartitions(ClusterConnection connection, String database, String table);

    String showCreateTable(ClusterConnection connection, String database, String table);
}
