package com.example.goldenhql;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/** 单条黄金用例的 JDBC 执行流程。 */
final class CaseRunner {

    private CaseRunner() {
    }

    static void run(Path caseDir, String caseName) throws Exception {
        String schemaSql = readFile(caseDir.resolve("schema.sql"));
        String transformSql = readFile(caseDir.resolve("transform.hql"));

        String inputTable = SqlUtils.findCreateTableName(schemaSql);
        if (inputTable == null) {
            throw new IllegalStateException("[" + caseName + "] schema.sql 中未找到 CREATE TABLE 语句");
        }
        String transformTable = SqlUtils.findCreateTableName(transformSql);

        String containerCasesDir = System.getProperty("hive.container.casesDir", "/cases");
        while (containerCasesDir.endsWith("/")) {
            containerCasesDir = containerCasesDir.substring(0, containerCasesDir.length() - 1);
        }
        String containerInput = containerCasesDir + "/" + caseName + "/input.csv";

        String url = System.getProperty("hive.jdbc.url", "jdbc:hive2://localhost:10000/default");
        String user = System.getProperty("hive.user", "hive");
        String password = System.getProperty("hive.password", "");

        Connection conn = null;
        Statement st = null;
        try {
            conn = DriverManager.getConnection(url, user, password);
            st = conn.createStatement();

            // 清理上次残留，保证用例可重复执行
            st.execute("DROP TABLE IF EXISTS " + inputTable);
            if (transformTable != null) {
                st.execute("DROP TABLE IF EXISTS " + transformTable);
            }
            st.execute("DROP TABLE IF EXISTS actual_result");

            // 1) 建输入表
            for (String stmt : SqlUtils.splitStatements(schemaSql)) {
                st.execute(stmt);
            }

            // 2) 装载输入数据（LOCAL INPATH 必须是 HiveServer2 容器内路径）
            st.execute("LOAD DATA LOCAL INPATH '" + containerInput + "' OVERWRITE INTO TABLE " + inputTable);

            // 3) 执行被测 HQL
            for (String stmt : SqlUtils.splitStatements(transformSql)) {
                st.execute(stmt);
            }

            // 4) 读取结果并全量比对（约定结果表名为 actual_result）
            CaseSpec spec = CaseSpec.load(caseDir.resolve("options.json"), caseDir.resolve("expected.csv"));
            ResultSet rs = st.executeQuery("SELECT * FROM actual_result");
            try {
                ResultComparator.compare(rs, spec, caseName);
            } finally {
                rs.close();
            }
        } finally {
            if (st != null) {
                try {
                    st.close();
                } catch (SQLException ignore) {
                    // ignore
                }
            }
            if (conn != null) {
                try {
                    conn.close();
                } catch (SQLException ignore) {
                    // ignore
                }
            }
        }
    }

    private static String readFile(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }
}
