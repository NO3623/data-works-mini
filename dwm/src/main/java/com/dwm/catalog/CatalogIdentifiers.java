package com.dwm.catalog;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.security.AuditService;
import com.dwm.team.Team;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** 库/表标识符与团队库前缀校验，元数据浏览与采样共用同一 fail-closed 口径。 */
final class CatalogIdentifiers {

    private static final Pattern IDENTIFIER = Pattern.compile("^[A-Za-z0-9_]+$");

    private CatalogIdentifiers() {
    }

    static String requireTeamPrefix(Team team, Long teamId, String rawDatabase, AuditService auditService,
                                    String phase) {
        String database = normalizeIdentifier(rawDatabase, "非法数据库名");
        String prefix = team.getCode() == null ? "" : team.getCode().toLowerCase(Locale.ROOT) + "_";
        if (prefix.isEmpty() || !database.startsWith(prefix)) {
            if (auditService != null) {
                auditService.record(teamId, "CROSS_TEAM_ACCESS_DENIED", "catalog", database, "WARN",
                        Map.of("errorCode", ErrorCode.CROSS_TEAM_ACCESS_DENIED.name(), "phase", phase));
            }
            throw new DwmException(ErrorCode.CROSS_TEAM_ACCESS_DENIED, "禁止访问其他团队的库");
        }
        return database;
    }

    static String normalizeTable(String rawTable) {
        return normalizeIdentifier(rawTable, "非法表名");
    }

    private static String normalizeIdentifier(String raw, String errorMessage) {
        if (raw == null || raw.isBlank()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, errorMessage);
        }
        String trimmed = raw.trim();
        if (!IDENTIFIER.matcher(trimmed).matches()) {
            throw new DwmException(ErrorCode.BAD_REQUEST, errorMessage);
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }
}
