package com.dwm.team;

import com.dwm.common.ClockProvider;
import com.dwm.config.DwmProperties;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class TeamRoleResolver {

    private final TeamMemberMapper memberMapper;
    private final DwmProperties properties;
    private final ClockProvider clockProvider;
    private final Map<Long, CacheEntry> cache = new ConcurrentHashMap<>();

    public TeamRoleResolver(TeamMemberMapper memberMapper,
                            DwmProperties properties,
                            ClockProvider clockProvider) {
        this.memberMapper = memberMapper;
        this.properties = properties;
        this.clockProvider = clockProvider;
    }

    public TeamRole resolve(Long userId, Long teamId) {
        if (userId == null || teamId == null) {
            return null;
        }
        long now = clockProvider.now().toEpochMilli();
        long ttlMillis = properties.getAuth().getTeamRoleCacheTtlSec() * 1000L;
        CacheEntry entry = cache.get(userId);
        if (entry == null || now - entry.loadedAt > ttlMillis) {
            entry = load(userId, now);
            cache.put(userId, entry);
        }
        return entry.roles.get(teamId);
    }

    public void evict(Long userId) {
        if (userId != null) {
            cache.remove(userId);
        }
    }

    public void clear() {
        cache.clear();
    }

    private CacheEntry load(Long userId, long loadedAt) {
        Map<Long, TeamRole> roles = new HashMap<>();
        for (TeamMember member : memberMapper.findByUser(userId)) {
            TeamRole role = TeamRole.from(member.getTeamRole());
            if (role != null) {
                roles.put(member.getTeamId(), role);
            }
        }
        return new CacheEntry(roles, loadedAt);
    }

    private record CacheEntry(Map<Long, TeamRole> roles, long loadedAt) {
    }
}
