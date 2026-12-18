package com.dwm.execution;

import com.dwm.config.DwmProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Streams JDBC rows into a hard-capped JSON payload; never buffers the full result set. */
@Component
public class ResultCollector {

    private final ObjectMapper objectMapper;
    private final DwmProperties properties;

    public ResultCollector(ObjectMapper objectMapper, DwmProperties properties) {
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    public Collector newCollector() {
        return new Collector();
    }

    public ExecutionViews.ResultView preview(ExecutionResult result) {
        int previewRows = properties.getExecution().getResult().getPreview().getMaxRows();
        long previewBytes = properties.getExecution().getResult().getPreview().getMaxBytes();
        List<String> columns = readList(result == null ? null : result.getColumns());
        List<JsonNode> allRows = readRows(result == null ? null : result.getRows());
        List<Map<String, Object>> preview = new ArrayList<>();
        long bytes = 0;
        boolean previewTruncated = false;
        for (JsonNode row : allRows) {
            if (preview.size() >= previewRows) {
                previewTruncated = true;
                break;
            }
            byte[] encoded;
            try {
                encoded = objectMapper.writeValueAsBytes(row);
            } catch (Exception ex) {
                encoded = new byte[0];
            }
            if (bytes + encoded.length + 1 > previewBytes) {
                previewTruncated = true;
                break;
            }
            bytes += encoded.length + 1;
            preview.add(objectMapper.convertValue(row, Map.class));
        }
        return new ExecutionViews.ResultView(
                result == null ? null : result.getTaskId(),
                columns,
                preview,
                allRows.size(),
                result != null && result.isTruncated(),
                previewTruncated,
                result == null ? properties.getExecution().getResult().getMaxRows() : result.getRowLimit(),
                result == null ? properties.getExecution().getResult().getMaxBytes() : result.getByteLimit());
    }

    private List<String> readList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (!node.isArray()) {
                return List.of();
            }
            List<String> values = new ArrayList<>();
            node.forEach(item -> values.add(item.asText()));
            return values;
        } catch (Exception ex) {
            return List.of();
        }
    }

    private List<JsonNode> readRows(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (!node.isArray()) {
                return List.of();
            }
            List<JsonNode> values = new ArrayList<>();
            node.forEach(values::add);
            return values;
        } catch (Exception ex) {
            return List.of();
        }
    }

    public final class Collector {

        private final Set<String> columns = new LinkedHashSet<>();
        private final List<JsonNode> rows = new ArrayList<>();
        private long bytes;
        private boolean truncated;

        private Collector() {
        }

        public void addRow(List<String> columnLabels, Object[] values) {
            if (isFull()) {
                truncated = true;
                return;
            }
            ObjectNode row = objectMapper.createObjectNode();
            List<String> keys = new ArrayList<>();
            for (int i = 0; i < columnLabels.size(); i++) {
                String key = uniqueColumn(columnLabels.get(i));
                columns.add(key);
                keys.add(key);
                row.set(key, objectMapper.valueToTree(i < values.length ? values[i] : null));
            }
            long estimated;
            try {
                estimated = objectMapper.writeValueAsBytes(row).length + 1;
            } catch (Exception ex) {
                estimated = 64L;
            }
            DwmProperties.ResultProperties limits = properties.getExecution().getResult();
            if (rows.size() >= limits.getMaxRows() || bytes + estimated > limits.getMaxBytes()) {
                truncated = true;
                return;
            }
            rows.add(row);
            bytes += estimated;
        }

        public boolean isFull() {
            DwmProperties.ResultProperties limits = properties.getExecution().getResult();
            return truncated || rows.size() >= limits.getMaxRows() || bytes >= limits.getMaxBytes();
        }

        public ExecutionResult build(Long taskId) {
            DwmProperties.ResultProperties limits = properties.getExecution().getResult();
            ExecutionResult result = new ExecutionResult();
            result.setTaskId(taskId);
            result.setColumns(toJson(new ArrayList<>(columns)));
            result.setRows(toJson(rows));
            result.setTruncated(truncated);
            result.setRowLimit(limits.getMaxRows());
            result.setByteLimit(limits.getMaxBytes());
            return result;
        }

        private String uniqueColumn(String label) {
            String base = label == null || label.isBlank() ? "column" : label;
            String candidate = base;
            int suffix = 2;
            while (columns.contains(candidate)) {
                candidate = base + "_" + suffix++;
            }
            return candidate;
        }

        private String toJson(Object value) {
            try {
                return objectMapper.writeValueAsString(value);
            } catch (Exception ex) {
                return "[]";
            }
        }
    }
}
