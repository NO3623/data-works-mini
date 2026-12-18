package com.dwm.monitor;

import com.dwm.auth.DwmPrincipal;
import com.dwm.common.ClockProvider;
import com.dwm.common.DwmException;
import com.dwm.common.ErrorCode;
import com.dwm.common.SensitiveTextSanitizer;
import com.dwm.connection.ClusterConnection;
import com.dwm.connection.ClusterConnectionMapper;
import com.dwm.connection.ConnectionCryptoService;
import com.dwm.connection.HiveConnectionTester;
import com.dwm.connection.HiveProbeResult;
import com.dwm.security.TeamAccessGuard;
import com.dwm.team.TeamRole;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * M8 JDBC 探活：按启用连接执行 SELECT 1，记录 UP/DOWN、延迟、检查时间与脱敏错误摘要。
 * 定时调度由 MonitorScheduler 在 dwm.scheduler.enabled=true 时驱动；测试手动调用 probeAll()。
 */
@Service
@Transactional(readOnly = true)
public class ProbeService {

    private static final String STATUS_UNKNOWN = "UNKNOWN";

    private final ClusterConnectionMapper connectionMapper;
    private final ConnectionCryptoService cryptoService;
    private final HiveConnectionTester connectionTester;
    private final ProbeLogMapper probeLogMapper;
    private final TeamAccessGuard accessGuard;
    private final ClockProvider clockProvider;

    public ProbeService(ClusterConnectionMapper connectionMapper,
                        ConnectionCryptoService cryptoService,
                        HiveConnectionTester connectionTester,
                        ProbeLogMapper probeLogMapper,
                        TeamAccessGuard accessGuard,
                        ClockProvider clockProvider) {
        this.connectionMapper = connectionMapper;
        this.cryptoService = cryptoService;
        this.connectionTester = connectionTester;
        this.probeLogMapper = probeLogMapper;
        this.accessGuard = accessGuard;
        this.clockProvider = clockProvider;
    }

    /** 对所有启用连接探活并落 probe_log；返回本轮探活连接数。 */
    @Transactional
    public int probeAll() {
        int probed = 0;
        for (ClusterConnection connection : connectionMapper.findAll()) {
            if (!connection.isEnabled()) {
                continue;
            }
            probeConnection(connection);
            probed++;
        }
        return probed;
    }

    /** 单连接探活并落库；凭据只在加解密服务内短生命周期存在，错误摘要统一脱敏。 */
    @Transactional
    public ProbeLog probeConnection(ClusterConnection connection) {
        HiveProbeResult result;
        String password;
        try {
            password = cryptoService.decrypt(connection.getTeamId(), connection.getKeyVersion(),
                    connection.getPasswordEnc());
        } catch (RuntimeException ex) {
            // 解密失败不向日志/响应暴露细节。
            password = null;
            result = new HiveProbeResult(false, 0L, "凭据解密失败");
            return recordProbe(connection, result);
        }
        try {
            HiveProbeResult raw = connectionTester.probe(connection.getJdbcUrl(), connection.getUsername(), password);
            result = raw == null ? new HiveProbeResult(false, 0L, "探活无结果") : raw;
        } catch (RuntimeException ex) {
            result = new HiveProbeResult(false, 0L, "探活执行异常");
        }
        return recordProbe(connection, result);
    }

    private ProbeLog recordProbe(ClusterConnection connection, HiveProbeResult result) {
        ProbeLog log = new ProbeLog();
        log.setTeamId(connection.getTeamId());
        log.setConnectionId(connection.getId());
        log.setStatus(result.up() ? "UP" : "DOWN");
        log.setLatencyMs(Math.max(0L, result.latencyMs()));
        log.setErrorSummary(SensitiveTextSanitizer.sanitize(result.errorSummary()));
        log.setCheckedAt(clockProvider.now());
        probeLogMapper.insert(log);
        return log;
    }

    public List<MonitorViews.ProbeView> listTeamProbes(Long teamId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        List<MonitorViews.ProbeView> views = new ArrayList<>();
        for (ClusterConnection connection : connectionMapper.findByTeam(teamId)) {
            views.add(toView(connection, probeLogMapper.findLatestByConnection(connection.getId())));
        }
        return views;
    }

    public MonitorViews.ProbeView getTeamProbe(Long teamId, Long connectionId) {
        accessGuard.require(teamId, TeamRole.VIEWER);
        ClusterConnection connection = connectionMapper.findById(connectionId);
        if (connection == null || !teamId.equals(connection.getTeamId())) {
            throw new DwmException(ErrorCode.NOT_FOUND, "连接不存在");
        }
        return toView(connection, probeLogMapper.findLatestByConnection(connectionId));
    }

    /** 全局探活列表仅平台 ADMIN 可读。 */
    public List<MonitorViews.ProbeView> listAllProbes() {
        requireAdmin();
        List<MonitorViews.ProbeView> views = new ArrayList<>();
        for (ClusterConnection connection : connectionMapper.findAll()) {
            views.add(toView(connection, probeLogMapper.findLatestByConnection(connection.getId())));
        }
        return views;
    }

    /** Actuator hive 健康分组内部使用：只读启用连接的最新探活记录，不发起网络请求。 */
    public List<MonitorViews.ProbeView> latestEnabledProbes() {
        List<MonitorViews.ProbeView> views = new ArrayList<>();
        for (ClusterConnection connection : connectionMapper.findAll()) {
            if (connection.isEnabled()) {
                views.add(toView(connection, probeLogMapper.findLatestByConnection(connection.getId())));
            }
        }
        return views;
    }

    private MonitorViews.ProbeView toView(ClusterConnection connection, ProbeLog latest) {
        if (latest == null) {
            return new MonitorViews.ProbeView(connection.getId(), connection.getTeamId(), connection.getName(),
                    STATUS_UNKNOWN, 0L, null, null);
        }
        return new MonitorViews.ProbeView(connection.getId(), connection.getTeamId(), connection.getName(),
                latest.getStatus(), latest.getLatencyMs(), latest.getErrorSummary(), latest.getCheckedAt());
    }

    private void requireAdmin() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof DwmPrincipal principal)) {
            throw new DwmException(ErrorCode.UNAUTHORIZED, ErrorCode.UNAUTHORIZED.getDefaultMessage());
        }
        if (!"ADMIN".equalsIgnoreCase(principal.getGlobalRole())) {
            throw new DwmException(ErrorCode.FORBIDDEN, "全局探活监控仅平台 ADMIN 可访问");
        }
    }
}
