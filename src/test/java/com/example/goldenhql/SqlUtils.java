package com.example.goldenhql;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class SqlUtils {

    private static final Pattern CREATE_TABLE = Pattern.compile(
            "(?is)\\bcreate\\s+(?:external\\s+)?table\\s+(?:if\\s+not\\s+exists\\s+)?([`\"\\w$.]+)");

    private SqlUtils() {
    }

    /** 拆分多条语句：忽略 -- 行注释、块注释，忽略单/双引号内的分号。 */
    static List<String> splitStatements(String script) {
        List<String> out = new ArrayList<String>();
        StringBuilder cur = new StringBuilder();
        boolean inSingle = false;
        boolean inDouble = false;
        boolean inLineComment = false;
        boolean inBlockComment = false;
        for (int i = 0; i < script.length(); i++) {
            char c = script.charAt(i);
            char next = i + 1 < script.length() ? script.charAt(i + 1) : '\0';
            if (inLineComment) {
                if (c == '\n') {
                    inLineComment = false;
                    cur.append(c);
                }
                continue;
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false;
                    i++;
                }
                continue;
            }
            if (!inSingle && !inDouble) {
                if (c == '-' && next == '-') {
                    inLineComment = true;
                    i++;
                    continue;
                }
                if (c == '/' && next == '*') {
                    inBlockComment = true;
                    i++;
                    continue;
                }
            }
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
                cur.append(c);
                continue;
            }
            if (c == '"' && !inSingle) {
                inDouble = !inDouble;
                cur.append(c);
                continue;
            }
            if (c == ';' && !inSingle && !inDouble) {
                addIfNotBlank(out, cur);
                cur.setLength(0);
                continue;
            }
            cur.append(c);
        }
        addIfNotBlank(out, cur);
        return out;
    }

    private static void addIfNotBlank(List<String> out, StringBuilder sb) {
        String s = sb.toString().trim();
        if (!s.isEmpty()) {
            out.add(s);
        }
    }

    /** 提取脚本中第一条 CREATE TABLE 的表名（去掉反引号/双引号）。 */
    static String findCreateTableName(String sql) {
        for (String stmt : splitStatements(sql)) {
            Matcher m = CREATE_TABLE.matcher(stmt);
            if (m.find()) {
                return m.group(1).replace("`", "").replace("\"", "");
            }
        }
        return null;
    }
}
