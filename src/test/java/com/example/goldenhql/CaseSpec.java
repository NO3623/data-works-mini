package com.example.goldenhql;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 用例期望描述：options.json + expected.csv。 */
final class CaseSpec {

    static final class Column {
        final String name;
        final String type;

        Column(String name, String type) {
            this.name = name;
            this.type = type;
        }
    }

    final List<Column> columns;
    final boolean ordered;
    final double floatingPointTolerance;
    final List<String[]> expectedRaw;

    private CaseSpec(List<Column> columns, boolean ordered, double tolerance, List<String[]> expectedRaw) {
        this.columns = columns;
        this.ordered = ordered;
        this.floatingPointTolerance = tolerance;
        this.expectedRaw = expectedRaw;
    }

    static CaseSpec load(Path optionsJson, Path expectedCsv) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        JsonNode root = mapper.readTree(new File(optionsJson.toString()));

        JsonNode colsNode = root.path("columns");
        if (!colsNode.isArray() || colsNode.size() == 0) {
            throw new IllegalArgumentException("options.json 缺少非空的 columns 数组: " + optionsJson);
        }
        List<Column> cols = new ArrayList<Column>();
        for (JsonNode c : colsNode) {
            String name = c.path("name").asText(null);
            String type = c.path("type").asText(null);
            if (name == null || type == null) {
                throw new IllegalArgumentException("options.json 的 columns 每项必须包含 name 和 type: " + optionsJson);
            }
            cols.add(new Column(name, type));
        }

        boolean ordered = root.path("ordered").asBoolean(false);
        double tolerance = root.path("floatingPointTolerance").asDouble(0.0);
        if (tolerance < 0) {
            throw new IllegalArgumentException("floatingPointTolerance 不能为负: " + optionsJson);
        }

        String csvText = new String(Files.readAllBytes(expectedCsv), StandardCharsets.UTF_8);
        List<String[]> rows = MiniCsv.parse(csvText);

        for (int r = 0; r < rows.size(); r++) {
            String[] raw = rows.get(r);
            if (raw.length != cols.size()) {
                throw new IllegalArgumentException("expected.csv 第 " + (r + 1) + " 行列数为 " + raw.length
                        + "，与 options.json 声明的 " + cols.size() + " 列不一致");
            }
        }

        return new CaseSpec(cols, ordered, tolerance, rows);
    }

    Object[] parseExpectedRow(String[] raw) {
        Object[] out = new Object[columns.size()];
        for (int i = 0; i < columns.size(); i++) {
            String text = i < raw.length ? raw[i] : null;
            out[i] = parseValue(text, columns.get(i).type);
        }
        return out;
    }

    static Object parseValue(String text, String type) {
        if (text == null) {
            return null;
        }
        String base = baseType(type);
        try {
            if (base.equals("DECIMAL")) {
                return new BigDecimal(text);
            }
            if (base.equals("INT") || base.equals("BIGINT") || base.equals("SMALLINT") || base.equals("TINYINT")) {
                return Long.valueOf(text);
            }
            if (base.equals("DOUBLE") || base.equals("FLOAT")) {
                return Double.valueOf(text);
            }
            if (base.equals("BOOLEAN")) {
                return Boolean.valueOf(text);
            }
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("expected.csv 值 '" + text + "' 无法按类型 " + type + " 解析", e);
        }
        return text;
    }

    static String baseType(String type) {
        String t = type.trim().toUpperCase();
        int p = t.indexOf('(');
        return p >= 0 ? t.substring(0, p).trim() : t;
    }
}
