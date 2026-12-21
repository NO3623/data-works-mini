package com.dwm.connection;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import com.dwm.security.AuditService;
import com.dwm.security.TeamAccessGuard;
import com.dwm.team.TeamRole;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@Transactional(readOnly = true)
public class ClusterConnectionService {

    private final ClusterConnectionMapper mapper;
    private final JdbcUrlValidator urlValidator;
    private final ConnectionCryptoService cryptoService;
    private final ReencryptState reencryptState;
    private final TeamAccessGuard accessGuard;
    private final AuditService auditService;
    private final DwmProperties properties;
    private final ObjectMapper objectMapper;
    private final HiveConnectionTester connectionTester;
    private final ApplicationEventPublisher events;

    public ClusterConnectionService(ClusterConnectionMapper mapper,
                                    JdbcUrlValidator urlValidator,
                                    ConnectionCryptoService cryptoService,
                                    ReencryptState reencryptState,
                                    TeamAccessGuard accessGuard,
                                    AuditService auditService,
                                    DwmProperties properties,
                                    ObjectMapper objectMapper,
                                    HiveConnectionTester connectionTester,
                                    ApplicationEventPublisher events) {
        this.mapper = mapper;
        this.urlValidator = urlValidator;
        this.cryptoService = cryptoService;
        this.reencryptState = reencryptState;
        this.accessGuard = accessGuard;
        this.auditService = auditService;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.connectionTester = connectionTester;
        this.events = events;
    }

    public List<ConnectionResponse> list(DwmPrincipal principal, Long teamId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        return mapper.findByTeam(teamId).stream().map(this::toResponse).toList();
    }

    public ConnectionResponse get(DwmPrincipal principal, Long teamId, Long connectionId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        return toResponse(requireConnection(teamId, connectionId));
    }

    @Transactional
    public ConnectionResponse create(DwmPrincipal principal, Long teamId,
                                     ConnectionRequests.CreateConnectionRequest request) {
        accessGuard.require(teamId, TeamRole.OWNER);
        ensureWritable();
        JdbcUrlValidator.ValidatedUrl validated = urlValidator.validate(request.jdbcUrl());
        urlValidator.validateExtraParams(request.extraParams());
        if (mapper.countByTeamAndName(teamId, request.name()) > 0) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "团队内连接名已存在");
        }
        int keyVersion = properties.getCrypto().getKeyVersion();
        ClusterConnection connection = new ClusterConnection();
        connection.setTeamId(teamId);
        connection.setName(request.name());
        connection.setJdbcUrl(validated.jdbcUrl());
        connection.setClusterRef(validated.clusterRef());
        connection.setUsername(request.username());
        connection.setPasswordEnc(cryptoService.encrypt(teamId, keyVersion, request.password()));
        connection.setKeyVersion(keyVersion);
        connection.setExtraParams(toJson(request.extraParams()));
        connection.setEnabled(request.enabled() == null || request.enabled());
        connection.setMaxConcurrency(request.maxConcurrency() == null ? 1 : request.maxConcurrency());
        connection.setCreatedBy(principal.getUserId());
        connection.setUpdatedBy(principal.getUserId());
        mapper.insert(connection);

        auditService.record(teamId, "CONNECTION_CREATED", "cluster_connection",
                String.valueOf(connection.getId()), "INFO", Map.of("name", connection.getName()));
        return toResponse(connection);
    }

    @Transactional
    public ConnectionResponse update(DwmPrincipal principal, Long teamId, Long connectionId,
                                     ConnectionRequests.UpdateConnectionRequest request) {
        accessGuard.require(teamId, TeamRole.OWNER);
        ensureWritable();
        ClusterConnection existing = requireConnection(teamId, connectionId);
        JdbcUrlValidator.ValidatedUrl validated = urlValidator.validate(request.jdbcUrl());
        urlValidator.validateExtraParams(request.extraParams());
        if (mapper.countByTeamAndNameExcluding(teamId, request.name(), connectionId) > 0) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "团队内连接名已存在");
        }

        existing.setName(request.name());
        existing.setJdbcUrl(validated.jdbcUrl());
        existing.setClusterRef(validated.clusterRef());
        existing.setUsername(request.username());
        existing.setExtraParams(toJson(request.extraParams()));
        existing.setEnabled(request.enabled() == null || request.enabled());
        existing.setMaxConcurrency(request.maxConcurrency() == null ? 1 : request.maxConcurrency());
        existing.setUpdatedBy(principal.getUserId());

        if (request.password() != null && !request.password().isBlank()) {
            int keyVersion = properties.getCrypto().getKeyVersion();
            existing.setPasswordEnc(cryptoService.encrypt(teamId, keyVersion, request.password()));
            existing.setKeyVersion(keyVersion);
        }
        mapper.update(existing);
        events.publishEvent(new ConnectionChangedEvent(connectionId));

        auditService.record(teamId, "CONNECTION_UPDATED", "cluster_connection",
                String.valueOf(connectionId), "INFO", Map.of("name", existing.getName()));
        return toResponse(existing);
    }

    @Transactional
    public void delete(DwmPrincipal principal, Long teamId, Long connectionId) {
        accessGuard.require(teamId, TeamRole.OWNER);
        requireConnection(teamId, connectionId);
        mapper.delete(connectionId);
        events.publishEvent(new ConnectionChangedEvent(connectionId));
        auditService.record(teamId, "CONNECTION_DELETED", "cluster_connection",
                String.valueOf(connectionId), "INFO", Map.of());
    }

    @Transactional
    public boolean test(DwmPrincipal principal, Long teamId, Long connectionId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        ClusterConnection connection = requireConnection(teamId, connectionId);
        String plaintext = cryptoService.decrypt(teamId, connection.getKeyVersion(), connection.getPasswordEnc());
        auditService.record(teamId, "CONNECTION_DECRYPT_USED", "cluster_connection",
                String.valueOf(connectionId), "INFO", Map.of("keyVersion", connection.getKeyVersion()));
        boolean reachable = connectionTester.test(connection.getJdbcUrl(), connection.getUsername(), plaintext);
        auditService.record(teamId, "CONNECTION_TESTED", "cluster_connection",
                String.valueOf(connectionId), reachable ? "INFO" : "WARN", Map.of("reachable", reachable));
        return reachable;
    }

    private void ensureWritable() {
        if (reencryptState.isActive()) {
            throw new DwmException(ErrorCode.REENCRYPT_IN_PROGRESS,
                    "密钥重加密进行中，禁止创建或修改连接");
        }
    }

    private ClusterConnection requireConnection(Long teamId, Long connectionId) {
        ClusterConnection connection = mapper.findById(connectionId);
        if (connection == null || !teamId.equals(connection.getTeamId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "连接不存在");
        }
        return connection;
    }

    private ConnectionResponse toResponse(ClusterConnection connection) {
        return new ConnectionResponse(
                connection.getId(),
                connection.getName(),
                connection.getUsername(),
                urlValidator.sanitize(connection.getJdbcUrl()),
                connection.getClusterRef(),
                connection.isEnabled(),
                connection.getKeyVersion(),
                connection.getPasswordEnc() != null && !connection.getPasswordEnc().isBlank(),
                connection.getMaxConcurrency(),
                sanitizeExtraParams(connection.getExtraParams()));
    }

    private String toJson(Map<String, Object> extraParams) {
        try {
            return extraParams == null || extraParams.isEmpty()
                    ? "{}"
                    : objectMapper.writeValueAsString(extraParams);
        } catch (JsonProcessingException ex) {
            throw new DwmException(ErrorCode.BAD_REQUEST, "extraParams 无法序列化");
        }
    }

    private Map<String, Object> sanitizeExtraParams(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(json, new TypeReference<>() {
            });
            Map<String, Object> safe = new LinkedHashMap<>();
            parsed.forEach((key, value) -> {
                if (!urlValidator.isSensitiveKey(key)) {
                    safe.put(key, value);
                }
            });
            return safe;
        } catch (JsonProcessingException ex) {
            return Map.of();
        }
    }
}
