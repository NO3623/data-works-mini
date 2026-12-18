package com.dwm.execution;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hive SQL guard.
 *
 * <p>Hive ParseDriver is attempted first through the isolated loader. When it is
 * unavailable, this parser deliberately degrades to conservative lexical extraction:
 * only known table/database reference forms are accepted, and unrecognised statements
 * fail closed. The extracted references are lexical, so the limitation is surfaced to
 * callers through {@code parserMode}/{@code parserNote}. CTE aliases, subqueries, UNION,
 * JOIN and INSERT...SELECT sources/targets are all scanned; literals, comments and
 * backtick quoting are ignored before matching.</p>
 */
@Component
public class HiveSqlParser {

    public static final String PARSER_NOTE_FALLBACK =
            "Hive ParseDriver 不可用，使用保守词法提取；仅识别已知库/表引用形式，未识别语句直接拒绝";
    public static final String PARSER_NOTE_VALIDATED =
            "ParseDriver 语法校验通过；库/表引用仍由保守词法提取用于权限与锁计算";

    private static final Pattern FROM_JOIN = Pattern.compile("(?i)\\b(?:from|join)\\s+([`\\w.]+)");
    private static final Pattern INSERT_TARGET = Pattern.compile(
            "(?i)\\binsert\\s+(?:into|overwrite)\\s+(?:table\\s+)?([`\\w.]+)");
    private static final Pattern TABLE_REF = Pattern.compile(
            "(?i)\\b(?:create\\s+(?:temporary\\s+)?(?:external\\s+)?table(?:\\s+if\\s+not\\s+exists)?|"
                    + "create\\s+(?:or\\s+replace\\s+)?view(?:\\s+if\\s+not\\s+exists)?|"
                    + "drop\\s+table(?:\\s+if\\s+exists)?|alter\\s+table|truncate\\s+table|analyze\\s+table|"
                    + "msck\\s+repair\\s+table|cache\\s+table|uncache\\s+table|refresh\\s+table|"
                    + "desc(?:ribe)?(?:\\s+(?:extended|formatted))?|show\\s+create\\s+table|"
                    + "export\\s+table|import\\s+table)\\s+([`\\w.]+)");
    private static final Pattern LOAD_INTO = Pattern.compile(
            "(?i)\\bload\\s+data\\b[^;]*?\\binto\\s+table(?:\\s+if\\s+not\\s+exists)?\\s+([`\\w.]+)");
    private static final Pattern USE_DB = Pattern.compile("(?i)\\buse\\s+([`\\w]+)");
    private static final Pattern SHOW_DB = Pattern.compile(
            "(?i)\\bshow\\s+(?:tables|databases|schemas)\\s+in\\s+([`\\w]+)");
    private static final Pattern DB_DDL = Pattern.compile(
            "(?i)\\b(?:create|drop|alter)\\s+(?:database|schema)\\s+(?:if\\s+(?:not\\s+)?exists\\s+)?([`\\w]+)");
    private static final Pattern DROP_DB_CASCADE = Pattern.compile(
            "(?i)\\bdrop\\s+(?:database|schema)\\s+(?:if\\s+exists\\s+)?([`\\w]+)[^;]*\\bcascade\\b");
    private static final Pattern CTE_NAME = Pattern.compile("(?i)(?:\\bwith\\s+|,\\s*)([`\\w]+)\\s+as\\s*\\(");

    private static final Set<String> NO_TABLE_KEYWORDS = Set.of(
            "SELECT", "SHOW", "SET", "RESET", "USE", "ADD", "DFS", "LOAD",
            "EXPORT", "IMPORT", "COMPACTION", "EXPLAIN", "VALUES");

    private final HiveParseDriverValidator validator;

    public HiveSqlParser() {
        this(new HiveParseDriverValidator(new DwmProperties()));
    }

    @Autowired
    public HiveSqlParser(HiveParseDriverValidator validator) {
        this.validator = validator;
    }

    public ParsedSql parse(String script, String teamCode, String defaultDb) {
        List<String> statements = SqlScriptSplitter.split(script);
        if (statements.isEmpty()) {
            throw new DwmException(ErrorCode.INVALID_SQL, "SQL 脚本为空");
        }

        HiveParseDriverValidator.Result validation = validator.validate(statements);
        if (validation.parseFailed()) {
            throw new DwmException(ErrorCode.INVALID_SQL, "Hive 语法解析失败：" + validation.parseError());
        }

        String normalizedTeam = teamCode == null ? "" : teamCode.toLowerCase(Locale.ROOT);
        String allowedPrefix = normalizedTeam + "_";
        String currentDb = defaultDb == null || defaultDb.isBlank()
                ? null
                : defaultDb.toLowerCase(Locale.ROOT);
        Set<TableReference> tables = new LinkedHashSet<>();
        boolean dropDatabaseCascade = false;

        for (String statement : statements) {
            String cleaned = stripLiteralsAndComments(statement);

            Matcher drop = DROP_DB_CASCADE.matcher(cleaned);
            boolean hasDropDb = drop.find();
            if (hasDropDb) {
                dropDatabaseCascade = true;
                validateDb(normalizeIdentifier(drop.group(1)).toLowerCase(Locale.ROOT), allowedPrefix);
            }

            Matcher use = USE_DB.matcher(cleaned);
            while (use.find()) {
                String db = normalizeIdentifier(use.group(1)).toLowerCase(Locale.ROOT);
                validateDb(db, allowedPrefix);
                currentDb = db;
            }

            boolean hasDbRef = collectDbRefs(DB_DDL, cleaned, allowedPrefix);
            hasDbRef |= collectDbRefs(SHOW_DB, cleaned, allowedPrefix);
            hasDbRef |= hasDropDb;

            Set<String> cteNames = new HashSet<>();
            Matcher cte = CTE_NAME.matcher(cleaned);
            while (cte.find()) {
                String name = normalizeIdentifier(cte.group(1)).toLowerCase(Locale.ROOT);
                if (!name.isEmpty()) {
                    cteNames.add(name);
                }
            }

            List<String> refs = new ArrayList<>();
            collect(FROM_JOIN, cleaned, refs);
            collect(INSERT_TARGET, cleaned, refs);
            collect(TABLE_REF, cleaned, refs);
            collect(LOAD_INTO, cleaned, refs);
            if (refs.isEmpty() && !hasDbRef && requiresTable(cleaned)) {
                throw new DwmException(ErrorCode.INVALID_SQL, "无法解析出表引用，拒绝执行");
            }
            for (String raw : refs) {
                addTableReference(raw, cteNames, currentDb, normalizedTeam, allowedPrefix, tables);
            }
        }
        return new ParsedSql(statements, tables, currentDb, dropDatabaseCascade, validation.mode());
    }

    /** Backward-compatible overload used by callers that own the danger confirmation UI. */
    public ParsedSql parse(String script, String teamCode, String defaultDb, boolean confirmDanger) {
        ParsedSql parsed = parse(script, teamCode, defaultDb);
        if (parsed.dropDatabaseCascade() && !confirmDanger) {
            throw new DwmException(ErrorCode.DDL_CONFIRM_REQUIRED, "DROP DATABASE ... CASCADE 需要 confirm=true");
        }
        return parsed;
    }

    private void addTableReference(String raw, Set<String> cteNames, String currentDb,
                                   String normalizedTeam, String allowedPrefix,
                                   Set<TableReference> tables) {
        String identifier = normalizeIdentifier(raw);
        if (identifier.isEmpty()) {
            return;
        }
        int dot = identifier.indexOf('.');
        if (dot >= 0) {
            String db = identifier.substring(0, dot).toLowerCase(Locale.ROOT);
            String table = identifier.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (table.contains(".")) {
                throw new DwmException(ErrorCode.INVALID_SQL, "不支持三段式表名");
            }
            validateDb(db, allowedPrefix);
            tables.add(new TableReference(db, table, table.startsWith("tmp_")));
            return;
        }
        String table = identifier.toLowerCase(Locale.ROOT);
        if (cteNames.contains(table)) {
            return;
        }
        boolean temp = table.startsWith("tmp_");
        String db = currentDb;
        if (db == null || db.isBlank()) {
            if (temp) {
                db = normalizedTeam;
            } else {
                throw new DwmException(ErrorCode.UNQUALIFIED_TABLE, "未限定库名且缺少 USE 或默认库");
            }
        }
        validateDb(db, allowedPrefix);
        tables.add(new TableReference(db, table, temp));
    }

    private void collect(Pattern pattern, String cleaned, List<String> refs) {
        Matcher matcher = pattern.matcher(cleaned);
        while (matcher.find()) {
            String value = matcher.group(1);
            if (value != null && !value.isBlank()) {
                refs.add(value);
            }
        }
    }

    private boolean collectDbRefs(Pattern pattern, String cleaned, String allowedPrefix) {
        Matcher matcher = pattern.matcher(cleaned);
        boolean found = false;
        while (matcher.find()) {
            String value = matcher.group(1);
            if (value != null && !value.isBlank()) {
                validateDb(normalizeIdentifier(value).toLowerCase(Locale.ROOT), allowedPrefix);
                found = true;
            }
        }
        return found;
    }

    private boolean requiresTable(String cleaned) {
        String keyword = firstKeyword(cleaned);
        return !keyword.isEmpty() && !NO_TABLE_KEYWORDS.contains(keyword);
    }

    static String firstKeyword(String statement) {
        String value = statement == null ? "" : statement.trim();
        int i = 0;
        while (i < value.length() && !Character.isLetter(value.charAt(i))) {
            i++;
        }
        int start = i;
        while (i < value.length() && (Character.isLetterOrDigit(value.charAt(i)) || value.charAt(i) == '_')) {
            i++;
        }
        return start == i ? "" : value.substring(start, i).toUpperCase(Locale.ROOT);
    }

    private void validateDb(String db, String allowedPrefix) {
        if (db.isEmpty() || !db.startsWith(allowedPrefix)) {
            throw new DwmException(ErrorCode.CROSS_TEAM_ACCESS_DENIED, "禁止引用其他团队的库");
        }
    }

    private String normalizeIdentifier(String raw) {
        return raw == null ? "" : raw.replace("`", "").trim();
    }

    public static String stripLiteralsAndComments(String sql) {
        if (sql == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(sql.length());
        boolean inSingle = false;
        boolean inDouble = false;
        boolean lineComment = false;
        boolean blockComment = false;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            char next = i + 1 < sql.length() ? sql.charAt(i + 1) : '\0';
            if (lineComment) {
                if (c == '\n') {
                    lineComment = false;
                    out.append(c);
                }
                continue;
            }
            if (blockComment) {
                if (c == '*' && next == '/') {
                    blockComment = false;
                    i++;
                }
                continue;
            }
            if (inSingle) {
                if (c == '\'') {
                    if (next == '\'') {
                        i++;
                    } else {
                        inSingle = false;
                    }
                }
                continue;
            }
            if (inDouble) {
                if (c == '"') {
                    if (next == '"') {
                        i++;
                    } else {
                        inDouble = false;
                    }
                }
                continue;
            }
            if (c == '-' && next == '-') {
                lineComment = true;
                i++;
                continue;
            }
            if (c == '/' && next == '*') {
                blockComment = true;
                i++;
                continue;
            }
            if (c == '\'') {
                inSingle = true;
                continue;
            }
            if (c == '"') {
                inDouble = true;
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    public static String parserNote(String mode) {
        return HiveParseDriverValidator.MODE_VALIDATED.equals(mode) ? PARSER_NOTE_VALIDATED : PARSER_NOTE_FALLBACK;
    }

    public record TableReference(String db, String table, boolean temp) {
    }

    public record ParsedSql(List<String> statements,
                            Set<TableReference> tables,
                            String currentDb,
                            boolean dropDatabaseCascade,
                            String parserMode) {
    }
}
