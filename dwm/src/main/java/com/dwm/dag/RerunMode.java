package com.dwm.dag;

/** 重跑模式。 */
public enum RerunMode {
    FAILED_AND_DOWNSTREAM,
    FULL,
    MANUAL;

    public static RerunMode parse(String value) {
        if (value == null || value.isBlank()) {
            return FAILED_AND_DOWNSTREAM;
        }
        String normalized = value.trim().toUpperCase(java.util.Locale.ROOT);
        try {
            return valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("不支持的重跑模式: " + value);
        }
    }
}
