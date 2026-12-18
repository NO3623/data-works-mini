package com.dwm.common;

import java.util.regex.Pattern;

/** 统一脱敏：凭据、JDBC URL 中的内嵌参数不会进入日志、响应、指标或异常摘要。 */
public final class SensitiveTextSanitizer {

    private static final int MAX_SUMMARY_LENGTH = 300;
    private static final Pattern JDBC_URI = Pattern.compile("(?i)jdbc:hive2://[^\\s,;\"']+");
    private static final Pattern SECRET_PARAM = Pattern.compile(
            "(?i)(password|passwd|pwd|username|user|token|secret|credential|principal|sasl)\\s*=\\s*[^;\\s&,]+");
    private static final Pattern INLINE_USER_INFO = Pattern.compile("://[^/@\\s]+@");

    private SensitiveTextSanitizer() {
    }

    public static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String text = raw.replaceAll("[\\r\\n\\t]+", " ").trim();
        text = JDBC_URI.matcher(text).replaceAll("jdbc:hive2://***");
        text = INLINE_USER_INFO.matcher(text).replaceAll("://***@");
        text = SECRET_PARAM.matcher(text).replaceAll("$1=***");
        if (text.length() > MAX_SUMMARY_LENGTH) {
            text = text.substring(0, MAX_SUMMARY_LENGTH) + "...";
        }
        return text;
    }
}
