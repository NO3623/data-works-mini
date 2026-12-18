package com.dwm.connection;

/** 一次 JDBC 探活结果；errorSummary 已脱敏，可直接持久化与展示。 */
public record HiveProbeResult(boolean up, long latencyMs, String errorSummary) {
}
