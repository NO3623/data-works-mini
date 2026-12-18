package com.dwm.dag;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;
import java.util.Map;

public final class DagRequests {

    private DagRequests() {
    }

    public record SaveDagRequest(
            @NotBlank(message = "DAG 名称不能为空") String name,
            String failurePolicy,
            Integer timeoutSec,
            Integer maxParallel,
            Boolean enabled,
            @NotEmpty(message = "DAG 至少需要一个节点") @Valid List<NodeRequest> nodes,
            List<EdgeRequest> edges) {
    }

    public record NodeRequest(
            @NotBlank(message = "节点名称不能为空") String name,
            String nodeType,
            Long scriptId,
            Integer scriptVersion,
            String sqlText,
            Map<String, Object> params,
            Integer priority,
            Long connectionId) {
    }

    /** 边按节点名称引用节点（from/to 为节点 name）。 */
    public record EdgeRequest(
            @NotBlank(message = "from 不能为空") String from,
            @NotBlank(message = "to 不能为空") String to) {
    }

    public record PatchDagRequest(
            String name,
            Boolean enabled,
            String failurePolicy,
            Integer timeoutSec,
            Integer maxParallel) {
    }

    public record TriggerRunRequest(Long dagId, Map<String, Object> params) {
    }

    public record RerunRequest(String mode, List<Long> nodeIds) {
    }
}
