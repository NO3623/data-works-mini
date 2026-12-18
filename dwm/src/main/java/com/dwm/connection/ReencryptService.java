package com.dwm.connection;

import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.config.DwmProperties;
import com.dwm.security.AuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ReencryptService {

    private static final Logger log = LoggerFactory.getLogger(ReencryptService.class);

    private final ClusterConnectionMapper mapper;
    private final ConnectionCryptoService cryptoService;
    private final ReencryptState state;
    private final DwmProperties properties;
    private final AuditService auditService;
    private final TaskExecutor taskExecutor;

    public ReencryptService(ClusterConnectionMapper mapper,
                            ConnectionCryptoService cryptoService,
                            ReencryptState state,
                            DwmProperties properties,
                            AuditService auditService,
                            @Qualifier("taskScheduler") TaskExecutor taskExecutor) {
        this.mapper = mapper;
        this.cryptoService = cryptoService;
        this.state = state;
        this.properties = properties;
        this.auditService = auditService;
        this.taskExecutor = taskExecutor;
    }

    public void start() {
        if (!state.tryStart()) {
            throw new DwmException(ErrorCode.REENCRYPT_IN_PROGRESS, "密钥重加密正在进行中");
        }
        auditService.record(null, "REENCRYPT_STARTED", "cluster_connection", null, "INFO", Map.of());
        taskExecutor.execute(this::run);
    }

    public Map<Integer, Long> status() {
        Map<Integer, Long> result = new LinkedHashMap<>();
        for (ClusterConnection connection : mapper.findAll()) {
            result.merge(connection.getKeyVersion(), 1L, Long::sum);
        }
        return result;
    }

    private void run() {
        try {
            int targetVersion = properties.getCrypto().getKeyVersion();
            List<ClusterConnection> candidates = mapper.findByKeyVersionLessThan(targetVersion);
            int converted = 0;
            for (ClusterConnection connection : candidates) {
                try {
                    String plaintext = cryptoService.decrypt(
                            connection.getTeamId(), connection.getKeyVersion(), connection.getPasswordEnc());
                    if (plaintext == null) {
                        continue;
                    }
                    String reencrypted = cryptoService.encrypt(
                            connection.getTeamId(), targetVersion, plaintext);
                    mapper.updateCredentials(connection.getId(), reencrypted, targetVersion);
                    converted++;
                } catch (RuntimeException ex) {
                    // One bad legacy row must not abort the whole re-encryption pass.
                    log.warn("Skip re-encryption for connection {}: {}", connection.getId(), ex.getMessage());
                }
            }
            auditService.record(null, "REENCRYPT_COMPLETED", "cluster_connection", null, "INFO",
                    Map.of("converted", converted, "targetVersion", targetVersion));
        } catch (RuntimeException ex) {
            auditService.record(null, "REENCRYPT_FAILED", "cluster_connection", null, "ERROR",
                    Map.of("reason", ex.getClass().getSimpleName()));
        } finally {
            state.finish();
        }
    }
}
