package com.example.goldenhql;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Schema + 全量行比对。 */
final class ResultComparator {

    private ResultComparator() {
    }

    static void compare(ResultSet rs, CaseSpec spec, String caseName) throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        int colCount = md.getColumnCount();

        // 1) Schema 校验
        List<String> schemaProblems = new ArrayList<String>();
        if (colCount != spec.columns.size()) {
            schemaProblems.add("列数量不一致: 期望=" + spec.columns.size() + ", 实际=" + colCount);
        }
        int common = Math.min(colCount, spec.columns.size());
        for (int i = 0; i < common; i++) {
            CaseSpec.Column exp = spec.columns.get(i);
            String actName = normalizeColumnName(md, i + 1);
            String actType = describeActualType(md, i + 1);
            if (!actName.equalsIgnoreCase(exp.name)) {
                schemaProblems.add("第 " + (i + 1) + " 列列名不一致: 期望=" + exp.name + ", 实际=" + actName);
            }
            if (!typeMatches(exp.type, md, i + 1)) {
                schemaProblems.add("第 " + (i + 1) + " 列(" + exp.name + ")类型不一致: 期望=" + exp.type
                        + ", 实际=" + actType);
            }
        }
        if (!schemaProblems.isEmpty()) {
            throw new AssertionError("[" + caseName + "] Schema 校验失败:\n  - "
                    + join(schemaProblems, "\n  - "));
        }

        // 2) 读取实际结果
        List<Object[]> actual = new ArrayList<Object[]>();
        while (rs.next()) {
            Object[] row = new Object[colCount];
            for (int i = 0; i < colCount; i++) {
                row[i] = readActual(rs, i + 1, spec.columns.get(i).type);
            }
            actual.add(row);
        }

        // 3) 解析期望结果
        List<Object[]> expected = new ArrayList<Object[]>();
        for (String[] raw : spec.expectedRaw) {
            expected.add(spec.parseExpectedRow(raw));
        }

        // 4) 行比对
        List<String> problems = new ArrayList<String>();
        if (actual.size() != expected.size()) {
            problems.add("行数不一致: 期望=" + expected.size() + ", 实际=" + actual.size());
        }

        boolean tolerate = spec.floatingPointTolerance > 0 && hasFloatingColumn(spec);
        if (spec.ordered) {
            compareOrdered(expected, actual, spec, tolerate, problems);
        } else if (tolerate) {
            compareUnorderedTolerant(expected, actual, spec, spec.floatingPointTolerance, problems);
        } else {
            compareUnorderedExact(expected, actual, spec.columns, problems);
        }

        if (!problems.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            sb.append("[").append(caseName).append("] 结果比对失败，共 ").append(problems.size()).append(" 项:\n");
            for (String p : problems) {
                sb.append("  - ").append(p).append('\n');
            }
            throw new AssertionError(sb.toString());
        }
    }

    // ---------- Schema ----------

    /**
     * Hive JDBC 的 ResultSetMetaData.getColumnName() 会返回带表前缀的列名（如 actual_result.user_id），
     * 优先用 getColumnLabel()，并去掉 "." 限定前缀，得到纯列名。
     */
    private static String normalizeColumnName(ResultSetMetaData md, int idx) throws SQLException {
        String name = md.getColumnLabel(idx);
        if (name == null || name.isEmpty()) {
            name = md.getColumnName(idx);
        }
        if (name == null) {
            return "";
        }
        int dot = name.lastIndexOf('.');
        if (dot >= 0 && dot < name.length() - 1) {
            name = name.substring(dot + 1);
        }
        return name;
    }

    private static boolean typeMatches(String expectedType, ResultSetMetaData md, int idx) throws SQLException {
        String expBase = CaseSpec.baseType(expectedType);
        String actBase = CaseSpec.baseType(md.getColumnTypeName(idx));
        if (!expBase.equals(actBase)) {
            return false;
        }
        if (expBase.equals("DECIMAL")) {
            return decimalMatches(expectedType, md.getPrecision(idx), md.getScale(idx));
        }
        return true;
    }

    private static boolean decimalMatches(String expectedType, int actualPrecision, int actualScale) {
        if (actualPrecision <= 0) {
            // 驱动未返回精度时退化为只比较类型名
            return true;
        }
        int l = expectedType.indexOf('(');
        int r = expectedType.indexOf(')');
        if (l < 0 || r <= l) {
            return true;
        }
        String[] parts = expectedType.substring(l + 1, r).split(",");
        if (parts.length != 2) {
            return true;
        }
        try {
            int ep = Integer.parseInt(parts[0].trim());
            int es = Integer.parseInt(parts[1].trim());
            return ep == actualPrecision && es == actualScale;
        } catch (NumberFormatException e) {
            return true;
        }
    }

    private static String describeActualType(ResultSetMetaData md, int idx) throws SQLException {
        String t = md.getColumnTypeName(idx);
        if (CaseSpec.baseType(t).equals("DECIMAL")) {
            return t + "(" + md.getPrecision(idx) + "," + md.getScale(idx) + ")";
        }
        return t;
    }

    // ---------- 读取值 ----------

    private static Object readActual(ResultSet rs, int idx, String type) throws SQLException {
        String base = CaseSpec.baseType(type);
        if (base.equals("DECIMAL")) {
            return rs.getBigDecimal(idx);
        }
        if (base.equals("INT") || base.equals("BIGINT") || base.equals("SMALLINT") || base.equals("TINYINT")) {
            long v = rs.getLong(idx);
            return rs.wasNull() ? null : Long.valueOf(v);
        }
        if (base.equals("DOUBLE") || base.equals("FLOAT")) {
            double v = rs.getDouble(idx);
            return rs.wasNull() ? null : Double.valueOf(v);
        }
        if (base.equals("BOOLEAN")) {
            boolean v = rs.getBoolean(idx);
            return rs.wasNull() ? null : Boolean.valueOf(v);
        }
        return rs.getString(idx);
    }

    // ---------- 比较 ----------

    private static void compareUnorderedExact(List<Object[]> expected, List<Object[]> actual,
                                              List<CaseSpec.Column> columns, List<String> problems) {
        Map<List<Object>, Integer> expCount = countByKey(expected);
        Map<List<Object>, Integer> actCount = countByKey(actual);
        Set<List<Object>> keys = new LinkedHashSet<List<Object>>();
        keys.addAll(expCount.keySet());
        keys.addAll(actCount.keySet());
        for (List<Object> key : keys) {
            int e = expCount.containsKey(key) ? expCount.get(key).intValue() : 0;
            int a = actCount.containsKey(key) ? actCount.get(key).intValue() : 0;
            if (e == a) {
                continue;
            }
            if (a == 0) {
                problems.add("缺失行 x" + e + ": " + formatKey(key, columns));
            } else if (e == 0) {
                problems.add("多余行 x" + a + ": " + formatKey(key, columns));
            } else {
                problems.add("重复行频次差异 (期望 " + e + " 次, 实际 " + a + " 次): " + formatKey(key, columns));
            }
        }
    }

    private static void compareOrdered(List<Object[]> expected, List<Object[]> actual, CaseSpec spec,
                                       boolean tolerate, List<String> problems) {
        int max = Math.max(expected.size(), actual.size());
        double tol = tolerate ? spec.floatingPointTolerance : 0.0;
        for (int i = 0; i < max; i++) {
            if (i >= expected.size()) {
                problems.add("多余行 (第 " + (i + 1) + " 行): " + formatRow(actual.get(i), spec.columns));
            } else if (i >= actual.size()) {
                problems.add("缺失行 (第 " + (i + 1) + " 行): " + formatRow(expected.get(i), spec.columns));
            } else if (!rowsEqual(expected.get(i), actual.get(i), tol)) {
                problems.add("第 " + (i + 1) + " 行不一致: 期望=" + formatRow(expected.get(i), spec.columns)
                        + " 实际=" + formatRow(actual.get(i), spec.columns));
            }
        }
    }

    private static void compareUnorderedTolerant(List<Object[]> expected, List<Object[]> actual, CaseSpec spec,
                                                 double tolerance, List<String> problems) {
        List<Object[]> remaining = new ArrayList<Object[]>(actual);
        for (Object[] exp : expected) {
            int found = -1;
            for (int i = 0; i < remaining.size(); i++) {
                if (rowsEqual(exp, remaining.get(i), tolerance)) {
                    found = i;
                    break;
                }
            }
            if (found >= 0) {
                remaining.remove(found);
            } else {
                problems.add("缺失行: " + formatRow(exp, spec.columns));
            }
        }
        for (Object[] extra : remaining) {
            problems.add("多余行: " + formatRow(extra, spec.columns));
        }
    }

    private static Map<List<Object>, Integer> countByKey(List<Object[]> rows) {
        Map<List<Object>, Integer> map = new LinkedHashMap<List<Object>, Integer>();
        for (Object[] row : rows) {
            List<Object> key = keyOf(row);
            Integer c = map.get(key);
            map.put(key, c == null ? 1 : c + 1);
        }
        return map;
    }

    private static List<Object> keyOf(Object[] row) {
        List<Object> key = new ArrayList<Object>(row.length);
        for (Object v : row) {
            key.add(canonical(v));
        }
        return key;
    }

    private static Object canonical(Object v) {
        if (v instanceof BigDecimal) {
            BigDecimal bd = (BigDecimal) v;
            if (bd.compareTo(BigDecimal.ZERO) == 0) {
                return "0";
            }
            return bd.stripTrailingZeros().toPlainString();
        }
        return v;
    }

    private static boolean rowsEqual(Object[] a, Object[] b, double tolerance) {
        if (a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (!valuesEqual(a[i], b[i], tolerance)) {
                return false;
            }
        }
        return true;
    }

    private static boolean valuesEqual(Object a, Object b, double tolerance) {
        if (a == null || b == null) {
            return a == b;
        }
        if (a instanceof BigDecimal && b instanceof BigDecimal) {
            return ((BigDecimal) a).compareTo((BigDecimal) b) == 0;
        }
        if (a instanceof Double && b instanceof Double) {
            if (tolerance > 0) {
                double x = ((Double) a).doubleValue();
                double y = ((Double) b).doubleValue();
                if (Double.isNaN(x) && Double.isNaN(y)) {
                    return true;
                }
                return Math.abs(x - y) <= tolerance;
            }
            return a.equals(b);
        }
        return a.equals(b);
    }

    private static boolean hasFloatingColumn(CaseSpec spec) {
        for (CaseSpec.Column c : spec.columns) {
            String b = CaseSpec.baseType(c.type);
            if (b.equals("DOUBLE") || b.equals("FLOAT")) {
                return true;
            }
        }
        return false;
    }

    // ---------- 输出 ----------

    private static String formatKey(List<Object> key, List<CaseSpec.Column> columns) {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < key.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            if (i < columns.size()) {
                sb.append(columns.get(i).name).append('=');
            }
            sb.append(formatValue(key.get(i)));
        }
        return sb.append(')').toString();
    }

    private static String formatRow(Object[] row, List<CaseSpec.Column> columns) {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < row.length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            if (i < columns.size()) {
                sb.append(columns.get(i).name).append('=');
            }
            sb.append(formatValue(row[i]));
        }
        return sb.append(')').toString();
    }

    private static String formatValue(Object v) {
        if (v == null) {
            return "NULL";
        }
        if (v instanceof BigDecimal) {
            return ((BigDecimal) v).toPlainString();
        }
        return String.valueOf(v);
    }

    private static String join(List<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                sb.append(sep);
            }
            sb.append(items.get(i));
        }
        return sb.toString();
    }
}
