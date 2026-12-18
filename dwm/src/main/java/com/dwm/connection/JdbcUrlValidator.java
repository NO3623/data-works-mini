package com.dwm.connection;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Component
public class JdbcUrlValidator {

    private static final String PREFIX = "jdbc:hive2://";
    private static final int DEFAULT_PORT = 10000;
    private static final Pattern SENSITIVE_KEY = Pattern.compile(
            "(?i).*(password|passwd|pwd|user(name)?|token|secret|credential|auth|principal|sasl|ssl|truststore|keystore).*");
    private static final Pattern SENSITIVE_INLINE = Pattern.compile(
            "(?i)([;?&](?:password|passwd|pwd|username|user|token|secret|credential)=)[^;]*");

    private final DwmProperties properties;

    public JdbcUrlValidator(DwmProperties properties) {
        this.properties = properties;
    }

    public ValidatedUrl validate(String jdbcUrl) {
        if (jdbcUrl == null || !jdbcUrl.toLowerCase(Locale.ROOT).startsWith(PREFIX)) {
            throw new DwmException(ErrorCode.INVALID_JDBC_URL, "仅允许 jdbc:hive2:// 协议");
        }
        String rest = jdbcUrl.substring(PREFIX.length()).trim();
        int slashIndex = rest.indexOf('/');
        String authority = slashIndex >= 0 ? rest.substring(0, slashIndex) : rest;
        String suffix = slashIndex >= 0 ? rest.substring(slashIndex + 1) : "";

        if (authority.isBlank() || authority.contains("@")) {
            throw new DwmException(ErrorCode.INVALID_JDBC_URL, "JDBC URL 不得包含内嵌凭据");
        }
        rejectSensitiveParams(suffix);

        ParsedAuthority parsed = parseAuthority(authority);
        Set<String> allowed = allowedHosts();
        if (!allowed.contains(parsed.clusterRef())) {
            throw new DwmException(ErrorCode.HOST_NOT_ALLOWED,
                    "主机端口不在白名单: " + parsed.clusterRef());
        }
        return new ValidatedUrl(jdbcUrl, parsed.clusterRef());
    }

    public boolean isSensitiveKey(String key) {
        return key != null && SENSITIVE_KEY.matcher(key).matches();
    }

    public void validateExtraParams(Map<String, Object> extraParams) {
        if (extraParams == null) {
            return;
        }
        for (String key : extraParams.keySet()) {
            if (key != null && SENSITIVE_KEY.matcher(key).matches()) {
                throw new DwmException(ErrorCode.INVALID_JDBC_URL, "敏感参数必须填写在专用凭据字段");
            }
        }
    }

    public String sanitize(String jdbcUrl) {
        if (jdbcUrl == null) {
            return null;
        }
        Matcher matcher = SENSITIVE_INLINE.matcher(jdbcUrl);
        return matcher.replaceAll("$1***");
    }

    private ParsedAuthority parseAuthority(String authority) {
        String host;
        String portText;
        int firstColon = authority.indexOf(':');
        int lastColon = authority.lastIndexOf(':');
        if (firstColon > 0 && firstColon == lastColon) {
            host = authority.substring(0, firstColon);
            portText = authority.substring(firstColon + 1);
        } else {
            host = authority;
            portText = "";
        }
        if (host.isBlank()) {
            throw new DwmException(ErrorCode.INVALID_JDBC_URL, "JDBC URL 缺少主机");
        }
        int port = DEFAULT_PORT;
        if (!portText.isBlank()) {
            try {
                port = Integer.parseInt(portText);
            } catch (NumberFormatException ex) {
                throw new DwmException(ErrorCode.INVALID_JDBC_URL, "JDBC URL 端口不合法");
            }
            if (port <= 0 || port > 65535) {
                throw new DwmException(ErrorCode.INVALID_JDBC_URL, "JDBC URL 端口不合法");
            }
        }
        return new ParsedAuthority(host.toLowerCase(Locale.ROOT) + ":" + port);
    }

    private Set<String> allowedHosts() {
        return properties.getConnections().getAllowedHosts().stream()
                .map(String::trim)
                .map(value -> value.toLowerCase(Locale.ROOT))
                .map(value -> value.contains(":") ? value : value + ":" + DEFAULT_PORT)
                .collect(Collectors.toSet());
    }

    private void rejectSensitiveParams(String suffix) {
        if (suffix.isBlank()) {
            return;
        }
        for (String segment : suffix.split("[;?&]")) {
            int equals = segment.indexOf('=');
            if (equals < 0) {
                continue;
            }
            String key = segment.substring(0, equals).trim();
            if (SENSITIVE_KEY.matcher(key).matches()) {
                throw new DwmException(ErrorCode.INVALID_JDBC_URL, "JDBC URL 不得内嵌凭据参数");
            }
        }
    }

    private record ParsedAuthority(String clusterRef) {
    }

    public record ValidatedUrl(String jdbcUrl, String clusterRef) {
    }
}
