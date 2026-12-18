package com.example.goldenhql;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 不依赖 Hive 服务的离线单测：验证 CSV 解析与 Schema/行比对逻辑。 */
class ResultComparatorTest {

    private static final String TWO_COL_OPTIONS =
            "{\"columns\":[{\"name\":\"user_id\",\"type\":\"STRING\"},"
                    + "{\"name\":\"total_amount\",\"type\":\"DECIMAL(22,2)\"}],"
                    + "\"ordered\":false,\"floatingPointTolerance\":0.000001}";

    @Test
    void unorderedDecimalComparePassesRegardlessOfOrderAndScale() throws Exception {
        CaseSpec spec = spec(TWO_COL_OPTIONS, "u1,30.00\nu2,5.00\n");
        ResultSet rs = fakeResultSet(
                new String[]{"user_id", "total_amount"},
                new String[]{"STRING", "DECIMAL"},
                new int[]{0, 22}, new int[]{0, 2},
                new Object[][]{
                        {"u2", new BigDecimal("5.0")},
                        {"u1", new BigDecimal("30.000")}
                });
        ResultComparator.compare(rs, spec, "ok");
    }

    @Test
    void missingRowIsReported() throws Exception {
        CaseSpec spec = spec(TWO_COL_OPTIONS, "u1,30.00\nu2,5.00\n");
        ResultSet rs = fakeResultSet(
                new String[]{"user_id", "total_amount"},
                new String[]{"STRING", "DECIMAL"},
                new int[]{0, 22}, new int[]{0, 2},
                new Object[][]{
                        {"u1", new BigDecimal("30.00")}
                });
        AssertionError err = assertThrows(AssertionError.class, () -> ResultComparator.compare(rs, spec, "missing"));
        assertTrue(err.getMessage().contains("行数不一致"), err.getMessage());
        assertTrue(err.getMessage().contains("缺失行"), err.getMessage());
    }

    @Test
    void duplicateFrequencyDifferenceIsReported() throws Exception {
        CaseSpec spec = spec(TWO_COL_OPTIONS, "u1,30.00\n");
        ResultSet rs = fakeResultSet(
                new String[]{"user_id", "total_amount"},
                new String[]{"STRING", "DECIMAL"},
                new int[]{0, 22}, new int[]{0, 2},
                new Object[][]{
                        {"u1", new BigDecimal("30.00")},
                        {"u1", new BigDecimal("30.00")}
                });
        AssertionError err = assertThrows(AssertionError.class, () -> ResultComparator.compare(rs, spec, "dup"));
        assertTrue(err.getMessage().contains("重复行频次差异"), err.getMessage());
    }

    @Test
    void nullIsNotEqualToEmptyString() throws Exception {
        String options = "{\"columns\":[{\"name\":\"grp\",\"type\":\"STRING\"}],\"ordered\":false}";
        CaseSpec spec = spec(options, "\\N\n");

        ResultSet nullRow = fakeResultSet(
                new String[]{"grp"}, new String[]{"STRING"}, new int[]{0}, new int[]{0},
                new Object[][]{{null}});
        ResultComparator.compare(nullRow, spec, "null-ok");

        ResultSet emptyRow = fakeResultSet(
                new String[]{"grp"}, new String[]{"STRING"}, new int[]{0}, new int[]{0},
                new Object[][]{{""}});
        AssertionError err = assertThrows(AssertionError.class,
                () -> ResultComparator.compare(emptyRow, spec, "null-vs-empty"));
        assertTrue(err.getMessage().contains("缺失行"), err.getMessage());
        assertTrue(err.getMessage().contains("多余行"), err.getMessage());
    }

    @Test
    void orderedMismatchReportsRowIndex() throws Exception {
        String options = "{\"columns\":[{\"name\":\"grp\",\"type\":\"STRING\"}],\"ordered\":true}";
        CaseSpec spec = spec(options, "a\nb\n");
        ResultSet rs = fakeResultSet(
                new String[]{"grp"}, new String[]{"STRING"}, new int[]{0}, new int[]{0},
                new Object[][]{{"b"}, {"a"}});
        AssertionError err = assertThrows(AssertionError.class, () -> ResultComparator.compare(rs, spec, "ordered"));
        assertTrue(err.getMessage().contains("第 1 行不一致"), err.getMessage());
    }

    @Test
    void schemaTypeAndPrecisionMismatchAreReported() throws Exception {
        CaseSpec spec = spec(TWO_COL_OPTIONS, "u1,30.00\nu2,5.00\n");
        ResultSet rs = fakeResultSet(
                new String[]{"user_id", "total_amount"},
                new String[]{"STRING", "DECIMAL"},
                new int[]{0, 10}, new int[]{0, 2},
                new Object[][]{
                        {"u1", new BigDecimal("30.00")},
                        {"u2", new BigDecimal("5.00")}
                });
        AssertionError err = assertThrows(AssertionError.class, () -> ResultComparator.compare(rs, spec, "schema"));
        assertTrue(err.getMessage().contains("Schema 校验失败"), err.getMessage());
        assertTrue(err.getMessage().contains("DECIMAL(10,2)"), err.getMessage());
    }

    @Test
    void csvParsingDistinguishesNullEmptyAndQuoted() {
        List<String[]> rows = MiniCsv.parse("a,\\N,\"\"\n\"x,\"\"y\"\"\",\\N,\"\\N\"\n");
        assertEquals(2, rows.size());

        assertEquals("a", rows.get(0)[0]);
        assertNull(rows.get(0)[1]);
        assertEquals("", rows.get(0)[2]);

        assertEquals("x,\"y\"", rows.get(1)[0]);
        assertNull(rows.get(1)[1]);
        assertEquals("\\N", rows.get(1)[2]);
    }

    private static CaseSpec spec(String optionsJson, String expectedCsv) throws IOException {
        Path dir = Files.createTempDirectory("golden-case");
        Path opt = dir.resolve("options.json");
        Path exp = dir.resolve("expected.csv");
        Files.write(opt, optionsJson.getBytes(StandardCharsets.UTF_8));
        Files.write(exp, expectedCsv.getBytes(StandardCharsets.UTF_8));
        return CaseSpec.load(opt, exp);
    }

    private static ResultSet fakeResultSet(String[] colNames, String[] colTypes,
                                           int[] precisions, int[] scales, final Object[][] rows) {
        final int[] cursor = {-1};
        final int[] lastIndex = {-1};
        final ResultSetMetaData md = fakeMetaData(colNames, colTypes, precisions, scales);
        InvocationHandler handler = new InvocationHandler() {
            @Override
            public Object invoke(Object proxy, Method method, Object[] args) {
                String name = method.getName();
                if (name.equals("getMetaData")) {
                    return md;
                }
                if (name.equals("next")) {
                    cursor[0]++;
                    return cursor[0] < rows.length;
                }
                if (name.equals("wasNull")) {
                    int idx = lastIndex[0];
                    return idx < 0 || rows[cursor[0]][idx] == null;
                }
                if (name.equals("close")) {
                    return null;
                }
                if (name.equals("getString") || name.equals("getBigDecimal") || name.equals("getLong")
                        || name.equals("getDouble") || name.equals("getBoolean")) {
                    int idx = ((Integer) args[0]).intValue() - 1;
                    lastIndex[0] = idx;
                    Object v = rows[cursor[0]][idx];
                    if (v == null) {
                        if (name.equals("getLong")) {
                            return Long.valueOf(0L);
                        }
                        if (name.equals("getDouble")) {
                            return Double.valueOf(0.0d);
                        }
                        if (name.equals("getBoolean")) {
                            return Boolean.FALSE;
                        }
                        return null;
                    }
                    return v;
                }
                throw new UnsupportedOperationException("ResultSet." + name);
            }
        };
        return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class}, handler);
    }

    private static ResultSetMetaData fakeMetaData(final String[] names, final String[] types,
                                                  final int[] precisions, final int[] scales) {
        InvocationHandler handler = new InvocationHandler() {
            @Override
            public Object invoke(Object proxy, Method method, Object[] args) {
                String name = method.getName();
                if (name.equals("getColumnCount")) {
                    return Integer.valueOf(names.length);
                }
                int idx = args != null && args.length > 0 ? ((Integer) args[0]).intValue() - 1 : -1;
                if (name.equals("getColumnName") || name.equals("getColumnLabel")) {
                    return names[idx];
                }
                if (name.equals("getColumnTypeName")) {
                    return types[idx];
                }
                if (name.equals("getPrecision")) {
                    return Integer.valueOf(precisions[idx]);
                }
                if (name.equals("getScale")) {
                    return Integer.valueOf(scales[idx]);
                }
                throw new UnsupportedOperationException("ResultSetMetaData." + name);
            }
        };
        return (ResultSetMetaData) Proxy.newProxyInstance(ResultSetMetaData.class.getClassLoader(),
                new Class<?>[]{ResultSetMetaData.class}, handler);
    }
}
