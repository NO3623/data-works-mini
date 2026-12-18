package com.dwm.dag;

/** 失败策略：继承 V1 的 'STOP' 旧值时按 STOP_ON_FAILURE 处理。 */
public enum DagFailurePolicy {
    STOP_ON_FAILURE,
    CONTINUE_ON_FAILURE,
    PAUSE_ON_FAILURE;

    public static DagFailurePolicy parse(String value) {
        if (value == null || value.isBlank()) {
            return STOP_ON_FAILURE;
        }
        String normalized = value.trim().toUpperCase(java.util.Locale.ROOT);
        if ("STOP".equals(normalized)) {
            return STOP_ON_FAILURE;
        }
        try {
            return valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("不支持的失败策略: " + value);
        }
    }
}
