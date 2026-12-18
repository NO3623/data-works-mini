package com.dwm.monitor;

import com.dwm.config.DwmProperties;
import com.dwm.connection.ClusterConnection;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Iterator;
import java.util.Map;

/**
 * 通过 HiveServer2 Web UI 的 JMX HTTP 接口（默认 host:10002/jmx?qry=java.lang:type=Memory）
 * 读取 HeapMemoryUsage.used / max。短超时（默认 2s），任何失败都返回 UNKNOWN 降级，不抛出异常。
 */
@Component
public class HttpHs2HeapProbe implements Hs2HeapProbe {

    private final DwmProperties properties;
    private final ObjectMapper objectMapper;

    public HttpHs2HeapProbe(DwmProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public HeapSample sample(ClusterConnection connection) {
        String host = HeapPressureService.hostOf(connection == null ? null : connection.getClusterRef());
        if (host == null) {
            return HeapSample.unknown("无法从连接推导 HS2 主机");
        }
        int port = properties.getMonitor().getHeap().getJmxPort();
        int timeoutMs = properties.getMonitor().getHeap().getProbeTimeoutMs();
        HttpURLConnection http = null;
        try {
            String url = "http://" + host + ":" + port + "/jmx?qry=java.lang:type=Memory";
            http = (HttpURLConnection) URI.create(url).toURL().openConnection();
            http.setRequestMethod("GET");
            http.setConnectTimeout(timeoutMs);
            http.setReadTimeout(timeoutMs);
            http.setRequestProperty("Accept", "application/json");
            int status = http.getResponseCode();
            if (status != 200) {
                return HeapSample.unknown("HS2 堆探针返回 HTTP " + status);
            }
            try (InputStream body = http.getInputStream()) {
                JsonNode root = objectMapper.readTree(body);
                JsonNode heap = findHeapUsage(root);
                if (heap == null) {
                    return HeapSample.unknown("HS2 JMX 响应中缺少 HeapMemoryUsage");
                }
                long used = heap.path("used").asLong(-1L);
                long max = heap.path("max").asLong(-1L);
                return HeapSample.of(used, max);
            }
        } catch (Exception ex) {
            // 探针不可达只降级为 UNKNOWN，不记录可能含内部地址的原始异常。
            return HeapSample.unknown("HS2 堆探针不可达");
        } finally {
            if (http != null) {
                http.disconnect();
            }
        }
    }

    private JsonNode findHeapUsage(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isObject()) {
            JsonNode heap = node.get("HeapMemoryUsage");
            if (heap != null && heap.isObject() && heap.has("used") && heap.has("max")) {
                return heap;
            }
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                JsonNode found = findHeapUsage(fields.next().getValue());
                if (found != null) {
                    return found;
                }
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                JsonNode found = findHeapUsage(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
