package com.dwm.execution;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExecutionSqlParserTest {

    private final HiveSqlParser parser = newParser();

    @Test
    void splitterDoesNotSplitSemicolonsInLiteralsCommentsOrBackticks() {
        String script = "SELECT 'a;b'; -- comment ;\n"
                + "SELECT `c;d` FROM team_a_dw.t /* ; comment */;";
        List<String> parts = SqlScriptSplitter.split(script);
        assertThat(parts).hasSize(2);
        assertThat(parts.get(0)).contains("'a;b'");
        assertThat(parts.get(1)).contains("`c;d`").contains("/* ; comment */");
    }

    @Test
    void anyWriteStatementMakesWholeScriptWrite() {
        assertThat(new SqlStatementClassifier().classify(List.of(
                "SELECT 1", "SHOW TABLES", "DESCRIBE team_a_dw.t", "EXPLAIN SELECT 1", "SET x=1", "USE team_a_dw")))
                .isEqualTo(StatementType.READ);
        assertThat(new SqlStatementClassifier().classify(List.of("SELECT 1", "INSERT INTO team_a_dw.t VALUES (1)")))
                .isEqualTo(StatementType.WRITE);
        assertThat(new SqlStatementClassifier().classifyScript("USE team_a_dw; DROP TABLE team_a_dw.t"))
                .isEqualTo(StatementType.WRITE);
    }

    @Test
    void parsesCteSubqueryUnionJoinAndInsertBothSides() {
        String sql = "WITH cte AS (SELECT id FROM team_a_dw.src UNION ALL SELECT id FROM team_a_dw.src2) "
                + "INSERT OVERWRITE TABLE team_a_dw.dst "
                + "SELECT c.id FROM cte c JOIN team_a_dw.dim d ON c.id = d.id";
        HiveSqlParser.ParsedSql parsed = parser.parse(sql, "team_a", "team_a_dw");
        Set<String> refs = parsed.tables().stream()
                .map(ref -> ref.db() + "." + ref.table())
                .collect(Collectors.toSet());
        assertThat(refs).containsExactlyInAnyOrder(
                "team_a_dw.src", "team_a_dw.src2", "team_a_dw.dst", "team_a_dw.dim");
        assertThat(parsed.parserMode()).isEqualTo(HiveParseDriverValidator.MODE_FALLBACK);
        assertThat(HiveSqlParser.parserNote(parsed.parserMode())).contains("保守词法");
    }

    @Test
    void literalsCommentsAndBackticksDoNotBecomeTableReferences() {
        HiveSqlParser.ParsedSql parsed = parser.parse(
                "SELECT 'team_b_dw.secret' /* FROM team_b_dw.x */ FROM `team_a_dw`.`t`;", "team_a", null);
        assertThat(parsed.tables()).hasSize(1);
        assertThat(parsed.tables().iterator().next().db()).isEqualTo("team_a_dw");
        assertThat(parsed.tables().iterator().next().table()).isEqualTo("t");
    }

    @Test
    void useStatementChangesDefaultDatabaseAndCrossTeamUseIsRejected() {
        HiveSqlParser.ParsedSql parsed = parser.parse("USE team_a_dw; SELECT * FROM t", "team_a", null);
        assertThat(parsed.currentDb()).isEqualTo("team_a_dw");
        assertThat(parsed.tables()).hasSize(1);

        assertThatThrownBy(() -> parser.parse("USE team_b_dw; SELECT * FROM t", "team_a", null))
                .isInstanceOfSatisfying(DwmException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.CROSS_TEAM_ACCESS_DENIED));
    }

    @Test
    void unqualifiedTableWithoutDefaultDatabaseIsRejected() {
        assertThatThrownBy(() -> parser.parse("SELECT * FROM t", "team_a", null))
                .isInstanceOfSatisfying(DwmException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.UNQUALIFIED_TABLE));
    }

    @Test
    void dropDatabaseCascadeIsFlaggedAndNeedsExplicitConfirm() {
        HiveSqlParser.ParsedSql parsed = parser.parse("DROP DATABASE IF EXISTS team_a_dw CASCADE", "team_a", null);
        assertThat(parsed.dropDatabaseCascade()).isTrue();
        assertThatThrownBy(() -> parser.parse("DROP DATABASE team_a_dw CASCADE", "team_a", null, false))
                .isInstanceOfSatisfying(DwmException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.DDL_CONFIRM_REQUIRED));
    }

    @Test
    void unknownStatementFailsClosed() {
        assertThatThrownBy(() -> parser.parse("FOOBAR team_a_dw.t", "team_a", "team_a_dw"))
                .isInstanceOfSatisfying(DwmException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INVALID_SQL));
    }

    private static HiveSqlParser newParser() {
        DwmProperties properties = new DwmProperties();
        properties.getHive().setDriverJarPath("target/hive-driver/parser-not-installed.jar");
        return new HiveSqlParser(new HiveParseDriverValidator(properties));
    }
}
