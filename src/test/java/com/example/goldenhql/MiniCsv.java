package com.example.goldenhql;

import java.util.ArrayList;
import java.util.List;

/**
 * 极简 CSV 解析器（仅用于读取 expected.csv），规则：
 * - 逗号分隔，双引号包裹字段，字段内的 "" 表示一个字面双引号；
 * - 未加引号且内容恰好为 \N 的字段解析为 null（NULL）；
 * - 加引号的 "\N" 表示字面字符串 \N；空字段（未加引号或 ""）表示空字符串；
 * - 支持 LF / CRLF 换行，跳过空行。
 */
final class MiniCsv {

    private MiniCsv() {
    }

    static List<String[]> parse(String text) {
        if (text.length() > 0 && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        List<String[]> rows = new ArrayList<String[]>();
        List<String> cur = new ArrayList<String>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        boolean fieldWasQuoted = false;
        boolean fieldStarted = false;

        int i = 0;
        int n = text.length();
        while (i < n) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < n && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i += 2;
                        continue;
                    }
                    inQuotes = false;
                    i++;
                    continue;
                }
                field.append(c);
                i++;
                continue;
            }
            if (c == '"' && !fieldStarted) {
                inQuotes = true;
                fieldWasQuoted = true;
                fieldStarted = true;
                i++;
                continue;
            }
            if (c == ',') {
                cur.add(finalizeField(field, fieldWasQuoted));
                field.setLength(0);
                fieldWasQuoted = false;
                fieldStarted = false;
                i++;
                continue;
            }
            if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') {
                    i++;
                }
                if (cur.isEmpty() && !fieldStarted && !fieldWasQuoted && field.length() == 0) {
                    // 跳过空行
                    i++;
                    continue;
                }
                cur.add(finalizeField(field, fieldWasQuoted));
                rows.add(cur.toArray(new String[cur.size()]));
                cur = new ArrayList<String>();
                field.setLength(0);
                fieldWasQuoted = false;
                fieldStarted = false;
                i++;
                continue;
            }
            field.append(c);
            fieldStarted = true;
            i++;
        }
        if (fieldStarted || fieldWasQuoted || field.length() > 0 || !cur.isEmpty()) {
            cur.add(finalizeField(field, fieldWasQuoted));
            rows.add(cur.toArray(new String[cur.size()]));
        }
        return rows;
    }

    private static String finalizeField(StringBuilder field, boolean quoted) {
        String v = field.toString();
        if (!quoted && v.equals("\\N")) {
            return null;
        }
        return v;
    }
}
